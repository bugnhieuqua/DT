package com.example.core

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class YoutubeDlEngine(private val context: Context) {

    private val ffmpegRunner = FfmpegRunner(context)
    @Volatile
    private var activeYtDlpProcessId: String? = null
    private val youtubeFastApi = YouTubeFastApi()

    fun fetchPreview(
        url: String,
        cookieFilePath: String?,
        allowYtDlpFallback: Boolean = true
    ): MediaPreview {
        // Fast path: YouTube video & playlist metadata via InnerTube (no embedded Python / yt-dlp startup).
        if (UrlParser.detectPlatform(url) == PlatformType.YOUTUBE) {
            val videoId = UrlParser.extractYouTubeVideoId(url)
            if (videoId != null) {
                try {
                    return youtubeFastApi.fetchPreview(url, videoId, cookieFilePath)
                } catch (e: Exception) {
                    if (!allowYtDlpFallback) throw e
                    // Fall through to yt-dlp below.
                }
            } else {
                val playlistId = UrlParser.extractYouTubePlaylistId(url)
                if (playlistId != null) {
                    try {
                        return youtubeFastApi.fetchPlaylistPreview(url, playlistId, cookieFilePath)
                    } catch (e: Exception) {
                        if (!allowYtDlpFallback) throw e
                        // Fall through to yt-dlp below.
                    }
                }
            }
        }
        if (!allowYtDlpFallback) {
            throw IOException("Lõi yt-dlp đang khởi tạo…")
        }

        val request = YoutubeDLRequest(url).apply {
            addOption("--no-warnings")
            addOption("--no-playlist")
            addOption("--no-check-formats")
            addOption("--socket-timeout", "15")
            if (!cookieFilePath.isNullOrBlank() && File(cookieFilePath).exists()) {
                addOption("--cookies", cookieFilePath)
            }
        }
        val info = YoutubeDL.getInstance().getInfo(request)
        val platform = UrlParser.detectPlatform(url)
        val title = info.title?.takeIf { it.isNotBlank() } ?: "Media từ ${platform.displayName}"
        return MediaPreview(
            url = url,
            title = title,
            platform = platform,
            durationSeconds = info.duration.takeIf { it > 0 }?.toLong(),
            thumbnailUrl = info.thumbnail?.takeIf { it.startsWith("http") },
            uploader = info.uploader?.takeIf { it.isNotBlank() },
            isPlaylist = UrlParser.isPlaylistUrl(url)
        )
    }

    /**
     * Reads playlist or YouTube Mix/Radio entries without downloading.
     * For Mix/Radio links (`watch?v=...&list=RD...`), MUST keep the original watch URL with `--yes-playlist`
     * because YouTube rejects `/playlist?list=RD...`.
     */
    fun fetchPlaylistEntries(playlistUrl: String, cookieFilePath: String?): PlaylistFetchResult {
        return fetchPlaylistEntriesProgressively(
            playlistUrl = playlistUrl,
            cookieFilePath = cookieFilePath,
            isCancelled = { false },
            onUpdate = { }
        )
    }

    /**
     * Like [fetchPlaylistEntries] but reports partial results through [onUpdate] as soon as
     * each page is available (used to show the picker after the first page and stream the rest).
     *
     * YouTube URLs use the native InnerTube fast path; any failure before the first page silently
     * falls back to yt-dlp. Non-YouTube URLs go straight to yt-dlp.
     */
    fun fetchPlaylistEntriesProgressively(
        playlistUrl: String,
        cookieFilePath: String?,
        isCancelled: () -> Boolean,
        onUpdate: (PlaylistFetchResult) -> Unit
    ): PlaylistFetchResult {
        if (UrlParser.detectPlatform(playlistUrl) == PlatformType.YOUTUBE) {
            var emittedFast = false
            try {
                return youtubeFastApi.fetchPlaylistProgressive(
                    url = playlistUrl,
                    cookieFilePath = cookieFilePath,
                    isCancelled = isCancelled,
                    onUpdate = { partial ->
                        emittedFast = true
                        onUpdate(partial)
                    }
                )
            } catch (e: Exception) {
                if (isCancelled()) throw IOException("Đã hủy tải")
                if (emittedFast) throw e
                // Fall back to yt-dlp for anything the fast path could not handle.
            }
        }
        val result = fetchPlaylistEntriesViaYtDlp(playlistUrl, cookieFilePath)
        onUpdate(result)
        return result
    }

    private fun fetchPlaylistEntriesViaYtDlp(playlistUrl: String, cookieFilePath: String?): PlaylistFetchResult {
        val request = YoutubeDLRequest(playlistUrl).apply {
            addOption("--flat-playlist")
            addOption("--yes-playlist")
            addOption("--dump-single-json")
            addOption("--no-warnings")
            if (!cookieFilePath.isNullOrBlank() && File(cookieFilePath).exists()) {
                addOption("--cookies", cookieFilePath)
            }
        }
        val processId = "pl_${UUID.randomUUID()}"
        activeYtDlpProcessId = processId
        try {
            val response = YoutubeDL.getInstance().execute(request, processId)
            val rawOut = response.out.orEmpty().trim()
            if (rawOut.isEmpty()) {
                throw IOException("Không đọc được thông tin danh sách phát.")
            }
            return parseFlatPlaylistJson(rawOut, playlistUrl)
        } finally {
            if (activeYtDlpProcessId == processId) activeYtDlpProcessId = null
        }
    }

    /**
     * Downloads media via yt-dlp. When [trimRange] is set, tries `--download-sections` first
     * to minimize bandwidth; if that fails, automatically falls back to full download + FFmpeg trim.
     */
    fun download(
        url: String,
        config: DownloadRequestConfig,
        outputDir: File,
        isCancelled: () -> Boolean,
        onProgress: (percent: Float, speedText: String, etaText: String, statusDetail: String) -> Unit
    ): Pair<File, String> {
        val platform = UrlParser.detectPlatform(url)
        val trim = config.trimRange

        if (trim != null) {
            // Only try section download on YouTube MP4; non-YouTube / MP3 / HLS cuts reliably via local FFmpeg
            val canTrySection = platform == PlatformType.YOUTUBE && config.format == MediaFormat.MP4
            if (canTrySection) {
                onProgress(0f, "", "", "Đang tải đoạn ${trim.startFormatted}-${trim.endFormatted}...")
                try {
                    val (secFile, secTitle) = executeYtDlpDownload(
                        url = url,
                        platform = platform,
                        config = config,
                        outputDir = outputDir,
                        useSectionDownload = true,
                        onProgress = onProgress
                    )
                    val targetDur = (trim.endSeconds - trim.startSeconds).toDouble()
                    val probedDur = probeDurationSec(secFile)
                    if (probedDur <= 0.0 || kotlin.math.abs(probedDur - targetDur) <= 3.0) {
                        return secFile to secTitle
                    }
                    // Section duration drifted (keyframe snap): fall through to accurate local FFmpeg trim
                    secFile.delete()
                } catch (e: Exception) {
                    if (isCancelled()) throw e
                    cleanDirectoryContents(outputDir)
                }
            }
            onProgress(0f, "", "", "Tải tệp và cắt chính xác bằng FFmpeg...")
            val (fullFile, title) = executeYtDlpDownload(
                url = url,
                platform = platform,
                config = config,
                outputDir = outputDir,
                useSectionDownload = false,
                skipAudioConvert = (config.format == MediaFormat.MP3),
                onProgress = onProgress
            )
            if (isCancelled()) throw IOException("Đã hủy tải")
            onProgress(95f, "", "", "Đang cắt đoạn chính xác...")
            val trimmedFile = trimOrAdjustDirectDownload(
                inputFile = fullFile,
                format = config.format,
                audioBitrate = config.audioBitrate,
                trimRange = trim,
                outputDir = outputDir,
                needsMp3Conversion = (config.format == MediaFormat.MP3 && !fullFile.extension.equals("mp3", ignoreCase = true)),
                title = title
            )
            if (trimmedFile != fullFile) fullFile.delete()
            return trimmedFile to title
        }

        return executeYtDlpDownload(
            url = url,
            platform = platform,
            config = config,
            outputDir = outputDir,
            useSectionDownload = false,
            onProgress = onProgress
        )
    }

    private fun executeYtDlpDownload(
        url: String,
        platform: PlatformType,
        config: DownloadRequestConfig,
        outputDir: File,
        useSectionDownload: Boolean,
        embedThumbnail: Boolean = true,
        skipAudioConvert: Boolean = false,
        onProgress: (percent: Float, speedText: String, etaText: String, statusDetail: String) -> Unit
    ): Pair<File, String> {
        outputDir.mkdirs()
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-mtime")
            addOption("--no-playlist")
            addOption("--newline")
            addOption("--concurrent-fragments", "4")
            addOption("--http-chunk-size", "10M")
            addOption("--socket-timeout", "20")
            addOption("--retries", "3")
            addOption("--fragment-retries", "3")
            addOption("--restrict-filenames")
            addOption("--windows-filenames")
            addOption("-o", File(outputDir, "%(title).90s.%(ext)s").absolutePath)

            if (!config.cookieFilePath.isNullOrBlank() && File(config.cookieFilePath).exists()) {
                addOption("--cookies", config.cookieFilePath)
            }

            if (useSectionDownload && config.trimRange != null) {
                addOption("--download-sections", "*${config.trimRange.startFormatted}-${config.trimRange.endFormatted}")
                addOption("--force-keyframes-at-cuts")
            }

            when (config.format) {
                MediaFormat.MP3 -> {
                    if (platform == PlatformType.TIKTOK) {
                        addOption("-f", "bestaudio/best[format_note!*=?watermark]/best")
                    } else {
                        addOption("-f", "bestaudio/best")
                    }
                    if (!skipAudioConvert) {
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", "${config.audioBitrate.kbps}K")
                        addOption("--embed-metadata")
                        if (embedThumbnail) {
                            addOption("--embed-thumbnail")
                            addOption("--convert-thumbnails", "jpg")
                        }
                    }
                }
                MediaFormat.MP4 -> {
                    val formatSelector = buildMp4FormatSelector(platform, config.videoQuality)
                    addOption("-f", formatSelector)
                    addOption("--merge-output-format", "mp4")
                }
            }
        }

        val processId = "dl_${UUID.randomUUID()}"
        activeYtDlpProcessId = processId
        val label = if (config.format == MediaFormat.MP3) "Đang tải & tách MP3…" else "Đang tải video MP4…"
        try {
            YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                val safePct = progress.coerceIn(0f, 100f)
                val speed = UrlParser.parseSpeed(line)
                val eta = if (etaInSeconds > 0L) {
                    UrlParser.formatSeconds(etaInSeconds)
                } else {
                    UrlParser.parseEta(line)
                }
                val detail = when {
                    line.contains("[EmbedThumbnail]", ignoreCase = true) -> "Đang nhúng ảnh bìa & thẻ ID3…"
                    line.contains("[Metadata]", ignoreCase = true) -> "Đang ghi thẻ ID3…"
                    line.contains("[ExtractAudio]", ignoreCase = true) -> "Đang chuyển sang MP3…"
                    line.contains("[Merger]", ignoreCase = true) -> "Đang ghép hình & âm thanh…"
                    line.contains("[ffmpeg]", ignoreCase = true) -> "Đang xử lý FFmpeg…"
                    else -> label
                }
                onProgress(safePct, speed, eta, detail)
            }
        } catch (e: Exception) {
            if (activeYtDlpProcessId == processId) activeYtDlpProcessId = null
            if (config.format == MediaFormat.MP3 && embedThumbnail && !skipAudioConvert) {
                // Retry safely without thumbnail embedding if remote cover fails
                val existing = findOutputFile(outputDir, "mp3")
                if (existing != null) {
                    return existing to UrlParser.sanitizeFileName(
                        config.knownTitle?.takeIf { it.isNotBlank() } ?: existing.nameWithoutExtension
                    )
                }
                onProgress(0f, "", "", "Bỏ qua ảnh bìa lỗi, đang tải MP3 kèm thẻ ID3…")
                cleanDirectoryContents(outputDir)
                return executeYtDlpDownload(
                    url = url,
                    platform = platform,
                    config = config,
                    outputDir = outputDir,
                    useSectionDownload = useSectionDownload,
                    embedThumbnail = false,
                    onProgress = onProgress
                )
            }
            throw e
        } finally {
            if (activeYtDlpProcessId == processId) activeYtDlpProcessId = null
        }

        val preferredExt = if (skipAudioConvert) "" else config.format.extension
        val resultFile = findOutputFile(outputDir, preferredExt)
            ?: throw IOException("Không tìm thấy tệp đầu ra sau khi tải xong")
        val titleBase = config.knownTitle?.takeIf { it.isNotBlank() } ?: resultFile.nameWithoutExtension
        return resultFile to UrlParser.sanitizeFileName(titleBase)
    }

    fun trimOrAdjustDirectDownload(
        inputFile: File,
        format: MediaFormat,
        audioBitrate: AudioBitrate,
        trimRange: TrimRange?,
        outputDir: File,
        needsMp3Conversion: Boolean,
        title: String? = null,
        artist: String? = null,
        coverImageFile: File? = null
    ): File {
        val wantsMetadata = format == MediaFormat.MP3 &&
            (!title.isNullOrBlank() || !artist.isNullOrBlank() || (coverImageFile != null && coverImageFile.exists()))
        if (trimRange == null && !needsMp3Conversion && !wantsMetadata) return inputFile
        val outFile = File(outputDir, "post_${System.currentTimeMillis()}.${format.extension}")
        val args = when (format) {
            MediaFormat.MP3 -> UrlParser.buildFfmpegMp3Args(
                inputPath = inputFile.absolutePath,
                outputPath = outFile.absolutePath,
                audioBitrateKbps = audioBitrate.kbps,
                trimRange = trimRange,
                coverImagePath = coverImageFile?.takeIf { it.exists() && it.length() > 0L }?.absolutePath,
                title = title,
                artist = artist
            )
            MediaFormat.MP4 -> {
                val mp4Args = mutableListOf("-y", "-i", inputFile.absolutePath)
                if (trimRange != null) {
                    mp4Args.add("-ss")
                    mp4Args.add(trimRange.startFormatted)
                    mp4Args.add("-to")
                    mp4Args.add(trimRange.endFormatted)
                    mp4Args.addAll(listOf("-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-movflags", "+faststart"))
                } else {
                    mp4Args.addAll(listOf("-c", "copy"))
                }
                mp4Args.add(outFile.absolutePath)
                mp4Args
            }
        }
        runBundledFfmpeg(args)
        if (!outFile.exists() || outFile.length() == 0L) {
            throw IOException("Xử lý FFmpeg không tạo được tệp đầu ra")
        }
        return outFile
    }

    fun trimLocalFileWithFfmpeg(
        inputFile: File,
        trimRange: TrimRange,
        format: MediaFormat,
        audioBitrate: AudioBitrate,
        outputDir: File
    ): File {
        return trimOrAdjustDirectDownload(
            inputFile = inputFile,
            format = format,
            audioBitrate = audioBitrate,
            trimRange = trimRange,
            outputDir = outputDir,
            needsMp3Conversion = false
        )
    }

    fun cancelFastApiCalls() {
        youtubeFastApi.cancelActiveCall()
    }

    fun cancelActiveProcesses() {
        youtubeFastApi.cancelActiveCall()
        val pid = activeYtDlpProcessId
        if (pid != null) {
            try {
                YoutubeDL.getInstance().destroyProcessById(pid)
            } catch (_: Exception) {
            }
            activeYtDlpProcessId = null
        }
        ffmpegRunner.cancel()
    }

    fun checkReadyOrThrow() {
        // Ensure FFmpeg singleton is accessible; actual init runs in NhacApplication
        FFmpeg.getInstance()
    }

    private fun probeDurationSec(file: File): Double {
        val mmr = android.media.MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val ms = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            ms / 1000.0
        } catch (_: Exception) {
            0.0
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun runBundledFfmpeg(args: List<String>) {
        ffmpegRunner.runSimple(args)
    }

    private fun findOutputFile(dir: File, preferredExt: String): File? {
        val files = dir.listFiles()?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?: return null
        return files.firstOrNull { preferredExt.isNotBlank() && it.extension.equals(preferredExt, ignoreCase = true) }
            ?: files.maxByOrNull { it.lastModified() }
    }

    private fun buildMp4FormatSelector(platform: PlatformType, quality: VideoQuality): String {
        val maxH = quality.maxHeight
        return if (platform == PlatformType.TIKTOK) {
            if (maxH != null) {
                "best[format_id!*=?watermark][format_note!*=?watermark][vcodec^=avc1][ext=mp4][height<=$maxH]/" +
                    "best[format_id!*=?watermark][format_note!*=?watermark][ext=mp4][height<=$maxH]/" +
                    "best[format_id!*=?watermark][format_note!*=?watermark][height<=$maxH]/" +
                    "best[format_id!*=?watermark][format_note!*=?watermark]"
            } else {
                "best[format_id!*=?watermark][format_note!*=?watermark][vcodec^=avc1][ext=mp4]/" +
                    "best[format_id!*=?watermark][format_note!*=?watermark][ext=mp4]/" +
                    "best[format_id!*=?watermark][format_note!*=?watermark]/" +
                    "bestvideo[format_id!*=?watermark][format_note!*=?watermark]+bestaudio"
            }
        } else {
            if (maxH != null) {
                "bestvideo[vcodec^=avc1][height<=$maxH]+bestaudio[ext=m4a]/" +
                    "bestvideo[ext=mp4][height<=$maxH]+bestaudio[ext=m4a]/" +
                    "bestvideo[height<=$maxH]+bestaudio/best[ext=mp4][height<=$maxH]/best[height<=$maxH]"
            } else {
                "bestvideo[vcodec^=avc1]+bestaudio[ext=m4a]/" +
                    "bestvideo[ext=mp4]+bestaudio[ext=m4a]/" +
                    "bestvideo+bestaudio/best[ext=mp4]/best"
            }
        }
    }

    private fun cleanDirectoryContents(dir: File) {
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) file.deleteRecursively() else file.delete()
        }
    }

    companion object {
        fun parseFlatPlaylistJson(jsonText: String, sourceUrl: String): PlaylistFetchResult {
            val startIdx = jsonText.indexOf('{')
            val endIdx = jsonText.lastIndexOf('}')
            if (startIdx < 0 || endIdx <= startIdx) {
                throw IOException("Dữ liệu danh sách phát không hợp lệ.")
            }
            val root = JSONObject(jsonText.substring(startIdx, endIdx + 1))
            val platform = UrlParser.detectPlatform(sourceUrl)
            val playlistTitle = root.optString("title", "").trim().ifBlank { "Danh sách phát" }

            val entriesArray = root.optJSONArray("entries")
            if (entriesArray == null) {
                val singleUrl = root.optString("webpage_url", "").trim().ifBlank { sourceUrl }
                val singleTitle = root.optString("title", "").trim().ifBlank { singleUrl }
                val dur = root.optDouble("duration", -1.0).takeIf { !it.isNaN() && it > 0.0 }?.toLong()
                return PlaylistFetchResult(
                    title = playlistTitle,
                    entries = listOf(PlaylistEntry(url = singleUrl, title = singleTitle, durationSeconds = dur))
                )
            }

            val result = mutableListOf<PlaylistEntry>()
            val seen = HashSet<String>()
            for (i in 0 until entriesArray.length()) {
                val obj = entriesArray.optJSONObject(i) ?: continue
                var entryUrl = obj.optString("webpage_url", "").trim()
                if (entryUrl.isEmpty()) {
                    entryUrl = obj.optString("url", "").trim()
                }
                if (entryUrl.isEmpty()) {
                    val id = obj.optString("id", "").trim()
                    if (id.isNotEmpty() && platform == PlatformType.YOUTUBE) {
                        entryUrl = "https://www.youtube.com/watch?v=$id"
                    }
                } else if (!entryUrl.startsWith("http://", ignoreCase = true) &&
                    !entryUrl.startsWith("https://", ignoreCase = true) &&
                    platform == PlatformType.YOUTUBE
                ) {
                    entryUrl = "https://www.youtube.com/watch?v=$entryUrl"
                }
                if (!UrlParser.isValidHttpUrl(entryUrl) || !seen.add(entryUrl)) continue

                val rawTitle = obj.optString("title", "").trim()
                val title = if (rawTitle.isNotEmpty() && rawTitle != "[Private video]" && rawTitle != "[Deleted video]") {
                    rawTitle
                } else if (rawTitle.isNotEmpty()) {
                    rawTitle
                } else {
                    entryUrl
                }
                val dur = obj.optDouble("duration", -1.0).takeIf { !it.isNaN() && it > 0.0 }?.toLong()
                result.add(PlaylistEntry(url = entryUrl, title = title, durationSeconds = dur))
            }
            return PlaylistFetchResult(title = playlistTitle, entries = result)
        }
    }
}
