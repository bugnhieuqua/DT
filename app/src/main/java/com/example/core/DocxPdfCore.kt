package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

sealed interface DocxBlock {
    data class Paragraph(
        val text: String,
        val isHeading: Boolean = false,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val isBullet: Boolean = false,
        val alignCenter: Boolean = false
    ) : DocxBlock

    data class Table(val rows: List<List<String>>) : DocxBlock

    data class Image(val jpegBytes: ByteArray, val widthPx: Int = 0, val heightPx: Int = 0) : DocxBlock
}

/**
 * Lightweight offline DOCX <-> PDF converter (+0 MB extra dependencies).
 * shortcut: basic text/headings/bold/italic/bullets/tables/images only; complex Word headers, footnotes, or multi-column layouts may shift slightly.
 */
object DocxPdfCore {

    const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private val pdfBoxReady = AtomicBoolean(false)

    private fun ensurePdfBox(context: Context) {
        if (pdfBoxReady.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    fun docxToPdf(
        context: Context,
        uri: Uri,
        outputBaseName: String,
        saver: MediaStoreSaver
    ): SaveResult {
        val blocks = context.contentResolver.openInputStream(uri)?.use { parseDocxStream(it) }
            ?: throw IOException("Không đọc được tệp DOCX")
        if (blocks.isEmpty()) throw IOException("Tệp DOCX trống hoặc không đúng định dạng")
        val tmp = File(context.cacheDir, "dt_d2p_${System.currentTimeMillis()}.pdf")
        try {
            renderBlocksToPdf(blocks, tmp)
            return saver.saveStudioDocument(tmp, outputBaseName.ifBlank { "DT_DOCX" }, "pdf", "application/pdf")
        } finally {
            tmp.delete()
        }
    }

    fun pdfToDocx(
        context: Context,
        uri: Uri,
        outputBaseName: String,
        saver: MediaStoreSaver,
        onProgress: (Float) -> Unit = {}
    ): SaveResult {
        ensurePdfBox(context)
        val tmp = File(context.cacheDir, "dt_p2d_${System.currentTimeMillis()}.docx")
        try {
            val blocks = mutableListOf<DocxBlock>()
            context.contentResolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { doc ->
                    val total = doc.numberOfPages.coerceAtLeast(1)
                    val stripper = PDFTextStripper()
                    for (p in 1..total) {
                        stripper.startPage = p
                        stripper.endPage = p
                        val raw = stripper.getText(doc).orEmpty()
                        raw.split(Regex("\\r?\\n\\s*\\r?\\n")).forEach { chunk ->
                            val clean = chunk.replace(Regex("[ \\t]*\\r?\\n[ \\t]*"), " ").trim()
                            if (clean.isNotEmpty()) {
                                val heading = clean.length in 3..80 && clean == clean.uppercase() && clean.any { it.isLetter() }
                                blocks.add(DocxBlock.Paragraph(text = clean, isHeading = heading))
                            }
                        }
                        // Extract embedded raster images on this page (cap count to avoid huge memory)
                        val resources = doc.getPage(p - 1).resources
                        if (resources != null && blocks.count { it is DocxBlock.Image } < 24) {
                            for (name in resources.xObjectNames) {
                                val xObj = runCatching { resources.getXObject(name) }.getOrNull()
                                if (xObj is PDImageXObject) {
                                    val bmp = runCatching { xObj.image }.getOrNull() ?: continue
                                    try {
                                        val bytes = bitmapToJpegBytes(bmp, maxWidth = 1280)
                                        blocks.add(DocxBlock.Image(bytes, bmp.width, bmp.height))
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                            }
                        }
                        onProgress((p.toFloat() / total.toFloat()) * 100f)
                    }
                }
            } ?: throw IOException("Không đọc được tệp PDF")

            if (blocks.isEmpty()) {
                throw IOException("PDF không chứa văn bản trích xuất được (có thể là bản scan ảnh)")
            }
            writeDocxZip(blocks, tmp)
            return saver.saveStudioDocument(tmp, outputBaseName.ifBlank { "DT_PDF" }, "docx", DOCX_MIME)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Parses a .docx ZIP stream into ordered blocks (paragraphs, tables, embedded images).
     */
    fun parseDocxStream(inputStream: InputStream): List<DocxBlock> {
        var docXml: ByteArray? = null
        var relsXml: ByteArray? = null
        val mediaMap = HashMap<String, ByteArray>()

        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/')
                    when {
                        name == "word/document.xml" -> docXml = zis.readBytes()
                        name == "word/_rels/document.xml.rels" -> relsXml = zis.readBytes()
                        name.startsWith("word/media/") -> mediaMap[name] = zis.readBytes()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val xmlBytes = docXml ?: throw IOException("Thiếu word/document.xml trong tệp DOCX")
        val rIdToTarget = relsXml?.let(::parseRelsXml) ?: emptyMap()
        return parseDocumentXml(xmlBytes, rIdToTarget, mediaMap)
    }

    private fun parseRelsXml(bytes: ByteArray): Map<String, String> {
        val map = HashMap<String, String>()
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")?.replace('\\', '/')
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    val normalized = when {
                        target.startsWith("/") -> target.trimStart('/')
                        target.startsWith("word/") -> target
                        else -> "word/$target"
                    }
                    map[id] = normalized
                }
            }
            ev = parser.next()
        }
        return map
    }

    private fun parseDocumentXml(
        bytes: ByteArray,
        rIdToTarget: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): List<DocxBlock> {
        val blocks = mutableListOf<DocxBlock>()
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
        parser.setInput(bytes.inputStream(), "UTF-8")

        var inTable = false
        var currentRows = mutableListOf<MutableList<String>>()
        var currentRow: MutableList<String>? = null
        var currentCellBuf: StringBuilder? = null

        var inParagraph = false
        var paraBuf = StringBuilder()
        var isHeading = false
        var isBold = false
        var isItalic = false
        var isBullet = false
        var alignCenter = false
        var inRunText = false

        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name?.substringAfter(':').orEmpty()
            when (ev) {
                XmlPullParser.START_TAG -> when (tag) {
                    "tbl" -> {
                        inTable = true
                        currentRows = mutableListOf()
                    }
                    "tr" -> if (inTable) {
                        currentRow = mutableListOf()
                    }
                    "tc" -> if (inTable) {
                        currentCellBuf = StringBuilder()
                    }
                    "p" -> if (!inTable) {
                        inParagraph = true
                        paraBuf = StringBuilder()
                        isHeading = false
                        isBold = false
                        isItalic = false
                        isBullet = false
                        alignCenter = false
                    }
                    "pStyle" -> if (inParagraph) {
                        val valAttr = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val").orEmpty()
                        if (valAttr.startsWith("Heading", ignoreCase = true) || valAttr.equals("Title", ignoreCase = true)) {
                            isHeading = true
                        }
                    }
                    "numPr" -> if (inParagraph) isBullet = true
                    "jc" -> if (inParagraph) {
                        val jc = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val").orEmpty()
                        if (jc.equals("center", ignoreCase = true)) alignCenter = true
                    }
                    "b" -> if (inParagraph) isBold = true
                    "i" -> if (inParagraph) isItalic = true
                    "t" -> inRunText = true
                    "tab" -> if (inTable) currentCellBuf?.append("  ") else if (inParagraph) paraBuf.append("  ")
                    "br" -> if (inTable) currentCellBuf?.append("\n") else if (inParagraph) paraBuf.append("\n")
                    "blip" -> if (!inTable) {
                        val rId = parser.getAttributeValue(null, "r:embed")
                            ?: parser.getAttributeValue(null, "embed")
                        val target = rId?.let { rIdToTarget[it] }
                        val imgBytes = target?.let { mediaMap[it] }
                        if (imgBytes != null && imgBytes.isNotEmpty()) {
                            blocks.add(DocxBlock.Image(imgBytes))
                        }
                    }
                }
                XmlPullParser.TEXT -> if (inRunText) {
                    val txt = parser.text.orEmpty()
                    if (inTable) currentCellBuf?.append(txt) else if (inParagraph) paraBuf.append(txt)
                }
                XmlPullParser.END_TAG -> when (tag) {
                    "t" -> inRunText = false
                    "p" -> if (inTable) {
                        if (currentCellBuf != null && currentCellBuf.isNotEmpty()) {
                            currentCellBuf.append("\n")
                        }
                    } else if (inParagraph) {
                        val text = paraBuf.toString().trim()
                        if (text.isNotEmpty()) {
                            blocks.add(
                                DocxBlock.Paragraph(
                                    text = text,
                                    isHeading = isHeading,
                                    isBold = isBold,
                                    isItalic = isItalic,
                                    isBullet = isBullet,
                                    alignCenter = alignCenter
                                )
                            )
                        }
                        inParagraph = false
                    }
                    "tc" -> if (inTable && currentCellBuf != null) {
                        currentRow?.add(currentCellBuf.toString().trim())
                        currentCellBuf = null
                    }
                    "tr" -> if (inTable && currentRow != null) {
                        if (currentRow.any { it.isNotBlank() }) currentRows.add(currentRow)
                        currentRow = null
                    }
                    "tbl" -> if (inTable) {
                        if (currentRows.isNotEmpty()) blocks.add(DocxBlock.Table(currentRows))
                        inTable = false
                    }
                }
            }
            ev = parser.next()
        }
        return blocks
    }

    /**
     * Renders structured blocks into a paginated A4 PDF using Android PdfDocument + StaticLayout.
     */
    fun renderBlocksToPdf(blocks: List<DocxBlock>, outFile: File): File {
        val pageW = 1190
        val pageH = 1684
        val marginX = 88f
        val marginTop = 88f
        val marginBottom = 88f
        val contentW = (pageW - marginX * 2).toInt()

        val doc = PdfDocument()
        try {
            var pageNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            var canvas: Canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            var y = marginTop

            fun nextPage() {
                doc.finishPage(page)
                pageNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                y = marginTop
            }

            val borderPaint = Paint().apply {
                color = Color.LTGRAY
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }

            for (block in blocks) {
                when (block) {
                    is DocxBlock.Paragraph -> {
                        val size = if (block.isHeading) 32f else 23f
                        val style = when {
                            block.isHeading || (block.isBold && !block.isItalic) -> Typeface.BOLD
                            block.isItalic && !block.isBold -> Typeface.ITALIC
                            block.isBold && block.isItalic -> Typeface.BOLD_ITALIC
                            else -> Typeface.NORMAL
                        }
                        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.BLACK
                            textSize = size
                            typeface = Typeface.create(Typeface.SERIF, style)
                        }
                        val display = if (block.isBullet) "• ${block.text}" else block.text
                        val align = if (block.alignCenter) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                        val layout = StaticLayout.Builder.obtain(display, 0, display.length, paint, contentW)
                            .setAlignment(align)
                            .setLineSpacing(6f, 1.15f)
                            .build()
                        if (y + layout.height > pageH - marginBottom && y > marginTop + 10f) {
                            nextPage()
                        }
                        canvas.save()
                        canvas.translate(marginX, y)
                        layout.draw(canvas)
                        canvas.restore()
                        y += layout.height + if (block.isHeading) 18f else 12f
                    }
                    is DocxBlock.Table -> {
                        val cols = block.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: continue
                        val cellW = contentW / cols
                        val cellPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.BLACK
                            textSize = 20f
                            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                        }
                        for (row in block.rows) {
                            val layouts = (0 until cols).map { c ->
                                val cellText = row.getOrNull(c).orEmpty()
                                StaticLayout.Builder.obtain(cellText, 0, cellText.length, cellPaint, (cellW - 16).coerceAtLeast(40))
                                    .build()
                            }
                            val rowH = (layouts.maxOfOrNull { it.height } ?: 24) + 18f
                            if (y + rowH > pageH - marginBottom && y > marginTop + 10f) nextPage()
                            layouts.forEachIndexed { c, lay ->
                                val left = marginX + c * cellW
                                canvas.drawRect(left, y, left + cellW, y + rowH, borderPaint)
                                canvas.save()
                                canvas.translate(left + 8f, y + 9f)
                                lay.draw(canvas)
                                canvas.restore()
                            }
                            y += rowH
                        }
                        y += 14f
                    }
                    is DocxBlock.Image -> {
                        val bmp = BitmapFactory.decodeByteArray(block.jpegBytes, 0, block.jpegBytes.size) ?: continue
                        try {
                            val maxH = (pageH - marginTop - marginBottom) * 0.72f
                            val scale = min(contentW.toFloat() / bmp.width, maxH / bmp.height).coerceAtMost(1f)
                            val drawW = (bmp.width * scale).roundToInt().coerceAtLeast(1)
                            val drawH = (bmp.height * scale).roundToInt().coerceAtLeast(1)
                            if (y + drawH > pageH - marginBottom && y > marginTop + 10f) nextPage()
                            val left = (marginX + (contentW - drawW) / 2f).roundToInt()
                            canvas.drawBitmap(bmp, null, Rect(left, y.roundToInt(), left + drawW, y.roundToInt() + drawH), null)
                            y += drawH + 16f
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
            doc.finishPage(page)
            FileOutputStream(outFile).use { out ->
                doc.writeTo(out)
                out.flush()
            }
            return outFile
        } finally {
            doc.close()
        }
    }

    /**
     * Writes a valid OOXML .docx ZIP file containing paragraphs and embedded JPEG images.
     */
    fun writeDocxZip(blocks: List<DocxBlock>, outFile: File): File {
        val bodyXml = StringBuilder()
        val relsXml = StringBuilder()
        val mediaEntries = mutableListOf<Pair<String, ByteArray>>()
        var imgCounter = 0

        for (block in blocks) {
            when (block) {
                is DocxBlock.Paragraph -> {
                    val escaped = xmlEscape(block.text)
                    val pPr = if (block.isHeading) "<w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr>" else ""
                    val rPr = if (block.isHeading || block.isBold) "<w:rPr><w:b/></w:rPr>" else ""
                    bodyXml.append("<w:p>$pPr<w:r>$rPr<w:t xml:space=\"preserve\">$escaped</w:t></w:r></w:p>")
                }
                is DocxBlock.Table -> {
                    bodyXml.append("<w:tbl>")
                    for (row in block.rows) {
                        bodyXml.append("<w:tr>")
                        for (cell in row) {
                            bodyXml.append("<w:tc><w:p><w:r><w:t xml:space=\"preserve\">${xmlEscape(cell)}</w:t></w:r></w:p></w:tc>")
                        }
                        bodyXml.append("</w:tr>")
                    }
                    bodyXml.append("</w:tbl>")
                }
                is DocxBlock.Image -> {
                    imgCounter++
                    val rId = "rIdImg$imgCounter"
                    val fileName = "img_$imgCounter.jpg"
                    mediaEntries.add("word/media/$fileName" to block.jpegBytes)
                    relsXml.append(
                        "<Relationship Id=\"$rId\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$fileName\"/>"
                    )
                    // 5.5 inches wide scaled proportionally in EMUs (1 inch = 914400 EMU)
                    val cx = 5_029_200L
                    val ratio = if (block.widthPx > 0 && block.heightPx > 0) block.heightPx.toDouble() / block.widthPx else 0.65
                    val cy = (cx * ratio).toLong().coerceAtLeast(450_000L)
                    bodyXml.append(
                        "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
                            "<wp:extent cx=\"$cx\" cy=\"$cy\"/>" +
                            "<wp:docPr id=\"$imgCounter\" name=\"Picture $imgCounter\"/>" +
                            "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">" +
                            "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                            "<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                            "<pic:nvPicPr><pic:cNvPr id=\"$imgCounter\" name=\"$fileName\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                            "<pic:blipFill><a:blip r:embed=\"$rId\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
                            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
                            "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
                            "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
                    )
                }
            }
        }

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="jpg" ContentType="image/jpeg"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  $relsXml
</Relationships>"""

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
  xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">
  <w:body>$bodyXml<w:sectPr/></w:body>
</w:document>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            fun putText(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            putText("[Content_Types].xml", contentTypes)
            putText("_rels/.rels", rootRels)
            putText("word/_rels/document.xml.rels", docRels)
            putText("word/document.xml", documentXml)
            for ((path, bytes) in mediaEntries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return outFile
    }

    private fun bitmapToJpegBytes(bitmap: Bitmap, maxWidth: Int): ByteArray {
        val scaled = if (bitmap.width > maxWidth) {
            val h = max(1, (bitmap.height.toFloat() * maxWidth / bitmap.width).roundToInt())
            Bitmap.createScaledBitmap(bitmap, maxWidth, h, true)
        } else {
            bitmap
        }
        return try {
            ByteArrayOutputStream().use { bos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                bos.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun xmlEscape(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
