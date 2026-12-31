package com.example.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure ZXing QR generator (1024x1024 PNG + optional center logo) and gallery image decoder.
 */
object QrCore {

    fun generateQrBitmap(
        content: String,
        sizePx: Int = 1024,
        centerLogo: Bitmap? = null
    ): Bitmap {
        val trimmed = content.trim()
        require(trimmed.isNotEmpty()) { "Nội dung QR không được để trống" }
        val safeSize = sizePx.coerceIn(256, 2048)

        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to if (centerLogo != null) ErrorCorrectionLevel.H else ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2
        )
        val matrix = QRCodeWriter().encode(trimmed, BarcodeFormat.QR_CODE, safeSize, safeSize, hints)
        val pixels = IntArray(safeSize * safeSize)
        for (y in 0 until safeSize) {
            val rowOffset = y * safeSize
            for (x in 0 until safeSize) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, safeSize, 0, 0, safeSize, safeSize)

        if (centerLogo != null) {
            val canvas = Canvas(bitmap)
            val logoBox = (safeSize * 0.21f).roundToInt()
            val pad = (safeSize * 0.022f).roundToInt()
            val bgSize = logoBox + pad * 2
            val bgLeft = (safeSize - bgSize) / 2f
            val bgTop = (safeSize - bgSize) / 2f
            val bgRect = RectF(bgLeft, bgTop, bgLeft + bgSize, bgTop + bgSize)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val corner = bgSize * 0.2f
            canvas.drawRoundRect(bgRect, corner, corner, bgPaint)

            val scaledLogo = Bitmap.createScaledBitmap(centerLogo, logoBox, logoBox, true)
            val logoLeft = (safeSize - logoBox) / 2f
            val logoTop = (safeSize - logoBox) / 2f
            canvas.drawBitmap(scaledLogo, logoLeft, logoTop, Paint(Paint.FILTER_BITMAP_FLAG))
            if (scaledLogo !== centerLogo) {
                scaledLogo.recycle()
            }
        }
        return bitmap
    }

    fun decodeQrBitmap(source: Bitmap): String? {
        val scaled = downscaleIfNeeded(source, maxDim = 1600)
        return try {
            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            val luminance = RGBLuminanceSource(w, h, pixels)
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
            val reader = MultiFormatReader()
            try {
                reader.decode(BinaryBitmap(HybridBinarizer(luminance)), hints).text
            } catch (_: Exception) {
                try {
                    reader.reset()
                    reader.decode(BinaryBitmap(GlobalHistogramBinarizer(luminance)), hints).text
                } catch (_: Exception) {
                    null
                }
            }
        } finally {
            if (scaled !== source) {
                scaled.recycle()
            }
        }
    }

    /**
     * Decodes a QR code directly from a CameraX Y-plane buffer with zero Bitmap allocation.
     */
    fun decodeQrFromYPlane(
        yData: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        rotationDegrees: Int = 0
    ): String? {
        if (width <= 0 || height <= 0 || yData.isEmpty()) return null
        val tight = if (rowStride == width) {
            yData
        } else {
            val out = ByteArray(width * height)
            for (row in 0 until height) {
                val srcOff = row * rowStride
                val copyLen = minOf(width, yData.size - srcOff)
                if (copyLen > 0) System.arraycopy(yData, srcOff, out, row * width, copyLen)
            }
            out
        }
        val (rotData, rotW, rotH) = when (rotationDegrees % 360) {
            90 -> rotateY90(tight, width, height)
            180 -> Triple(tight.reversedArray(), width, height)
            270 -> {
                val (r90, w90, h90) = rotateY90(tight, width, height)
                Triple(r90.reversedArray(), w90, h90)
            }
            else -> Triple(tight, width, height)
        }
        val source = PlanarYUVLuminanceSource(rotData, rotW, rotH, 0, 0, rotW, rotH, false)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
        )
        val reader = MultiFormatReader()
        return runCatching { reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text }
            .getOrElse {
                runCatching {
                    reader.reset()
                    reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text
                }.getOrNull()
            }
    }

    private fun rotateY90(src: ByteArray, width: Int, height: Int): Triple<ByteArray, Int, Int> {
        val dst = ByteArray(width * height)
        var i = 0
        for (x in 0 until width) {
            for (y in height - 1 downTo 0) {
                dst[i++] = src[y * width + x]
            }
        }
        return Triple(dst, height, width)
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val w = max(1, (bitmap.width * ratio).roundToInt())
        val h = max(1, (bitmap.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}
