package com.example.core

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder

data class TikWmMedia(
    val title: String,
    val videoNoWatermarkUrl: String?,
    val audioUrl: String?,
    val coverUrl: String?,
    val author: String? = null,
    val imageUrls: List<String> = emptyList()
)

data class TikTokImageSetResult(
    val files: List<File>,
    val title: String,
    val author: String?,
    val coverUrl: String?
)

class TikTokFallback(
    private val client: OkHttpClient = DirectDownloader.createHttpClient()
) {

    fun fetchMediaInfo(
        tiktokUrl: String,
        onCallCreated: (Call) -> Unit
    ): TikWmMedia {
        val encoded = URLEncoder.encode(tiktokUrl, "UTF-8")
        val apiUrl = "https://www.tikwm.com/api/?url=$encoded&hd=1"
        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val call = client.newCall(request)
        onCallCreated(call)
        return call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("TikWM phản hồi lỗi HTTP ${response.code}")
            }
            parseTikWmJson(response.body?.string().orEmpty())
        }
    }

    fun downloadImageSet(
        media: TikWmMedia,
        tempDir: File,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String, status: String) -> Unit
    ): TikTokImageSetResult {
        require(media.imageUrls.isNotEmpty()) { "Bài đăng không có ảnh để tải" }
        tempDir.mkdirs()
        val files = mutableListOf<File>()
        media.imageUrls.forEachIndexed { idx, imgUrl ->
            val ext = UrlParser.extensionOf(imgUrl).takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
            val out = File(tempDir, "tk_img_${idx + 1}.$ext")
            onProgress(((idx.toFloat() / media.imageUrls.size) * 100f), "", "Tải ảnh ${idx + 1}/${media.imageUrls.size}...")
            DirectDownloader.downloadToFile(
                client = client,
                url = imgUrl,
                targetFile = out,
                referer = "https://www.tikwm.com/",
                onCallCreated = onCallCreated
            ) { imgPct, speed ->
                val overall = ((idx * 100f + imgPct) / media.imageUrls.size).coerceIn(0f, 100f)
                onProgress(overall, speed, "Tải ảnh ${idx + 1}/${media.imageUrls.size}...")
            }
            files.add(out)
        }
        return TikTokImageSetResult(
            files = files,
            title = UrlParser.sanitizeFileName(media.title),
            author = media.author ?: "TikTok",
            coverUrl = media.coverUrl
        )
    }

    fun downloadNoWatermark(
        tiktokUrl: String,
        format: MediaFormat,
        tempDir: File,
        prefetched: TikWmMedia? = null,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String, status: String) -> Unit
    ): DirectDownloadResult {
        val media = prefetched ?: run {
            onProgress(0f, "", "Đang chuyển sang nguồn TikWM không logo...")
            fetchMediaInfo(tiktokUrl, onCallCreated)
        }

        val downloadUrl = when (format) {
            MediaFormat.MP4 -> media.videoNoWatermarkUrl
                ?: throw IOException("TikWM không trả về video HD không logo")
            MediaFormat.MP3 -> media.audioUrl ?: media.videoNoWatermarkUrl
                ?: throw IOException("TikWM không trả về âm thanh gốc")
        }

        val ext = if (format == MediaFormat.MP3 && media.audioUrl != null) "mp3" else "mp4"
        val safeTitle = UrlParser.sanitizeFileName(media.title)
        val outFile = File(tempDir, "tikwm_${System.currentTimeMillis()}.$ext")

        DirectDownloader.downloadToFile(
            client = client,
            url = downloadUrl,
            targetFile = outFile,
            referer = "https://www.tikwm.com/",
            onCallCreated = onCallCreated
        ) { pct, speed ->
            onProgress(pct, speed, "Đang tải HD không logo (TikWM)…")
        }
        return DirectDownloadResult(
            file = outFile,
            title = safeTitle,
            artist = media.author ?: "TikTok",
            coverUrl = media.coverUrl
        )
    }

    companion object {
        fun parseTikWmJson(jsonText: String): TikWmMedia {
            val root = JSONObject(jsonText)
            val code = root.optInt("code", -1)
            if (code != 0) {
                val msg = root.optString("msg").ifBlank { "TikWM không thể phân tích liên kết" }
                throw IOException(msg)
            }
            val data = root.optJSONObject("data")
                ?: throw IOException("Dữ liệu TikWM bị thiếu")
            val title = data.optString("title").trim().ifBlank {
                "TikTok_${data.optString("id").ifBlank { System.currentTimeMillis().toString() }}"
            }
            val author = data.optJSONObject("author")?.optString("nickname")?.takeIf { it.isNotBlank() }
                ?: data.optJSONObject("author")?.optString("unique_id")?.takeIf { it.isNotBlank() }
            val hdPlay = data.optString("hdplay").takeIf { it.startsWith("http") }
            val play = data.optString("play").takeIf { it.startsWith("http") }
            val music = data.optString("music").takeIf { it.startsWith("http") }
            val cover = data.optString("cover").takeIf { it.startsWith("http") }
            val imagesArr = data.optJSONArray("images")
            val imageUrls = buildList {
                if (imagesArr != null) {
                    for (i in 0 until imagesArr.length()) {
                        val u = imagesArr.optString(i).trim()
                        if (u.startsWith("http")) add(u)
                    }
                }
            }
            return TikWmMedia(
                title = title,
                videoNoWatermarkUrl = hdPlay ?: play,
                audioUrl = music,
                coverUrl = cover,
                author = author,
                imageUrls = imageUrls
            )
        }
    }
}
