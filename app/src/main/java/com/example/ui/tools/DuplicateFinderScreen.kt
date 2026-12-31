package com.example.ui.tools

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.example.core.DuplicateCategory
import com.example.core.DuplicateFinderCore
import com.example.core.DuplicateGroup
import com.example.core.ScannedDuplicateFile
import com.example.core.TrashCategory
import com.example.core.TrashCore
import com.example.core.TrashedItem
import com.example.core.VideoAdvisor
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioPrimaryBottomBar
import com.example.ui.components.StudioSectionBand
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CleanupMode(val label: String, val hint: String) {
    DUPLICATES("Tệp trùng", "duplicates"),
    TRASH("Thùng rác", "trash")
}

data class DuplicateFinderUiState(
    val mode: CleanupMode = CleanupMode.DUPLICATES,
    val isScanning: Boolean = false,
    val scannedCount: Int = 0,
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val filter: DuplicateCategory = DuplicateCategory.ALL,
    val groups: List<DuplicateGroup> = emptyList(),
    val selectedToDelete: Set<Uri> = emptySet(),
    val hasScanned: Boolean = false,
    val addedFolderLabels: List<String> = emptyList(),
    val isLoadingTrash: Boolean = false,
    val hasLoadedTrash: Boolean = false,
    val trashFilter: TrashCategory = TrashCategory.ALL,
    val trashItems: List<TrashedItem> = emptyList(),
    val selectedTrashUris: Set<Uri> = emptySet()
)

class DuplicateFinderViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val extraTreeUris = mutableListOf<Uri>()
    private var scanJob: Job? = null

    private val _state = MutableStateFlow(DuplicateFinderUiState())
    val state: StateFlow<DuplicateFinderUiState> = _state.asStateFlow()

    fun applyModeHint(hint: String?) {
        when (hint) {
            "trash" -> onModeSelected(CleanupMode.TRASH)
            "duplicates" -> onModeSelected(CleanupMode.DUPLICATES)
        }
    }

    fun onModeSelected(mode: CleanupMode) = _state.update { it.copy(mode = mode) }
    fun onFilterChanged(cat: DuplicateCategory) = _state.update { it.copy(filter = cat) }
    fun onTrashFilterChanged(cat: TrashCategory) = _state.update { it.copy(trashFilter = cat) }

    fun onToggleTrashUri(uri: Uri) {
        _state.update { cur ->
            val next = if (uri in cur.selectedTrashUris) cur.selectedTrashUris - uri else cur.selectedTrashUris + uri
            cur.copy(selectedTrashUris = next)
        }
    }

    fun onSelectAllVisibleTrash(uris: List<Uri>, selectAll: Boolean) {
        _state.update { cur ->
            val next = if (selectAll) cur.selectedTrashUris + uris else cur.selectedTrashUris - uris.toSet()
            cur.copy(selectedTrashUris = next)
        }
    }

    fun loadTrash(onMessage: (String) -> Unit, silent: Boolean = false) {
        if (!TrashCore.isSupported()) {
            _state.update { it.copy(hasLoadedTrash = true, isLoadingTrash = false, trashItems = emptyList()) }
            return
        }
        _state.update { it.copy(isLoadingTrash = true) }
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { TrashCore.queryTrashedItems(app) }
            _state.update {
                it.copy(
                    isLoadingTrash = false,
                    hasLoadedTrash = true,
                    trashItems = items,
                    selectedTrashUris = it.selectedTrashUris.intersect(items.map { x -> x.uri }.toSet())
                )
            }
            if (!silent) {
                if (items.isEmpty()) onMessage("Thùng rác hệ thống đang trống")
                else onMessage("Tìm thấy ${items.size} mục trong thùng rác")
            }
        }
    }

    fun removeTrashUris(removed: Set<Uri>) {
        if (removed.isEmpty()) return
        _state.update { cur ->
            cur.copy(
                trashItems = cur.trashItems.filterNot { it.uri in removed },
                selectedTrashUris = cur.selectedTrashUris - removed
            )
        }
    }

    fun onToggleUri(uri: Uri) {
        _state.update { cur ->
            val next = if (uri in cur.selectedToDelete) cur.selectedToDelete - uri else cur.selectedToDelete + uri
            cur.copy(selectedToDelete = next)
        }
    }

    fun onAddSafFolder(treeUri: Uri, onMessage: (String) -> Unit) {
        if (treeUri !in extraTreeUris) {
            extraTreeUris.add(treeUri)
        }
        val label = com.example.core.MediaStoreSaver.resolveTreeDisplayName(treeUri)
        _state.update { cur ->
            cur.copy(addedFolderLabels = (cur.addedFolderLabels + label).distinct())
        }
        onScan(onMessage)
    }

    fun onScan(onMessage: (String) -> Unit) {
        scanJob?.cancel()
        _state.update {
            it.copy(isScanning = true, progressDone = 0, progressTotal = 0, groups = emptyList(), selectedToDelete = emptySet())
        }
        scanJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val base = DuplicateFinderCore.scanMediaStore(app).toMutableList()
                for (tree in extraTreeUris.toList()) {
                    base.addAll(DuplicateFinderCore.scanSafTree(app, tree))
                }
                val unique = base.distinctBy { it.uri }
                val groups = DuplicateFinderCore.findDuplicateGroups(
                    files = unique,
                    openStream = { f -> runCatching { app.contentResolver.openInputStream(f.uri) }.getOrNull() },
                    isCancelled = { false },
                    onProgress = { done, total ->
                        _state.update { it.copy(progressDone = done, progressTotal = total) }
                    }
                )
                unique.size to groups
            }
            val (count, groups) = result
            val recommended = buildSet {
                for (g in groups) {
                    g.files.forEachIndexed { idx, file ->
                        if (idx != g.recommendedKeepIndex) add(file.uri)
                    }
                }
            }
            _state.update {
                it.copy(
                    isScanning = false,
                    hasScanned = true,
                    scannedCount = count,
                    groups = groups,
                    selectedToDelete = recommended
                )
            }
            if (groups.isEmpty()) onMessage("Không phát hiện tệp trùng trong $count tệp")
            else onMessage("Tìm thấy ${groups.size} nhóm trùng (đã đề xuất chọn bản thừa)")
        }
    }

    fun removeDeletedUris(deleted: Set<Uri>) {
        if (deleted.isEmpty()) return
        _state.update { cur ->
            val updatedGroups = cur.groups.mapNotNull { g ->
                val remaining = g.files.filterNot { it.uri in deleted }
                if (remaining.size < 2) null
                else g.copy(files = remaining, recommendedKeepIndex = DuplicateFinderCore.recommendKeepIndex(remaining))
            }
            cur.copy(groups = updatedGroups, selectedToDelete = cur.selectedToDelete - deleted)
        }
    }

    fun deleteSafFiles(targets: List<ScannedDuplicateFile>, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) {
                val ok = mutableSetOf<Uri>()
                for (f in targets) {
                    val deleted = runCatching { DocumentsContract.deleteDocument(app.contentResolver, f.uri) }.getOrDefault(false)
                    if (deleted) ok.add(f.uri)
                }
                ok
            }
            removeDeletedUris(removed)
            onMessage("Đã xóa ${removed.size} tệp")
        }
    }
}

@Composable
fun DuplicateFinderScreen(
    viewModel: DuplicateFinderViewModel,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    var pendingSafDelete by remember { mutableStateOf<List<ScannedDuplicateFile>>(emptyList()) }
    var pendingMediaDeleteUris by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var pendingTrashActionIsRestore by remember { mutableStateOf(false) }
    var pendingTrashUris by remember { mutableStateOf<Set<Uri>>(emptySet()) }

    val requiredPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasMediaPerms(): Boolean = requiredPerms.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMediaPerms()) {
            if (state.mode == CleanupMode.TRASH) viewModel.loadTrash(onShowMessage)
            else viewModel.onScan(onShowMessage)
        } else {
            onShowMessage("Cần cấp quyền đọc Ảnh/Video để quét")
        }
    }

    LaunchedEffect(state.mode) {
        if (state.mode == CleanupMode.TRASH && !state.hasLoadedTrash && !state.isLoadingTrash && TrashCore.isSupported()) {
            if (hasMediaPerms()) viewModel.loadTrash(onShowMessage, silent = true)
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            viewModel.onAddSafFolder(uri, onShowMessage)
        }
    }

    val deleteRequestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            if (pendingTrashUris.isNotEmpty()) {
                viewModel.removeTrashUris(pendingTrashUris)
                val msg = if (pendingTrashActionIsRestore) "Đã khôi phục ${pendingTrashUris.size} mục" else "Đã xóa vĩnh viễn ${pendingTrashUris.size} mục"
                onShowMessage(msg)
            } else {
                viewModel.removeDeletedUris(pendingMediaDeleteUris)
                onShowMessage("Đã xóa ${pendingMediaDeleteUris.size} tệp")
            }
        }
        pendingMediaDeleteUris = emptySet()
        pendingTrashUris = emptySet()
        pendingTrashActionIsRestore = false
    }

    val filteredTrash = remember(state.trashItems, state.trashFilter) {
        if (state.trashFilter == TrashCategory.ALL) state.trashItems
        else state.trashItems.filter { it.category == state.trashFilter }
    }
    val selectedTrashItems = remember(state.trashItems, state.selectedTrashUris) {
        state.trashItems.filter { it.uri in state.selectedTrashUris }
    }
    val selectedTrashBytes = remember(selectedTrashItems) { selectedTrashItems.sumOf { it.sizeBytes } }

    val filteredGroups = remember(state.groups, state.filter) {
        if (state.filter == DuplicateCategory.ALL) state.groups
        else state.groups.filter { it.category == state.filter }
    }
    val selectedFiles = remember(state.groups, state.selectedToDelete) {
        state.groups.flatMap { it.files }.filter { it.uri in state.selectedToDelete }
    }
    val selectedBytes = remember(selectedFiles) { selectedFiles.sumOf { it.sizeBytes } }

    if (pendingSafDelete.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingSafDelete = emptyList() },
            title = { Text("Xác nhận xóa tệp") },
            text = { Text("Xóa ${pendingSafDelete.size} tệp đã chọn khỏi thư mục đã cấp quyền?") },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = pendingSafDelete
                    pendingSafDelete = emptyList()
                    viewModel.deleteSafFiles(toDelete, onShowMessage)
                }) { Text("Xóa", color = semantics.error) }
            },
            dismissButton = { TextButton(onClick = { pendingSafDelete = emptyList() }) { Text("Hủy") } }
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
                    StudioFlatSection(verticalPadding = 12) {
                        StudioDropdownField(
                            label = "Chế độ",
                            selectedText = state.mode.label,
                            options = CleanupMode.entries,
                            selectedOption = state.mode,
                            optionLabel = { it.label },
                            onSelect = viewModel::onModeSelected,
                            testTag = "cleanup_mode_dropdown"
                        )
                    }

                    StudioSectionBand()

                    if (state.mode == CleanupMode.TRASH) {
                        StudioFlatSection(verticalPadding = 12) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StudioDropdownField(
                                    label = "Bộ lọc",
                                    selectedText = state.trashFilter.label,
                                    options = TrashCategory.entries,
                                    selectedOption = state.trashFilter,
                                    optionLabel = { it.label },
                                    onSelect = viewModel::onTrashFilterChanged,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        if (hasMediaPerms()) viewModel.loadTrash(onShowMessage)
                                        else permLauncher.launch(requiredPerms)
                                    },
                                    enabled = !state.isLoadingTrash
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "Quét lại", tint = colorScheme.primary)
                                }
                            }
                            Text(
                                text = "Hiển thị Thùng rác hệ thống Android (MediaStore). Thùng rác riêng của app khác (vd Zalo) cần xóa trong app đó.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            if (state.isLoadingTrash) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                            }
                        }

                        StudioSectionBand()

                        if (!TrashCore.isSupported()) {
                            StudioFlatSection(verticalPadding = 20) {
                                Text("Thùng rác hệ thống chỉ hỗ trợ từ Android 11 trở lên.", style = MaterialTheme.typography.bodyMedium, color = colorScheme.onSurfaceVariant)
                            }
                        } else if (filteredTrash.isEmpty() && !state.isLoadingTrash) {
                            StudioFlatSection(verticalPadding = 20) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Outlined.RestoreFromTrash, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(22.dp))
                                    Text(
                                        text = if (!state.hasLoadedTrash) "Bấm Quét thùng rác (cấp quyền Ảnh/Video) để kiểm tra các tệp đã xóa tạm." else "Thùng rác đang trống ở mục này.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            val totalTrashBytes = filteredTrash.sumOf { it.sizeBytes }
                            val allSelected = filteredTrash.isNotEmpty() && filteredTrash.all { it.uri in state.selectedTrashUris }
                            StudioFlatSection(verticalPadding = 10) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${filteredTrash.size} mục - ${VideoAdvisor.formatSize(totalTrashBytes.toDouble())}",
                                        style = MonoMetricStyle,
                                        color = colorScheme.primary
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (selectedTrashItems.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            TextButton(onClick = {
                                                val uris = selectedTrashItems.map { it.uri }
                                                pendingTrashUris = uris.toSet()
                                                pendingTrashActionIsRestore = true
                                                val sender = MediaStore.createTrashRequest(context.contentResolver, uris, false).intentSender
                                                deleteRequestLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                            }) { Text("Khôi phục") }
                                        }
                                        TextButton(onClick = { viewModel.onSelectAllVisibleTrash(filteredTrash.map { it.uri }, !allSelected) }) {
                                            Text(if (allSelected) "Bỏ chọn" else "Tất cả")
                                        }
                                    }
                                }
                                filteredTrash.forEachIndexed { idx, item ->
                                    val checked = item.uri in state.selectedTrashUris
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.onToggleTrashUri(item.uri) }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = { viewModel.onToggleTrashUri(item.uri) })
                                        if (item.category == TrashCategory.IMAGES || item.category == TrashCategory.VIDEO) {
                                            AsyncImage(
                                                model = item.uri,
                                                contentDescription = item.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(colorScheme.surfaceVariant)
                                            )
                                        } else {
                                            Icon(
                                                Icons.AutoMirrored.Outlined.InsertDriveFile,
                                                contentDescription = null,
                                                tint = colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            val meta = buildString {
                                                append(item.category.label)
                                                if (item.sizeBytes > 0L) append(" - ${VideoAdvisor.formatSize(item.sizeBytes.toDouble())}")
                                                val days = TrashCore.formatDaysLeft(item.dateExpiresSec)
                                                if (days.isNotBlank()) append(" - $days")
                                            }
                                            Text(
                                                text = meta,
                                                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                                                color = colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (idx < filteredTrash.lastIndex) HorizontalDivider(color = colorScheme.outline)
                                }
                            }
                        }
                    } else {
                    StudioFlatSection(verticalPadding = 12) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioDropdownField(
                                label = "Bộ lọc",
                                selectedText = state.filter.label,
                                options = DuplicateCategory.entries,
                                selectedOption = state.filter,
                                optionLabel = { it.label },
                                onSelect = viewModel::onFilterChanged,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { folderLauncher.launch(null) },
                                contentPadding = PaddingValues(horizontal = 10.dp)
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Thêm thư mục")
                            }
                        }
                        if (state.addedFolderLabels.isNotEmpty()) {
                            Text(
                                text = "Thư mục thêm: ${state.addedFolderLabels.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (state.isScanning) {
                            if (state.progressTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { (state.progressDone.toFloat() / state.progressTotal).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = colorScheme.primary
                                )
                                Text("Đang kiểm tra ${state.progressDone}/${state.progressTotal} tệp...", style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                                Text("Đang lập danh sách tệp...", style = MaterialTheme.typography.bodySmall, color = colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    StudioSectionBand()

                    if (!state.hasScanned && !state.isScanning) {
                        StudioFlatSection(verticalPadding = 20) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Outlined.CleaningServices, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(22.dp))
                                Text(
                                    text = "So khớp chính xác 100% (dung lượng + SHA-256), đề xuất giữ lại bản gốc. Bạn vẫn tự chọn xóa theo ý muốn.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (filteredGroups.isEmpty() && !state.isScanning) {
                        StudioFlatSection(verticalPadding = 20) {
                            Text("Không có tệp trùng ở mục này.", style = MaterialTheme.typography.bodyMedium, color = colorScheme.onSurfaceVariant)
                        }
                    } else {
                        val totalReclaim = filteredGroups.sumOf { it.reclaimableBytes }
                        StudioFlatSection(verticalPadding = 10) {
                            Text(
                                text = "${filteredGroups.size} nhóm trùng - Có thể giải phóng ${VideoAdvisor.formatSize(totalReclaim.toDouble())}",
                                style = MonoMetricStyle,
                                color = colorScheme.primary
                            )
                        }
                        filteredGroups.forEach { group ->
                            StudioSectionBand()
                            StudioFlatSection(verticalPadding = 10) {
                                Text(
                                    text = "${group.category.label} - ${VideoAdvisor.formatSize(group.sizeBytes.toDouble())}/tệp (${group.files.size} bản)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.onSurfaceVariant
                                )
                                group.files.forEachIndexed { idx, file ->
                                    val isKeep = idx == group.recommendedKeepIndex
                                    val checked = file.uri in state.selectedToDelete
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.onToggleUri(file.uri) }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = { viewModel.onToggleUri(file.uri) })
                                        if (file.category == DuplicateCategory.IMAGES || file.category == DuplicateCategory.VIDEO) {
                                            AsyncImage(
                                                model = file.uri,
                                                contentDescription = file.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(colorScheme.surfaceVariant)
                                            )
                                        } else {
                                            Icon(
                                                Icons.AutoMirrored.Outlined.InsertDriveFile,
                                                contentDescription = null,
                                                tint = colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                file.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    "${file.sourceLabel} - ${VideoAdvisor.formatSize(file.sizeBytes.toDouble())}",
                                                    style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                                                    color = colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = if (isKeep) semantics.success.copy(alpha = 0.14f) else colorScheme.primaryContainer
                                                ) {
                                                    Text(
                                                        text = if (isKeep) "Giữ" else "Trùng",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isKeep) semantics.success else colorScheme.primary,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (idx < group.files.lastIndex) HorizontalDivider(color = colorScheme.outline)
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        if (state.mode == CleanupMode.TRASH) {
            if (selectedTrashItems.isNotEmpty() && !state.isLoadingTrash && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                StudioPrimaryBottomBar(
                    label = "Xóa vĩnh viễn ${selectedTrashItems.size} mục (${VideoAdvisor.formatSize(selectedTrashBytes.toDouble())})",
                    enabled = true,
                    isDanger = true,
                    icon = Icons.Outlined.DeleteOutline,
                    onClick = {
                        val uris = selectedTrashItems.map { it.uri }
                        pendingTrashUris = uris.toSet()
                        pendingTrashActionIsRestore = false
                        val sender = MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
                        deleteRequestLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                )
            } else {
                StudioPrimaryBottomBar(
                    label = if (state.isLoadingTrash) "Đang quét..." else "Quét thùng rác",
                    enabled = !state.isLoadingTrash && TrashCore.isSupported(),
                    icon = Icons.Outlined.RestoreFromTrash,
                    onClick = {
                        if (hasMediaPerms()) viewModel.loadTrash(onShowMessage)
                        else permLauncher.launch(requiredPerms)
                    }
                )
            }
        } else if (selectedFiles.isNotEmpty() && !state.isScanning) {
            StudioPrimaryBottomBar(
                label = "Xóa ${selectedFiles.size} tệp (${VideoAdvisor.formatSize(selectedBytes.toDouble())})",
                enabled = true,
                isDanger = true,
                icon = Icons.Outlined.DeleteOutline,
                onClick = {
                    val mediaTargets = selectedFiles.filterNot { it.isFromSafTree }
                    val safTargets = selectedFiles.filter { it.isFromSafTree }
                    if (mediaTargets.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pendingMediaDeleteUris = mediaTargets.map { it.uri }.toSet()
                        val sender = MediaStore.createDeleteRequest(
                            context.contentResolver,
                            mediaTargets.map { it.uri }
                        ).intentSender
                        deleteRequestLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    } else if (mediaTargets.isNotEmpty()) {
                        onShowMessage("Android 10 trở xuống chỉ xóa trực tiếp tệp từ thư mục SAF")
                    }
                    if (safTargets.isNotEmpty()) {
                        pendingSafDelete = safTargets
                    }
                }
            )
        } else {
            StudioPrimaryBottomBar(
                label = if (state.isScanning) "Đang quét..." else "Quét tệp trùng",
                enabled = !state.isScanning,
                icon = Icons.Outlined.Search,
                onClick = {
                    if (hasMediaPerms()) viewModel.onScan(onShowMessage)
                    else permLauncher.launch(requiredPerms)
                }
            )
        }
    }
}
