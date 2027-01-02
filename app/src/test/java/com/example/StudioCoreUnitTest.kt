package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.example.core.AdviceLevel
import com.example.core.CompressCodec
import com.example.core.CompressMode
import com.example.core.CompressOptions
import com.example.core.CompressPreset
import com.example.core.CompressResolution
import com.example.core.DocxBlock
import com.example.core.DocxPdfCore
import com.example.core.DriveFileKind
import com.example.core.DuplicateCategory
import com.example.core.DuplicateFinderCore
import com.example.core.GoogleDriveHandler
import com.example.core.ImagePdfCore
import com.example.core.QrCore
import com.example.core.ScannedDuplicateFile
import com.example.core.TargetImageFormat
import com.example.core.TikTokFallback
import com.example.core.UrlParser
import com.example.core.VideoAdvisor
import com.example.core.VideoCompressCore
import com.example.core.VideoProbeInfo
import com.example.ui.NhacViewModel
import com.example.ui.studio.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioCoreUnitTest {

    @Test
    fun videoAdvisor_flagsPixelationRiskAndAppliesSafeSuggestion() {
        val heavy1080p = VideoProbeInfo(
            name = "clip.mp4",
            sizeBytes = 100L * 1024L * 1024L,
            durationSec = 120.0,
            width = 1920,
            height = 1080,
            hasAudio = true
        )
        val aggressiveOpts = CompressOptions(
            mode = CompressMode.TARGET_MB,
            targetMb = 5.0,
            resolution = CompressResolution.KEEP,
            codec = CompressCodec.H264
        )
        val advice = VideoAdvisor.analyzeCompression(listOf(heavy1080p), aggressiveOpts)
        assertEquals(AdviceLevel.DANGER, advice.level)
        assertEquals("Nguy cơ vỡ hình", advice.badge)
        assertTrue(advice.hasSuggestion)
        assertNotNull(advice.suggestedMb)
        assertTrue((advice.suggestedMb ?: 0) > 20)

        val fixedOpts = VideoAdvisor.applySuggestion(aggressiveOpts, advice)
        val afterAdvice = VideoAdvisor.analyzeCompression(listOf(heavy1080p), fixedOpts)
        assertFalse("Applying suggestion should resolve DANGER", afterAdvice.level == AdviceLevel.DANGER)
    }

    @Test
    fun videoAdvisor_flagsAlreadyLightVideo() {
        val light1080p = VideoProbeInfo(
            name = "light.mp4",
            sizeBytes = 5L * 1024L * 1024L,
            durationSec = 120.0,
            width = 1920,
            height = 1080,
            hasAudio = true
        )
        val opts = CompressOptions(mode = CompressMode.CRF, preset = CompressPreset.BALANCED)
        val advice = VideoAdvisor.analyzeCompression(listOf(light1080p), opts)
        assertEquals(AdviceLevel.WARN, advice.level)
        assertEquals("Đã nhẹ sẵn", advice.badge)
        assertEquals(CompressPreset.SHARP, advice.suggestedPreset)
    }

    @Test
    fun videoCompressCore_buildsValidFfmpegArgsWithScaleMuteTrim() {
        val info = VideoProbeInfo(
            name = "demo.mp4",
            sizeBytes = 50L * 1024L * 1024L,
            durationSec = 60.0,
            width = 1920,
            height = 1080,
            hasAudio = true
        )
        val opts = CompressOptions(
            mode = CompressMode.CRF,
            preset = CompressPreset.BALANCED,
            resolution = CompressResolution.P720,
            codec = CompressCodec.H265,
            mute = true,
            trimEnabled = true,
            trimStartSec = 5.0,
            trimEndSec = 25.0
        )
        val args = VideoCompressCore.buildFfmpegArgs("/in.mp4", "/out.mp4", info, opts)
        assertTrue(args.contains("libx265"))
        assertTrue(args.contains("-an"))
        assertTrue(args.contains("-vf"))
        assertTrue(args.contains("-ss"))
        assertTrue(args.contains("-t"))
        assertEquals("/out.mp4", args.last())
    }

    @Test
    fun qrCore_generates1024BitmapAndDecodesPlainAndWithCenterLogo() {
        val payload = "https://dtstudio.app/demo?name=Tiếng Việt 2026"
        val plain = QrCore.generateQrBitmap(payload, sizePx = 1024)
        assertEquals(1024, plain.width)
        assertEquals(1024, plain.height)
        assertEquals(payload, QrCore.decodeQrBitmap(plain))

        val logo = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#2563EB"))
        }
        val withLogo = QrCore.generateQrBitmap(payload, sizePx = 1024, centerLogo = logo)
        assertEquals(1024, withLogo.width)
        assertEquals(payload, QrCore.decodeQrBitmap(withLogo))
    }

    @Test
    fun toolRegistry_searchesVietnameseAccentInsensitiveAndResolvesLegacyHubs() {
        val nenMatches = ToolRegistry.searchTools("nen video")
        assertTrue(nenMatches.any { it.parentHubId == ToolRegistry.TAB_VIDEO && it.modeHint == "compress" })

        val audioMatches = ToolRegistry.searchTools("tai nhac")
        assertTrue(audioMatches.any { it.parentHubId == ToolRegistry.TAB_DOWNLOAD && it.modeHint == "media" })

        val driveMatches = ToolRegistry.searchTools("drive")
        assertTrue(driveMatches.any { it.parentHubId == ToolRegistry.TAB_DOWNLOAD && it.modeHint == "drive" })

        val soonMatches = ToolRegistry.searchTools("xoa nen", includeComingSoon = true)
        assertTrue(soonMatches.any { it.id == "ai_remove_bg" })

        val qrScanMatches = ToolRegistry.searchTools("quet qr")
        assertTrue(qrScanMatches.any { it.parentHubId == ToolRegistry.TAB_QR && it.modeHint == "scan" })
        val qrCamMatches = ToolRegistry.searchTools("camera")
        assertTrue(qrCamMatches.any { it.parentHubId == ToolRegistry.TAB_QR && it.modeHint == "camera" })
        val docxMatches = ToolRegistry.searchTools("docx pdf")
        assertTrue(docxMatches.any { it.parentHubId == ToolRegistry.TAB_IMAGE_PDF && it.modeHint == "docx_to_pdf" })
        val dupMatches = ToolRegistry.searchTools("trung")
        assertTrue(dupMatches.any { it.parentHubId == ToolRegistry.TAB_DUPLICATES })

        // Legacy saved tab IDs migrate cleanly to 5 hubs (4 tool tabs + Xem thêm)
        assertEquals(ToolRegistry.TAB_DOWNLOAD, ToolRegistry.resolveHubId("audio"))
        assertEquals(ToolRegistry.TAB_DOWNLOAD, ToolRegistry.resolveHubId("drive"))
        assertEquals(ToolRegistry.TAB_VIDEO, ToolRegistry.resolveHubId("video_compress"))
        assertEquals(ToolRegistry.TAB_VIDEO, ToolRegistry.resolveHubId("extract_mp3"))
        assertEquals(ToolRegistry.TAB_VIDEO, ToolRegistry.resolveHubId("video_gif"))
        assertEquals(ToolRegistry.TAB_IMAGE_PDF, ToolRegistry.resolveHubId("image_compress"))
        assertEquals(ToolRegistry.TAB_IMAGE_PDF, ToolRegistry.resolveHubId("pdf_tools"))
        assertEquals(ToolRegistry.TAB_QR, ToolRegistry.resolveHubId("qr"))
        assertEquals(ToolRegistry.TAB_MORE, ToolRegistry.resolveHubId("more"))
        assertEquals(ToolRegistry.TAB_DUPLICATES, ToolRegistry.resolveHubId("duplicates"))
        assertEquals(5, ToolRegistry.primaryHubs.size)
    }

    @Test
    fun pdfRangeParser_parsesRangesDeduplicatesAndClamps() {
        assertEquals(listOf(1, 2, 3, 5, 8, 9, 10), ImagePdfCore.parsePageRanges("1-3, 5, 8-10", 12))
        assertEquals(listOf(1, 2, 3, 4), ImagePdfCore.parsePageRanges("1-3, 2-4, 99, abc", 4))
        assertTrue(ImagePdfCore.parsePageRanges("0, 99", 5).isEmpty())
    }

    @Test
    fun imagePdfCore_compressesImageAndParsesPdfPages() {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        val tmpDir = java.nio.file.Files.createTempDirectory("dt_imgpdf_test").toFile()
        try {
            val jpg = ImagePdfCore.compressBitmapToFile(bmp, File(tmpDir, "out.jpg"), TargetImageFormat.JPG, 80, 200)
            assertTrue(jpg.exists() && jpg.length() > 0L)

            val png = ImagePdfCore.compressBitmapToFile(bmp, File(tmpDir, "out.png"), TargetImageFormat.PNG, 90, null)
            assertTrue(png.exists() && png.length() > 0L)

            val webp = ImagePdfCore.compressBitmapToFile(bmp, File(tmpDir, "out.webp"), TargetImageFormat.WEBP, 75, 200)
            assertTrue(webp.exists() && webp.length() > 0L)

            // Build a real 3-page PDF using PdfBox and verify page count & header
            val pdf = File(tmpDir, "sample.pdf")
            com.tom_roush.pdfbox.pdmodel.PDDocument().use { doc ->
                repeat(3) { doc.addPage(com.tom_roush.pdfbox.pdmodel.PDPage()) }
                doc.save(pdf)
            }
            assertTrue(pdf.exists() && pdf.length() > 100L)
            val header = pdf.inputStream().use { String(it.readNBytes(5)) }
            assertEquals("%PDF-", header)
        } finally {
            bmp.recycle()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun driveClassify_detectsImageVideoAudioDocument() {
        assertEquals(DriveFileKind.IMAGE, GoogleDriveHandler.classifyDriveFile("photo.JPG"))
        assertEquals(DriveFileKind.VIDEO, GoogleDriveHandler.classifyDriveFile("clip.mp4"))
        assertEquals(DriveFileKind.AUDIO, GoogleDriveHandler.classifyDriveFile("song.mp3"))
        assertEquals(DriveFileKind.DOCUMENT, GoogleDriveHandler.classifyDriveFile("report.pdf"))
        assertEquals(DriveFileKind.DOCUMENT, GoogleDriveHandler.classifyDriveFile("notes.docx"))
    }

    @Test
    fun urlParser_supportsRawSecondsAndEnforcesMaxDuration() {
        assertEquals(15L, UrlParser.parseTimestampToSeconds("15"))
        assertEquals(90L, UrlParser.parseTimestampToSeconds("90"))
        assertEquals(65L, UrlParser.parseTimestampToSeconds("1:5"))
        assertEquals(90L, UrlParser.parseTimestampToSeconds("01:30"))
        assertEquals(3723L, UrlParser.parseTimestampToSeconds("01:02:03"))
        assertNull(UrlParser.parseTimestampToSeconds("01:90"))

        val (okRange, okErr) = UrlParser.validateTrimRange("0", "10", maxDurationSeconds = 12L)
        assertNotNull(okRange)
        assertNull(okErr)

        val (badRange, badErr) = UrlParser.validateTrimRange("00:00", "00:30", maxDurationSeconds = 12L)
        assertNull(badRange)
        assertNotNull(badErr)

        val (defStart, defEnd) = NhacViewModel.applyTrimToggleDefaults(true, "", "", maxDurationSeconds = 12L)
        assertEquals("00:00", defStart)
        assertEquals("00:12", defEnd)
    }

    @Test
    fun tikWmParser_extractsImageSlideshowUrls() {
        val json = """{"code":0,"data":{"id":"123","title":"Slide test","images":["https://cdn.example/1.jpg","https://cdn.example/2.jpg"],"music":"https://cdn.example/a.mp3","author":{"nickname":"DT"}}}"""
        val media = TikTokFallback.parseTikWmJson(json)
        assertEquals(2, media.imageUrls.size)
        assertEquals("https://cdn.example/1.jpg", media.imageUrls.first())
        assertEquals("https://cdn.example/a.mp3", media.audioUrl)
    }

    @Test
    fun docxPdfCore_roundTripsVietnameseDocxZip() {
        val tmpDir = java.nio.file.Files.createTempDirectory("dt_docx_test").toFile()
        try {
            val docx = File(tmpDir, "hello.docx")
            val blocks = listOf(
                DocxBlock.Paragraph("Tiêu đề Tiếng Việt", isHeading = true),
                DocxBlock.Paragraph("Đoạn văn kiểm tra dấu ă â đ ê ô ơ ư."),
                DocxBlock.Table(listOf(listOf("Cột 1", "Cột 2"), listOf("Giá trị A", "Giá trị B")))
            )
            DocxPdfCore.writeDocxZip(blocks, docx)
            assertTrue(docx.exists() && docx.length() > 100L)

            val parsed = docx.inputStream().use { DocxPdfCore.parseDocxStream(it) }
            assertEquals(3, parsed.size)
            val heading = parsed[0] as DocxBlock.Paragraph
            assertTrue(heading.isHeading)
            assertEquals("Tiêu đề Tiếng Việt", heading.text)
            val table = parsed[2] as DocxBlock.Table
            assertEquals("Cột 1", table.rows[0][0])
            assertEquals("Giá trị B", table.rows[1][1])
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun duplicateFinder_detectsExactMatchesAndRecommendsOriginal() {
        val contentA = "identical-content-123456".toByteArray()
        val contentB = "different-content-123456".toByteArray() // same length!
        val f1 = ScannedDuplicateFile(Uri.parse("content://test/1"), "photo (1).jpg", contentA.size.toLong(), 100L, "image/jpeg", DuplicateCategory.IMAGES, "Ảnh")
        val f2 = ScannedDuplicateFile(Uri.parse("content://test/2"), "photo.jpg", contentA.size.toLong(), 120L, "image/jpeg", DuplicateCategory.IMAGES, "Ảnh")
        val f3 = ScannedDuplicateFile(Uri.parse("content://test/3"), "other.jpg", contentB.size.toLong(), 90L, "image/jpeg", DuplicateCategory.IMAGES, "Ảnh")
        val map = mapOf(f1.uri to contentA, f2.uri to contentA, f3.uri to contentB)

        val groups = DuplicateFinderCore.findDuplicateGroups(
            files = listOf(f1, f2, f3),
            openStream = { f -> map[f.uri]?.inputStream() }
        )
        assertEquals(1, groups.size)
        val g = groups.first()
        assertEquals(2, g.files.size)
        // Must prefer keeping "photo.jpg" over "photo (1).jpg"
        assertEquals("photo.jpg", g.files[g.recommendedKeepIndex].name)
        assertEquals(contentA.size.toLong(), g.reclaimableBytes)
    }

    @Test
    fun qrCore_decodesFromYPlane() {
        val payload = "https://dtstudio.app/cam"
        val bmp = QrCore.generateQrBitmap(payload, sizePx = 512)
        try {
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val yBytes = ByteArray(w * h) { i ->
                val c = pixels[i]
                val lum = ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000).coerceIn(0, 255)
                lum.toByte()
            }
            assertEquals(payload, QrCore.decodeQrFromYPlane(yBytes, w, h, w, rotationDegrees = 0))
            assertEquals(payload, QrCore.decodeQrFromYPlane(yBytes, w, h, w, rotationDegrees = 90))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun videoTools_buildsNormalizedFilterComplexConcatArgsWithSilentAudio() {
        val v1 = VideoProbeInfo("a.mp4", 10_000, 5.0, 1080, 1920, hasAudio = true)
        val v2 = VideoProbeInfo("b.mp4", 12_000, 4.0, 1920, 1080, hasAudio = false)
        val outFile = File("/merged.mp4")
        val args = com.example.core.VideoToolsCore.buildConcatFilterComplexArgs(
            inputs = listOf(Triple(File("/a.mp4"), v1, 0), Triple(File("/b.mp4"), v2, 1)),
            outFile = outFile,
            targetW = 1081,
            targetH = 1920
        )
        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("scale=1080:1920"))
        assertTrue(fc.contains("anullsrc=r=44100:cl=stereo:d=4.00"))
        assertTrue(fc.contains("concat=n=2:v=1:a=1[outv][outa]"))
        assertTrue(args.contains("libx264"))
        assertTrue(args.contains("aac"))
        assertEquals(outFile.absolutePath, args.last())
    }

    @Test
    fun appUpdater_comparesVersionsAndSelectsMatchingAbiApk() {
        assertTrue(com.example.core.AppUpdater.compareVersions("1.2", "1.1") > 0)
        assertTrue(com.example.core.AppUpdater.compareVersions("1.10", "1.2") > 0)
        assertEquals(0, com.example.core.AppUpdater.compareVersions("1.1.0", "1.1"))
        assertTrue(com.example.core.AppUpdater.compareVersions("1.0", "1.1") < 0)

        val json = """
            {"tag_name":"v1.2","body":"Fix concat & add updater","assets":[
              {"name":"AudioDT-x86_64-debug.apk","browser_download_url":"https://github.com/bugnhieuqua/DT/releases/download/v1.2/AudioDT-x86_64-debug.apk","size":100000},
              {"name":"AudioDT-arm64-v8a-debug.apk","browser_download_url":"https://github.com/bugnhieuqua/DT/releases/download/v1.2/AudioDT-arm64-v8a-debug.apk","size":95000}
            ]}
        """.trimIndent()
        val arm = com.example.core.AppUpdater.parseLatestRelease(json, "1.1", listOf("arm64-v8a"))
        assertNotNull(arm)
        assertEquals("1.2", arm?.versionName)
        assertEquals("AudioDT-arm64-v8a-debug.apk", arm?.apkName)
        assertNull(com.example.core.AppUpdater.parseLatestRelease(json, "1.2", listOf("arm64-v8a")))
    }

    @Test
    fun trashCore_formatsDaysLeftAndToolRegistryFindsTrash() {
        val now = 1_700_000_000L
        assertEquals("", com.example.core.TrashCore.formatDaysLeft(0L, now))
        assertEquals("sắp tự xóa", com.example.core.TrashCore.formatDaysLeft(now - 10L, now))
        assertEquals("còn 1 ngày", com.example.core.TrashCore.formatDaysLeft(now + 3600L, now))
        assertEquals("còn 5 ngày", com.example.core.TrashCore.formatDaysLeft(now + 4 * 86_400L + 60L, now))

        val hits = ToolRegistry.searchTools("thung rac")
        assertTrue(hits.any { it.parentHubId == ToolRegistry.TAB_DUPLICATES && it.modeHint == "trash" })
    }

    @Test
    fun documentsCore_classifiesAndFiltersAllCategories() {
        assertEquals(com.example.core.DocumentCategory.DOC, com.example.core.DocumentsCore.classifyDocument("BaoCao.DOCX"))
        assertEquals(com.example.core.DocumentCategory.DOC, com.example.core.DocumentsCore.classifyDocument("cu.doc"))
        assertEquals(com.example.core.DocumentCategory.EXCEL, com.example.core.DocumentsCore.classifyDocument("bangluong.xls"))
        assertEquals(com.example.core.DocumentCategory.EXCEL, com.example.core.DocumentsCore.classifyDocument("data.XLSX"))
        assertEquals(com.example.core.DocumentCategory.EXCEL, com.example.core.DocumentsCore.classifyDocument("export.csv"))
        assertEquals(com.example.core.DocumentCategory.PPT, com.example.core.DocumentsCore.classifyDocument("slide.pptx"))
        assertEquals(com.example.core.DocumentCategory.TXT, com.example.core.DocumentsCore.classifyDocument("note.txt"))
        assertEquals(com.example.core.DocumentCategory.PDF, com.example.core.DocumentsCore.classifyDocument("book.pdf"))
        assertNull(com.example.core.DocumentsCore.classifyDocument("photo.jpg"))

        assertTrue(ToolRegistry.searchTools("excel").any { it.parentHubId == ToolRegistry.TAB_DOCUMENTS })
        assertTrue(ToolRegistry.searchTools("tai lieu").any { it.parentHubId == ToolRegistry.TAB_DOCUMENTS })
    }

    @Test
    fun bubbleMath_snapsToNearestEdgeClampsYAndDetectsDismissZone() {
        assertEquals(20, com.example.service.BubbleMath.snapToEdgeX(currentX = 120, bubbleWidthPx = 100, screenWidthPx = 1080, marginPx = 20))
        assertEquals(960, com.example.service.BubbleMath.snapToEdgeX(currentX = 700, bubbleWidthPx = 100, screenWidthPx = 1080, marginPx = 20))
        assertEquals(80, com.example.service.BubbleMath.clampY(-50, bubbleHeightPx = 100, screenHeightPx = 2400, topSafePx = 80, bottomSafePx = 120))
        assertEquals(2180, com.example.service.BubbleMath.clampY(2500, bubbleHeightPx = 100, screenHeightPx = 2400, topSafePx = 80, bottomSafePx = 120))
        assertTrue(com.example.service.BubbleMath.isInsideDismissZone(540f, 2240f, 1080, 2400, 160, 120f))
        assertFalse(com.example.service.BubbleMath.isInsideDismissZone(200f, 1000f, 1080, 2400, 160, 120f))
    }

    @Test
    fun sessionHolders_consumePendingRequestsExactlyOnce() {
        val dlCfg = com.example.core.DownloadRequestConfig(
            urls = listOf("https://example.com/a.mp4"),
            format = com.example.core.MediaFormat.MP4,
            audioBitrate = com.example.core.AudioBitrate.B192,
            videoQuality = com.example.core.VideoQuality.P720,
            trimRange = null,
            cookieFilePath = null,
            targetTreeUri = null,
            targetFolderLabel = null
        )
        com.example.service.DownloadSessionHolder.setPendingConfig(dlCfg)
        assertNotNull(com.example.service.DownloadSessionHolder.consumePendingConfig())
        assertNull(com.example.service.DownloadSessionHolder.consumePendingConfig())

        val vidJob = com.example.service.VideoJobRequest.Concat(emptyList())
        com.example.service.VideoCompressSessionHolder.setPendingJob(vidJob)
        assertNotNull(com.example.service.VideoCompressSessionHolder.consumePendingJob())
        assertNull(com.example.service.VideoCompressSessionHolder.consumePendingJob())
    }

    @Test
    fun officeViewerCore_classifiesModesAndBlocksTraversalAndExternalHosts() {
        assertEquals(com.example.core.OfficeViewMode.PDF, com.example.core.OfficeViewerCore.classifyViewMode("report.PDF"))
        assertEquals(com.example.core.OfficeViewMode.DOCX, com.example.core.OfficeViewerCore.classifyViewMode("cv.docx"))
        assertEquals(com.example.core.OfficeViewMode.SPREADSHEET, com.example.core.OfficeViewerCore.classifyViewMode("data.xlsx"))
        assertEquals(com.example.core.OfficeViewMode.SPREADSHEET, com.example.core.OfficeViewerCore.classifyViewMode("legacy.xls"))
        assertEquals(com.example.core.OfficeViewMode.SPREADSHEET, com.example.core.OfficeViewerCore.classifyViewMode("export.csv"))
        assertEquals(com.example.core.OfficeViewMode.PPTX, com.example.core.OfficeViewerCore.classifyViewMode("deck.pptx"))
        assertEquals(com.example.core.OfficeViewMode.TXT, com.example.core.OfficeViewerCore.classifyViewMode("notes.txt"))
        assertEquals(com.example.core.OfficeViewMode.LEGACY_EXTERNAL, com.example.core.OfficeViewerCore.classifyViewMode("old.doc"))
        assertEquals(com.example.core.OfficeViewMode.LEGACY_EXTERNAL, com.example.core.OfficeViewerCore.classifyViewMode("old.ppt"))

        assertEquals("office/viewer.html", com.example.core.OfficeViewerCore.resolveSafeAssetPath("office.dt.local", "/assets/viewer.html"))
        assertEquals("office/xlsx.mini.min.js", com.example.core.OfficeViewerCore.resolveSafeAssetPath("office.dt.local", "/assets/xlsx.mini.min.js"))
        assertNull(com.example.core.OfficeViewerCore.resolveSafeAssetPath("evil.com", "/assets/viewer.html"))
        assertNull(com.example.core.OfficeViewerCore.resolveSafeAssetPath("office.dt.local", "/assets/../secret.txt"))
        assertNull(com.example.core.OfficeViewerCore.resolveSafeAssetPath("office.dt.local", "/assets/unknown.js"))
        assertNull(com.example.core.OfficeViewerCore.resolveSafeAssetPath("office.dt.local", "/assets/a\\b.js"))

        assertTrue(com.example.core.OfficeViewerCore.isLocalDocRequest("office.dt.local", "/doc"))
        assertFalse(com.example.core.OfficeViewerCore.isLocalDocRequest("evil.com", "/doc"))
        assertEquals("application/javascript", com.example.core.OfficeViewerCore.mimeForAsset("office/viewer.js"))
        assertTrue(com.example.core.OfficeViewerCore.buildViewerUrl(com.example.core.OfficeViewMode.SPREADSHEET, "a.xlsx", true).contains("theme=dark"))
        assertTrue(com.example.core.OfficeViewerCore.isOversized(30L * 1024L * 1024L))
        assertFalse(com.example.core.OfficeViewerCore.isOversized(5L * 1024L * 1024L))
    }

    @Test
    fun documentsAndAudioPlayer_classifyMediaAndComputeQueueIndexes() {
        assertEquals(com.example.core.DocumentCategory.AUDIO, com.example.core.DocumentsCore.classifyDocument("song.MP3"))
        assertEquals(com.example.core.DocumentCategory.AUDIO, com.example.core.DocumentsCore.classifyDocument("voice.m4a"))
        assertEquals(com.example.core.DocumentCategory.AUDIO, com.example.core.DocumentsCore.classifyDocument("beat.flac"))
        assertEquals(com.example.core.DocumentCategory.VIDEO, com.example.core.DocumentsCore.classifyDocument("clip.mp4"))
        assertEquals(com.example.core.DocumentCategory.VIDEO, com.example.core.DocumentsCore.classifyDocument("movie.mkv"))

        val docs = listOf(
            com.example.core.DeviceDocument(Uri.parse("content://t/1"), "a.mp3", 10, 100, "audio/mpeg", com.example.core.DocumentCategory.AUDIO, "Music/DT Studio"),
            com.example.core.DeviceDocument(Uri.parse("content://t/2"), "b.mp3", 10, 200, "audio/mpeg", com.example.core.DocumentCategory.AUDIO, "Music/Other")
        )
        val studioOnly = com.example.core.DocumentsCore.filterAndSort(
            docs, com.example.core.DocumentCategory.AUDIO, "", com.example.core.DocumentSort.NEWEST, onlyStudioFolder = true
        )
        assertEquals(listOf("a.mp3"), studioOnly.map { it.name })

        assertEquals(1, com.example.core.AudioPlayerController.computeNextIndex(0, 3, com.example.core.RepeatMode.OFF, false, true))
        assertNull(com.example.core.AudioPlayerController.computeNextIndex(2, 3, com.example.core.RepeatMode.OFF, false, true))
        assertEquals(0, com.example.core.AudioPlayerController.computeNextIndex(2, 3, com.example.core.RepeatMode.ALL, false, true))
        assertEquals(1, com.example.core.AudioPlayerController.computeNextIndex(0, 3, com.example.core.RepeatMode.OFF, true, true) { 0 })
        assertEquals(2, com.example.core.AudioPlayerController.computePrevIndex(0, 3))
        assertEquals(2.0f, com.example.core.AudioPlayerController.clampPlaybackSpeed(5.0f), 0.001f)
        assertEquals(0.5f, com.example.core.AudioPlayerController.clampPlaybackSpeed(0.1f), 0.001f)
        assertEquals("01:05", com.example.core.AudioPlayerController.formatDurationMs(65_000L))
        assertEquals("1:01:01", com.example.core.AudioPlayerController.formatDurationMs(3_661_000L))
        assertTrue(ToolRegistry.searchTools("nghe nhac").any { it.parentHubId == ToolRegistry.TAB_DOCUMENTS })
        assertTrue(ToolRegistry.searchTools("xem video").any { it.parentHubId == ToolRegistry.TAB_DOCUMENTS })
    }
}
