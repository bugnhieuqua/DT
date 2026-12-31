package com.example.ui.tools

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.core.DeviceDocument
import com.example.core.DocumentCategory
import com.example.core.DocumentSort
import com.example.core.DocumentsCore
import com.example.core.UrlParser
import com.example.core.VideoAdvisor
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioSectionBand
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DocumentsUiState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val category: DocumentCategory = DocumentCategory.ALL,
    val sort: DocumentSort = DocumentSort.NEWEST,
    val searchQuery: String = "",
    val docs: List<DeviceDocument> = emptyList(),
    val previewTitle: String? = null,
    val previewText: String? = null
)

class DocumentsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val _state = MutableStateFlow(DocumentsUiState())
    val state: StateFlow<DocumentsUiState> = _state.asStateFlow()

    fun onCategorySelected(cat: DocumentCategory) = _state.update { it.copy(category = cat) }
    fun onSortSelected(sort: DocumentSort) = _state.update { it.copy(sort = sort) }
    fun onSearchChanged(q: String) = _state.update { it.copy(searchQuery = q) }
    fun closePreview() = _state.update { it.copy(previewTitle = null, previewText = null) }

    fun loadDocuments(onMessage: ((String) -> Unit)? = null) {
        _state.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { DocumentsCore.scanAll(app) }
            _state.update { it.copy(isLoading = false, hasLoaded = true, docs = loaded) }
            onMessage?.invoke("Tìm thấy ${loaded.size} tài liệu")
        }
    }

    fun openTextPreview(doc: DeviceDocument, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { DocumentsCore.readTextPreview(app, doc.uri) }.getOrNull()
            }
            if (text == null) {
                onMessage("Không đọc được nội dung tệp")
            } else {
                _state.update { it.copy(previewTitle = doc.name, previewText = text.ifEmpty { "(Tệp trống)" }) }
            }
        }
    }

    fun removeUri(uri: Uri) {
        _state.update { cur -> cur.copy(docs = cur.docs.filterNot { it.uri == uri }) }
    }

    fun deleteSafDoc(doc: DeviceDocument, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, doc.uri) }.getOrDefault(false)
            }
            if (ok) {
                removeUri(doc.uri)
                onMessage("Đã xóa ${doc.name}")
            } else {
                onMessage("Không xóa được tệp")
            }
        }
    }
}

@Composable
fun DocumentsScreen(
    viewModel: DocumentsViewModel,
    onOpenUri: (Uri, String) -> Unit,
    onShareUri: (Uri, String, String) -> Unit,
    onCopyText: (String) -> Unit,
    onSendToImagePdf: (ImagePdfMode, Uri) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    var pendingDeleteMediaUri by remember { mutableStateOf<Uri?>(null) }
    var pendingDeleteSafDoc by remember { mutableStateOf<DeviceDocument?>(null) }

    LaunchedEffect(Unit) {
        if (!state.hasLoaded && !state.isLoading) viewModel.loadDocuments()
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            viewModel.loadDocuments(onShowMessage)
        }
    }

    val mediaDeleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            pendingDeleteMediaUri?.let {
                viewModel.removeUri(it)
                onShowMessage("Đã xóa tài liệu")
            }
        }
        pendingDeleteMediaUri = null
    }

    val visibleDocs = remember(state.docs, state.category, state.searchQuery, state.sort) {
        DocumentsCore.filterAndSort(state.docs, state.category, state.searchQuery, state.sort)
    }
    val totalBytes = remember(visibleDocs) { visibleDocs.sumOf { it.sizeBytes } }

    if (state.previewText != null) {
        AlertDialog(
            onDismissRequest = viewModel::closePreview,
            title = { Text(state.previewTitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Box(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(state.previewText.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCopyText(state.previewText.orEmpty())
                    onShowMessage("Đã sao chép")
                }) { Text("Sao chép") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::closePreview) { Text("Đóng") }
            }
        )
    }

    pendingDeleteSafDoc?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSafDoc = null },
            title = { Text("Xác nhận xóa") },
            text = { Text("Xóa ${target.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteSafDoc = null
                    viewModel.deleteSafDoc(target, onShowMessage)
                }) { Text("Xóa", color = semantics.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteSafDoc = null }) { Text("Hủy") } }
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(colorScheme.background)) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isExpanded = maxWidth >= 600.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(modifier = Modifier.fillMaxWidth().widthIn(max = if (isExpanded) 1040.dp else 640.dp)) {
                    // 1. Category strip: Tất cả | DOC | Excel | PPT | TXT | PDF
                    StudioFlatSection(verticalPadding = 10) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DocumentCategory.entries.forEach { cat ->
                                val selected = state.category == cat
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) colorScheme.primary else colorScheme.surfaceVariant,
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                                        viewModel.onCategorySelected(cat)
                                    }
                                ) {
                                    Text(
                                        text = cat.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = if (selected) Color.White else colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = viewModel::onSearchChanged,
                                modifier = Modifier.weight(1.25f).heightIn(min = 56.dp),
                                singleLine = true,
                                label = { Text("Tìm kiếm", maxLines = 1) },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (state.searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.onSearchChanged("") }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Xóa", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colorScheme.primary,
                                    unfocusedBorderColor = colorScheme.outline
                                )
                            )
                            StudioDropdownField(
                                label = "Sắp xếp",
                                selectedText = state.sort.label,
                                options = DocumentSort.entries,
                                selectedOption = state.sort,
                                optionLabel = { it.label },
                                onSelect = viewModel::onSortSelected,
                                modifier = Modifier.weight(0.75f)
                            )
                        }

                        if (state.isLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                        }
                    }

                    StudioSectionBand()

                    // 2. Summary + Folder Grant + Refresh
                    StudioFlatSection(verticalPadding = 8) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${visibleDocs.size} tệp - ${VideoAdvisor.formatSize(totalBytes.toDouble())}",
                                style = MonoMetricStyle,
                                color = colorScheme.primary
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { folderLauncher.launch(null) },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Thêm thư mục")
                                }
                                IconButton(
                                    onClick = { viewModel.loadDocuments(onShowMessage) },
                                    enabled = !state.isLoading,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "Làm mới", modifier = Modifier.size(18.dp), tint = colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        if (visibleDocs.isEmpty() && !state.isLoading) {
                            Text(
                                text = "Chưa có tài liệu ở mục này. Bấm 'Thêm thư mục' (chọn Download hoặc Documents) để hiển thị toàn bộ tệp trên Android 11+.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else {
                            visibleDocs.forEachIndexed { idx, doc ->
                                DocumentRow(
                                    doc = doc,
                                    onOpen = {
                                        if (doc.category == DocumentCategory.TXT) viewModel.openTextPreview(doc, onShowMessage)
                                        else onOpenUri(doc.uri, doc.mimeType)
                                    },
                                    onShare = { onShareUri(doc.uri, doc.mimeType, doc.name) },
                                    onConvertPdfToDocx = { onSendToImagePdf(ImagePdfMode.PDF_TO_DOCX, doc.uri) },
                                    onSplitPdf = { onSendToImagePdf(ImagePdfMode.SPLIT_PDF, doc.uri) },
                                    onConvertDocxToPdf = { onSendToImagePdf(ImagePdfMode.DOCX_TO_PDF, doc.uri) },
                                    onDelete = {
                                        if (doc.isFromSafTree) {
                                            pendingDeleteSafDoc = doc
                                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            pendingDeleteMediaUri = doc.uri
                                            val sender = MediaStore.createDeleteRequest(
                                                context.contentResolver,
                                                listOf(doc.uri)
                                            ).intentSender
                                            mediaDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                        } else {
                                            onShowMessage("Chọn qua 'Thêm thư mục' để xóa trên Android 10 trở xuống")
                                        }
                                    }
                                )
                                if (idx < visibleDocs.lastIndex) HorizontalDivider(color = colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentRow(
    doc: DeviceDocument,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onConvertPdfToDocx: () -> Unit,
    onSplitPdf: () -> Unit,
    onConvertDocxToPdf: () -> Unit,
    onDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }

    val badgeColor = when (doc.category) {
        DocumentCategory.DOC -> Color(0xFF2563EB)
        DocumentCategory.EXCEL -> Color(0xFF059669)
        DocumentCategory.PPT -> Color(0xFFEA580C)
        DocumentCategory.PDF -> Color(0xFFE11D48)
        else -> Color(0xFF64748B)
    }
    val dateLabel = remember(doc.lastModifiedSec) {
        if (doc.lastModifiedSec > 0L) {
            SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(doc.lastModifiedSec * 1000L))
        } else ""
    }
    val isDocx = UrlParser.extensionOf(doc.name).equals("docx", ignoreCase = true)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 42.dp, height = 42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeColor.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = doc.category.badge,
                color = badgeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = doc.name,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildList {
                if (doc.sizeBytes > 0L) add(VideoAdvisor.formatSize(doc.sizeBytes.toDouble()))
                add(doc.folderLabel)
                if (dateLabel.isNotBlank()) add(dateLabel)
            }.joinToString(" - ")
            Text(
                text = meta,
                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "Thao tác", modifier = Modifier.size(18.dp), tint = colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Mở") }, onClick = { menuOpen = false; onOpen() })
                DropdownMenuItem(text = { Text("Chia sẻ") }, onClick = { menuOpen = false; onShare() })
                if (doc.category == DocumentCategory.PDF) {
                    DropdownMenuItem(text = { Text("Tách PDF") }, onClick = { menuOpen = false; onSplitPdf() })
                    DropdownMenuItem(text = { Text("PDF -> DOCX") }, onClick = { menuOpen = false; onConvertPdfToDocx() })
                } else if (isDocx) {
                    DropdownMenuItem(text = { Text("DOCX -> PDF") }, onClick = { menuOpen = false; onConvertDocxToPdf() })
                }
                DropdownMenuItem(text = { Text("Xóa", color = colorScheme.error) }, onClick = { menuOpen = false; onDelete() })
            }
        }
    }
}
