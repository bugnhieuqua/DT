package com.example.core

import java.net.URI
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

object UrlParser {

    private val URL_REGEX = Regex("""https?://[^\s<>"'`\[\]{}()]+""", RegexOption.IGNORE_CASE)
    private val INVISIBLE_CHARS_REGEX = Regex("""[\u200B-\u200F\u202A-\u202E\u2060\uFEFF\u00AD\u0000-\u0008\u000B\u000C\u000E-\u001F]""")
    private val DIACRITICS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '”', '’')
    private val ILLEGAL_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val SPEED_REGEX = Regex("""at\s+([^\s]+/s)""", RegexOption.IGNORE_CASE)
    private val ETA_REGEX = Regex("""ETA\s+([0-9:]+)""", RegexOption.IGNORE_CASE)
    private val GDRIVE_FOLDER_REGEX = Regex(
        """(?:/drive/(?:u/\d+/)?folders/|embeddedfolderview\?[^#]*\bid=)([A-Za-z0-9_-]{10,})""",
        RegexOption.IGNORE_CASE
    )
    private val GDRIVE_FILE_REGEX = Regex("""(?:/file/d/|[?&]id=)([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE)

    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "flac", "ogg", "opus", "aac", "wma", "aiff", "aif")
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "ts", "flv", "wmv", "3gp", "mpeg", "mpg")
    val MEDIA_EXTENSIONS = AUDIO_EXTENSIONS + VIDEO_EXTENSIONS
    private val YOUTUBE_VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")

    fun stripInvisibleChars(rawText: String): String {
        if (rawText.isEmpty()) return rawText
        return rawText.replace(INVISIBLE_CHARS_REGEX, "")
    }

    fun extractUrls(rawText: String): List<String> {
        val cleaned = stripInvisibleChars(rawText)
        if (cleaned.isBlank()) return emptyList()
        val results = LinkedHashSet<String>()
        cleaned.lineSequence().forEach { line ->
            URL_REGEX.findAll(line).forEach { match ->
                var candidate = match.value.trim()
                while (candidate.isNotEmpty() && candidate.last() in TRAILING_PUNCTUATION) {
                    candidate = candidate.dropLast(1)
                }
                if (isValidHttpUrl(candidate)) {
                    results.add(candidate)
                }
            }
        }
        return results.toList()
    }

    fun isValidHttpUrl(candidate: String): Boolean {
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun detectPlatform(url: String): PlatformType {
        val host = extractHost(url) ?: return PlatformType.WEB
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") || host.contains("music.youtube.com") ->
                PlatformType.YOUTUBE
            host.contains("tiktok.com") ->
                PlatformType.TIKTOK
            host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.com") ->
                PlatformType.FACEBOOK
            host.contains("suno.com") || host.contains("suno.ai") ->
                PlatformType.SUNO
            host.contains("drive.google.com") || host.contains("drive.usercontent.google.com") ->
                PlatformType.GOOGLE_DRIVE
            host.contains("instagram.com") || host.contains("instagr.am") ->
                PlatformType.INSTAGRAM
            host.contains("soundcloud.com") || host.contains("on.soundcloud.com") ->
                PlatformType.SOUNDCLOUD
            host.contains("douyin.com") || host.contains("iesdouyin.com") ->
                PlatformType.DOUYIN
            host.contains("zingmp3.vn") ->
                PlatformType.ZINGMP3
            host == "x.com" || host.endsWith(".x.com") || host.contains("twitter.com") || host == "t.co" ->
                PlatformType.X
            else -> PlatformType.WEB
        }
    }

    fun isYouTubeRadioUrl(url: String): Boolean {
        if (detectPlatform(url) != PlatformType.YOUTUBE) return false
        val params = parseQueryParams(url)
        val hasVideoId = !params["v"].isNullOrBlank()
        if (!hasVideoId) return false
        val listId = params["list"].orEmpty()
        val startRadio = params["start_radio"].orEmpty()
        return listId.startsWith("RD", ignoreCase = true) || startRadio == "1"
    }

    fun extractYouTubeVideoId(url: String): String? {
        if (detectPlatform(url) != PlatformType.YOUTUBE) return null
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.path.orEmpty()
        val params = parseQueryParams(url)
        val candidate = when {
            host == "youtu.be" || host.endsWith(".youtu.be") ->
                path.trim('/').substringBefore('/')
            path == "/watch" || path.startsWith("/watch/") ->
                params["v"]
            path.startsWith("/shorts/") ->
                path.removePrefix("/shorts/").substringBefore('/')
            path.startsWith("/live/") ->
                path.removePrefix("/live/").substringBefore('/')
            path.startsWith("/embed/") ->
                path.removePrefix("/embed/").substringBefore('/')
            path.startsWith("/v/") ->
                path.removePrefix("/v/").substringBefore('/')
            else -> null
        }
        val id = candidate?.trim().orEmpty()
        return id.takeIf { YOUTUBE_VIDEO_ID_REGEX.matches(it) }
    }

    fun extractYouTubePlaylistId(url: String): String? {
        if (detectPlatform(url) != PlatformType.YOUTUBE) return null
        val id = parseQueryParams(url)["list"]?.trim().orEmpty()
        return id.takeIf { it.isNotEmpty() }
    }

    fun isPlaylistUrl(url: String): Boolean {
        val platform = detectPlatform(url)
        if (platform == PlatformType.SUNO) return false
        val lower = url.lowercase(Locale.ROOT)
        return when (platform) {
            PlatformType.YOUTUBE -> {
                if (isYouTubeRadioUrl(url)) return false
                val params = parseQueryParams(url)
                val path = try {
                    URI(url).path?.lowercase(Locale.ROOT).orEmpty()
                } catch (_: Exception) {
                    ""
                }
                !params["list"].isNullOrBlank() || path.contains("/playlist")
            }
            PlatformType.GOOGLE_DRIVE -> {
                isGoogleDriveFolderUrl(url)
            }
            PlatformType.SOUNDCLOUD -> {
                lower.contains("/sets/")
            }
            PlatformType.ZINGMP3 -> {
                lower.contains("/album/") || lower.contains("/playlist/")
            }
            else -> false
        }
    }

    fun extractGoogleDriveFolderId(url: String): String? {
        if (detectPlatform(url) != PlatformType.GOOGLE_DRIVE) return null
        return GDRIVE_FOLDER_REGEX.find(url)?.groupValues?.getOrNull(1)
    }

    fun extractGoogleDriveFileId(url: String): String? {
        if (detectPlatform(url) != PlatformType.GOOGLE_DRIVE || extractGoogleDriveFolderId(url) != null) return null
        return GDRIVE_FILE_REGEX.find(url)?.groupValues?.getOrNull(1)
    }

    fun isGoogleDriveFolderUrl(url: String): Boolean = extractGoogleDriveFolderId(url) != null

    fun isGoogleDriveFileUrl(url: String): Boolean = extractGoogleDriveFileId(url) != null

    fun extensionOf(nameOrPath: String): String {
        val clean = nameOrPath.substringBefore('?').substringBefore('#')
        val dot = clean.lastIndexOf('.')
        if (dot < 0 || dot == clean.lastIndex) return ""
        return clean.substring(dot + 1).lowercase(Locale.ROOT)
    }

    fun isMediaFileName(name: String): Boolean = extensionOf(name) in MEDIA_EXTENSIONS

    fun isAudioOnlyFileName(name: String): Boolean = extensionOf(name) in AUDIO_EXTENSIONS

    fun isDirectMediaUrl(url: String): Boolean {
        return try {
            val path = URI(url).path.orEmpty()
            extensionOf(path) in MEDIA_EXTENSIONS
        } catch (_: Exception) {
            false
        }
    }

    fun fileNameFromUrl(url: String, fallback: String = "media"): String {
        return try {
            val raw = URI(url).path.orEmpty().substringAfterLast('/').trim()
            if (raw.isNotEmpty()) URLDecoder.decode(raw, "UTF-8") else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    fun stripYouTubePlaylistParam(url: String): String {
        if (detectPlatform(url) != PlatformType.YOUTUBE) return url
        return try {
            val uri = URI(url)
            val query = uri.rawQuery ?: return url
            val filtered = query.split("&")
                .filterNot {
                    val key = it.substringBefore("=").lowercase(Locale.ROOT)
                    key == "list" || key == "index" || key == "start_radio" || key == "rv"
                }
                .joinToString("&")
            URI(
                uri.scheme,
                uri.authority,
                uri.path,
                filtered.ifBlank { null },
                uri.fragment
            ).toString()
        } catch (_: Exception) {
            url
        }
    }

    fun stripVietnameseAccents(input: String): String {
        if (input.isEmpty()) return ""
        val replaced = input.replace('đ', 'd').replace('Đ', 'D')
        val normalized = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(normalized, "").lowercase(Locale.ROOT)
    }

    fun filterPlaylistEntries(entries: List<PlaylistEntry>, query: String): List<PlaylistEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return entries
        val normQuery = stripVietnameseAccents(trimmed)
        return entries.filter { entry ->
            stripVietnameseAccents(entry.title).contains(normQuery) ||
                entry.url.lowercase(Locale.ROOT).contains(trimmed.lowercase(Locale.ROOT))
        }
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        return try {
            val rawQuery = URI(url).rawQuery ?: return emptyMap()
            rawQuery.split("&")
                .mapNotNull { pair ->
                    if (pair.isBlank()) return@mapNotNull null
                    val idx = pair.indexOf('=')
                    val key = (if (idx >= 0) pair.substring(0, idx) else pair).lowercase(Locale.ROOT)
                    val value = if (idx >= 0) {
                        try {
                            URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                        } catch (_: Exception) {
                            pair.substring(idx + 1)
                        }
                    } else {
                        ""
                    }
                    key to value
                }
                .toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun sanitizeFileName(rawTitle: String, maxLength: Int = 64): String {
        val cleaned = rawTitle
            .replace(ILLEGAL_FILENAME_CHARS, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trimEnd('.')
        val fallback = cleaned.ifBlank { "nhac_download" }
        return if (fallback.length > maxLength) {
            fallback.take(maxLength).trim().trimEnd('.')
        } else {
            fallback
        }
    }

    fun buildUniqueFileName(
        baseName: String,
        extension: String,
        exists: (String) -> Boolean
    ): String {
        val safeBase = sanitizeFileName(baseName)
        val cleanExt = extension.trimStart('.').lowercase(Locale.ROOT)
        val initial = "$safeBase.$cleanExt"
        if (!exists(initial)) return initial

        var index = 1
        while (index < 10_000) {
            val candidate = "$safeBase ($index).$cleanExt"
            if (!exists(candidate)) return candidate
            index++
        }
        return "${safeBase}_${System.currentTimeMillis()}.$cleanExt"
    }

    fun parseTimestampToSeconds(input: String): Long? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (':' !in trimmed) {
            // Support raw seconds input such as "15" or "90"
            if (!trimmed.all { it.isDigit() }) return null
            return trimmed.toLongOrNull()
        }
        val parts = trimmed.split(":")
        if (parts.size !in 2..3) return null
        val numbers = parts.map { part ->
            if (part.isEmpty() || part.length > 2 || !part.all { it.isDigit() }) return null
            part.toLong()
        }
        return when (numbers.size) {
            2 -> {
                val (min, sec) = numbers
                if (sec >= 60) return null
                min * 60 + sec
            }
            3 -> {
                val (hr, min, sec) = numbers
                if (min >= 60 || sec >= 60) return null
                hr * 3600 + min * 60 + sec
            }
            else -> null
        }
    }

    fun formatSeconds(totalSeconds: Long?): String {
        if (totalSeconds == null || totalSeconds < 0) return ""
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun validateTrimRange(
        startRaw: String,
        endRaw: String,
        maxDurationSeconds: Long? = null
    ): Pair<TrimRange?, String?> {
        val start = parseTimestampToSeconds(startRaw)
            ?: return null to "Mốc bắt đầu không hợp lệ (vd: 00:10 hoặc 10)"
        val end = parseTimestampToSeconds(endRaw)
            ?: return null to "Mốc kết thúc không hợp lệ (vd: 00:30 hoặc 30)"
        if (end <= start) {
            return null to "Mốc kết thúc phải lớn hơn mốc bắt đầu"
        }
        if (maxDurationSeconds != null && maxDurationSeconds > 0L && end > maxDurationSeconds) {
            return null to "Mốc kết thúc vượt thời lượng video (${formatSeconds(maxDurationSeconds)})"
        }
        return TrimRange(
            startSeconds = start,
            endSeconds = end,
            startFormatted = formatSeconds(start),
            endFormatted = formatSeconds(end)
        ) to null
    }

    fun parseSpeed(progressLine: String?): String {
        if (progressLine.isNullOrBlank()) return ""
        return SPEED_REGEX.find(progressLine)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun parseEta(progressLine: String?): String {
        if (progressLine.isNullOrBlank()) return ""
        return ETA_REGEX.find(progressLine)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun formatSpeedBytesPerSec(bytesPerSec: Double): String {
        return when {
            bytesPerSec >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
            bytesPerSec >= 1_024.0 -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1_024.0)
            bytesPerSec > 0 -> String.format(Locale.US, "%.0f B/s", bytesPerSec)
            else -> ""
        }
    }

    fun findClipboardSuggestion(
        clipboardText: String?,
        currentUrls: List<String>,
        dismissedUrls: Set<String>
    ): ClipboardSuggestion? {
        if (clipboardText.isNullOrBlank()) return null
        val candidate = extractUrls(clipboardText).firstOrNull() ?: return null
        if (candidate in currentUrls || candidate in dismissedUrls) return null
        return ClipboardSuggestion(url = candidate, platform = detectPlatform(candidate))
    }

    fun clampTrimSliderRange(
        startSeconds: Long,
        endSeconds: Long,
        durationSeconds: Long
    ): Pair<Long, Long> {
        val safeDuration = durationSeconds.coerceAtLeast(1L)
        val clampedStart = startSeconds.coerceIn(0L, (safeDuration - 1L).coerceAtLeast(0L))
        val clampedEnd = endSeconds.coerceIn(clampedStart + 1L, safeDuration)
        return clampedStart to clampedEnd
    }

    fun buildFfmpegMp3Args(
        inputPath: String,
        outputPath: String,
        audioBitrateKbps: Int,
        trimRange: TrimRange?,
        coverImagePath: String?,
        title: String?,
        artist: String?
    ): List<String> {
        val args = mutableListOf("-y", "-i", inputPath)
        val hasCover = !coverImagePath.isNullOrBlank()
        if (hasCover) {
            args.add("-i")
            args.add(coverImagePath)
        }
        if (trimRange != null) {
            args.add("-ss")
            args.add(trimRange.startFormatted)
            args.add("-to")
            args.add(trimRange.endFormatted)
        }
        if (hasCover) {
            args.addAll(listOf("-map", "0:a:0", "-map", "1:0"))
            args.addAll(listOf("-c:v", "mjpeg", "-disposition:v:0", "attached_pic"))
            args.addAll(listOf("-id3v2_version", "3"))
            args.addAll(listOf("-metadata:s:v", "title=Album cover", "-metadata:s:v", "comment=Cover (front)"))
        } else {
            args.add("-vn")
        }
        args.addAll(listOf("-c:a", "libmp3lame", "-b:a", "${audioBitrateKbps}k"))
        if (!title.isNullOrBlank()) {
            args.addAll(listOf("-metadata", "title=${title.trim()}"))
        }
        if (!artist.isNullOrBlank()) {
            args.addAll(listOf("-metadata", "artist=${artist.trim()}"))
        }
        args.add(outputPath)
        return args
    }

    fun isTikTokPhotoUrl(url: String): Boolean {
        return detectPlatform(url) == PlatformType.TIKTOK && url.contains("/photo/", ignoreCase = true)
    }

    fun truncateDisplay(text: String, maxChars: Int = 46): String {
        val clean = text.trim()
        return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
    }

    private fun extractHost(url: String): String? {
        return try {
            URI(url).host?.lowercase(Locale.ROOT)
        } catch (_: Exception) {
            null
        }
    }
}
