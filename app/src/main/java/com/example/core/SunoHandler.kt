package com.example.core

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

data class SunoMetadata(
    val canonicalUrl: String,
    val title: String,
    val audioUrl: String?,
    val videoUrl: String?,
    val imageUrl: String?,
    val artist: String = "Suno"
)

data class DirectDownloadResult(
    val file: File,
    val title: String,
    val artist: String? = null,
    val coverUrl: String? = null
)

class SunoHandler(
    private val client: OkHttpClient = DirectDownloader.createHttpClient()
) {

    fun fetchMetadata(
        inputUrl: String,
        onCallCreated: (Call) -> Unit = {}
    ): SunoMetadata {
        val request = Request.Builder()
            .url(inputUrl)
            .header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        val call = client.newCall(request)
        onCallCreated(call)

        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Không thể truy cập Suno (HTTP ${response.code})")
            }
            val finalUrl = response.request.url.toString()
            val html = response.body?.string().orEmpty()
            return parseHtmlMetadata(html, finalUrl)
        }
    }

    fun toPreview(inputUrl: String, onCallCreated: (Call) -> Unit = {}): MediaPreview {
        val meta = fetchMetadata(inputUrl, onCallCreated)
        return MediaPreview(
            url = meta.canonicalUrl,
            title = meta.title,
            platform = PlatformType.SUNO,
            thumbnailUrl = meta.imageUrl,
            isPlaylist = false
        )
    }

    fun downloadMedia(
        inputUrl: String,
        format: MediaFormat,
        tempDir: File,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String, status: String) -> Unit
    ): DirectDownloadResult {
        onProgress(0f, "", "Đang giải liên kết Suno…")
        val metadata = fetchMetadata(inputUrl, onCallCreated)

        val mediaUrl = when (format) {
            MediaFormat.MP3 -> {
                metadata.audioUrl
                    ?: throw IOException("Không tìm thấy luồng MP3 gốc của bài hát Suno này")
            }
            MediaFormat.MP4 -> {
                metadata.videoUrl
                    ?: throw IOException("Bài Suno này không có video MP4 gốc (ứng dụng không ghép ảnh thành MP4)")
            }
        }

        val safeTitle = UrlParser.sanitizeFileName(metadata.title)
        val rawFile = File(tempDir, "suno_${System.currentTimeMillis()}.${format.extension}")
        DirectDownloader.downloadToFile(
            client = client,
            url = mediaUrl,
            targetFile = rawFile,
            referer = "https://suno.com/",
            onCallCreated = onCallCreated
        ) { pct, speed ->
            onProgress(pct, speed, "Đang tải từ Suno…")
        }
        return DirectDownloadResult(
            file = rawFile,
            title = safeTitle,
            artist = metadata.artist,
            coverUrl = metadata.imageUrl
        )
    }

    companion object {
        private val META_AUDIO_REGEX = Regex(
            """<meta[^>]+(?:property|name)=["'](?:og:audio|og:audio:secure_url|twitter:player:stream)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val META_VIDEO_REGEX = Regex(
            """<meta[^>]+(?:property|name)=["'](?:og:video|og:video:secure_url|og:video:url)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val META_TITLE_REGEX = Regex(
            """<meta[^>]+(?:property|name)=["']og:title["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val META_IMAGE_REGEX = Regex(
            """<meta[^>]+(?:property|name)=["']og:image["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val CONTENT_BEFORE_PROP_AUDIO = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:audio|og:audio:secure_url)["']""",
            RegexOption.IGNORE_CASE
        )
        private val CONTENT_BEFORE_PROP_VIDEO = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:video|og:video:secure_url)["']""",
            RegexOption.IGNORE_CASE
        )
        private val CONTENT_BEFORE_PROP_TITLE = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']og:title["']""",
            RegexOption.IGNORE_CASE
        )
        private val CONTENT_BEFORE_PROP_IMAGE = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']og:image["']""",
            RegexOption.IGNORE_CASE
        )
        private val HTML_TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val JSON_AUDIO_URL = Regex(""""audio_url"\s*:\s*"(https?://[^"]+\.mp3[^"]*)"""")
        private val JSON_VIDEO_URL = Regex(""""video_url"\s*:\s*"(https?://[^"]+\.mp4[^"]*)"""")
        private val SONG_UUID_REGEX = Regex("""/song/([0-9a-fA-F-]{32,36})""")

        fun parseHtmlMetadata(html: String, finalUrl: String): SunoMetadata {
            val unescapedHtml = html.replace("\\u0026", "&").replace("\\/", "/")
            val songUuid = SONG_UUID_REGEX.find(finalUrl)?.groupValues?.getOrNull(1)
            val canonicalUrl = if (!songUuid.isNullOrBlank()) {
                "https://suno.com/song/$songUuid"
            } else {
                finalUrl
            }

            val rawTitle = META_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: CONTENT_BEFORE_PROP_TITLE.find(html)?.groupValues?.getOrNull(1)
                ?: HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: "Suno Track"

            val cleanTitle = decodeHtmlEntities(rawTitle)
                .replace(Regex("""\s*\|\s*Suno.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*by\s+@\S+\s*$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { "Suno Track" }

            val audioUrl = (META_AUDIO_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: CONTENT_BEFORE_PROP_AUDIO.find(html)?.groupValues?.getOrNull(1)
                ?: JSON_AUDIO_URL.find(unescapedHtml)?.groupValues?.getOrNull(1)
                ?: songUuid?.let { "https://cdn1.suno.ai/$it.mp3" })
                ?.let(::decodeHtmlEntities)
                ?.takeIf { it.startsWith("http") }

            val videoUrl = (META_VIDEO_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: CONTENT_BEFORE_PROP_VIDEO.find(html)?.groupValues?.getOrNull(1)
                ?: JSON_VIDEO_URL.find(unescapedHtml)?.groupValues?.getOrNull(1))
                ?.let(::decodeHtmlEntities)
                ?.takeIf { it.startsWith("http") && it.contains(".mp4", ignoreCase = true) }

            val imageUrl = (META_IMAGE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?: CONTENT_BEFORE_PROP_IMAGE.find(html)?.groupValues?.getOrNull(1))
                ?.let(::decodeHtmlEntities)
                ?.takeIf { it.startsWith("http") }

            return SunoMetadata(
                canonicalUrl = canonicalUrl,
                title = cleanTitle,
                audioUrl = audioUrl,
                videoUrl = videoUrl,
                imageUrl = imageUrl
            )
        }

        private fun decodeHtmlEntities(text: String): String {
            return text
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
        }
    }
}
