package com.example.core

import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

class WebMediaHandler(
    private val client: OkHttpClient = DirectDownloader.createHttpClient()
) {

    fun discoverMedia(url: String, onCallCreated: (Call) -> Unit = {}): PlaylistFetchResult {
        if (UrlParser.isDirectMediaUrl(url)) {
            val fname = UrlParser.fileNameFromUrl(url)
            val stem = if (UrlParser.isMediaFileName(fname)) fname.substringBeforeLast('.') else fname
            return PlaylistFetchResult(title = stem, entries = listOf(PlaylistEntry(url = url, title = stem)))
        }
        val call = client.newCall(
            Request.Builder().url(url).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
        )
        onCallCreated(call)
        call.execute().use { resp ->
            if (!resp.isSuccessful) return PlaylistFetchResult(title = "", entries = emptyList())
            val ctype = resp.header("Content-Type").orEmpty().lowercase()
            val finalUrl = resp.request.url.toString()
            if (ctype.startsWith("audio/") || ctype.startsWith("video/")) {
                val name = GoogleDriveHandler.parseContentDispositionFileName(resp.header("Content-Disposition"))
                    ?: UrlParser.fileNameFromUrl(finalUrl)
                val stem = if (name.contains('.')) name.substringBeforeLast('.') else name
                return PlaylistFetchResult(title = stem, entries = listOf(PlaylistEntry(url = finalUrl, title = stem)))
            }
            if (!ctype.contains("text/html") && !ctype.contains("application/xhtml")) {
                return PlaylistFetchResult(title = "", entries = emptyList())
            }
            val html = resp.body?.string().orEmpty().take(524_288)
            return extractMediaFromHtml(html, finalUrl)
        }
    }

    fun downloadDirect(
        url: String,
        format: MediaFormat,
        tempDir: File,
        knownTitle: String? = null,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String, statusDetail: String) -> Unit
    ): DirectDownloadResult {
        val fname = UrlParser.fileNameFromUrl(url, knownTitle ?: "media")
        val ext = UrlParser.extensionOf(fname).takeIf { it in UrlParser.MEDIA_EXTENSIONS }
            ?: if (format == MediaFormat.MP3) "mp3" else "mp4"
        val cleanTitle = knownTitle?.takeIf { it.isNotBlank() }
            ?: if (UrlParser.isMediaFileName(fname)) fname.substringBeforeLast('.') else fname

        if (format == MediaFormat.MP4 && UrlParser.isAudioOnlyFileName(fname)) {
            throw IOException("Tệp '$cleanTitle' chỉ có âm thanh (không có video). Chuyển sang chế độ MP3 để tải.")
        }

        val target = File(tempDir, "web_${System.currentTimeMillis()}.$ext")
        DirectDownloader.downloadToFile(
            client = client,
            url = url,
            targetFile = target,
            onCallCreated = onCallCreated,
            onProgress = { pct, spd -> onProgress(pct, spd, "Đang tải tệp media…") }
        )
        return DirectDownloadResult(file = target, title = cleanTitle, artist = null, coverUrl = null)
    }

    companion object {
        private val TITLE_REGEX = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val MEDIA_SRC_REGEX = Regex("""<(?:audio|video|source)\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val OG_MEDIA_1 = Regex(
            """<meta\b[^>]+(?:property|name)=["']og:(?:audio|video)(?::url|:secure_url)?["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_MEDIA_2 = Regex(
            """<meta\b[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']og:(?:audio|video)(?::url|:secure_url)?["']""",
            RegexOption.IGNORE_CASE
        )
        private val HREF_REGEX = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val JSON_MEDIA_REGEX = Regex(
            """["'](https?://[^"'\\\s]+\.(?:mp3|m4a|wav|flac|ogg|opus|aac|mp4|webm|mkv|mov)(?:\?[^"'\\\s]*)?)["']""",
            RegexOption.IGNORE_CASE
        )

        fun extractMediaFromHtml(html: String, baseUrl: String): PlaylistFetchResult {
            val base = baseUrl.toHttpUrlOrNull()
            val pageTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { "Trang web" }
            val seen = HashSet<String>()
            val entries = mutableListOf<PlaylistEntry>()

            fun addCandidate(raw: String, allowNoExt: Boolean) {
                val cleaned = raw.trim().replace("\\/", "/").replace("&amp;", "&")
                if (cleaned.isEmpty() || cleaned.startsWith("data:") || cleaned.startsWith("blob:") ||
                    cleaned.startsWith("javascript:") || cleaned.startsWith("#")
                ) return
                val resolved = base?.resolve(cleaned)?.toString() ?: cleaned
                if (!UrlParser.isValidHttpUrl(resolved) || !seen.add(resolved)) return
                if (!allowNoExt && !UrlParser.isDirectMediaUrl(resolved)) return
                val fname = UrlParser.fileNameFromUrl(resolved, pageTitle)
                val label = if (UrlParser.isMediaFileName(fname)) fname.substringBeforeLast('.') else fname
                entries.add(PlaylistEntry(url = resolved, title = label.ifBlank { pageTitle }))
            }

            MEDIA_SRC_REGEX.findAll(html).forEach { addCandidate(it.groupValues[1], true) }
            OG_MEDIA_1.findAll(html).forEach { addCandidate(it.groupValues[1], true) }
            OG_MEDIA_2.findAll(html).forEach { addCandidate(it.groupValues[1], true) }
            HREF_REGEX.findAll(html).forEach { addCandidate(it.groupValues[1], false) }
            JSON_MEDIA_REGEX.findAll(html).forEach { addCandidate(it.groupValues[1], false) }

            return PlaylistFetchResult(title = pageTitle, entries = entries)
        }
    }
}
