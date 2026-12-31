package com.example.core

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared runner for the FFmpeg binary bundled inside youtubedl-android-ffmpeg (+0 MB APK).
 * Supports simple execution, metadata probing, real-time progress parsing, and instant cancellation.
 */
class FfmpegRunner(private val context: Context) {

    private val activeProcess = AtomicReference<Process?>(null)

    fun locateBinary(): File? {
        val candidates = listOf(
            File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() }?.apply { setExecutable(true) }
    }

    private fun buildProcess(args: List<String>, redirectErrorStream: Boolean = true): ProcessBuilder {
        val binary = locateBinary()
            ?: throw IOException("Không tìm thấy lõi FFmpeg đã giải nén")
        val cmd = ArrayList<String>(args.size + 1).apply {
            add(binary.absolutePath)
            addAll(args)
        }
        return ProcessBuilder(cmd).redirectErrorStream(redirectErrorStream).apply {
            val libDirs = listOfNotNull(
                File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
                    .takeIf { it.exists() }?.absolutePath,
                File(context.noBackupFilesDir, "youtubedl-android/packages/python/usr/lib")
                    .takeIf { it.exists() }?.absolutePath,
                context.applicationInfo.nativeLibraryDir
            )
            if (libDirs.isNotEmpty()) {
                environment()["LD_LIBRARY_PATH"] = libDirs.joinToString(":")
            }
        }
    }

    fun runSimple(args: List<String>) {
        val process = buildProcess(args, redirectErrorStream = true).start()
        activeProcess.set(process)
        try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                val tail = output.takeLast(240).trim()
                throw IOException("FFmpeg kết thúc với mã lỗi $exitCode${if (tail.isNotEmpty()) ": $tail" else ""}")
            }
        } finally {
            activeProcess.compareAndSet(process, null)
        }
    }

    fun probeOutput(inputFile: File): String {
        val process = buildProcess(
            listOf("-hide_banner", "-nostdin", "-i", inputFile.absolutePath),
            redirectErrorStream = true
        ).start()
        return try {
            val text = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            text
        } catch (_: Exception) {
            ""
        } finally {
            try {
                process.destroyForcibly()
            } catch (_: Exception) {
            }
        }
    }

    fun runWithProgress(
        args: List<String>,
        durationSec: Double,
        isCancelled: () -> Boolean,
        onProgress: (percent: Float, speedText: String, etaText: String) -> Unit
    ) {
        val fullArgs = buildList {
            add("-hide_banner")
            add("-nostdin")
            add("-progress")
            add("pipe:1")
            add("-nostats")
            addAll(args)
        }
        val process = buildProcess(fullArgs, redirectErrorStream = true).start()
        activeProcess.set(process)
        val tailLines = ArrayDeque<String>(24)
        var currentSpeed = ""
        var speedFactor = 0.0
        try {
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    if (isCancelled()) {
                        process.destroyForcibly()
                        throw IOException("Đã hủy xử lý FFmpeg")
                    }
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    if (tailLines.size >= 24) tailLines.removeFirst()
                    tailLines.addLast(trimmed)

                    when {
                        trimmed.startsWith("speed=") -> {
                            val raw = trimmed.substringAfter("speed=").trim()
                            if (raw != "N/A") {
                                currentSpeed = raw
                                speedFactor = raw.removeSuffix("x").toDoubleOrNull() ?: 0.0
                            }
                        }
                        trimmed.startsWith("out_time_us=") || trimmed.startsWith("out_time_ms=") -> {
                            val us = trimmed.substringAfter("=").trim().toLongOrNull() ?: continue
                            if (us >= 0L && durationSec > 0.1) {
                                val outSec = us / 1_000_000.0
                                val pct = ((outSec / durationSec) * 100.0).toFloat().coerceIn(0f, 99.5f)
                                val eta = if (speedFactor > 0.05 && durationSec > outSec) {
                                    val remSec = ((durationSec - outSec) / speedFactor).toLong().coerceAtLeast(0L)
                                    UrlParser.formatSeconds(remSec)
                                } else {
                                    ""
                                }
                                onProgress(pct, currentSpeed, eta)
                            }
                        }
                        trimmed == "progress=end" -> {
                            onProgress(100f, currentSpeed, "00:00")
                        }
                    }
                }
            }
            val exitCode = process.waitFor()
            if (isCancelled()) {
                throw IOException("Đã hủy xử lý FFmpeg")
            }
            if (exitCode != 0) {
                val tail = tailLines.joinToString("\n").takeLast(240).trim()
                throw IOException("FFmpeg kết thúc với mã lỗi $exitCode${if (tail.isNotEmpty()) ": $tail" else ""}")
            }
        } finally {
            activeProcess.compareAndSet(process, null)
        }
    }

    fun cancel() {
        activeProcess.getAndSet(null)?.let { proc ->
            try {
                proc.destroyForcibly()
            } catch (_: Exception) {
            }
        }
    }
}
