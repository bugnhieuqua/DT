package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CompressMode(val label: String) {
    CRF("Mức nhanh"),
    TARGET_MB("Dung lượng MB")
}

enum class CompressPreset(
    val label: String,
    val crfH264: Int,
    val crfH265: Int,
    val ffmpegPresetH264: String,
    val ffmpegPresetH265: String,
    val audioKbps: Int,
    val ratioLo: Double,
    val ratioHi: Double
) {
    SHARP("Giữ nét", 22, 25, "faster", "faster", 128, 0.36, 0.56),
    BALANCED("Cân bằng", 24, 27, "veryfast", "veryfast", 128, 0.22, 0.38),
    SMALL("Nhẹ tối đa", 27, 30, "fast", "veryfast", 96, 0.13, 0.24)
}

enum class CompressResolution(val label: String, val maxShortAxis: Int?) {
    KEEP("Giữ nguyên", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480)
}

enum class CompressCodec(val label: String) {
    H264("H.264"),
    H265("H.265")
}

enum class AdviceLevel {
    GOOD,
    INFO,
    WARN,
    DANGER
}

data class VideoProbeInfo(
    val name: String,
    val sizeBytes: Long,
    val durationSec: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    val vcodec: String = "",
    val hasAudio: Boolean = true
) {
    fun shortAxis(): Int {
        return if (width > 0 && height > 0) min(width, height) else max(width, height)
    }

    fun resolutionLabel(): String {
        return if (width > 0 && height > 0) "${width}x${height}" else "Không rõ"
    }
}

data class CompressOptions(
    val mode: CompressMode = CompressMode.CRF,
    val preset: CompressPreset = CompressPreset.BALANCED,
    val targetMb: Double = 25.0,
    val resolution: CompressResolution = CompressResolution.KEEP,
    val codec: CompressCodec = CompressCodec.H264,
    val mute: Boolean = false,
    val trimEnabled: Boolean = false,
    val trimStartSec: Double? = null,
    val trimEndSec: Double? = null
)

data class CompressionAdvice(
    val level: AdviceLevel,
    val badge: String,
    val message: String,
    val estimateText: String = "",
    val suggestedMode: CompressMode? = null,
    val suggestedPreset: CompressPreset? = null,
    val suggestedMb: Int? = null,
    val suggestedResolution: CompressResolution? = null,
    val suggestedCodec: CompressCodec? = null
) {
    val hasSuggestion: Boolean
        get() = suggestedMode != null || suggestedPreset != null || suggestedMb != null ||
            suggestedResolution != null || suggestedCodec != null
}

/**
 * Port of VideoDT v2's smart compression advisor (`analyze_compression` in videodt.py).
 */
object VideoAdvisor {

    private data class RefBitrate(val minKbps: Int, val balLoKbps: Int, val balHiKbps: Int)

    private val refBitrates = mapOf(
        "1080p" to RefBitrate(1600, 2800, 4000),
        "720p" to RefBitrate(900, 1500, 2200),
        "480p" to RefBitrate(450, 800, 1200)
    )

    private val durationRegex = Regex("""Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)""")
    private val videoStreamRegex = Regex("""Stream #.*Video:\s*([a-zA-Z0-9_]+).*?(\d{2,5})x(\d{2,5})""")
    private val audioStreamRegex = Regex("""Stream #.*Audio:""")

    fun parseFfmpegProbeOutput(output: String, name: String, sizeBytes: Long): VideoProbeInfo {
        var durationSec = 0.0
        durationRegex.find(output)?.let { m ->
            val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
            val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
            val s = m.groupValues[3].toDoubleOrNull() ?: 0.0
            durationSec = h * 3600.0 + min * 60.0 + s
        }
        var width = 0
        var height = 0
        var vcodec = ""
        videoStreamRegex.find(output)?.let { m ->
            vcodec = m.groupValues[1].lowercase(Locale.US)
            width = m.groupValues[2].toIntOrNull() ?: 0
            height = m.groupValues[3].toIntOrNull() ?: 0
        }
        val hasAudio = audioStreamRegex.containsMatchIn(output)
        return VideoProbeInfo(
            name = name,
            sizeBytes = sizeBytes,
            durationSec = durationSec,
            width = width,
            height = height,
            vcodec = vcodec,
            hasAudio = hasAudio
        )
    }

    fun effectiveDuration(info: VideoProbeInfo, opts: CompressOptions): Double {
        val dur = info.durationSec
        if (!opts.trimEnabled || (opts.trimStartSec == null && opts.trimEndSec == null)) {
            return dur
        }
        val start = opts.trimStartSec ?: 0.0
        val end = opts.trimEndSec ?: if (dur > 0.0) dur else start
        if (end > start) {
            return if (dur > start) min(end - start, dur - start) else (end - start)
        }
        return dur
    }

    fun targetHeightBucket(info: VideoProbeInfo, resolution: CompressResolution): String {
        val short = info.shortAxis()
        if (resolution == CompressResolution.P480 || (short in 1..540 && resolution == CompressResolution.KEEP)) {
            return "480p"
        }
        if (resolution == CompressResolution.P720 || (short in 1..820 && resolution == CompressResolution.KEEP)) {
            return "720p"
        }
        if (short in 1..540) return "480p"
        if (short in 1..820) return "720p"
        return "1080p"
    }

    fun estimateOutputRangeBytes(info: VideoProbeInfo, opts: CompressOptions): Pair<Double, Double> {
        if (info.sizeBytes <= 0L) return 0.0 to 0.0
        val effDur = effectiveDuration(info, opts)
        val trimRatio = if (info.durationSec > 0.0 && effDur > 0.0) {
            (effDur / info.durationSec).coerceIn(0.02, 1.0)
        } else {
            1.0
        }
        val audioKbps = if (opts.mute || !info.hasAudio) 0 else opts.preset.audioKbps

        if (opts.mode == CompressMode.TARGET_MB) {
            val targetB = opts.targetMb * 1024.0 * 1024.0
            val capped = if (info.durationSec > 0.0) min(targetB, info.sizeBytes * trimRatio) else targetB
            return (capped * 0.92) to (capped * 1.02)
        }

        val resFactor = when {
            info.height > 0 && opts.resolution == CompressResolution.P1080 && info.shortAxis() > 1080 -> 0.65
            info.height > 0 && opts.resolution == CompressResolution.P720 && info.shortAxis() > 720 -> 0.50
            info.height > 0 && opts.resolution == CompressResolution.P480 && info.shortAxis() > 480 -> 0.30
            else -> 1.0
        }
        val codecFactor = if (opts.codec == CompressCodec.H265) 0.74 else 1.0
        val baseBytes = info.sizeBytes * trimRatio

        if (effDur > 1.0) {
            val bucket = targetHeightBucket(info, opts.resolution)
            val ref = refBitrates.getValue(bucket)
            val mult = when (opts.preset) {
                CompressPreset.SHARP -> 1.3
                CompressPreset.BALANCED -> 0.95
                CompressPreset.SMALL -> 0.62
            }
            val savedAudioB = if (opts.mute && info.hasAudio) {
                opts.preset.audioKbps * effDur * 1000.0 / 8.0
            } else {
                0.0
            }
            val estLo = ((ref.balLoKbps * codecFactor * mult) + audioKbps) * effDur * 1000.0 / 8.0
            val estHi = ((ref.balHiKbps * codecFactor * mult) + audioKbps) * effDur * 1000.0 / 8.0
            val ratioLo = max(0.0, baseBytes * opts.preset.ratioLo * resFactor * codecFactor - savedAudioB)
            val ratioHi = max(0.0, baseBytes * opts.preset.ratioHi * resFactor * codecFactor - savedAudioB)
            val lo = min(baseBytes * 0.98, max(estLo * 0.55, min(estLo, ratioLo)))
            val hi = min(baseBytes * 0.99, max(lo * 1.15, min(estHi, ratioHi)))
            return lo to hi
        }

        val lo = baseBytes * opts.preset.ratioLo * resFactor * codecFactor
        val hi = baseBytes * opts.preset.ratioHi * resFactor * codecFactor
        return lo to max(lo * 1.15, hi)
    }

    fun analyzeCompression(infos: List<VideoProbeInfo>, opts: CompressOptions): CompressionAdvice {
        if (infos.isEmpty()) {
            return CompressionAdvice(
                level = AdviceLevel.INFO,
                badge = "Sẵn sàng",
                message = "Chọn video để nhận gợi ý nén chống vỡ hình."
            )
        }

        val totalOrig = infos.sumOf { it.sizeBytes }
        var loSum = 0.0
        var hiSum = 0.0
        for (info in infos) {
            val (lo, hi) = estimateOutputRangeBytes(info, opts)
            loSum += lo
            hiSum += hi
        }
        val estText = if (abs(hiSum - loSum) < 0.8 * 1024 * 1024) {
            "Dự kiến ~${formatSize(loSum)}"
        } else {
            "Dự kiến ~${formatSize(loSum)} - ${formatSize(hiSum)}"
        }

        val ref = infos.maxBy { it.sizeBytes }
        val effDur = effectiveDuration(ref, opts)
        val codecMult = if (opts.codec == CompressCodec.H265) 0.72 else 1.0
        val audioKbps = if (opts.mute || !ref.hasAudio) 0 else opts.preset.audioKbps
        val bucket = targetHeightBucket(ref, opts.resolution)
        val refBr = refBitrates.getValue(bucket)
        val minEff = refBr.minKbps * codecMult

        // 1. Target MB too low -> pixelation risk
        if (opts.mode == CompressMode.TARGET_MB && effDur > 1.0) {
            val targetVKbps = (opts.targetMb * 0.975 * 8192.0) / effDur - audioKbps
            val safeMb = max(2, (((refBr.balLoKbps * codecMult + audioKbps) * effDur) / (0.975 * 8192.0)).roundToInt())
            val targetStr = formatCompactNumber(opts.targetMb)
            if (targetVKbps < minEff * 0.55) {
                val recRes = when (bucket) {
                    "1080p" -> CompressResolution.P720
                    "720p" -> CompressResolution.P480
                    else -> opts.resolution
                }
                val recBucket = recRes.label.takeIf { it in refBitrates } ?: bucket
                val altMb = max(
                    2,
                    (((refBitrates.getValue(recBucket).balLoKbps * codecMult + audioKbps) * effDur) / (0.975 * 8192.0)).roundToInt()
                )
                return CompressionAdvice(
                    level = AdviceLevel.DANGER,
                    badge = "Nguy cơ vỡ hình",
                    message = "$targetStr MB quá thấp (${max(0, targetVKbps.toInt())} kbps cho $bucket). Gợi ý ~$safeMb MB hoặc hạ ${recRes.label} (~$altMb MB).",
                    estimateText = estText,
                    suggestedMode = CompressMode.TARGET_MB,
                    suggestedMb = safeMb,
                    suggestedResolution = opts.resolution,
                    suggestedCodec = opts.codec
                )
            }
            if (targetVKbps < minEff) {
                return CompressionAdvice(
                    level = AdviceLevel.WARN,
                    badge = "Hơi giảm nét",
                    message = "$targetStr MB hơi ép cho $bucket. Nên tăng lên ~$safeMb MB để giữ chi tiết rõ.",
                    estimateText = estText,
                    suggestedMode = CompressMode.TARGET_MB,
                    suggestedMb = safeMb,
                    suggestedResolution = opts.resolution,
                    suggestedCodec = opts.codec
                )
            }
            if (targetVKbps >= refBr.balHiKbps * codecMult) {
                return CompressionAdvice(
                    level = AdviceLevel.GOOD,
                    badge = "Rất nét",
                    message = "Dung lượng dư dả, video giữ chi tiết rất tốt.",
                    estimateText = estText
                )
            }
            return CompressionAdvice(
                level = AdviceLevel.INFO,
                badge = "Cân bằng",
                message = "Tỷ lệ tối ưu cho $bucket (${opts.codec.label}).",
                estimateText = estText
            )
        }

        // 2. Source video already lightweight
        if (ref.durationSec > 1.0 && totalOrig > 0L) {
            val origKbps = (ref.sizeBytes * 8.0) / (ref.durationSec * 1000.0)
            if (origKbps < minEff * 0.9) {
                return CompressionAdvice(
                    level = AdviceLevel.WARN,
                    badge = "Đã nhẹ sẵn",
                    message = "Video gốc đã nén thấp (~${origKbps.roundToInt()} kbps). Nén thêm dễ giảm nét mà ít giảm MB.",
                    estimateText = estText,
                    suggestedMode = CompressMode.CRF,
                    suggestedPreset = CompressPreset.SHARP,
                    suggestedResolution = CompressResolution.KEEP,
                    suggestedCodec = opts.codec
                )
            }
            if (opts.mode == CompressMode.CRF && opts.preset == CompressPreset.SHARP && origKbps > 5000.0) {
                return CompressionAdvice(
                    level = AdviceLevel.INFO,
                    badge = "Rất nét",
                    message = "Video gốc nặng - dùng 'Cân bằng' giúp giảm thêm ~30% mà mắt khó phân biệt.",
                    estimateText = estText,
                    suggestedMode = CompressMode.CRF,
                    suggestedPreset = CompressPreset.BALANCED,
                    suggestedResolution = opts.resolution,
                    suggestedCodec = opts.codec
                )
            }
        }

        val (level, badge) = when (opts.preset) {
            CompressPreset.SHARP -> AdviceLevel.GOOD to "Rất nét"
            CompressPreset.BALANCED -> AdviceLevel.INFO to "Cân bằng"
            CompressPreset.SMALL -> AdviceLevel.WARN to "Nhẹ ưu tiên"
        }
        val msg = if (totalOrig > 0L) {
            val pctLo = max(0, ((1.0 - hiSum / totalOrig) * 100.0).toInt())
            val pctHi = max(0, ((1.0 - loSum / totalOrig) * 100.0).toInt())
            "Ước tính giảm ~$pctLo-$pctHi% dung lượng."
        } else {
            "Cấu hình sẵn sàng."
        }
        return CompressionAdvice(level = level, badge = badge, message = msg, estimateText = estText)
    }

    fun applySuggestion(current: CompressOptions, advice: CompressionAdvice): CompressOptions {
        return current.copy(
            mode = advice.suggestedMode ?: current.mode,
            preset = advice.suggestedPreset ?: current.preset,
            targetMb = advice.suggestedMb?.toDouble() ?: current.targetMb,
            resolution = advice.suggestedResolution ?: current.resolution,
            codec = advice.suggestedCodec ?: current.codec
        )
    }

    fun computeTargetVideoBitrateKbps(targetMb: Double, durationSec: Double, audioKbps: Int): Int {
        require(durationSec > 0.1 && targetMb > 0.1) {
            "Không xác định được thời lượng video hoặc dung lượng mục tiêu không hợp lệ."
        }
        val totalKbps = (targetMb * 0.975 * 8192.0) / durationSec
        return max(120, (totalKbps - audioKbps).toInt())
    }

    fun buildScaleFilter(resolution: CompressResolution): String? {
        val target = resolution.maxShortAxis ?: return null
        return "scale='if(gte(iw,ih),-2,min($target,iw))':'if(gte(iw,ih),min($target,ih),-2)'"
    }

    fun formatSize(bytes: Double): String {
        val safe = max(0.0, bytes)
        return when {
            safe >= 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024.0 -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "${safe.toLong()} B"
        }
    }

    private fun formatCompactNumber(v: Double): String {
        val r = v.roundToInt()
        return if (abs(v - r) < 0.05) r.toString() else String.format(Locale.US, "%.1f", v)
    }
}
