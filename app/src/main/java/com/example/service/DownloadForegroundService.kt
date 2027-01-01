package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.ConflictResolution
import com.example.core.DirectDownloadResult
import com.example.core.DirectDownloader
import com.example.core.DownloadRequestConfig
import com.example.core.GoogleDriveHandler
import com.example.core.MediaFormat
import com.example.core.MediaStoreSaver
import com.example.core.PendingConflictPrompt
import com.example.core.PendingPlaylistPickerPrompt
import com.example.core.PendingRadioPrompt
import com.example.core.PlatformType
import com.example.core.PlaylistEntry
import com.example.core.PlaylistFetchResult
import com.example.core.QueueItem
import com.example.core.QueueItemStatus
import com.example.core.RadioChoice
import com.example.core.SunoHandler
import com.example.core.TikTokFallback
import com.example.core.UrlParser
import com.example.core.WebMediaHandler
import com.example.core.YoutubeDlEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.Call
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private val isCancelledFlag = AtomicBoolean(false)
    private val activeHttpCall = AtomicReference<Call?>(null)
    private val httpClient = DirectDownloader.createHttpClient()

    private lateinit var youtubeDlEngine: YoutubeDlEngine
    private lateinit var sunoHandler: SunoHandler
    private lateinit var googleDriveHandler: GoogleDriveHandler
    private lateinit var webMediaHandler: WebMediaHandler
    private lateinit var tikTokFallback: TikTokFallback
    private lateinit var mediaStoreSaver: MediaStoreSaver
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        youtubeDlEngine = YoutubeDlEngine(this)
        sunoHandler = SunoHandler(httpClient)
        googleDriveHandler = GoogleDriveHandler(httpClient)
        webMediaHandler = WebMediaHandler(httpClient)
        tikTokFallback = TikTokFallback(httpClient)
        mediaStoreSaver = MediaStoreSaver(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelCurrentDownload()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                // Guard active download so duplicate ACTION_START intents never save a second copy
                if (downloadJob?.isActive == true) {
                    DownloadSessionHolder.clearPendingConfig()
                    return START_NOT_STICKY
                }
                val config = DownloadSessionHolder.consumePendingConfig() ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafely(buildNotification(getString(R.string.notif_preparing), 0, true))
                launchDownloadQueue(config)
            }
        }
        return START_NOT_STICKY
    }

    // Android 15+ (API 35+) dataSync 6-hour timeout guard
    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelCurrentDownload("Đã hết giới hạn chạy nền của hệ thống, đã dừng an toàn.")
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        cancelCurrentDownloadInternal()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun launchDownloadQueue(config: DownloadRequestConfig) {
        downloadJob?.cancel()
        isCancelledFlag.set(false)

        downloadJob = serviceScope.launch {
            val sessionTempRoot = File(cacheDir, "audiodt_dl_${System.currentTimeMillis()}").apply { mkdirs() }
            var globalConflictResolution: ConflictResolution? = null
            var completedCount = 0
            var failedCount = 0
            var skippedCount = 0

            try {
                val retryId = config.retryItemId
                val queueItems: List<QueueItem>

                if (retryId != null) {
                    val existing = DownloadSessionHolder.state.value.items.firstOrNull { it.id == retryId }
                    if (existing != null) {
                        val updated = existing.copy(
                            status = QueueItemStatus.PENDING,
                            progressPercent = 0f,
                            errorMessage = null,
                            note = null,
                            configSnapshot = config.copy(retryItemId = null)
                        )
                        DownloadSessionHolder.updateItem(retryId) { updated }
                        queueItems = listOf(updated)
                    } else {
                        val fallbackUrl = config.urls.firstOrNull() ?: return@launch
                        val single = createQueueItem(0, fallbackUrl, config, singleEntry = true)
                        queueItems = listOf(single)
                        DownloadSessionHolder.updateState { it.copy(items = queueItems) }
                    }
                } else {
                    // Step 1: Handle YouTube Mix/Radio links first (default single video, optional picker)
                    val firstRadioUrl = config.urls.firstOrNull { UrlParser.isYouTubeRadioUrl(it) }
                    val expandRadio: Boolean = if (firstRadioUrl != null) {
                        val radioChoice = DownloadSessionHolder.awaitRadioDecision(
                            PendingRadioPrompt(url = firstRadioUrl)
                        )
                        when (radioChoice) {
                            RadioChoice.CANCEL -> throw CancellationException()
                            RadioChoice.PICK_FROM_MIX -> true
                            RadioChoice.SINGLE_VIDEO -> false
                        }
                    } else {
                        false
                    }

                    // Step 2: Expand true playlists (or Mix when user chose PICK_FROM_MIX) with interactive picker
                    data class PreparedEntry(
                        val url: String,
                        val title: String? = null,
                        val preError: String? = null
                    )

                    val resolvedEntries = mutableListOf<PreparedEntry>()
                    for (rawUrl in config.urls) {
                        if (isCancelledFlag.get()) throw CancellationException()
                        val isRadio = UrlParser.isYouTubeRadioUrl(rawUrl)
                        val isDriveFolder = UrlParser.isGoogleDriveFolderUrl(rawUrl)
                        val shouldExpand = UrlParser.isPlaylistUrl(rawUrl) || (expandRadio && isRadio)

                        if (shouldExpand) {
                            val readingMsg = when {
                                isDriveFolder -> "Đang quét thư mục Google Drive…"
                                isRadio -> "Đang đọc danh sách Mix…"
                                else -> "Đang đọc danh sách phát…"
                            }
                            updateNotification(readingMsg, 0, true)
                            DownloadSessionHolder.updateState {
                                it.copy(isDownloading = true, statusDetail = readingMsg)
                            }
                            var pickerDeferred: CompletableDeferred<List<PlaylistEntry>?>? = null
                            val fetchResult = try {
                                if (isDriveFolder) {
                                    googleDriveHandler.listFolderMedia(
                                        folderUrl = rawUrl,
                                        maxDepth = 3,
                                        isCancelled = { isCancelledFlag.get() },
                                        onCallCreated = { call -> activeHttpCall.set(call) }
                                    ).also { activeHttpCall.set(null) }
                                } else {
                                    youtubeDlEngine.fetchPlaylistEntriesProgressively(
                                        playlistUrl = rawUrl,
                                        cookieFilePath = config.cookieFilePath,
                                        isCancelled = {
                                            isCancelledFlag.get() ||
                                                pickerDeferred?.let { it.isCompleted || it.isCancelled } == true
                                        },
                                        onUpdate = { partial ->
                                            val current = pickerDeferred
                                            if (current == null) {
                                                if (partial.entries.isNotEmpty()) {
                                                    val opened = DownloadSessionHolder.openPlaylistPicker(
                                                        PendingPlaylistPickerPrompt(
                                                            playlistTitle = partial.title,
                                                            sourceUrl = rawUrl,
                                                            isRadioMix = isRadio,
                                                            entries = partial.entries,
                                                            isLoadingMore = true
                                                        )
                                                    )
                                                    // Hủy ngay HTTP trang kế tiếp ngay khi người dùng bấm chọn xong hoặc Hủy
                                                    opened.invokeOnCompletion {
                                                        youtubeDlEngine.cancelFastApiCalls()
                                                    }
                                                    pickerDeferred = opened
                                                    DownloadSessionHolder.updateState {
                                                        it.copy(statusDetail = "Đang chờ chọn bài trong danh sách…")
                                                    }
                                                }
                                            } else if (!current.isCompleted && !current.isCancelled) {
                                                DownloadSessionHolder.updatePendingPlaylistPicker { existing ->
                                                    existing.copy(
                                                        playlistTitle = partial.title,
                                                        entries = partial.entries,
                                                        isLoadingMore = true
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                            } catch (e: CancellationException) {
                                activeHttpCall.set(null)
                                pickerDeferred?.let { DownloadSessionHolder.clearPlaylistPicker(it) }
                                throw e
                            } catch (e: Exception) {
                                activeHttpCall.set(null)
                                val deferred = pickerDeferred
                                // Nếu người dùng đã bấm "Tải đã chọn" ngay trên trang đầu thì bỏ qua lỗi hủy trang sau
                                // và tiến hành tải luôn các bài đã chọn thay vì hủy cả lượt tải!
                                if (deferred != null && deferred.isCompleted && !deferred.isCancelled && !isCancelledFlag.get()) {
                                    PlaylistFetchResult(title = "", entries = emptyList())
                                } else {
                                    deferred?.let { DownloadSessionHolder.clearPlaylistPicker(it) }
                                    if (isCancelledFlag.get() || deferred?.isCancelled == true) {
                                        throw CancellationException()
                                    }
                                    val errText = e.localizedMessage?.takeIf { it.isNotBlank() }
                                        ?: "Không đọc được danh sách phát."
                                    resolvedEntries.add(PreparedEntry(url = rawUrl, preError = errText))
                                    continue
                                }
                            }

                            if (isCancelledFlag.get() || pickerDeferred?.isCancelled == true) {
                                throw CancellationException()
                            }
                            if (pickerDeferred?.isCompleted != true) {
                                if (fetchResult.entries.isEmpty()) {
                                    pickerDeferred?.let { DownloadSessionHolder.clearPlaylistPicker(it) }
                                    resolvedEntries.add(
                                        PreparedEntry(
                                            url = rawUrl,
                                            title = fetchResult.title,
                                            preError = "Danh sách phát trống hoặc không đọc được bài nào."
                                        )
                                    )
                                    continue
                                }
                                DownloadSessionHolder.updateState {
                                    it.copy(statusDetail = "Đang chờ chọn bài trong danh sách…")
                                }
                                val opened = pickerDeferred
                                if (opened == null) {
                                    pickerDeferred = DownloadSessionHolder.openPlaylistPicker(
                                        PendingPlaylistPickerPrompt(
                                            playlistTitle = fetchResult.title,
                                            sourceUrl = rawUrl,
                                            isRadioMix = isRadio,
                                            entries = fetchResult.entries,
                                            isLoadingMore = false
                                        )
                                    )
                                } else {
                                    DownloadSessionHolder.updatePendingPlaylistPicker { existing ->
                                        existing.copy(
                                            playlistTitle = fetchResult.title,
                                            entries = fetchResult.entries,
                                            isLoadingMore = false
                                        )
                                    }
                                }
                            }

                            val picked = DownloadSessionHolder.awaitPlaylistDecision(pickerDeferred!!)
                            if (picked.isNullOrEmpty()) {
                                // Người dùng hủy hoặc đóng bảng chọn bài -> hủy cả lượt tải
                                throw CancellationException()
                            }
                            picked.forEach { entry ->
                                resolvedEntries.add(PreparedEntry(url = entry.url, title = entry.title))
                            }
                        } else if (isRadio) {
                            // Mix/Radio chế độ Chỉ video này: gỡ list/start_radio
                            resolvedEntries.add(PreparedEntry(url = UrlParser.stripYouTubePlaylistParam(rawUrl)))
                        } else if (UrlParser.detectPlatform(rawUrl) == PlatformType.WEB && !UrlParser.isDirectMediaUrl(rawUrl)) {
                            val discovered = try {
                                webMediaHandler.discoverMedia(rawUrl) { call -> activeHttpCall.set(call) }
                                    .also { activeHttpCall.set(null) }
                            } catch (_: Exception) {
                                activeHttpCall.set(null)
                                null
                            }
                            if (discovered != null && discovered.entries.size >= 2) {
                                DownloadSessionHolder.updateState {
                                    it.copy(statusDetail = "Đang chờ chọn tệp media trên trang web…")
                                }
                                val deferred = DownloadSessionHolder.openPlaylistPicker(
                                    PendingPlaylistPickerPrompt(
                                        playlistTitle = discovered.title,
                                        sourceUrl = rawUrl,
                                        isRadioMix = false,
                                        entries = discovered.entries,
                                        isLoadingMore = false
                                    )
                                )
                                val picked = DownloadSessionHolder.awaitPlaylistDecision(deferred)
                                if (picked.isNullOrEmpty()) throw CancellationException()
                                picked.forEach { entry ->
                                    resolvedEntries.add(PreparedEntry(url = entry.url, title = entry.title))
                                }
                            } else {
                                resolvedEntries.add(PreparedEntry(url = rawUrl))
                            }
                        } else {
                            resolvedEntries.add(PreparedEntry(url = rawUrl))
                        }
                    }

                    queueItems = resolvedEntries.mapIndexed { idx, entry ->
                        val base = createQueueItem(
                            idx = idx,
                            url = entry.url,
                            config = config,
                            singleEntry = resolvedEntries.size == 1,
                            presetTitle = entry.title
                        )
                        if (entry.preError != null) {
                            base.copy(status = QueueItemStatus.FAILED, errorMessage = entry.preError)
                        } else {
                            base
                        }
                    }
                    DownloadSessionHolder.updateState { it.copy(items = queueItems) }
                }

                DownloadSessionHolder.updateState {
                    it.copy(
                        isDownloading = true,
                        activeItemIndex = 0,
                        totalItems = queueItems.size,
                        progressPercent = 0f,
                        speedText = "",
                        etaText = "",
                        statusDetail = "Bắt đầu tải ${queueItems.size} mục…",
                        lastMessage = null
                    )
                }

                // Step 2: Sequentially download each item
                for ((index, item) in queueItems.withIndex()) {
                    if (item.status == QueueItemStatus.FAILED && !item.errorMessage.isNullOrBlank()) {
                        failedCount++
                        continue
                    }
                    if (isCancelledFlag.get()) {
                        DownloadSessionHolder.updateItem(item.id) {
                            it.copy(status = QueueItemStatus.CANCELLED)
                        }
                        break
                    }

                    val itemTempDir = File(sessionTempRoot, "item_$index").apply { mkdirs() }
                    DownloadSessionHolder.updateState {
                        it.copy(
                            activeItemIndex = index + 1,
                            progressPercent = 0f,
                            speedText = "",
                            etaText = "",
                            statusDetail = "Đang xử lý mục ${index + 1}/${queueItems.size}…"
                        )
                    }
                    DownloadSessionHolder.updateItem(item.id) {
                        it.copy(status = QueueItemStatus.DOWNLOADING, progressPercent = 0f, errorMessage = null)
                    }

                    val onProgress: (Float, String, String, String) -> Unit = { pct, speed, eta, detail ->
                        val normalizedPct = if (pct >= 0f) pct else 0f
                        DownloadSessionHolder.updateState {
                            it.copy(
                                progressPercent = normalizedPct,
                                speedText = speed,
                                etaText = eta,
                                statusDetail = detail
                            )
                        }
                        DownloadSessionHolder.updateItem(item.id) {
                            it.copy(progressPercent = normalizedPct)
                        }
                        val notifTitle = "Đang tải (${index + 1}/${queueItems.size}) • ${item.platform.displayName}"
                        val notifContent = buildString {
                            append(if (pct >= 0f) "${normalizedPct.toInt()}%" else "Đang tải")
                            if (speed.isNotBlank()) append(" • $speed")
                            if (eta.isNotBlank()) append(" • ETA $eta")
                        }
                        updateNotification(notifContent, normalizedPct.toInt(), pct < 0f, notifTitle)
                    }

                    try {
                        val itemConfig = item.configSnapshot ?: config.copy(
                            urls = listOf(item.url),
                            retryItemId = null
                        )
                        val downloaded = downloadSingleItem(
                            url = item.url,
                            platform = item.platform,
                            config = itemConfig,
                            itemTempDir = itemTempDir,
                            onProgress = onProgress
                        )
                        if (downloaded == null) {
                            // Handled directly as multi-image set (e.g., TikTok photo slideshow)
                            completedCount++
                            continue
                        }
                        val (rawFile, resolvedTitle) = downloaded

                        if (isCancelledFlag.get()) throw CancellationException()

                        DownloadSessionHolder.updateItem(item.id) {
                            it.copy(title = resolvedTitle)
                        }

                        // Check duplicate in destination folder (MediaStore or user-picked SAF tree)
                        val targetFolder = mediaStoreSaver.effectiveFolderLabel(
                            format = itemConfig.format,
                            targetTreeUri = itemConfig.targetTreeUri,
                            targetFolderLabel = itemConfig.targetFolderLabel
                        )
                        val desiredFileName = "${UrlParser.sanitizeFileName(resolvedTitle)}.${itemConfig.format.extension}"
                        val chosenResolution = if (mediaStoreSaver.fileExists(desiredFileName, itemConfig.format, itemConfig.targetTreeUri)) {
                            globalConflictResolution ?: run {
                                val decision = DownloadSessionHolder.awaitConflictDecision(
                                    PendingConflictPrompt(fileName = desiredFileName, targetFolder = targetFolder)
                                )
                                if (decision.applyToQueue) {
                                    globalConflictResolution = decision.resolution
                                }
                                decision.resolution
                            }
                        } else {
                            null
                        }

                        if (isCancelledFlag.get()) throw CancellationException()

                        val saveResult = mediaStoreSaver.saveFile(
                            sourceFile = rawFile,
                            desiredBaseName = resolvedTitle,
                            format = itemConfig.format,
                            conflictResolution = chosenResolution,
                            targetTreeUri = itemConfig.targetTreeUri,
                            targetFolderLabel = targetFolder
                        )

                        if (saveResult.skipped) {
                            skippedCount++
                            DownloadSessionHolder.updateItem(item.id) {
                                it.copy(
                                    status = QueueItemStatus.SKIPPED,
                                    progressPercent = 100f,
                                    note = "Bỏ qua tệp trùng tên"
                                )
                            }
                        } else {
                            completedCount++
                            val sizeBytes = rawFile.length().takeIf { it > 0L }
                            val note = if (saveResult.fallbackRenamedFromOverwrite) {
                                "Không thể ghi đè tệp cũ, đã tự đánh số."
                            } else {
                                null
                            }
                            DownloadSessionHolder.updateItem(item.id) {
                                it.copy(
                                    status = QueueItemStatus.DONE,
                                    progressPercent = 100f,
                                    outputUri = saveResult.uri,
                                    savedDisplayName = saveResult.displayName,
                                    savedFolderLabel = saveResult.folderLabel,
                                    fileSizeBytes = sizeBytes,
                                    note = note
                                )
                            }
                        }
                    } catch (_: CancellationException) {
                        DownloadSessionHolder.updateItem(item.id) {
                            it.copy(status = QueueItemStatus.CANCELLED)
                        }
                        break
                    } catch (e: Exception) {
                        if (isCancelledFlag.get()) {
                            DownloadSessionHolder.updateItem(item.id) {
                                it.copy(status = QueueItemStatus.CANCELLED)
                            }
                            break
                        }
                        failedCount++
                        DownloadSessionHolder.updateItem(item.id) {
                            it.copy(
                                status = QueueItemStatus.FAILED,
                                errorMessage = e.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                                    ?: "Tải thất bại"
                            )
                        }
                    } finally {
                        itemTempDir.deleteRecursively()
                    }
                }

                val destFolderLabel = mediaStoreSaver.effectiveFolderLabel(
                    format = config.format,
                    targetTreeUri = config.targetTreeUri,
                    targetFolderLabel = config.targetFolderLabel
                )
                val summary = if (isCancelledFlag.get()) {
                    "Đã hủy tải và dọn sạch tệp tạm"
                } else if (completedCount > 0) {
                    buildString {
                        append("Đã lưu $completedCount tệp vào $destFolderLabel")
                        if (skippedCount > 0) append(" ($skippedCount bỏ qua")
                        if (failedCount > 0) {
                            append(if (skippedCount > 0) ", $failedCount lỗi)" else " ($failedCount lỗi)")
                        } else if (skippedCount > 0) {
                            append(")")
                        }
                    }
                } else {
                    buildString {
                        append("Hoàn tất: 0 tệp mới")
                        if (skippedCount > 0) append(", $skippedCount bỏ qua")
                        if (failedCount > 0) append(", $failedCount lỗi")
                    }
                }
                if (!isCancelledFlag.get() && completedCount > 0) {
                    postCompletionNotification(summary)
                }
                DownloadSessionHolder.updateState {
                    it.copy(
                        isDownloading = false,
                        speedText = "",
                        etaText = "",
                        statusDetail = summary,
                        lastMessage = summary
                    )
                }
            } catch (_: CancellationException) {
                DownloadSessionHolder.updateState { state ->
                    state.copy(
                        isDownloading = false,
                        speedText = "",
                        etaText = "",
                        statusDetail = "Đã hủy tải",
                        lastMessage = "Đã hủy tải và dọn sạch tệp tạm",
                        items = state.items.map {
                            if (it.status == QueueItemStatus.PENDING || it.status == QueueItemStatus.DOWNLOADING) {
                                it.copy(status = QueueItemStatus.CANCELLED)
                            } else {
                                it
                            }
                        }
                    )
                }
            } finally {
                sessionTempRoot.deleteRecursively()
                DownloadSessionHolder.clearPendingConfig()
                DownloadSessionHolder.cancelPendingDialogs()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun createQueueItem(
        idx: Int,
        url: String,
        config: DownloadRequestConfig,
        singleEntry: Boolean,
        presetTitle: String? = null
    ): QueueItem {
        val platform = UrlParser.detectPlatform(url)
        val initialTitle = when {
            !presetTitle.isNullOrBlank() -> presetTitle
            singleEntry && !config.knownTitle.isNullOrBlank() -> config.knownTitle
            else -> url.removePrefix("https://").removePrefix("http://").take(48)
        }
        val snapshot = config.copy(
            urls = listOf(url),
            knownTitle = presetTitle?.takeIf { it.isNotBlank() } ?: if (singleEntry) config.knownTitle else null,
            knownUploader = if (singleEntry) config.knownUploader else null,
            knownThumbnailUrl = if (singleEntry) config.knownThumbnailUrl else null,
            retryItemId = null
        )
        return QueueItem(
            id = "${idx}_${UUID.randomUUID()}",
            url = url,
            title = initialTitle,
            platform = platform,
            format = config.format,
            uploader = snapshot.knownUploader,
            thumbnailUrl = snapshot.knownThumbnailUrl,
            configSnapshot = snapshot
        )
    }

    private fun downloadSingleItem(
        url: String,
        platform: PlatformType,
        config: DownloadRequestConfig,
        itemTempDir: File,
        onProgress: (Float, String, String, String) -> Unit
    ): Pair<File, String>? {
        return when {
            platform == PlatformType.SUNO -> {
                val result = sunoHandler.downloadMedia(
                    inputUrl = url,
                    format = config.format,
                    tempDir = itemTempDir,
                    onCallCreated = { call -> activeHttpCall.set(call) },
                    onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                )
                activeHttpCall.set(null)
                val finalFile = postProcessDirectResult(result, config, itemTempDir, onProgress)
                finalFile to result.title
            }
            platform == PlatformType.GOOGLE_DRIVE && UrlParser.isGoogleDriveFileUrl(url) -> {
                val result = googleDriveHandler.downloadFile(
                    inputUrl = url,
                    format = config.format,
                    tempDir = itemTempDir,
                    knownTitle = config.knownTitle,
                    onCallCreated = { call -> activeHttpCall.set(call) },
                    onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                )
                activeHttpCall.set(null)
                val finalFile = postProcessDirectResult(result, config, itemTempDir, onProgress)
                finalFile to result.title
            }
            UrlParser.isDirectMediaUrl(url) -> {
                val result = webMediaHandler.downloadDirect(
                    url = url,
                    format = config.format,
                    tempDir = itemTempDir,
                    knownTitle = config.knownTitle,
                    onCallCreated = { call -> activeHttpCall.set(call) },
                    onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                )
                activeHttpCall.set(null)
                val finalFile = postProcessDirectResult(result, config, itemTempDir, onProgress)
                finalFile to result.title
            }
            platform == PlatformType.TIKTOK -> {
                val saveTikTokImagesIfPresent: () -> Boolean = {
                    val info = runCatching { tikTokFallback.fetchMediaInfo(url) { activeHttpCall.set(it) } }
                        .also { activeHttpCall.set(null) }
                        .getOrNull()
                    if (config.format == MediaFormat.MP4 && info != null && info.imageUrls.isNotEmpty()) {
                        val setRes = tikTokFallback.downloadImageSet(
                            media = info,
                            tempDir = itemTempDir,
                            onCallCreated = { activeHttpCall.set(it) },
                            onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                        )
                        activeHttpCall.set(null)
                        var totalBytes = 0L
                        var lastSaved: com.example.core.SaveResult? = null
                        setRes.files.forEachIndexed { idx, imgFile ->
                            if (isCancelledFlag.get()) throw CancellationException()
                            val ext = imgFile.extension.ifBlank { "jpg" }
                            val mime = if (ext == "png") "image/png" else if (ext == "webp") "image/webp" else "image/jpeg"
                            totalBytes += imgFile.length()
                            lastSaved = mediaStoreSaver.saveStudioImage(
                                imgFile,
                                "${setRes.title}_${idx + 1}",
                                ext,
                                mime
                            )
                        }
                        val queueId = DownloadSessionHolder.state.value.items.firstOrNull { it.url == url }?.id
                        if (queueId != null && lastSaved != null) {
                            DownloadSessionHolder.updateItem(queueId) {
                                it.copy(
                                    title = setRes.title,
                                    status = QueueItemStatus.DONE,
                                    progressPercent = 100f,
                                    outputUri = lastSaved.uri,
                                    savedDisplayName = "${setRes.files.size} ảnh - ${setRes.title}",
                                    savedFolderLabel = "Pictures/DT Studio",
                                    fileSizeBytes = totalBytes,
                                    note = "${setRes.files.size} ảnh không logo (${com.example.core.VideoAdvisor.formatSize(totalBytes.toDouble())})"
                                )
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
                if (UrlParser.isTikTokPhotoUrl(url) && config.format == MediaFormat.MP4 && saveTikTokImagesIfPresent()) {
                    return null
                }
                try {
                    youtubeDlEngine.download(
                        url = url,
                        config = config,
                        outputDir = itemTempDir,
                        isCancelled = { isCancelledFlag.get() },
                        onProgress = onProgress
                    )
                } catch (ytErr: Exception) {
                    if (isCancelledFlag.get()) throw ytErr
                    itemTempDir.listFiles()?.forEach { it.deleteRecursively() }
                    if (config.format == MediaFormat.MP4 && saveTikTokImagesIfPresent()) {
                        return null
                    }
                    val result = tikTokFallback.downloadNoWatermark(
                        tiktokUrl = url,
                        format = config.format,
                        tempDir = itemTempDir,
                        onCallCreated = { call -> activeHttpCall.set(call) },
                        onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                    )
                    activeHttpCall.set(null)
                    val finalFile = postProcessDirectResult(result, config, itemTempDir, onProgress)
                    finalFile to result.title
                }
            }
            else -> {
                try {
                    youtubeDlEngine.download(
                        url = url,
                        config = config,
                        outputDir = itemTempDir,
                        isCancelled = { isCancelledFlag.get() },
                        onProgress = onProgress
                    )
                } catch (ytErr: Exception) {
                    if (isCancelledFlag.get() || platform != PlatformType.WEB) throw ytErr
                    itemTempDir.listFiles()?.forEach { it.deleteRecursively() }
                    val discovered = webMediaHandler.discoverMedia(url) { call -> activeHttpCall.set(call) }
                    activeHttpCall.set(null)
                    val first = discovered.entries.firstOrNull() ?: throw ytErr
                    val result = webMediaHandler.downloadDirect(
                        url = first.url,
                        format = config.format,
                        tempDir = itemTempDir,
                        knownTitle = config.knownTitle ?: first.title,
                        onCallCreated = { call -> activeHttpCall.set(call) },
                        onProgress = { pct, speed, status -> onProgress(pct, speed, "", status) }
                    )
                    activeHttpCall.set(null)
                    val finalFile = postProcessDirectResult(result, config, itemTempDir, onProgress)
                    finalFile to result.title
                }
            }
        }
    }

    private fun postProcessDirectResult(
        result: DirectDownloadResult,
        config: DownloadRequestConfig,
        itemTempDir: File,
        onProgress: (Float, String, String, String) -> Unit
    ): File {
        val inputFile = result.file
        val needsMp3Conversion = config.format == MediaFormat.MP3 &&
            (!inputFile.extension.equals("mp3", ignoreCase = true) || config.trimRange != null)
        val coverUrl = result.coverUrl ?: config.knownThumbnailUrl
        var coverFile: File? = null

        if (config.format == MediaFormat.MP3 && !coverUrl.isNullOrBlank()) {
            try {
                onProgress(92f, "", "", "Đang tải ảnh bìa cho MP3…")
                val target = File(itemTempDir, "cover_${System.currentTimeMillis()}.jpg")
                coverFile = DirectDownloader.downloadToFile(
                    client = httpClient,
                    url = coverUrl,
                    targetFile = target,
                    onCallCreated = { call -> activeHttpCall.set(call) },
                    onProgress = { _, _ -> }
                )
                activeHttpCall.set(null)
            } catch (_: Exception) {
                activeHttpCall.set(null)
                coverFile = null
            }
        }

        val wantsMetadata = config.format == MediaFormat.MP3 &&
            (result.title.isNotBlank() || !result.artist.isNullOrBlank() || coverFile != null)
        if (!needsMp3Conversion && config.trimRange == null && !wantsMetadata) {
            return inputFile
        }

        onProgress(96f, "", "", if (config.format == MediaFormat.MP3) "Đang cắt đoạn / nhúng ảnh bìa & ID3…" else "Đang cắt đoạn bằng FFmpeg…")
        return try {
            val processed = youtubeDlEngine.trimOrAdjustDirectDownload(
                inputFile = inputFile,
                format = config.format,
                audioBitrate = config.audioBitrate,
                trimRange = config.trimRange,
                outputDir = itemTempDir,
                needsMp3Conversion = needsMp3Conversion,
                title = result.title,
                artist = result.artist ?: config.knownUploader,
                coverImageFile = coverFile
            )
            if (processed != inputFile) {
                inputFile.delete()
            }
            processed
        } catch (e: Exception) {
            // If only optional cover embedding failed, retry without cover image so MP3 is preserved
            if (coverFile != null && !isCancelledFlag.get()) {
                val retry = youtubeDlEngine.trimOrAdjustDirectDownload(
                    inputFile = inputFile,
                    format = config.format,
                    audioBitrate = config.audioBitrate,
                    trimRange = config.trimRange,
                    outputDir = itemTempDir,
                    needsMp3Conversion = needsMp3Conversion,
                    title = result.title,
                    artist = result.artist ?: config.knownUploader,
                    coverImageFile = null
                )
                if (retry != inputFile) inputFile.delete()
                retry
            } else {
                throw e
            }
        } finally {
            coverFile?.delete()
        }
    }

    private fun cancelCurrentDownload(message: String = "Đã hủy tải và dọn sạch tệp tạm") {
        cancelCurrentDownloadInternal()
        DownloadSessionHolder.updateState { state ->
            state.copy(
                isDownloading = false,
                speedText = "",
                etaText = "",
                statusDetail = message,
                lastMessage = message,
                items = state.items.map {
                    if (it.status == QueueItemStatus.PENDING || it.status == QueueItemStatus.DOWNLOADING) {
                        it.copy(status = QueueItemStatus.CANCELLED)
                    } else {
                        it
                    }
                }
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cancelCurrentDownloadInternal() {
        isCancelledFlag.set(true)
        DownloadSessionHolder.cancelPendingDialogs()
        youtubeDlEngine.cancelActiveProcesses()
        activeHttpCall.getAndSet(null)?.cancel()
        downloadJob?.cancel()
        cacheDir.listFiles()?.filter { it.name.startsWith("audiodt_dl_") || it.name.startsWith("nhac_dl_") }?.forEach {
            it.deleteRecursively()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(
        content: String,
        progress: Int,
        indeterminate: Boolean,
        title: String = getString(R.string.app_name)
    ) {
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(content, progress, indeterminate, title))
        } catch (_: SecurityException) {
            // User declined POST_NOTIFICATIONS; downloads continue safely
        }
    }

    private fun buildNotification(
        content: String,
        progress: Int,
        indeterminate: Boolean,
        title: String = getString(R.string.app_name)
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openPending)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_action_cancel),
                cancelPending
            )
            .build()
    }

    private fun postCompletionNotification(summary: String) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(openPending)
            .build()
        try {
            notificationManager.notify(NOTIFICATION_DONE_ID, notif)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val CHANNEL_ID = "audiodt_download_channel"
        const val NOTIFICATION_ID = 1001
        const val NOTIFICATION_DONE_ID = 1002
        const val ACTION_START = "com.example.action.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.example.action.CANCEL_DOWNLOAD"

        fun start(context: Context, config: DownloadRequestConfig) {
            if (DownloadSessionHolder.state.value.isDownloading) return
            DownloadSessionHolder.setPendingConfig(config)
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
