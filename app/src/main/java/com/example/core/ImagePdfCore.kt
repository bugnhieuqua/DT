package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class TargetImageFormat(val label: String, val ext: String, val mimeType: String) {
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
    WEBP("WEBP", "webp", "image/webp")
}

data class ImageProcessResult(
    val sourceName: String,
    val originalBytes: Long,
    val outputBytes: Long,
    val saveResult: SaveResult
)

/**
 * Pure Android SDK image/PDF utilities (+0 MB) and PdfBox-Android merge/split.
 */
object ImagePdfCore {

    private val pdfBoxReady = AtomicBoolean(false)

    private fun ensurePdfBox(context: Context) {
        if (pdfBoxReady.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    /**
     * Parses 1-based page range specs like "1-3, 5, 8-10" into sorted, deduplicated 1-based page numbers
     * within 1..maxPage.
     */
    fun parsePageRanges(spec: String, maxPage: Int): List<Int> {
        if (maxPage <= 0) return emptyList()
        val result = linkedSetOf<Int>()
        val parts = spec.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        for (part in parts) {
            if ('-' in part) {
                val bounds = part.split('-', limit = 2)
                val start = bounds[0].trim().toIntOrNull() ?: continue
                val end = bounds[1].trim().toIntOrNull() ?: continue
                val lo = min(start, end).coerceIn(1, maxPage)
                val hi = max(start, end).coerceIn(1, maxPage)
                if (start <= maxPage && end >= 1) {
                    for (p in lo..hi) result.add(p)
                }
            } else {
                val single = part.toIntOrNull() ?: continue
                if (single in 1..maxPage) result.add(single)
            }
        }
        return result.toList()
    }

    fun compressBitmapToFile(
        bitmap: Bitmap,
        outFile: File,
        format: TargetImageFormat,
        quality: Int,
        maxDimensionPx: Int?
    ): File {
        val safeQuality = quality.coerceIn(10, 100)
        val scaled = if (maxDimensionPx != null && maxDimensionPx > 0 && max(bitmap.width, bitmap.height) > maxDimensionPx) {
            val ratio = maxDimensionPx.toFloat() / max(bitmap.width, bitmap.height).toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * ratio).roundToInt()),
                max(1, (bitmap.height * ratio).roundToInt()),
                true
            )
        } else {
            bitmap
        }
        try {
            val fmt = when (format) {
                TargetImageFormat.JPG -> Bitmap.CompressFormat.JPEG
                TargetImageFormat.PNG -> Bitmap.CompressFormat.PNG
                TargetImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            FileOutputStream(outFile).use { out ->
                if (!scaled.compress(fmt, safeQuality, out)) {
                    throw IOException("Không nén được ảnh")
                }
                out.flush()
            }
            return outFile
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    fun compressImageUri(
        context: Context,
        uri: Uri,
        sourceName: String,
        originalBytes: Long,
        format: TargetImageFormat,
        quality: Int,
        maxDimensionPx: Int?,
        saver: MediaStoreSaver
    ): ImageProcessResult {
        val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: throw IOException("Không đọc được ảnh $sourceName")
        val tmp = File(context.cacheDir, "dt_img_${System.currentTimeMillis()}.${format.ext}")
        try {
            compressBitmapToFile(bitmap, tmp, format, quality, maxDimensionPx)
            val saved = saver.saveStudioImage(tmp, "${sourceName.substringBeforeLast('.')}_dt", format.ext, format.mimeType)
            return ImageProcessResult(
                sourceName = sourceName,
                originalBytes = originalBytes,
                outputBytes = tmp.length(),
                saveResult = saved
            )
        } finally {
            bitmap.recycle()
            tmp.delete()
        }
    }

    fun bitmapsToPdfFile(bitmaps: List<Bitmap>, outFile: File): File {
        require(bitmaps.isNotEmpty()) { "Cần ít nhất 1 ảnh" }
        val doc = PdfDocument()
        try {
            // Standard A4 @ 72dpi -> 595 x 842 pt (scaled 2x = 1190 x 1684 for crisp rendering)
            val pageW = 1190
            val pageH = 1684
            val margin = 36
            val availW = pageW - margin * 2
            val availH = pageH - margin * 2

            bitmaps.forEachIndexed { idx, bmp ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas: Canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val scale = min(availW.toFloat() / bmp.width, availH.toFloat() / bmp.height)
                val drawW = (bmp.width * scale).roundToInt()
                val drawH = (bmp.height * scale).roundToInt()
                val left = (pageW - drawW) / 2
                val top = (pageH - drawH) / 2
                canvas.drawBitmap(bmp, null, Rect(left, top, left + drawW, top + drawH), null)
                doc.finishPage(page)
            }
            FileOutputStream(outFile).use { out ->
                doc.writeTo(out)
                out.flush()
            }
            return outFile
        } finally {
            doc.close()
        }
    }

    fun imagesToPdf(
        context: Context,
        uris: List<Uri>,
        outputBaseName: String,
        saver: MediaStoreSaver
    ): SaveResult {
        require(uris.isNotEmpty()) { "Chọn ít nhất 1 ảnh" }
        val tmp = File(context.cacheDir, "dt_imgpdf_${System.currentTimeMillis()}.pdf")
        val decoded = mutableListOf<Bitmap>()
        try {
            for (uri in uris) {
                val bmp = decodeBoundedBitmap(context, uri, maxDim = 2000)
                    ?: throw IOException("Không đọc được ảnh")
                decoded.add(bmp)
            }
            bitmapsToPdfFile(decoded, tmp)
            return saver.saveStudioDocument(tmp, outputBaseName.ifBlank { "DT_AnhPDF" })
        } finally {
            decoded.forEach { it.recycle() }
            tmp.delete()
        }
    }

    fun mergePdfs(
        context: Context,
        uris: List<Uri>,
        outputBaseName: String,
        saver: MediaStoreSaver
    ): SaveResult {
        require(uris.size >= 2) { "Chọn ít nhất 2 tệp PDF" }
        ensurePdfBox(context)
        val dir = File(context.cacheDir, "dt_pdfm_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val out = File(dir, "merged.pdf")
            val merger = PDFMergerUtility()
            merger.destinationFileName = out.absolutePath
            uris.forEachIndexed { idx, uri ->
                val f = File(dir, "in_$idx.pdf")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(f).use { output -> input.copyTo(output) }
                } ?: throw IOException("Không đọc được tệp PDF")
                merger.addSource(f)
            }
            merger.mergeDocuments(null)
            return saver.saveStudioDocument(out, outputBaseName.ifBlank { "DT_GopPDF" })
        } finally {
            dir.deleteRecursively()
        }
    }

    fun getPdfPageCount(context: Context, uri: Uri): Int {
        ensurePdfBox(context)
        return context.contentResolver.openInputStream(uri)?.use { input ->
            PDDocument.load(input).use { it.numberOfPages }
        } ?: 0
    }

    fun splitPdf(
        context: Context,
        uri: Uri,
        pageRangeSpec: String,
        outputBaseName: String,
        saver: MediaStoreSaver
    ): SaveResult {
        ensurePdfBox(context)
        val tmp = File(context.cacheDir, "dt_pdfs_${System.currentTimeMillis()}.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { sourceDoc ->
                    val pages = parsePageRanges(pageRangeSpec, sourceDoc.numberOfPages)
                    if (pages.isEmpty()) {
                        throw IOException("Khoảng trang không hợp lệ (1-${sourceDoc.numberOfPages})")
                    }
                    PDDocument().use { outDoc ->
                        for (p in pages) {
                            outDoc.importPage(sourceDoc.getPage(p - 1))
                        }
                        outDoc.save(tmp)
                    }
                }
            } ?: throw IOException("Không đọc được tệp PDF")
            return saver.saveStudioDocument(tmp, outputBaseName.ifBlank { "DT_TachPDF" })
        } finally {
            tmp.delete()
        }
    }

    private fun decodeBoundedBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (max(opts.outWidth / sample, opts.outHeight / sample) > maxDim * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }
}
