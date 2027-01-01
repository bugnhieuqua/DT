package com.example.ui.tools

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import com.example.core.MediaStoreSaver
import com.example.core.QrCore
import com.example.core.UrlParser
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioPrimaryBottomBar
import com.example.ui.components.StudioSectionBand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class QrSubTab(val label: String) {
    CREATE("Tạo QR"),
    CAMERA("Quét camera"),
    SCAN("Quét từ ảnh")
}

data class QrToolUiState(
    val activeSubTab: QrSubTab = QrSubTab.CREATE,
    val contentInput: String = "",
    val logoBitmap: Bitmap? = null,
    val qrBitmap: Bitmap? = null,
    val isSaving: Boolean = false,
    val lastSavedUri: Uri? = null,
    val decodedText: String? = null,
    val scanError: String? = null,
    val isScanning: Boolean = false
)

class QrToolViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val mediaStoreSaver = MediaStoreSaver(application)
    private var generateJob: Job? = null

    private val _uiState = MutableStateFlow(QrToolUiState())
    val uiState: StateFlow<QrToolUiState> = _uiState.asStateFlow()

    fun applyModeHint(hint: String?) {
        when (hint) {
            "create" -> onSubTabSelected(QrSubTab.CREATE)
            "camera" -> onSubTabSelected(QrSubTab.CAMERA)
            "scan" -> onSubTabSelected(QrSubTab.SCAN)
        }
    }

    fun onCameraQrDetected(text: String) {
        _uiState.update { it.copy(decodedText = text, scanError = null) }
    }

    fun onClearDecoded() {
        _uiState.update { it.copy(decodedText = null, scanError = null) }
    }

    fun onSubTabSelected(tab: QrSubTab) = _uiState.update { it.copy(activeSubTab = tab) }

    fun onContentChanged(text: String) {
        _uiState.update { it.copy(contentInput = text, lastSavedUri = null) }
        scheduleQrRegenerate()
    }

    fun onLogoPicked(uri: Uri, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
            }
            if (bmp == null) { onMessage("Không đọc được ảnh logo"); return@launch }
            val oldLogo = _uiState.value.logoBitmap
            _uiState.update { it.copy(logoBitmap = bmp, lastSavedUri = null) }
            if (oldLogo != null && oldLogo !== bmp && !oldLogo.isRecycled) oldLogo.recycle()
            scheduleQrRegenerate()
        }
    }

    fun onClearLogo() {
        val old = _uiState.value.logoBitmap
        _uiState.update { it.copy(logoBitmap = null, lastSavedUri = null) }
        if (old != null && !old.isRecycled) old.recycle()
        scheduleQrRegenerate()
    }

    fun onSaveQr(onMessage: (String) -> Unit, onSavedUri: ((Uri, String) -> Unit)? = null) {
        val text = _uiState.value.contentInput.trim()
        if (text.isEmpty()) { onMessage("Nhập nội dung"); return }
        val existingUri = _uiState.value.lastSavedUri
        if (existingUri != null) {
            if (onSavedUri != null) onSavedUri(existingUri, "DT_QR.png")
            else onMessage("Ảnh QR này đã được lưu rồi")
            return
        }
        val logo = _uiState.value.logoBitmap?.takeIf { !it.isRecycled }
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = QrCore.generateQrBitmap(text, sizePx = 1024, centerLogo = logo)
                    val tmp = File(app.cacheDir, "qr_${System.currentTimeMillis()}.png")
                    try {
                        FileOutputStream(tmp).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out); out.flush() }
                        mediaStoreSaver.saveStudioImage(tmp, "DT_QR_${System.currentTimeMillis() % 100000}", "png", "image/png")
                    } finally {
                        bmp.recycle()
                        tmp.delete()
                    }
                }
            }
            _uiState.update { it.copy(isSaving = false) }
            result.onSuccess { saved ->
                _uiState.update { it.copy(lastSavedUri = saved.uri) }
                onMessage("Đã lưu ${saved.displayName}")
                val u = saved.uri
                if (u != null && onSavedUri != null) onSavedUri(u, saved.displayName)
            }.onFailure { err -> onMessage(err.localizedMessage ?: "Lưu thất bại") }
        }
    }

    fun onCopyQrImage(onMessage: (String) -> Unit) {
        val text = _uiState.value.contentInput.trim()
        if (text.isEmpty()) { onMessage("Nhập nội dung"); return }
        val logo = _uiState.value.logoBitmap?.takeIf { !it.isRecycled }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = QrCore.generateQrBitmap(text, sizePx = 1024, centerLogo = logo)
                    val dir = File(app.cacheDir, "shared_qr").apply { mkdirs() }
                    val tmp = File(dir, "dt_qr_clip.png")
                    try {
                        FileOutputStream(tmp).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out); out.flush() }
                    } finally {
                        bmp.recycle()
                    }
                    FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", tmp)
                }
            }
            result.onSuccess { uri ->
                val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newUri(app.contentResolver, "DT Studio QR", uri))
                onMessage("Đã copy ảnh QR")
            }.onFailure { err ->
                onMessage(err.localizedMessage ?: "Copy ảnh QR thất bại")
            }
        }
    }

    fun onScanImagePicked(uri: Uri) {
        _uiState.update { it.copy(isScanning = true, scanError = null, decodedText = null) }
        viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
                    try { QrCore.decodeQrBitmap(bmp) } finally { bmp.recycle() }
                }.getOrNull()
            }
            _uiState.update {
                if (!decoded.isNullOrBlank()) it.copy(isScanning = false, decodedText = decoded, scanError = null)
                else it.copy(isScanning = false, decodedText = null, scanError = "Không tìm thấy mã QR")
            }
        }
    }

    private fun scheduleQrRegenerate() {
        generateJob?.cancel()
        val text = _uiState.value.contentInput.trim()
        if (text.isEmpty()) {
            _uiState.update { it.copy(qrBitmap = null) }
            return
        }
        val logo = _uiState.value.logoBitmap?.takeIf { !it.isRecycled }
        generateJob = viewModelScope.launch {
            delay(150L)
            val bmp = withContext(Dispatchers.Default) {
                runCatching { QrCore.generateQrBitmap(text, sizePx = 768, centerLogo = logo) }.getOrNull()
            }
            _uiState.update { it.copy(qrBitmap = bmp) }
        }
    }

    override fun onCleared() {
        generateJob?.cancel()
        _uiState.value.logoBitmap?.takeIf { !it.isRecycled }?.recycle()
        _uiState.value.qrBitmap?.takeIf { !it.isRecycled }?.recycle()
        super.onCleared()
    }
}

@Composable
fun QrToolScreen(
    viewModel: QrToolViewModel,
    onShowMessage: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareImageUri: (Uri, String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onLogoPicked(uri, onShowMessage)
    }
    val scanPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onScanImagePicked(uri)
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
                            selectedText = state.activeSubTab.label,
                            options = QrSubTab.entries,
                            selectedOption = state.activeSubTab,
                            optionLabel = { it.label },
                            onSelect = viewModel::onSubTabSelected,
                            testTag = "qr_mode_dropdown"
                        )
                    }

                    StudioSectionBand()

                    if (state.activeSubTab == QrSubTab.CREATE) {
                        StudioFlatSection(verticalPadding = 14) {
                            OutlinedTextField(
                                value = state.contentInput,
                                onValueChange = viewModel::onContentChanged,
                                modifier = Modifier.fillMaxWidth().testTag("qr_content_input"),
                                minLines = 2,
                                maxLines = 4,
                                placeholder = { Text("Nhập nội dung") },
                                trailingIcon = {
                                    if (state.contentInput.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.onContentChanged("") }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Xóa", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colorScheme.primary,
                                    unfocusedBorderColor = colorScheme.outline,
                                    focusedContainerColor = colorScheme.surfaceVariant,
                                    unfocusedContainerColor = colorScheme.surfaceVariant
                                )
                            )

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { logoPicker.launch(arrayOf("image/*")) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (state.logoBitmap == null) "Logo giữa" else "Đổi logo")
                                }
                                Row {
                                    if (state.logoBitmap != null) {
                                        IconButton(onClick = viewModel::onClearLogo) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Gỡ logo", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.onCopyQrImage(onShowMessage) },
                                        enabled = state.contentInput.isNotBlank() && !state.isSaving,
                                        modifier = Modifier.testTag("qr_copy_image_button")
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy ảnh QR", modifier = Modifier.size(19.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            val existing = state.lastSavedUri
                                            if (existing != null) onShareImageUri(existing, "DT_QR.png")
                                            else viewModel.onSaveQr(onShowMessage) { u, n -> onShareImageUri(u, n) }
                                        },
                                        enabled = state.contentInput.isNotBlank() && !state.isSaving
                                    ) {
                                        Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(19.dp))
                                    }
                                }
                            }
                        }

                        StudioSectionBand()

                        StudioFlatSection(verticalPadding = 18) {
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                val bmp = state.qrBitmap
                                if (bmp != null && !bmp.isRecycled) {
                                    val img = remember(bmp) { bmp.asImageBitmap() }
                                    Box(
                                        modifier = Modifier
                                            .widthIn(max = 240.dp)
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White)
                                            .padding(8.dp)
                                    ) {
                                        Image(bitmap = img, contentDescription = "QR", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                    }
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.QrCode2,
                                        contentDescription = null,
                                        tint = colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                        modifier = Modifier.size(110.dp)
                                    )
                                }
                            }
                        }
                    } else if (state.activeSubTab == QrSubTab.CAMERA) {
                        QrCameraSection(
                            decodedText = state.decodedText,
                            onDetected = viewModel::onCameraQrDetected,
                            onClear = viewModel::onClearDecoded,
                            onCopyText = { txt -> onCopyText(txt); onShowMessage("Đã sao chép") },
                            onOpenUrl = onOpenUrl
                        )
                    } else {
                        StudioFlatSection(verticalPadding = 16) {
                            state.scanError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colorScheme.error) }
                            state.decodedText?.let { decoded ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colorScheme.surfaceVariant)
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SelectionContainer {
                                        Text(decoded, style = MaterialTheme.typography.bodyMedium, color = colorScheme.onSurface)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onCopyText(decoded); onShowMessage("Đã sao chép") }) {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Sao chép")
                                        }
                                        if (UrlParser.isValidHttpUrl(decoded.trim())) {
                                            TextButton(onClick = { onOpenUrl(decoded.trim()) }) {
                                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Mở")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.activeSubTab == QrSubTab.CREATE) {
            StudioPrimaryBottomBar(
                label = "Lưu PNG 1024px",
                enabled = state.contentInput.isNotBlank() && !state.isSaving,
                icon = Icons.Outlined.SaveAlt,
                onClick = { viewModel.onSaveQr(onShowMessage) },
                testTag = "qr_save_button"
            )
        } else if (state.activeSubTab == QrSubTab.SCAN) {
            StudioPrimaryBottomBar(
                label = if (state.isScanning) "Đang quét..." else "Chọn ảnh QR",
                enabled = !state.isScanning,
                icon = Icons.Outlined.QrCodeScanner,
                onClick = { scanPicker.launch(arrayOf("image/*")) },
                testTag = "qr_scan_pick_button"
            )
        }
    }
}

@Composable
private fun QrCameraSection(
    decodedText: String?,
    onDetected: (String) -> Unit,
    onClear: () -> Unit,
    onCopyText: (String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val colorScheme = MaterialTheme.colorScheme

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    StudioFlatSection(verticalPadding = 14) {
        if (!hasPermission) {
            Text("Cần quyền camera để quét mã QR trực tiếp.", style = MaterialTheme.typography.bodyMedium, color = colorScheme.onSurfaceVariant)
            TextButton(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Cấp quyền camera")
            }
            return@StudioFlatSection
        }

        val executor = remember { Executors.newSingleThreadExecutor() }
        val pauseFlag = remember { AtomicBoolean(false) }
        pauseFlag.set(!decodedText.isNullOrBlank())

        DisposableEffect(Unit) {
            onDispose {
                runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
                executor.shutdown()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener({
                        val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(executor) { imageProxy ->
                            try {
                                if (!pauseFlag.get()) {
                                    val plane = imageProxy.planes.firstOrNull()
                                    if (plane != null) {
                                        val buf = plane.buffer
                                        val data = ByteArray(buf.remaining())
                                        buf.get(data)
                                        val text = QrCore.decodeQrFromYPlane(
                                            yData = data,
                                            width = imageProxy.width,
                                            height = imageProxy.height,
                                            rowStride = plane.rowStride,
                                            rotationDegrees = imageProxy.imageInfo.rotationDegrees
                                        )
                                        if (!text.isNullOrBlank()) {
                                            pauseFlag.set(true)
                                            previewView.post {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onDetected(text)
                                            }
                                        }
                                    }
                                }
                            } finally {
                                imageProxy.close()
                            }
                        }
                        runCatching {
                            provider.unbindAll()
                            boundCamera = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )
            Box(
                modifier = Modifier
                    .size(190.dp)
                    .align(Alignment.Center)
                    .border(2.dp, colorScheme.primary, RoundedCornerShape(16.dp))
            )
            IconButton(
                onClick = {
                    val next = !torchOn
                    torchOn = next
                    boundCamera?.cameraControl?.enableTorch(next)
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            ) {
                Icon(
                    imageVector = if (torchOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                    contentDescription = "Đèn flash",
                    tint = Color.White
                )
            }
        }

        if (!decodedText.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colorScheme.surfaceVariant)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SelectionContainer {
                    Text(decodedText, style = MaterialTheme.typography.bodyMedium, color = colorScheme.onSurface)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { onCopyText(decodedText) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sao chép")
                    }
                    if (UrlParser.isValidHttpUrl(decodedText.trim())) {
                        TextButton(onClick = { onOpenUrl(decodedText.trim()) }) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mở")
                        }
                    }
                    TextButton(onClick = onClear) {
                        Text("Quét tiếp")
                    }
                }
            }
        } else {
            Text(
                text = "Đưa mã QR vào khung ngắm để tự động quét.",
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}
