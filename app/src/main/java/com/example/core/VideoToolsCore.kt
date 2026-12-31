package com.example.core

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * FFmpeg-powered utilities reusing the bundled youtubedl-android-ffmpeg binary (+0 MB APK):
 * - Extract MP3 (128/192/320 kbps + optional trim)
 * - Fast lossless Trim (-c copy) & Concat multiple videos
 * - 2-pass palettegen/paletteuse Video -> GIF
 */
object VideoToolsCore {

    fun copyUriToTemp(context: Context, uri: Uri, dir: File, prefix: String): Pair<File, VideoProbeInfo> {
        dir.mkdirs()
        val info = VideoCompressCore.probeUri(context, uri)
        val ext = info.name.substringAfterLast('.', "mp4").lowercase().takeIf { it.length in 2..5 } ?: "mp4"
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
                out.flush()
            }
        } ?: throw IOException("Không thể đọc tệp đã chọn")
        return file to info
    }

    fun extractMp3(
        context: Context,
        uri: Uri,
        bitrateKbps: Int,
        trimStartSec: Double?,
        trimEndSec: Double?,
        ffmpegRunner: FfmpegRunner,
        saver: MediaStoreSaver,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): SaveResult {
        val dir = File(context.cacheDir, "dt_mp3_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val (input, info) = copyUriToTemp(context, uri, dir, "in")
            val out = File(dir, "out.mp3")
            val args = mutableListOf("-y")
            if (trimStartSec != null && trimStartSec > 0.0) {
                args.add("-ss")
                args.add(String.format(Locale.US, "%.2f", trimStartSec))
            }
            args.add("-i")
            args.add(input.absolutePath)
            if (trimEndSec != null) {
                val dur = trimEndSec - (trimStartSec ?: 0.0)
                if (dur > 0.2) {
                    args.add("-t")
                    args.add(String.format(Locale.US, "%.2f", dur))
                }
            }
            args.addAll(listOf("-vn", "-c:a", "libmp3lame", "-b:a", "${bitrateKbps}k", out.absolutePath))

            val effDur = if (trimStartSec != null && trimEndSec != null && trimEndSec > trimStartSec) {
                trimEndSec - trimStartSec
            } else {
                info.durationSec.coerceAtLeast(1.0)
            }
            ffmpegRunner.runWithProgress(args, effDur, isCancelled) { pct, _, _ -> onProgress(pct) }
            if (!out.exists() || out.length() == 0L) throw IOException("Không tạo được tệp MP3")
            return saver.saveStudioAudio(out, info.name.substringBeforeLast('.'))
        } finally {
            dir.deleteRecursively()
        }
    }

    fun trimVideoFast(
        context: Context,
        uri: Uri,
        startSec: Double,
        endSec: Double,
        ffmpegRunner: FfmpegRunner,
        saver: MediaStoreSaver,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): SaveResult {
        require(endSec > startSec) { "Mốc kết thúc phải lớn hơn mốc bắt đầu" }
        val dir = File(context.cacheDir, "dt_trim_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val (input, info) = copyUriToTemp(context, uri, dir, "in")
            val out = File(dir, "trimmed.mp4")
            val clipDur = endSec - startSec
            // Place -ss after -i with ultrafast re-encode so trim hits the exact requested second instead of snapping to keyframes
            val args = listOf(
                "-y",
                "-i", input.absolutePath,
                "-ss", String.format(Locale.US, "%.2f", startSec),
                "-t", String.format(Locale.US, "%.2f", clipDur),
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "22", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "128k",
                "-movflags", "+faststart",
                out.absolutePath
            )
            ffmpegRunner.runWithProgress(args, clipDur.coerceAtLeast(1.0), isCancelled) { pct, _, _ -> onProgress(pct) }
            if (!out.exists() || out.length() == 0L) throw IOException("Không cắt được video")
            return saver.saveStudioVideo(out, "${info.name.substringBeforeLast('.')}_cat")
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Builds an FFmpeg filter_complex concat command that normalizes resolution, SAR, FPS,
     * pixel format, and audio (synthesizing silence if a clip lacks audio) so Android players
     * play every merged clip seamlessly from start to finish.
     */
    fun buildConcatFilterComplexArgs(
        inputs: List<Triple<File, VideoProbeInfo, Int>>,
        outFile: File,
        targetW: Int,
        targetH: Int,
        fps: Int = 30
    ): List<String> {
        val safeW = (targetW.coerceAtLeast(2) / 2) * 2
        val safeH = (targetH.coerceAtLeast(2) / 2) * 2
        val anyAudio = inputs.any { it.second.hasAudio }
        val args = mutableListOf("-y")
        inputs.forEach { (file, _, _) ->
            args.add("-i")
            args.add(file.absolutePath)
        }
        val filterParts = mutableListOf<String>()
        val concatInputs = StringBuilder()
        inputs.forEachIndexed { idx, (_, info, _) ->
            filterParts.add(
                "[$idx:v]scale=$safeW:$safeH:force_original_aspect_ratio=decrease," +
                    "pad=$safeW:$safeH:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=$fps,format=yuv420p,setpts=PTS-STARTPTS[v$idx]"
            )
            if (anyAudio) {
                if (info.hasAudio) {
                    filterParts.add(
                        "[$idx:a]aformat=sample_rates=44100:channel_layouts=stereo,asetpts=PTS-STARTPTS[a$idx]"
                    )
                } else {
                    val dur = String.format(Locale.US, "%.2f", info.durationSec.coerceAtLeast(0.5))
                    filterParts.add(
                        "anullsrc=r=44100:cl=stereo:d=$dur,asetpts=PTS-STARTPTS[a$idx]"
                    )
                }
                concatInputs.append("[v$idx][a$idx]")
            } else {
                concatInputs.append("[v$idx]")
            }
        }
        val n = inputs.size
        if (anyAudio) {
            filterParts.add("${concatInputs}concat=n=$n:v=1:a=1[outv][outa]")
            args.addAll(listOf("-filter_complex", filterParts.joinToString(";")))
            args.addAll(listOf("-map", "[outv]", "-map", "[outa]"))
            args.addAll(listOf("-c:a", "aac", "-b:a", "128k", "-ar", "44100", "-ac", "2"))
        } else {
            filterParts.add("${concatInputs}concat=n=$n:v=1:a=0[outv]")
            args.addAll(listOf("-filter_complex", filterParts.joinToString(";")))
            args.addAll(listOf("-map", "[outv]", "-an"))
        }
        args.addAll(
            listOf(
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "22",
                "-pix_fmt", "yuv420p", "-movflags", "+faststart", outFile.absolutePath
            )
        )
        return args
    }

    fun concatVideos(
        context: Context,
        uris: List<Uri>,
        ffmpegRunner: FfmpegRunner,
        saver: MediaStoreSaver,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): SaveResult {
        require(uris.size >= 2) { "Chọn ít nhất 2 video để ghép" }
        val dir = File(context.cacheDir, "dt_concat_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var totalDur = 0.0
            val inputs = mutableListOf<Triple<File, VideoProbeInfo, Int>>()
            var firstName = "video"
            uris.forEachIndexed { idx, uri ->
                if (isCancelled()) throw IOException("Đã hủy")
                val (file, probedInfo) = copyUriToTemp(context, uri, dir, "v$idx")
                val info = if (probedInfo.durationSec <= 0.1 || probedInfo.width <= 0) {
                    val fInfo = VideoAdvisor.parseFfmpegProbeOutput(
                        output = ffmpegRunner.probeOutput(file),
                        name = probedInfo.name,
                        sizeBytes = file.length()
                    )
                    probedInfo.copy(
                        durationSec = if (probedInfo.durationSec > 0.1) probedInfo.durationSec else fInfo.durationSec,
                        width = if (probedInfo.width > 0) probedInfo.width else fInfo.width,
                        height = if (probedInfo.height > 0) probedInfo.height else fInfo.height,
                        hasAudio = probedInfo.hasAudio && fInfo.hasAudio
                    )
                } else {
                    probedInfo
                }
                if (idx == 0) firstName = info.name.substringBeforeLast('.')
                totalDur += info.durationSec.coerceAtLeast(0.5)
                inputs.add(Triple(file, info, idx))
            }
            val baseInfo = inputs.firstOrNull { it.second.width > 0 && it.second.height > 0 }?.second
            val targetW = baseInfo?.width ?: 1280
            val targetH = baseInfo?.height ?: 720
            val out = File(dir, "merged.mp4")

            // Always normalize via filter_complex concat because -f concat -c copy silently produces
            // unplayable MP4 boundaries when SPS/PPS/timebase/audio differ (stops after clip 1 on Android).
            val encodeArgs = buildConcatFilterComplexArgs(
                inputs = inputs,
                outFile = out,
                targetW = targetW,
                targetH = targetH
            )
            ffmpegRunner.runWithProgress(encodeArgs, totalDur.coerceAtLeast(1.0), isCancelled) { pct, _, _ -> onProgress(pct) }
            if (!out.exists() || out.length() == 0L) throw IOException("Không ghép được video")
            return saver.saveStudioVideo(out, "${firstName}_ghep")
        } finally {
            dir.deleteRecursively()
        }
    }

    fun videoToGif(
        context: Context,
        uri: Uri,
        startSec: Double?,
        endSec: Double?,
        fps: Int,
        widthPx: Int,
        ffmpegRunner: FfmpegRunner,
        saver: MediaStoreSaver,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): SaveResult {
        val dir = File(context.cacheDir, "dt_gif_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val (input, info) = copyUriToTemp(context, uri, dir, "in")
            val palette = File(dir, "palette.png")
            val out = File(dir, "out.gif")

            val trimArgs = mutableListOf<String>()
            if (startSec != null && startSec > 0.0) {
                trimArgs.add("-ss")
                trimArgs.add(String.format(Locale.US, "%.2f", startSec))
            }
            trimArgs.add("-i")
            trimArgs.add(input.absolutePath)
            if (endSec != null) {
                val dur = endSec - (startSec ?: 0.0)
                if (dur > 0.2) {
                    trimArgs.add("-t")
                    trimArgs.add(String.format(Locale.US, "%.2f", dur))
                }
            }
            val effDur = if (startSec != null && endSec != null && endSec > startSec) {
                endSec - startSec
            } else {
                info.durationSec.coerceAtLeast(1.0)
            }

            // Pass 1: palettegen
            val pass1 = mutableListOf("-y").apply {
                addAll(trimArgs)
                add("-vf")
                add("fps=$fps,scale=$widthPx:-1:flags=lanczos,palettegen=stats_mode=diff")
                add(palette.absolutePath)
            }
            ffmpegRunner.runWithProgress(pass1, effDur, isCancelled) { pct, _, _ -> onProgress(pct * 0.45f) }

            // Pass 2: paletteuse
            val pass2 = mutableListOf("-y").apply {
                addAll(trimArgs)
                add("-i")
                add(palette.absolutePath)
                add("-lavfi")
                add("fps=$fps,scale=$widthPx:-1:flags=lanczos[x];[x][1:v]paletteuse=dither=bayer:bayer_scale=5")
                add(out.absolutePath)
            }
            ffmpegRunner.runWithProgress(pass2, effDur, isCancelled) { pct, _, _ -> onProgress(45f + pct * 0.55f) }

            if (!out.exists() || out.length() == 0L) throw IOException("Không tạo được ảnh GIF")
            return saver.saveStudioImage(out, "${info.name.substringBeforeLast('.')}_gif", "gif", "image/gif")
        } finally {
            dir.deleteRecursively()
        }
    }
}
