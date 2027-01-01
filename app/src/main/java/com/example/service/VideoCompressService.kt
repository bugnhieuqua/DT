package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.CompressOptions
import com.example.core.FfmpegRunner
import com.example.core.MediaStoreSaver
import com.example.core.SaveResult
import com.example.core.SelectedVideoItem
import com.example.core.VideoAdvisor
import com.example.core.VideoCompressCore
import com.example.core.VideoCompressResult
import com.example.core.VideoToolsCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface VideoJobRequest {
    data class Compress(val items: List<SelectedVideoItem>, val options: CompressOptions) : VideoJobRequest
    data class ExtractMp3(val uri: Uri, val bitrateKbps: Int, val startSec: Double?, val endSec: Double?) : VideoJobRequest
    data class TrimFast(val uri: Uri, val startSec: Double, val endSec: Double) : VideoJobRequest
    data class Concat(val uris: List<Uri>) : VideoJobRequest
    data class ToGif(val uri: Uri, val startSec: Double?, val endSec: Double?, val fps: Int, val widthPx: Int) : VideoJobRequest
}

data class VideoCompressSessionState(
    val isRunning: Boolean = false,
    val activeIndex: Int = 0,
    val totalItems: Int = 0,
    val activeFileName: String = "",
    val progressPercent: Float = 0f,
    val speedText: String = "",
    val etaText: String = "",
    val statusDetail: String = "",
    val results: List<VideoCompressResult> = emptyList(),
    val simpleResult: SaveResult? = null,
    val simpleMimeType: String = "video/mp4",
    val lastMessage: String? = null
)

object VideoCompressSessionHolder {
    private val _state = MutableStateFlow(VideoCompressSessionState())
    val state: StateFlow<VideoCompressSessionState> = _state.asStateFlow()

    private val pendingJobRef = java.util.concurrent.atomic.AtomicReference<VideoJobRequest?>(null)

    fun setPendingJob(job: VideoJobRequest) {
        pendingJobRef.set(job)
    }

    fun consumePendingJob(): VideoJobRequest? = pendingJobRef.getAndSet(null)

    fun clearPendingJob() {
        pendingJobRef.set(null)
    }

    fun updateState(transform: (VideoCompressSessionState) -> VideoCompressSessionState) {
        _state.update(transform)
    }

    fun clearResults() {
        _state.update { if (it.isRunning) it else it.copy(results = emptyList(), simpleResult = null, statusDetail = "") }
    }

    fun clearMessage() {
        _state.update { it.copy(lastMessage = null) }
    }
}

/**
 * Shared foreground service for ALL 5 FFmpeg video jobs (Compress, Extract MP3, Trim, Concat, GIF).
 */
class VideoCompressService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private val isCancelledFlag = AtomicBoolean(false)

    private lateinit var ffmpegRunner: FfmpegRunner
    private lateinit var mediaStoreSaver: MediaStoreSaver
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        ffmpegRunner = FfmpegRunner(this)
        mediaStoreSaver = MediaStoreSaver(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                isCancelledFlag.set(true)
                ffmpegRunner.cancel()
                activeJob?.cancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (activeJob?.isActive == true) {
                    VideoCompressSessionHolder.clearPendingJob()
                    return START_NOT_STICKY
                }
                val request = VideoCompressSessionHolder.consumePendingJob() ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Đang chuẩn bị...", 0, true))
                runJob(request)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        isCancelledFlag.set(true)
        ffmpegRunner.cancel()
        activeJob?.cancel()
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        isCancelledFlag.set(true)
        ffmpegRunner.cancel()
        activeJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun runJob(request: VideoJobRequest) {
        activeJob?.cancel()
        isCancelledFlag.set(false)

        activeJob = serviceScope.launch {
            try {
                when (request) {
                    is VideoJobRequest.Compress -> runCompression(request)
                    is VideoJobRequest.ExtractMp3 -> runSimpleTool("Tách MP3", "audio/mpeg") { onP ->
                        VideoToolsCore.extractMp3(
                            this@VideoCompressService, request.uri, request.bitrateKbps,
                            request.startSec, request.endSec, ffmpegRunner, mediaStoreSaver,
                            { isCancelledFlag.get() }, onP
                        )
                    }
                    is VideoJobRequest.TrimFast -> runSimpleTool("Cắt nhanh", "video/mp4") { onP ->
                        VideoToolsCore.trimVideoFast(
                            this@VideoCompressService, request.uri, request.startSec,
                            request.endSec, ffmpegRunner, mediaStoreSaver,
                            { isCancelledFlag.get() }, onP
                        )
                    }
                    is VideoJobRequest.Concat -> runSimpleTool("Ghép video", "video/mp4") { onP ->
                        VideoToolsCore.concatVideos(
                            this@VideoCompressService, request.uris, ffmpegRunner,
                            mediaStoreSaver, { isCancelledFlag.get() }, onP
                        )
                    }
                    is VideoJobRequest.ToGif -> runSimpleTool("Tạo GIF", "image/gif") { onP ->
                        VideoToolsCore.videoToGif(
                            this@VideoCompressService, request.uri, request.startSec,
                            request.endSec, request.fps, request.widthPx, ffmpegRunner,
                            mediaStoreSaver, { isCancelledFlag.get() }, onP
                        )
                    }
                }
            } catch (_: CancellationException) {
                VideoCompressSessionHolder.updateState {
                    it.copy(isRunning = false, speedText = "", etaText = "", statusDetail = "Đã hủy", lastMessage = "Đã hủy")
                }
            } finally {
                VideoCompressSessionHolder.clearPendingJob()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun runSimpleTool(label: String, mime: String, block: ((Float) -> Unit) -> SaveResult) {
        VideoCompressSessionHolder.updateState {
            it.copy(
                isRunning = true,
                progressPercent = 0f,
                speedText = "",
                etaText = "",
                statusDetail = "$label...",
                simpleResult = null,
                simpleMimeType = mime,
                lastMessage = null
            )
        }
        try {
            val sr = block { pct ->
                VideoCompressSessionHolder.updateState { st -> st.copy(progressPercent = pct) }
                notificationManager.notify(NOTIFICATION_ID, buildNotification("${pct.toInt()}%", pct.toInt(), false, "DT Studio - $label"))
            }
            val msg = "Đã lưu ${sr.displayName}"
            VideoCompressSessionHolder.updateState {
                it.copy(isRunning = false, progressPercent = 100f, simpleResult = sr, statusDetail = msg, lastMessage = msg)
            }
        } catch (e: Exception) {
            if (isCancelledFlag.get()) throw CancellationException()
            val err = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "$label thất bại"
            VideoCompressSessionHolder.updateState {
                it.copy(isRunning = false, statusDetail = err, lastMessage = err)
            }
        }
    }

    private fun runCompression(request: VideoJobRequest.Compress) {
        val tempRoot = File(cacheDir, "dtstudio_vid_${System.currentTimeMillis()}").apply { mkdirs() }
        val completed = mutableListOf<VideoCompressResult>()
        try {
            VideoCompressSessionHolder.updateState {
                it.copy(
                    isRunning = true,
                    activeIndex = 0,
                    totalItems = request.items.size,
                    progressPercent = 0f,
                    speedText = "",
                    etaText = "",
                    statusDetail = "Đang chuẩn bị ${request.items.size} video...",
                    results = emptyList(),
                    simpleResult = null,
                    lastMessage = null
                )
            }
            for ((idx, item) in request.items.withIndex()) {
                if (isCancelledFlag.get()) throw CancellationException()
                val itemDir = File(tempRoot, "v_$idx").apply { mkdirs() }
                VideoCompressSessionHolder.updateState {
                    it.copy(
                        activeIndex = idx + 1,
                        activeFileName = item.info.name,
                        progressPercent = 0f,
                        statusDetail = "Nén (${idx + 1}/${request.items.size}) ${item.info.name}"
                    )
                }
                val res = try {
                    VideoCompressCore.compressSingle(
                        context = this,
                        item = item,
                        options = request.options,
                        tempDir = itemDir,
                        ffmpegRunner = ffmpegRunner,
                        mediaStoreSaver = mediaStoreSaver,
                        isCancelled = { isCancelledFlag.get() },
                        onProgress = { pct, speed, eta ->
                            VideoCompressSessionHolder.updateState { st ->
                                st.copy(progressPercent = pct, speedText = speed, etaText = eta)
                            }
                            val detail = buildString {
                                append("${pct.toInt()}%")
                                if (speed.isNotBlank()) append(" - $speed")
                                if (eta.isNotBlank()) append(" - ETA $eta")
                            }
                            notificationManager.notify(
                                NOTIFICATION_ID,
                                buildNotification(detail, pct.toInt(), false, "Nén (${idx + 1}/${request.items.size})")
                            )
                        }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isCancelledFlag.get()) throw CancellationException()
                    VideoCompressResult(
                        sourceName = item.info.name,
                        originalBytes = item.info.sizeBytes,
                        outputBytes = 0L,
                        outputUri = null,
                        savedDisplayName = "",
                        savedFolderLabel = "",
                        errorMessage = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Nén thất bại"
                    )
                } finally {
                    itemDir.deleteRecursively()
                }
                completed.add(res)
                VideoCompressSessionHolder.updateState { it.copy(results = completed.toList()) }
            }
            val ok = completed.filter { it.errorMessage == null }
            val totalOrig = ok.sumOf { it.originalBytes }
            val totalOut = ok.sumOf { it.outputBytes }
            val savedBytes = (totalOrig - totalOut).coerceAtLeast(0L)
            val savedPct = if (totalOrig > 0L) ((savedBytes.toDouble() / totalOrig) * 100.0).toInt() else 0
            val summary = if (ok.isNotEmpty()) {
                "Tiết kiệm ${VideoAdvisor.formatSize(savedBytes.toDouble())} (-$savedPct%)"
            } else {
                "Không nén được video"
            }
            VideoCompressSessionHolder.updateState {
                it.copy(isRunning = false, progressPercent = 100f, speedText = "", etaText = "", statusDetail = summary, lastMessage = summary)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Xử lý video DT Studio", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(
        content: String,
        progress: Int,
        indeterminate: Boolean,
        title: String = "DT Studio - Video"
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this, 1,
            Intent(this, VideoCompressService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_action_cancel), cancelIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "dtstudio_video_compress"
        private const val NOTIFICATION_ID = 2042
        private const val ACTION_START = "com.example.action.VIDEO_COMPRESS_START"
        private const val ACTION_CANCEL = "com.example.action.VIDEO_COMPRESS_CANCEL"

        fun start(context: Context, job: VideoJobRequest) {
            if (VideoCompressSessionHolder.state.value.isRunning) return
            VideoCompressSessionHolder.setPendingJob(job)
            val intent = Intent(context, VideoCompressService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, VideoCompressService::class.java).apply { action = ACTION_CANCEL }
            context.startService(intent)
        }
    }
}
