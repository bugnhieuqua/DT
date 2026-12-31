package com.example.core

import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DriveFileKind(val label: String) {
    ALL("Tất cả"),
    AUDIO("Âm thanh"),
    IMAGE("Ảnh"),
    VIDEO("Video"),
    DOCUMENT("Tài liệu")
}

data class DriveAnyFile(
    val id: String,
    val name: String,
    val url: String,
    val kind: DriveFileKind,
    val sizeBytes: Long? = null
)

data class DriveFolderScanResult(
    val title: String,
    val files: List<DriveAnyFile>
)

data class DriveFolderItem(
    val id: String,
    val name: String,
    val isFolder: Boolean
)

class GoogleDriveHandler(baseClient: OkHttpClient = DirectDownloader.createHttpClient()) {

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val client: OkHttpClient = baseClient.newBuilder()
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val list = cookieStore.getOrPut(url.host) { mutableListOf() }
                synchronized(list) {
                    cookies.forEach { c ->
                        list.removeAll { it.name == c.name && it.path == c.path }
                        list.add(c)
                    }
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val now = System.currentTimeMillis()
                val result = mutableListOf<Cookie>()
                cookieStore.forEach { (host, list) ->
                    if (url.host == host || url.host.endsWith(".$host")) {
                        synchronized(list) {
                            list.removeAll { it.expiresAt < now }
                            result.addAll(list)
                        }
                    }
                }
                return result
            }
        })
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun listFolderMedia(
        folderUrl: String,
        maxDepth: Int = 3,
        isCancelled: () -> Boolean = { false },
        onCallCreated: (Call) -> Unit = {}
    ): PlaylistFetchResult {
        val rootId = UrlParser.extractGoogleDriveFolderId(folderUrl)
            ?: throw IOException("Liên kết thư mục Google Drive không hợp lệ.")
        val visited = HashSet<String>()
        val results = mutableListOf<PlaylistEntry>()
        var rootTitle = "Google Drive"
        var scannedFolders = 0

        fun walk(fid: String, prefix: String, depth: Int) {
            if (fid in visited || depth > maxDepth || scannedFolders >= MAX_SUBFOLDERS) return
            if (isCancelled()) throw IOException("Đã hủy tải")
            visited.add(fid)
            scannedFolders++

            val url = "https://drive.google.com/embeddedfolderview?id=$fid#list"
            val (finalUrl, html) = fetchHtml(url, onCallCreated)
            if (finalUrl.contains("accounts.google.com", ignoreCase = true)) {
                throw IOException("Thư mục Google Drive riêng tư. Hãy bật chia sẻ 'Bất kỳ ai có đường liên kết'.")
            }
            val (title, items) = parseEmbeddedFolderHtml(html)
            if (depth == 0 && title.isNotBlank()) rootTitle = title
            for (item in items) {
                if (isCancelled()) throw IOException("Đã hủy tải")
                if (item.isFolder) {
                    if (depth < maxDepth) {
                        val sub = if (prefix.isBlank()) item.name else "$prefix/${item.name}"
                        walk(item.id, sub, depth + 1)
                    }
                } else if (UrlParser.isMediaFileName(item.name)) {
                    val label = if (prefix.isBlank()) item.name else "[$prefix] ${item.name}"
                    results.add(
                        PlaylistEntry(
                            url = "https://drive.google.com/file/d/${item.id}/view",
                            title = label
                        )
                    )
                }
            }
        }

        walk(rootId, "", 0)
        if (results.isEmpty()) {
            throw IOException("Thư mục Google Drive không có tệp video hoặc âm thanh nào (chỉ hiển thị tệp media công khai).")
        }
        return PlaylistFetchResult(title = rootTitle, entries = results)
    }

    fun listFolderAllFiles(
        folderUrl: String,
        maxDepth: Int = 3,
        isCancelled: () -> Boolean = { false },
        onCallCreated: (Call) -> Unit = {}
    ): DriveFolderScanResult {
        val rootId = UrlParser.extractGoogleDriveFolderId(folderUrl)
            ?: throw IOException("Liên kết thư mục Drive không hợp lệ.")
        val visited = HashSet<String>()
        val results = mutableListOf<DriveAnyFile>()
        var rootTitle = "Google Drive"
        var scannedFolders = 0

        fun walk(fid: String, prefix: String, depth: Int) {
            if (fid in visited || depth > maxDepth || scannedFolders >= MAX_SUBFOLDERS) return
            if (isCancelled()) throw IOException("Đã hủy")
            visited.add(fid)
            scannedFolders++
            val url = "https://drive.google.com/embeddedfolderview?id=$fid#list"
            val (finalUrl, html) = fetchHtml(url, onCallCreated)
            if (finalUrl.contains("accounts.google.com", ignoreCase = true)) {
                throw IOException("Thư mục riêng tư. Bật chia sẻ 'Bất kỳ ai có liên kết'.")
            }
            val (title, items) = parseEmbeddedFolderHtml(html)
            if (depth == 0 && title.isNotBlank()) rootTitle = title
            for (item in items) {
                if (isCancelled()) throw IOException("Đã hủy")
                if (item.isFolder) {
                    if (depth < maxDepth) {
                        val sub = if (prefix.isBlank()) item.name else "$prefix/${item.name}"
                        walk(item.id, sub, depth + 1)
                    }
                } else {
                    val label = if (prefix.isBlank()) item.name else "[$prefix] ${item.name}"
                    results.add(
                        DriveAnyFile(
                            id = item.id,
                            name = label,
                            url = "https://drive.google.com/file/d/${item.id}/view",
                            kind = classifyDriveFile(item.name)
                        )
                    )
                }
            }
        }
        walk(rootId, "", 0)
        if (results.isEmpty()) throw IOException("Không tìm thấy tệp công khai trong thư mục.")
        return DriveFolderScanResult(title = rootTitle, files = results)
    }

    fun downloadAnyFile(
        fileId: String,
        fallbackName: String,
        tempDir: File,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float) -> Unit
    ): Triple<File, String, String> {
        val initialUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t"
        var call = client.newCall(
            Request.Builder().url(initialUrl).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
        )
        onCallCreated(call)
        var response = call.execute()
        try {
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            var contentType = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            if (contentType.contains("text/html")) {
                val html = response.body?.string().orEmpty()
                response.close()
                val confirmUrl = parseConfirmForm(html)
                    ?: throw IOException("Tệp riêng tư hoặc quá giới hạn lượt tải.")
                call = client.newCall(
                    Request.Builder().url(confirmUrl).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
                )
                onCallCreated(call)
                response = call.execute()
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                contentType = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                if (contentType.contains("text/html")) throw IOException("Không tải được tệp.")
            }
            val rawName = parseContentDispositionFileName(response.header("Content-Disposition"))
                ?.takeIf { it.isNotBlank() } ?: fallbackName.substringAfterLast(']').trim()
            val ext = UrlParser.extensionOf(rawName).ifBlank { "bin" }
            val body = response.body ?: throw IOException("Tệp rỗng")
            val total = body.contentLength()
            var got = 0L
            tempDir.mkdirs()
            val outFile = File(tempDir, "drv_${System.currentTimeMillis()}.$ext")
            val buf = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    while (true) {
                        if (call.isCanceled()) throw IOException("Đã hủy")
                        val r = input.read(buf)
                        if (r == -1) break
                        output.write(buf, 0, r)
                        got += r
                        if (total > 0L) onProgress((got.toFloat() / total * 100f).coerceIn(0f, 100f))
                    }
                    output.flush()
                }
            }
            val mime = contentType.ifBlank { "application/octet-stream" }
            return Triple(outFile, rawName, mime)
        } finally {
            response.close()
        }
    }

    fun toPreview(url: String, onCallCreated: (Call) -> Unit = {}): MediaPreview {
        if (UrlParser.isGoogleDriveFolderUrl(url)) {
            val res = listFolderAllFiles(url, onCallCreated = onCallCreated)
            return MediaPreview(
                url = url,
                title = "${res.title} (${res.files.size} tệp)",
                platform = PlatformType.GOOGLE_DRIVE,
                isPlaylist = true
            )
        }
        val fid = UrlParser.extractGoogleDriveFileId(url)
            ?: throw IOException("Liên kết Google Drive không hợp lệ.")
        val (finalUrl, html) = fetchHtml("https://drive.google.com/file/d/$fid/view", onCallCreated)
        if (finalUrl.contains("accounts.google.com", ignoreCase = true)) {
            throw IOException("Tệp Google Drive riêng tư. Bật chia sẻ 'Bất kỳ ai có đường liên kết'.")
        }
        val title = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::decodeHtmlEntities)
            ?.replace(Regex("""\s*-\s*Google Drive\s*$""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Drive_${fid.take(8)}"
        return MediaPreview(url = url, title = title, platform = PlatformType.GOOGLE_DRIVE)
    }

    fun downloadFile(
        inputUrl: String,
        format: MediaFormat,
        tempDir: File,
        knownTitle: String? = null,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String, statusDetail: String) -> Unit
    ): DirectDownloadResult {
        val fid = UrlParser.extractGoogleDriveFileId(inputUrl)
            ?: throw IOException("Liên kết tệp Google Drive không hợp lệ.")
        val initialUrl = "https://drive.usercontent.google.com/download?id=$fid&export=download&confirm=t"

        onProgress(0f, "", "Đang kết nối Google Drive…")
        var call = client.newCall(
            Request.Builder().url(initialUrl).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
        )
        onCallCreated(call)
        var response = call.execute()
        try {
            if (response.code == 401 || response.code == 403) {
                throw IOException("Tệp Google Drive bị khóa quyền xem. Bật chia sẻ 'Bất kỳ ai có đường liên kết'.")
            }
            if (!response.isSuccessful) {
                throw IOException("Google Drive trả về mã lỗi HTTP ${response.code}")
            }
            var contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                val html = response.body?.string().orEmpty()
                response.close()
                val confirmUrl = parseConfirmForm(html)
                    ?: if (html.contains("accounts.google.com", true) || html.contains("Sign in", true)) {
                        throw IOException("Tệp Google Drive yêu cầu đăng nhập. Bật chia sẻ 'Bất kỳ ai có đường liên kết'.")
                    } else {
                        throw IOException("Không tải trực tiếp được tệp Google Drive (có thể vượt giới hạn lượt tải hôm nay).")
                    }
                call = client.newCall(
                    Request.Builder().url(confirmUrl).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
                )
                onCallCreated(call)
                response = call.execute()
                if (!response.isSuccessful) {
                    throw IOException("Google Drive trả về mã lỗi HTTP ${response.code}")
                }
                contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html")) {
                    throw IOException("Google Drive từ chối tải tệp (quá giới hạn lượt tải hoặc riêng tư).")
                }
            }

            val cdName = parseContentDispositionFileName(response.header("Content-Disposition"))
            val rawName = cdName?.takeIf { it.isNotBlank() }
                ?: knownTitle?.takeIf { it.isNotBlank() }
                ?: "Drive_${fid.take(8)}"
            val ext = UrlParser.extensionOf(rawName).ifBlank { if (format == MediaFormat.MP3) "mp3" else "mp4" }
            val cleanTitle = if (UrlParser.isMediaFileName(rawName)) {
                rawName.substringBeforeLast('.')
            } else {
                rawName
            }

            if (format == MediaFormat.MP4 && UrlParser.isAudioOnlyFileName(rawName)) {
                throw IOException("Tệp '$cleanTitle' chỉ có âm thanh (không có video). Chuyển sang chế độ MP3 để tải.")
            }

            val body = response.body ?: throw IOException("Tệp Google Drive trả về rỗng.")
            val totalBytes = body.contentLength()
            var downloadedBytes = 0L
            val startTimeMs = System.currentTimeMillis()
            var lastReportMs = 0L

            tempDir.mkdirs()
            val targetFile = File(tempDir, "gdrive_${System.currentTimeMillis()}.$ext")
            val buffer = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(targetFile).use { output ->
                    while (true) {
                        if (call.isCanceled()) throw IOException("Đã hủy tải")
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 150L || (totalBytes > 0 && downloadedBytes == totalBytes)) {
                            lastReportMs = now
                            val elapsedSec = ((now - startTimeMs).coerceAtLeast(1L)) / 1000.0
                            val speed = UrlParser.formatSpeedBytesPerSec(downloadedBytes / elapsedSec)
                            val pct = if (totalBytes > 0L) ((downloadedBytes.toFloat() / totalBytes.toFloat()) * 100f).coerceIn(0f, 100f) else -1f
                            onProgress(pct, speed, "Đang tải từ Google Drive…")
                        }
                    }
                    output.flush()
                }
            }
            if (downloadedBytes == 0L) throw IOException("Tệp Google Drive tải về bị rỗng.")
            return DirectDownloadResult(file = targetFile, title = cleanTitle, artist = null, coverUrl = null)
        } finally {
            response.close()
        }
    }

    private fun fetchHtml(url: String, onCallCreated: (Call) -> Unit): Pair<String, String> {
        val call = client.newCall(
            Request.Builder().url(url).header("User-Agent", DirectDownloader.DEFAULT_USER_AGENT).build()
        )
        onCallCreated(call)
        call.execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                throw IOException("Thư mục hoặc tệp Google Drive riêng tư. Bật chia sẻ 'Bất kỳ ai có đường liên kết'.")
            }
            if (resp.code == 404) {
                throw IOException("Không tìm thấy thư mục hoặc tệp Google Drive này.")
            }
            if (!resp.isSuccessful) {
                throw IOException("Google Drive báo lỗi HTTP ${resp.code}")
            }
            return resp.request.url.toString() to resp.body?.string().orEmpty()
        }
    }

    companion object {
        // shortcut: cap recursive subfolder fetches to avoid huge Drive trees hanging UI
        private const val MAX_SUBFOLDERS = 40
        private val TITLE_REGEX = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ENTRY_REGEX = Regex(
            """id="entry-([^"]+)"[^>]*>.*?href="([^"]+)"[^>]*>.*?class="flip-entry-title">([^<]+)<""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val CONFIRM_FORM_REGEX = Regex(
            """<form[^>]+id=["']download-form["'][^>]+action=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val INPUT_TAG_REGEX = Regex("""<input[^>]+>""", RegexOption.IGNORE_CASE)
        private val NAME_ATTR_REGEX = Regex("""name=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val VALUE_ATTR_REGEX = Regex("""value=["']([^"']*)["']""", RegexOption.IGNORE_CASE)

        fun parseEmbeddedFolderHtml(html: String): Pair<String, List<DriveFolderItem>> {
            val title = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::decodeHtmlEntities)?.trim().orEmpty()
            val seen = HashSet<String>()
            val items = mutableListOf<DriveFolderItem>()
            ENTRY_REGEX.findAll(html).forEach { m ->
                val id = m.groupValues[1]
                val href = m.groupValues[2]
                val name = decodeHtmlEntities(m.groupValues[3]).trim()
                if (id.isNotBlank() && seen.add(id)) {
                    items.add(DriveFolderItem(id = id, name = name, isFolder = href.contains("/folders/", ignoreCase = true)))
                }
            }
            return title to items
        }

        fun parseConfirmForm(html: String): String? {
            val action = CONFIRM_FORM_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::decodeHtmlEntities) ?: return null
            val params = LinkedHashMap<String, String>()
            INPUT_TAG_REGEX.findAll(html).forEach { m ->
                val tag = m.value
                val name = NAME_ATTR_REGEX.find(tag)?.groupValues?.getOrNull(1)
                val value = VALUE_ATTR_REGEX.find(tag)?.groupValues?.getOrNull(1)?.let(::decodeHtmlEntities)
                if (!name.isNullOrBlank() && value != null) {
                    params[name] = value
                }
            }
            if (params.isEmpty()) return null
            val query = params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            val sep = if (action.contains("?")) "&" else "?"
            return "$action$sep$query".takeIf { it.toHttpUrlOrNull() != null }
        }

        fun parseContentDispositionFileName(header: String?): String? {
            if (header.isNullOrBlank()) return null
            val star = Regex("""filename\*\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.getOrNull(1)
            if (!star.isNullOrBlank()) {
                val cleaned = star.trim().trim('"').substringAfter("''")
                return try {
                    URLDecoder.decode(cleaned, "UTF-8").trim()
                } catch (_: Exception) {
                    cleaned.trim()
                }
            }
            val plain = Regex("""filename\s*=\s*"([^"]+)"|filename\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE).find(header)
            return (plain?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: plain?.groupValues?.getOrNull(2))?.trim()?.trim('"')
        }

        fun classifyDriveFile(name: String): DriveFileKind {
            val ext = UrlParser.extensionOf(name).lowercase()
            return when (ext) {
                "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac", "wma", "aiff" -> DriveFileKind.AUDIO
                "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg" -> DriveFileKind.IMAGE
                "mp4", "mkv", "mov", "avi", "webm", "m4v", "3gp", "ts", "flv" -> DriveFileKind.VIDEO
                "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "md", "zip", "rar", "7z", "apk" -> DriveFileKind.DOCUMENT
                else -> DriveFileKind.ALL
            }
        }

        private fun decodeHtmlEntities(raw: String): String {
            return raw
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
        }
    }
}
