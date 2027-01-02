package com.example.ui.studio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.VideoCall
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.ui.graphics.vector.ImageVector
import java.text.Normalizer
import java.util.Locale

enum class ToolStatus {
    READY,
    SOON
}

data class StudioTool(
    val id: String,
    val title: String,
    val shortTitle: String,
    val icon: ImageVector,
    val status: ToolStatus,
    val parentHubId: String = id,
    val modeHint: String? = null,
    val category: String = "",
    val keywords: List<String> = emptyList()
)

object ToolRegistry {

    const val TAB_DOWNLOAD = "download"
    const val TAB_VIDEO = "video"
    const val TAB_IMAGE_PDF = "image_pdf"
    const val TAB_QR = "qr"
    const val TAB_MORE = "more"
    const val TAB_DUPLICATES = "duplicates"
    const val TAB_DOCUMENTS = "documents"

    // Legacy IDs kept as aliases so saved preferences migrate smoothly
    const val TAB_AUDIO = TAB_DOWNLOAD

    val primaryHubs: List<StudioTool> = listOf(
        StudioTool(
            id = TAB_DOWNLOAD,
            title = "Tải về",
            shortTitle = "Tải về",
            icon = Icons.Outlined.Download,
            status = ToolStatus.READY,
            keywords = listOf("tai nhac", "mp3", "mp4", "youtube", "tiktok", "facebook", "suno", "drive", "google drive", "web", "video", "audio")
        ),
        StudioTool(
            id = TAB_VIDEO,
            title = "Video",
            shortTitle = "Video",
            icon = Icons.Outlined.VideoLibrary,
            status = ToolStatus.READY,
            keywords = listOf("nen video", "compress", "tach mp3", "cat video", "ghep video", "tao gif", "gif", "ffmpeg", "h264", "h265")
        ),
        StudioTool(
            id = TAB_IMAGE_PDF,
            title = "Ảnh & PDF",
            shortTitle = "Ảnh & PDF",
            icon = Icons.Outlined.Image,
            status = ToolStatus.READY,
            keywords = listOf("nen anh", "jpg", "png", "webp", "resize", "anh sang pdf", "gop pdf", "tach pdf", "pdf")
        ),
        StudioTool(
            id = TAB_QR,
            title = "Mã QR",
            shortTitle = "QR",
            icon = Icons.Outlined.QrCode2,
            status = ToolStatus.READY,
            keywords = listOf("qr", "ma qr", "tao qr", "quet qr", "scan", "logo")
        ),
        StudioTool(
            id = TAB_MORE,
            title = "Xem thêm",
            shortTitle = "Xem thêm",
            icon = Icons.Outlined.MoreHoriz,
            status = ToolStatus.READY,
            keywords = listOf("xem them", "tat ca", "more", "cong cu", "tien ich")
        )
    )

    // Individual tools shown openly in "Xem thêm" and indexed for quick search
    val searchableEntries: List<StudioTool> = listOf(
        StudioTool("sub_audio", "Tải nhạc & Video", "Tải nhạc", Icons.Outlined.MusicNote, ToolStatus.READY, TAB_DOWNLOAD, "media", "Tải về", listOf("youtube", "tiktok", "suno", "mp3", "mp4", "nhac")),
        StudioTool("sub_drive", "Tải tệp Google Drive", "Drive", Icons.Outlined.CloudDownload, ToolStatus.READY, TAB_DOWNLOAD, "drive", "Tải về", listOf("drive", "google drive", "thu muc", "tai lieu")),
        StudioTool("sub_compress", "Nén video", "Nén video", Icons.Outlined.Compress, ToolStatus.READY, TAB_VIDEO, "compress", "Video", listOf("compress", "giam dung luong", "mb", "h264", "h265")),
        StudioTool("sub_extract_mp3", "Tách MP3 từ video", "Tách MP3", Icons.Outlined.AudioFile, ToolStatus.READY, TAB_VIDEO, "extract_mp3", "Video", listOf("tach nhac", "audio", "mp3")),
        StudioTool("sub_trim", "Cắt nhanh video", "Cắt video", Icons.Outlined.ContentCut, ToolStatus.READY, TAB_VIDEO, "trim", "Video", listOf("cat video", "trim")),
        StudioTool("sub_concat", "Ghép nhiều video", "Ghép video", Icons.Outlined.VideoCall, ToolStatus.READY, TAB_VIDEO, "concat", "Video", listOf("ghep video", "noi video", "merge")),
        StudioTool("sub_gif", "Tạo ảnh động GIF", "Tạo GIF", Icons.Outlined.GifBox, ToolStatus.READY, TAB_VIDEO, "gif", "Video", listOf("gif", "anh dong")),
        StudioTool("sub_img_compress", "Nén & đổi đuôi ảnh", "Nén ảnh", Icons.Outlined.PhotoSizeSelectLarge, ToolStatus.READY, TAB_IMAGE_PDF, "compress_img", "Ảnh & PDF", listOf("jpg", "png", "webp", "resize", "nen anh")),
        StudioTool("sub_img_pdf", "Ảnh -> PDF", "Ảnh PDF", Icons.Outlined.PictureAsPdf, ToolStatus.READY, TAB_IMAGE_PDF, "img_to_pdf", "Ảnh & PDF", listOf("anh sang pdf", "pdf")),
        StudioTool("sub_pdf_merge", "Gộp PDF", "Gộp PDF", Icons.AutoMirrored.Outlined.CallMerge, ToolStatus.READY, TAB_IMAGE_PDF, "merge_pdf", "Ảnh & PDF", listOf("gop pdf", "merge")),
        StudioTool("sub_pdf_split", "Tách PDF", "Tách PDF", Icons.AutoMirrored.Outlined.CallSplit, ToolStatus.READY, TAB_IMAGE_PDF, "split_pdf", "Ảnh & PDF", listOf("tach pdf", "split")),
        StudioTool("sub_docx_to_pdf", "DOCX -> PDF", "DOCX PDF", Icons.Outlined.Description, ToolStatus.READY, TAB_IMAGE_PDF, "docx_to_pdf", "Ảnh & PDF", listOf("docx", "word", "chuyen pdf", "pdf")),
        StudioTool("sub_pdf_to_docx", "PDF -> DOCX", "PDF DOCX", Icons.Outlined.Description, ToolStatus.READY, TAB_IMAGE_PDF, "pdf_to_docx", "Ảnh & PDF", listOf("pdf", "word", "docx", "chuyen docx")),
        StudioTool("sub_qr_create", "Tạo mã QR", "Tạo QR", Icons.Outlined.QrCode2, ToolStatus.READY, TAB_QR, "create", "QR & Tiện ích", listOf("qr", "tao qr", "logo")),
        StudioTool("sub_qr_camera", "Quét QR camera", "Quét camera", Icons.Outlined.CameraAlt, ToolStatus.READY, TAB_QR, "camera", "QR & Tiện ích", listOf("qr", "camera", "quet camera", "scan")),
        StudioTool("sub_qr_scan", "Quét QR từ ảnh", "Quét ảnh", Icons.Outlined.QrCodeScanner, ToolStatus.READY, TAB_QR, "scan", "QR & Tiện ích", listOf("qr", "scan", "quet anh")),
        StudioTool("sub_documents", "Tài liệu & Office", "Office", Icons.Outlined.FolderCopy, ToolStatus.READY, TAB_DOCUMENTS, null, "QR & Tiện ích", listOf("office", "word", "excel", "powerpoint", "mo file", "tai lieu", "documents", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "pdf", "mp3", "mp4", "nghe nhac", "phat nhac", "xem video", "mp3 player", "audio player")),
        StudioTool("sub_duplicates", "Quét tệp trùng", "Lọc trùng", Icons.Outlined.CleaningServices, ToolStatus.READY, TAB_DUPLICATES, "duplicates", "QR & Tiện ích", listOf("trung", "duplicate", "don rac", "xoa trung", "anh trung", "video trung")),
        StudioTool("sub_trash", "Thùng rác", "Thùng rác", Icons.Outlined.RestoreFromTrash, ToolStatus.READY, TAB_DUPLICATES, "trash", "QR & Tiện ích", listOf("thung rac", "trash", "xoa vinh vien", "anh da xoa", "don thung rac")),
        StudioTool("ai_remove_bg", "Xóa nền AI", "Xóa nền AI", Icons.Outlined.AutoFixHigh, ToolStatus.SOON, "ai_remove_bg", null, "QR & Tiện ích", listOf("xoa nen", "remove bg", "ai"))
    )

    fun resolveHubId(savedId: String): String {
        return when (savedId) {
            TAB_DOWNLOAD, "audio", "drive" -> TAB_DOWNLOAD
            TAB_VIDEO, "video_compress", "extract_mp3", "trim_concat", "video_gif" -> TAB_VIDEO
            TAB_IMAGE_PDF, "image_compress", "image_pdf", "pdf_tools" -> TAB_IMAGE_PDF
            TAB_QR, "qr" -> TAB_QR
            TAB_DUPLICATES, "duplicates" -> TAB_DUPLICATES
            TAB_DOCUMENTS, "documents" -> TAB_DOCUMENTS
            TAB_MORE, "more" -> TAB_MORE
            else -> TAB_DOWNLOAD
        }
    }

    fun findHub(id: String): StudioTool {
        val resolved = resolveHubId(id)
        if (resolved == TAB_DUPLICATES) {
            return searchableEntries.first { it.id == "sub_duplicates" }.copy(title = "Dọn dẹp")
        }
        if (resolved == TAB_DOCUMENTS) {
            return searchableEntries.first { it.id == "sub_documents" }
        }
        return primaryHubs.first { it.id == resolved }
    }

    fun normalizeVietnamese(text: String): String {
        val decomposed = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        val noMarks = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when (ch) {
                'đ', 'Đ' -> noMarks.append('d')
                else -> {
                    val type = Character.getType(ch)
                    if (type != Character.NON_SPACING_MARK.toInt()) {
                        noMarks.append(ch.lowercaseChar())
                    }
                }
            }
        }
        return noMarks.toString().lowercase(Locale.US)
    }

    fun searchTools(query: String, includeComingSoon: Boolean = true): List<StudioTool> {
        val pool = if (includeComingSoon) searchableEntries else searchableEntries.filter { it.status == ToolStatus.READY }
        val norm = normalizeVietnamese(query)
        if (norm.isEmpty()) return pool
        val tokens = norm.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return pool.filter { tool ->
            val haystack = normalizeVietnamese(
                "${tool.title} ${tool.shortTitle} ${tool.keywords.joinToString(" ")}"
            )
            tokens.all { haystack.contains(it) }
        }
    }
}
