package com.example.ui.tools

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.DriveAnyFile
import com.example.core.DriveFileKind
import com.example.core.DriveFolderScanResult
import com.example.core.GoogleDriveHandler
import com.example.core.MediaStoreSaver
import com.example.core.SaveResult
import com.example.core.UrlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class DriveFilesUiState(
    val urlInput: String = "",
    val lastScannedUrl: String = "",
    val folderTitle: String = "",
    val files: List<DriveAnyFile> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val filterKind: DriveFileKind = DriveFileKind.ALL,
    val searchQuery: String = "",
    val isScanning: Boolean = false,
    val isDownloading: Boolean = false,
    val progressPercent: Float = 0f,
    val statusText: String = "",
    val savedResults: List<Triple<SaveResult, String, Long>> = emptyList()
)

class DriveFilesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val handler = GoogleDriveHandler()
    private val saver = MediaStoreSaver(application)
    private val activeCall = AtomicReference<Call?>(null)
    private val cancelFlag = AtomicBoolean(false)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(DriveFilesUiState())
    val state: StateFlow<DriveFilesUiState> = _state.asStateFlow()

    fun onUrlChanged(v: String) = _state.update { it.copy(urlInput = v) }
    fun onFilterChanged(k: DriveFileKind) = _state.update { it.copy(filterKind = k) }
    fun onSearchChanged(q: String) = _state.update { it.copy(searchQuery = q) }
    fun onClearInput() = _state.update {
        it.copy(urlInput = "", lastScannedUrl = "", files = emptyList(), selectedIds = emptySet(), folderTitle = "", savedResults = emptyList())
    }

    fun onScanIfChanged(rawUrl: String, onMessage: (String) -> Unit) {
        val url = UrlParser.extractUrls(rawUrl).firstOrNull() ?: rawUrl.trim()
        if (url.isBlank()) return
        val cur = _state.value
        if (url == cur.lastScannedUrl && (cur.files.isNotEmpty() || cur.isScanning)) return
        _state.update { it.copy(urlInput = url) }
        onScan(onMessage)
    }

    fun onToggleSelect(id: String) {
        _state.update { cur ->
            val next = if (id in cur.selectedIds) cur.selectedIds - id else cur.selectedIds + id
            cur.copy(selectedIds = next)
        }
    }

    fun onSelectVisible(ids: List<String>, selectAll: Boolean) {
        _state.update { cur ->
            val next = if (selectAll) cur.selectedIds + ids else cur.selectedIds - ids.toSet()
            cur.copy(selectedIds = next)
        }
    }

    fun onScan(onMessage: (String) -> Unit) {
        val url = UrlParser.extractUrls(_state.value.urlInput).firstOrNull() ?: _state.value.urlInput.trim()
        if (url.isBlank()) {
            onMessage("Dán liên kết Google Drive")
            return
        }
        cancelCurrent()
        cancelFlag.set(false)
        _state.update { it.copy(isScanning = true, statusText = "Đang quét...") }
        activeJob = viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    if (UrlParser.isGoogleDriveFolderUrl(url)) {
                        handler.listFolderAllFiles(
                            folderUrl = url,
                            isCancelled = { cancelFlag.get() },
                            onCallCreated = { activeCall.set(it) }
                        )
                    } else {
                        val fid = UrlParser.extractGoogleDriveFileId(url)
                            ?: error("Liên kết Drive không hợp lệ")
                        val preview = handler.toPreview(url) { activeCall.set(it) }
                        DriveFolderScanResult(
                            title = preview.title,
                            files = listOf(
                                DriveAnyFile(
                                    id = fid,
                                    name = preview.title,
                                    url = url,
                                    kind = GoogleDriveHandler.classifyDriveFile(preview.title)
                                )
                            )
                        )
                    }
                }
            }
            activeCall.set(null)
            res.onSuccess { scan ->
                _state.update {
                    it.copy(
                        isScanning = false,
                        lastScannedUrl = url,
                        folderTitle = scan.title,
                        files = scan.files,
                        selectedIds = scan.files.map { f -> f.id }.toSet(),
                        statusText = "${scan.files.size} tệp"
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isScanning = false, statusText = "") }
                onMessage(err.localizedMessage ?: "Không đọc được Drive")
            }
        }
    }

    fun onDownloadSelected(onMessage: (String) -> Unit) {
        val cur = _state.value
        if (cur.isDownloading) return
        val targets = cur.files.filter { it.id in cur.selectedIds }.distinctBy { it.id }
        if (targets.isEmpty()) {
            onMessage("Chọn ít nhất 1 tệp")
            return
        }
        cancelCurrent()
        cancelFlag.set(false)
        _state.update { it.copy(isDownloading = true, progressPercent = 0f, savedResults = emptyList()) }
        activeJob = viewModelScope.launch {
            val tmpDir = File(app.cacheDir, "dt_drive_${System.currentTimeMillis()}").apply { mkdirs() }
            val saved = mutableListOf<Triple<SaveResult, String, Long>>()
            try {
                withContext(Dispatchers.IO) {
                    targets.forEachIndexed { idx, file ->
                        if (cancelFlag.get()) return@withContext
                        _state.update { it.copy(progressPercent = ((idx * 100f) / targets.size).coerceIn(0f, 100f), statusText = "(${idx + 1}/${targets.size}) ${UrlParser.truncateDisplay(file.name, 30)}") }
                        val (raw, rawName, mime) = handler.downloadAnyFile(
                            fileId = file.id,
                            fallbackName = file.name,
                            tempDir = tmpDir,
                            onCallCreated = { activeCall.set(it) },
                            onProgress = { p ->
                                _state.update { it.copy(progressPercent = ((idx * 100f + p) / targets.size).coerceIn(0f, 100f)) }
                            }
                        )
                        if (cancelFlag.get()) {
                            raw.delete()
                            return@withContext
                        }
                        val bytes = raw.length()
                        val ext = UrlParser.extensionOf(rawName)
                        val base = rawName.substringBeforeLast('.', rawName)
                        val sr = saver.saveStudioDownload(raw, base, ext, mime)
                        raw.delete()
                        saved.add(Triple(sr, mime, bytes))
                    }
                }
                val totalBytes = saved.sumOf { it.third }
                val msg = if (cancelFlag.get()) "Đã hủy" else "Đã lưu ${saved.size} tệp (${com.example.core.VideoAdvisor.formatSize(totalBytes.toDouble())}) vào Downloads/DT Studio"
                _state.update { it.copy(isDownloading = false, progressPercent = 100f, savedResults = saved, statusText = msg) }
                onMessage(msg)
            } catch (e: Exception) {
                _state.update { it.copy(isDownloading = false, savedResults = saved) }
                onMessage(e.localizedMessage ?: "Tải thất bại")
            } finally {
                activeCall.set(null)
                tmpDir.deleteRecursively()
            }
        }
    }

    fun cancelCurrent() {
        cancelFlag.set(true)
        activeCall.getAndSet(null)?.cancel()
        activeJob?.cancel()
        activeJob = null
        _state.update { it.copy(isScanning = false, isDownloading = false) }
    }
}
