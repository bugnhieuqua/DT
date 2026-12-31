package com.example.core

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

data class SelectedVideoItem(
    val uri: Uri,
    val info: VideoProbeInfo
)

data class VideoCompressResult(
    val sourceName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val outputUri: Uri?,
    val savedDisplayName: String,
    val savedFolderLabel: String,
    val errorMessage: String? = null
) {
    val savedBytes: Long
        get() = max(0L, originalBytes - outputBytes)

    val savedPercent: Int
        get() = if (originalBytes > 0L && outputBytes in 1L..originalBytes) {
            (((originalBytes - outputBytes).toDouble() / originalBytes.toDouble()) * 100.0).roundToInt()
        } else {
            0
        }
}

object VideoCompressCore {

    fun probeUri(context: Context, uri: Uri): VideoProbeInfo {
        val meta = queryUriFileMeta(context, uri, "video.mp4")
        val displayName = meta.displayName
        val sizeBytes = meta.sizeBytes

        var durationSec = 0.0
        var width = 0
        var height = 0
        var hasAudio = true
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            durationSec = durMs / 1000.0
            val rawW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }
            val audioMeta = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            if (audioMeta != null) {
                hasAudio = audioMeta.equals("yes", ignoreCase = true)
            }
        } catch (_: Exception) {
        } finally {
            try {
                mmr.release()
            } catch (_: Exception) {
            }
        }

        return VideoProbeInfo(
            name = displayName,
            sizeBytes = sizeBytes,
            durationSec = durationSec,
            width = width,
            height = height,
            hasAudio = hasAudio
        )
    }

    fun buildFfmpegArgs(
        inputPath: String,
        outputPath: String,
        info: VideoProbeInfo,
        options: CompressOptions
    ): List<String> {
        val args = mutableListOf("-y")
        if (options.trimEnabled && options.trimStartSec != null && options.trimStartSec > 0.0) {
            args.add("-ss")
            args.add(String.format(java.util.Locale.US, "%.2f", options.trimStartSec))
        }
        args.add("-i")
        args.add(inputPath)
        if (options.trimEnabled && options.trimEndSec != null) {
            val start = options.trimStartSec ?: 0.0
            val clipDur = options.trimEndSec - start
            if (clipDur > 0.2) {
                args.add("-t")
                args.add(String.format(java.util.Locale.US, "%.2f", clipDur))
            }
        }

        val scale = VideoAdvisor.buildScaleFilter(options.resolution)
        if (scale != null) {
            args.add("-vf")
            args.add(scale)
        }

        val isH265 = options.codec == CompressCodec.H265
        args.add("-c:v")
        args.add(if (isH265) "libx265" else "libx264")
        args.add("-preset")
        args.add(if (isH265) options.preset.ffmpegPresetH265 else options.preset.ffmpegPresetH264)
        args.add("-pix_fmt")
        args.add("yuv420p")

        val audioKbps = if (options.mute || !info.hasAudio) 0 else options.preset.audioKbps
        if (options.mode == CompressMode.TARGET_MB) {
            val effDur = VideoAdvisor.effectiveDuration(info, options).coerceAtLeast(1.0)
            // shortcut: single-pass ABR with constrained VBV buffer instead of 2-pass; upgrade to 2-pass if target MB tolerance needs <3%
            val targetVKbps = VideoAdvisor.computeTargetVideoBitrateKbps(options.targetMb, effDur, audioKbps)
            args.add("-b:v")
            args.add("${targetVKbps}k")
            args.add("-maxrate")
            args.add("${(targetVKbps * 1.35).roundToInt()}k")
            args.add("-bufsize")
            args.add("${(targetVKbps * 2.0).roundToInt()}k")
        } else {
            args.add("-crf")
            args.add((if (isH265) options.preset.crfH265 else options.preset.crfH264).toString())
        }

        if (isH265) {
            args.add("-tag:v")
            args.add("hvc1")
        }

        if (options.mute || !info.hasAudio) {
            args.add("-an")
        } else {
            args.add("-c:a")
            args.add("aac")
            args.add("-b:a")
            args.add("${audioKbps}k")
        }

        args.add("-movflags")
        args.add("+faststart")
        args.add(outputPath)
        return args
    }

    fun compressSingle(
        context: Context,
        item: SelectedVideoItem,
        options: CompressOptions,
        tempDir: File,
        ffmpegRunner: FfmpegRunner,
        mediaStoreSaver: MediaStoreSaver,
        isCancelled: () -> Boolean,
        onProgress: (percent: Float, speedText: String, etaText: String) -> Unit
    ): VideoCompressResult {
        tempDir.mkdirs()
        val ext = item.info.name.substringAfterLast('.', "mp4").lowercase().takeIf { it.length in 2..5 } ?: "mp4"
        val inputCopy = File(tempDir, "in_${System.currentTimeMillis()}.$ext")
        val outputFile = File(tempDir, "out_${System.currentTimeMillis()}.mp4")
        try {
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                FileOutputStream(inputCopy).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                    out.flush()
                }
            } ?: throw IOException("Không thể đọc tệp video đã chọn")

            val effectiveInfo = if (item.info.durationSec <= 0.1 || item.info.sizeBytes <= 0L) {
                val probed = VideoAdvisor.parseFfmpegProbeOutput(
                    output = ffmpegRunner.probeOutput(inputCopy),
                    name = item.info.name,
                    sizeBytes = inputCopy.length()
                )
                item.info.copy(
                    sizeBytes = if (item.info.sizeBytes > 0L) item.info.sizeBytes else inputCopy.length(),
                    durationSec = if (item.info.durationSec > 0.1) item.info.durationSec else probed.durationSec,
                    width = if (item.info.width > 0) item.info.width else probed.width,
                    height = if (item.info.height > 0) item.info.height else probed.height,
                    hasAudio = item.info.hasAudio && probed.hasAudio
                )
            } else {
                item.info
            }

            val effDur = VideoAdvisor.effectiveDuration(effectiveInfo, options).coerceAtLeast(1.0)
            val args = buildFfmpegArgs(
                inputPath = inputCopy.absolutePath,
                outputPath = outputFile.absolutePath,
                info = effectiveInfo,
                options = options
            )

            ffmpegRunner.runWithProgress(
                args = args,
                durationSec = effDur,
                isCancelled = isCancelled,
                onProgress = onProgress
            )

            if (!outputFile.exists() || outputFile.length() == 0L) {
                throw IOException("FFmpeg không tạo được tệp đầu ra")
            }

            val baseName = "${item.info.name.substringBeforeLast('.')}_nen"
            val saved = mediaStoreSaver.saveStudioVideo(outputFile, baseName)
            return VideoCompressResult(
                sourceName = item.info.name,
                originalBytes = effectiveInfo.sizeBytes.coerceAtLeast(inputCopy.length()),
                outputBytes = outputFile.length(),
                outputUri = saved.uri,
                savedDisplayName = saved.displayName,
                savedFolderLabel = saved.folderLabel
            )
        } finally {
            inputCopy.delete()
            outputFile.delete()
        }
    }
}
