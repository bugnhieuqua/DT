package com.example.ui.tools

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.core.DocxPdfCore
import com.example.core.ImagePdfCore
import com.example.core.MediaStoreSaver
import com.example.core.SaveResult
import com.example.core.TargetImageFormat
import com.example.core.VideoAdvisor
import com.example.core.queryUriFileMeta
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioPrimaryBottomBar
import com.example.ui.components.StudioSectionBand
import com.example.ui.theme.MonoMetricStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class ImagePdfMode(val label: String, val hint: String) {
    COMPRESS_IMG("Nén ảnh", "compress_img"),
    IMG_TO_PDF("Ảnh -> PDF", "img_to_pdf"),
    MERGE_PDF("Gộp PDF", "merge_pdf"),
    SPLIT_PDF("Tách PDF", "split_pdf"),
    DOCX_TO_PDF("DOCX -> PDF", "docx_to_pdf"),
    PDF_TO_DOCX("PDF -> DOCX", "pdf_to_docx")
}

private enum class MaxDimOption(val label: String, val px: Int?) {
    ORIGINAL("Gốc", null),
    P1920("1920px", 1920),
    P1280("1280px", 1280),
    P800("800px", 800)
}

data class PickedDoc(val uri: Uri, val name: String, val sizeBytes: Long)

data class ImagePdfUiState(
    val mode: ImagePdfMode = ImagePdfMode.COMPRESS_IMG,
    val imageDocs: List<PickedDoc> = emptyList(),
    val pdfDocs: List<PickedDoc> = emptyList(),
    val docxDocs: List<PickedDoc> = emptyList(),
    val splitPageCount: Int = 0,
    val isLoadingDocs: Boolean = false,
    val imgFormat: TargetImageFormat = TargetImageFormat.WEBP,
    val imgQuality: Float = 80f,
    val maxDimPx: Int? = null,
    val outputName: String = "DT_PDF",
    val pageRangeSpec: String = "1-2",
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val lastResult: SaveResult? = null,
    val lastMime: String = "application/pdf",
    val summaryText: String = ""
)

/**
 * Unified ViewModel for Image & PDF tools:
 * - Resolves file metadata strictly on Dispatchers.IO (fixes main-thread I/O).
 * - Preserves picked files & options across screen rotation.
 * - Supports real cancellation of running jobs.
 */
class ImagePdfViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val saver = MediaStoreSaver(application)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(ImagePdfUiState())
    val state: StateFlow<ImagePdfUiState> = _state.asStateFlow()

    fun applyModeHint(hint: String?) {
        if (hint.isNullOrBlank()) return
        ImagePdfMode.entries.firstOrNull { it.hint == hint }?.let { onModeSelected(it) }
    }

    fun onModeSelected(mode: ImagePdfMode) = _state.update { it.copy(mode = mode) }
    fun onFormatSelected(f: TargetImageFormat) = _state.update { it.copy(imgFormat = f) }
    fun onQualityChanged(q: Float) = _state.update { it.copy(imgQuality = q) }
    fun onMaxDimSelected(px: Int?) = _state.update { it.copy(maxDimPx = px) }
    fun onOutputNameChanged(n: String) = _state.update { it.copy(outputName = n) }
    fun onPageSpecChanged(s: String) = _state.update { it.copy(pageRangeSpec = s) }
    fun onClearResult() = _state.update { it.copy(lastResult = null, summaryText = "") }

    fun onAddImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { it.copy(isLoadingDocs = true) }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val m = queryUriFileMeta(app, uri, "image")
                    PickedDoc(uri, m.displayName, m.sizeBytes)
                }
            }
            _state.update { cur -> cur.copy(imageDocs = (cur.imageDocs + loaded).distinctBy { it.uri }, isLoadingDocs = false) }
        }
    }

    fun onAddPdfs(uris: List<Uri>, replaceSingle: Boolean = false) {
        if (uris.isEmpty()) return
        _state.update { it.copy(isLoadingDocs = true) }
        viewModelScope.launch {
            val (loaded, pageCount) = withContext(Dispatchers.IO) {
                val docs = uris.map { uri ->
                    val m = queryUriFileMeta(app, uri, "document.pdf")
                    PickedDoc(uri, m.displayName, m.sizeBytes)
                }
                val count = if (replaceSingle) {
                    runCatching { ImagePdfCore.getPdfPageCount(app, docs.first().uri) }.getOrDefault(0)
                } else 0
                docs to count
            }
            _state.update { cur ->
                val next = if (replaceSingle) loaded.take(1) else (cur.pdfDocs + loaded).distinctBy { it.uri }
                cur.copy(pdfDocs = next, splitPageCount = if (replaceSingle) pageCount else cur.splitPageCount, isLoadingDocs = false)
            }
        }
    }

    fun onAddDocx(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { it.copy(isLoadingDocs = true) }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                uris.take(1).map { uri ->
                    val m = queryUriFileMeta(app, uri, "document.docx")
                    PickedDoc(uri, m.displayName, m.sizeBytes)
                }
            }
            _state.update { it.copy(docxDocs = loaded, isLoadingDocs = false) }
        }
    }

    fun moveDoc(isImage: Boolean, index: Int, delta: Int) {
        _state.update { cur ->
            val src = if (isImage) cur.imageDocs else cur.pdfDocs
            val target = index + delta
            if (target !in src.indices) return@update cur
            val list = src.toMutableList()
            val item = list.removeAt(index)
            list.add(target, item)
            if (isImage) cur.copy(imageDocs = list) else cur.copy(pdfDocs = list)
        }
    }

    fun removeDoc(isImage: Boolean, index: Int) {
        _state.update { cur ->
            if (isImage) cur.copy(imageDocs = cur.imageDocs.filterIndexed { i, _ -> i != index })
            else cur.copy(pdfDocs = cur.pdfDocs.filterIndexed { i, _ -> i != index })
        }
    }

    fun clearDocs(isImage: Boolean) {
        _state.update { cur -> if (isImage) cur.copy(imageDocs = emptyList()) else cur.copy(pdfDocs = emptyList(), splitPageCount = 0) }
    }

    fun removeDocx() = _state.update { it.copy(docxDocs = emptyList()) }

    fun onStart(onMessage: (String) -> Unit) {
        val st = _state.value
        when (st.mode) {
            ImagePdfMode.COMPRESS_IMG -> runJob(st.imgFormat.mimeType, onMessage) {
                var origSum = 0L; var outSum = 0L; var lastSave: SaveResult? = null
                st.imageDocs.forEachIndexed { idx, doc ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val r = ImagePdfCore.compressImageUri(app, doc.uri, doc.name, doc.sizeBytes, st.imgFormat, st.imgQuality.roundToInt(), st.maxDimPx, saver)
                    origSum += r.originalBytes; outSum += r.outputBytes; lastSave = r.saveResult
                    _state.update { it.copy(progress = ((idx + 1).toFloat() / st.imageDocs.size) * 100f) }
                }
                val summary = if (origSum > 0L) "${VideoAdvisor.formatSize(origSum.toDouble())} -> ${VideoAdvisor.formatSize(outSum.toDouble())}" else VideoAdvisor.formatSize(outSum.toDouble())
                Triple(lastSave, summary, "Đã lưu ${st.imageDocs.size} ảnh ($summary)")
            }
            ImagePdfMode.IMG_TO_PDF -> runJob("application/pdf", onMessage) {
                val sr = ImagePdfCore.imagesToPdf(app, st.imageDocs.map { it.uri }, st.outputName, saver)
                Triple(sr, sr.folderLabel, "Đã tạo ${sr.displayName}")
            }
            ImagePdfMode.MERGE_PDF -> runJob("application/pdf", onMessage) {
                val sr = ImagePdfCore.mergePdfs(app, st.pdfDocs.map { it.uri }, st.outputName, saver)
                Triple(sr, sr.folderLabel, "Đã gộp ${sr.displayName}")
            }
            ImagePdfMode.SPLIT_PDF -> {
                val doc = st.pdfDocs.firstOrNull() ?: return
                runJob("application/pdf", onMessage) {
                    val sr = ImagePdfCore.splitPdf(app, doc.uri, st.pageRangeSpec, st.outputName, saver)
                    Triple(sr, sr.folderLabel, "Đã tách ${sr.displayName}")
                }
            }
            ImagePdfMode.DOCX_TO_PDF -> {
                val doc = st.docxDocs.firstOrNull() ?: return
                runJob("application/pdf", onMessage) {
                    val base = st.outputName.takeIf { it.isNotBlank() && it != "DT_PDF" } ?: doc.name.substringBeforeLast('.')
                    val sr = DocxPdfCore.docxToPdf(app, doc.uri, base, saver)
                    Triple(sr, sr.folderLabel, "Đã chuyển ${sr.displayName}")
                }
            }
            ImagePdfMode.PDF_TO_DOCX -> {
                val doc = st.pdfDocs.firstOrNull() ?: return
                runJob(DocxPdfCore.DOCX_MIME, onMessage) {
                    val base = st.outputName.takeIf { it.isNotBlank() && it != "DT_PDF" } ?: doc.name.substringBeforeLast('.')
                    val sr = DocxPdfCore.pdfToDocx(app, doc.uri, base, saver) { p ->
                        _state.update { it.copy(progress = p) }
                    }
                    Triple(sr, sr.folderLabel, "Đã chuyển ${sr.displayName}")
                }
            }
        }
    }

    fun onCancel() {
        activeJob?.cancel()
        activeJob = null
        _state.update { it.copy(isRunning = false, progress = 0f) }
    }

    private fun runJob(mime: String, onMessage: (String) -> Unit, block: suspend () -> Triple<SaveResult?, String, String>) {
        if (activeJob?.isActive == true) return
        _state.update { it.copy(isRunning = true, progress = 0f, lastResult = null, lastMime = mime, summaryText = "") }
        activeJob = viewModelScope.launch {
            try {
                val (sr, summary, toast) = withContext(Dispatchers.IO) { block() }
                _state.update { it.copy(isRunning = false, progress = 100f, lastResult = sr, summaryText = summary) }
                onMessage(toast)
            } catch (_: CancellationException) {
                _state.update { it.copy(isRunning = false, progress = 0f) }
                onMessage("Đã hủy")
            } catch (e: Exception) {
                _state.update { it.copy(isRunning = false, progress = 0f) }
                onMessage(e.localizedMessage ?: "Xử lý thất bại")
            }
        }
    }
}

@Composable
fun ImagePdfHubScreen(
    viewModel: ImagePdfViewModel,
    initialModeHint: String? = null,
    onShowMessage: (String) -> Unit,
    onOpenUri: (Uri, String) -> Unit,
    onShareUri: (Uri, String, String) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.onAddImages(uris)
    }
    val multiPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.onAddPdfs(uris, replaceSingle = false)
    }
    val singlePdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onAddPdfs(listOf(uri), replaceSingle = true)
    }
    val docxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onAddDocx(listOf(uri))
    }

    val isImageMode = state.mode == ImagePdfMode.COMPRESS_IMG || state.mode == ImagePdfMode.IMG_TO_PDF
    val isDocxMode = state.mode == ImagePdfMode.DOCX_TO_PDF
    val docs = when {
        isImageMode -> state.imageDocs
        isDocxMode -> state.docxDocs
        else -> state.pdfDocs
    }
    val reorderable = state.mode == ImagePdfMode.IMG_TO_PDF || state.mode == ImagePdfMode.MERGE_PDF

    Column(modifier = Modifier.fillMaxSize().background(colorScheme.background)) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isExpanded = maxWidth >= 600.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(modifier = Modifier.fillMaxWidth().widthIn(max = if (isExpanded) 1120.dp else 640.dp)) {
                    // 1. Mode Dropdown
                    StudioFlatSection(verticalPadding = 12) {
                        StudioDropdownField(
                            label = "Tác vụ",
                            selectedText = state.mode.label,
                            options = ImagePdfMode.entries,
                            selectedOption = state.mode,
                            optionLabel = { it.label },
                            onSelect = viewModel::onModeSelected,
                            testTag = "image_pdf_task_dropdown"
                        )
                    }

                    StudioSectionBand()

                    // 2. File Picker section
                    StudioFlatSection(verticalPadding = 12) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    isImageMode -> "Ảnh (${docs.size})"
                                    isDocxMode -> "DOCX (${docs.size})"
                                    else -> "PDF (${docs.size})"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (docs.isNotEmpty() && state.mode != ImagePdfMode.SPLIT_PDF && !isDocxMode && state.mode != ImagePdfMode.PDF_TO_DOCX) {
                                    TextButton(onClick = { viewModel.clearDocs(isImageMode) }) { Text("Xóa") }
                                }
                                TextButton(
                                    onClick = {
                                        when (state.mode) {
                                            ImagePdfMode.COMPRESS_IMG, ImagePdfMode.IMG_TO_PDF -> imagePicker.launch(arrayOf("image/*"))
                                            ImagePdfMode.MERGE_PDF -> multiPdfPicker.launch(arrayOf("application/pdf"))
                                            ImagePdfMode.SPLIT_PDF, ImagePdfMode.PDF_TO_DOCX -> singlePdfPicker.launch(arrayOf("application/pdf"))
                                            ImagePdfMode.DOCX_TO_PDF -> docxPicker.launch(arrayOf(DocxPdfCore.DOCX_MIME))
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isImageMode) Icons.Outlined.Image else Icons.Outlined.Description,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    val isSingle = state.mode == ImagePdfMode.SPLIT_PDF || isDocxMode || state.mode == ImagePdfMode.PDF_TO_DOCX
                                    Text(if (docs.isEmpty()) "Chọn" else if (isSingle) "Đổi" else "Thêm")
                                }
                            }
                        }

                        if (state.isLoadingDocs) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                        }

                        docs.forEachIndexed { idx, doc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colorScheme.surfaceVariant)
                                    .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (reorderable) "${idx + 1}. ${doc.name}" else doc.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = buildString {
                                        if (doc.sizeBytes > 0L) append(VideoAdvisor.formatSize(doc.sizeBytes.toDouble()))
                                        if (state.mode == ImagePdfMode.SPLIT_PDF && state.splitPageCount > 0) {
                                            if (isNotEmpty()) append(" - ")
                                            append("${state.splitPageCount} trang")
                                        }
                                    }
                                    if (sub.isNotBlank()) Text(sub, style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
                                }
                                if (reorderable) {
                                    IconButton(onClick = { viewModel.moveDoc(isImageMode, idx, -1) }, enabled = idx > 0, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Lên", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { viewModel.moveDoc(isImageMode, idx, 1) }, enabled = idx < docs.lastIndex, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Xuống", modifier = Modifier.size(16.dp))
                                    }
                                }
                                IconButton(
                                    onClick = { if (isDocxMode) viewModel.removeDocx() else viewModel.removeDoc(isImageMode, idx) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Gỡ", modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }

                    StudioSectionBand()

                    // 3. Mode-specific extensible Dropdown options
                    StudioFlatSection(verticalPadding = 12) {
                        when (state.mode) {
                            ImagePdfMode.COMPRESS_IMG -> {
                                val selectedDim = MaxDimOption.entries.firstOrNull { it.px == state.maxDimPx } ?: MaxDimOption.ORIGINAL
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    StudioDropdownField(
                                        label = "Định dạng",
                                        selectedText = state.imgFormat.label,
                                        options = TargetImageFormat.entries,
                                        selectedOption = state.imgFormat,
                                        optionLabel = { it.label },
                                        onSelect = viewModel::onFormatSelected,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StudioDropdownField(
                                        label = "Kích thước",
                                        selectedText = selectedDim.label,
                                        options = MaxDimOption.entries,
                                        selectedOption = selectedDim,
                                        optionLabel = { it.label },
                                        onSelect = { viewModel.onMaxDimSelected(it.px) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (state.imgFormat != TargetImageFormat.PNG) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Chất lượng", style = MaterialTheme.typography.bodyMedium)
                                        Text("${state.imgQuality.roundToInt()}%", style = MonoMetricStyle, color = colorScheme.primary)
                                    }
                                    Slider(value = state.imgQuality, onValueChange = viewModel::onQualityChanged, valueRange = 30f..95f)
                                }
                            }
                            ImagePdfMode.IMG_TO_PDF, ImagePdfMode.MERGE_PDF -> {
                                OutlinedTextField(
                                    value = state.outputName,
                                    onValueChange = viewModel::onOutputNameChanged,
                                    label = { Text("Tên tệp") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colorScheme.primary, unfocusedBorderColor = colorScheme.outline)
                                )
                            }
                            ImagePdfMode.DOCX_TO_PDF, ImagePdfMode.PDF_TO_DOCX -> {
                                OutlinedTextField(
                                    value = state.outputName,
                                    onValueChange = viewModel::onOutputNameChanged,
                                    label = { Text("Tên tệp đầu ra") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colorScheme.primary, unfocusedBorderColor = colorScheme.outline)
                                )
                                Text(
                                    text = "Chuyển offline: giữ văn bản tiếng Việt, bảng và ảnh cơ bản. Tài liệu phức tạp có thể lệch nhẹ bố cục.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                            ImagePdfMode.SPLIT_PDF -> {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedTextField(
                                        value = state.pageRangeSpec,
                                        onValueChange = viewModel::onPageSpecChanged,
                                        label = { Text("Trang (1-3, 5)", maxLines = 1) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colorScheme.primary, unfocusedBorderColor = colorScheme.outline)
                                    )
                                    OutlinedTextField(
                                        value = state.outputName,
                                        onValueChange = viewModel::onOutputNameChanged,
                                        label = { Text("Tên tệp", maxLines = 1) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colorScheme.primary, unfocusedBorderColor = colorScheme.outline)
                                    )
                                }
                            }
                        }
                    }

                    // 4. Progress / Result
                    if (state.isRunning || state.lastResult != null) {
                        StudioSectionBand()
                        StudioFlatSection(verticalPadding = 12) {
                            if (state.isRunning) {
                                if (state.progress > 0f) {
                                    LinearProgressIndicator(progress = { (state.progress / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                                }
                            }
                            state.lastResult?.let { sr ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sr.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(state.summaryText.ifBlank { sr.folderLabel }, style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
                                    }
                                    sr.uri?.let { u ->
                                        IconButton(onClick = { onOpenUri(u, state.lastMime) }) {
                                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onShareUri(u, state.lastMime, sr.displayName) }) {
                                            Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    TextButton(onClick = viewModel::onClearResult) { Text("Dọn") }
                                }
                            }
                        }
                    }
                }
            }
        }

        val canStart = when (state.mode) {
            ImagePdfMode.COMPRESS_IMG, ImagePdfMode.IMG_TO_PDF -> state.imageDocs.isNotEmpty()
            ImagePdfMode.MERGE_PDF -> state.pdfDocs.size >= 2
            ImagePdfMode.SPLIT_PDF -> state.pdfDocs.isNotEmpty() && state.pageRangeSpec.isNotBlank()
            ImagePdfMode.DOCX_TO_PDF -> state.docxDocs.isNotEmpty()
            ImagePdfMode.PDF_TO_DOCX -> state.pdfDocs.isNotEmpty()
        }
        StudioPrimaryBottomBar(
            label = if (state.isRunning) "Hủy" else state.mode.label,
            enabled = canStart,
            isDanger = state.isRunning,
            icon = if (state.isRunning) Icons.Outlined.Close else Icons.Outlined.PlayArrow,
            onClick = if (state.isRunning) viewModel::onCancel else { { viewModel.onStart(onShowMessage) } }
        )
    }
}
