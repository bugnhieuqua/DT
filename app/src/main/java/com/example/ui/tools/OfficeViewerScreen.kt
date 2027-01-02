package com.example.ui.tools

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.DeviceDocument
import com.example.core.DocumentsCore
import com.example.core.OfficeViewMode
import com.example.core.OfficeViewerCore
import com.example.core.VideoAdvisor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

@Composable
fun OfficeViewerDialog(
    doc: DeviceDocument,
    isDarkTheme: Boolean,
    onClose: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onCopyText: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val mode = remember(doc.name, doc.mimeType) {
        OfficeViewerCore.classifyViewMode(doc.name, doc.mimeType)
    }
    val canSearch = mode in setOf(
        OfficeViewMode.TXT,
        OfficeViewMode.DOCX,
        OfficeViewMode.SPREADSHEET,
        OfficeViewMode.PPTX
    )
    val canZoom = mode in setOf(
        OfficeViewMode.PDF,
        OfficeViewMode.TXT,
        OfficeViewMode.DOCX,
        OfficeViewMode.SPREADSHEET,
        OfficeViewMode.PPTX
    )

    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var matchTotal by remember { mutableIntStateOf(0) }
    var matchCurrent by remember { mutableIntStateOf(0) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var buttonZoomSeq by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var allowOversized by remember(doc.uri) { mutableStateOf(!OfficeViewerCore.isOversized(doc.sizeBytes)) }

    val colorScheme = MaterialTheme.colorScheme

    fun parseHitResult(jsonRaw: String?) {
        val cleaned = jsonRaw?.trim().orEmpty()
        if (cleaned.isEmpty() || cleaned == "null") return
        runCatching {
            val unwrapped = if (cleaned.startsWith("\"") && cleaned.endsWith("\"")) {
                JSONObject("{\"v\":$cleaned}").getString("v")
            } else cleaned
            val obj = JSONObject(unwrapped)
            matchTotal = obj.optInt("total", 0)
            matchCurrent = obj.optInt("current", 0)
        }
    }

    LaunchedEffect(searchQuery, webViewRef, mode) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (mode == OfficeViewMode.TXT || mode == OfficeViewMode.PDF || mode == OfficeViewMode.LEGACY_EXTERNAL) return@LaunchedEffect
        val quoted = JSONObject.quote(searchQuery)
        wv.evaluateJavascript("window.dtFind && window.dtFind($quoted)") { res -> parseHitResult(res) }
    }

    // Only apply explicit CSS zoom when +/- buttons are tapped so native WebView pinch stays fluid
    LaunchedEffect(buttonZoomSeq, webViewRef) {
        if (buttonZoomSeq == 0) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        wv.evaluateJavascript("window.dtSetZoom && window.dtSetZoom($zoomScale)", null)
    }

    LaunchedEffect(isDarkTheme, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.evaluateJavascript("window.dtSetTheme && window.dtSetTheme($isDarkTheme)", null)
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(colorScheme.background)
                .systemBarsPadding(),
            color = colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.surface)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = doc.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = colorScheme.onSurface
                        )
                        val meta = buildList {
                            add(doc.category.badge)
                            if (doc.sizeBytes > 0L) add(VideoAdvisor.formatSize(doc.sizeBytes.toDouble()))
                        }.joinToString(" - ")
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (canSearch) {
                        IconButton(onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        }) {
                            Icon(
                                if (searchOpen) Icons.Outlined.Close else Icons.Outlined.Search,
                                contentDescription = "Tìm chữ"
                            )
                        }
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở bằng ứng dụng khác")
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ")
                    }
                }
                HorizontalDivider(color = colorScheme.outline)

                // Search bar
                if (searchOpen && canSearch) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colorScheme.surface)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("Tìm trong tài liệu...") },
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colorScheme.primary,
                                unfocusedBorderColor = colorScheme.outline
                            )
                        )
                        if (searchQuery.isNotBlank()) {
                            Text(
                                text = "$matchCurrent/$matchTotal",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                        if (mode != OfficeViewMode.TXT) {
                            IconButton(
                                onClick = {
                                    webViewRef?.evaluateJavascript("window.dtFindNext && window.dtFindNext(-1)") { res ->
                                        parseHitResult(res)
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) { Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Trước") }
                            IconButton(
                                onClick = {
                                    webViewRef?.evaluateJavascript("window.dtFindNext && window.dtFindNext(1)") { res ->
                                        parseHitResult(res)
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Sau") }
                        }
                    }
                    HorizontalDivider(color = colorScheme.outline)
                }

                // Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        mode == OfficeViewMode.LEGACY_EXTERNAL -> LegacyExternalCard(
                            fileName = doc.name,
                            onOpenExternal = onOpenExternal,
                            onShare = onShare
                        )
                        mode == OfficeViewMode.PDF -> PdfRendererViewer(
                            uri = doc.uri,
                            zoomScale = zoomScale,
                            onZoomChange = { zoomScale = it },
                            onOpenExternal = onOpenExternal
                        )
                        mode == OfficeViewMode.TXT -> TxtOfflineViewer(
                            uri = doc.uri,
                            searchQuery = searchQuery,
                            zoomScale = zoomScale,
                            onZoomChange = { zoomScale = it },
                            onMatchCount = { total ->
                                matchTotal = total
                                matchCurrent = if (total > 0) 1 else 0
                            },
                            onCopyText = onCopyText,
                            onShowMessage = onShowMessage
                        )
                        !allowOversized -> OversizedWarningCard(
                            sizeBytes = doc.sizeBytes,
                            onProceed = { allowOversized = true },
                            onOpenExternal = onOpenExternal
                        )
                        else -> WebOfficeViewer(
                            doc = doc,
                            mode = mode,
                            isDarkTheme = isDarkTheme,
                            onWebViewReady = { webViewRef = it }
                        )
                    }
                }

                // Bottom zoom bar
                if (canZoom && (mode == OfficeViewMode.PDF || mode == OfficeViewMode.TXT || allowOversized)) {
                    HorizontalDivider(color = colorScheme.outline)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        IconButton(
                            onClick = {
                                zoomScale = (zoomScale - 0.2f).coerceAtLeast(0.6f)
                                buttonZoomSeq++
                            },
                            modifier = Modifier.size(36.dp)
                        ) { Icon(Icons.Outlined.Remove, contentDescription = "Thu nhỏ") }
                        Text(
                            text = "${(zoomScale * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        IconButton(
                            onClick = {
                                zoomScale = (zoomScale + 0.2f).coerceAtMost(3.0f)
                                buttonZoomSeq++
                            },
                            modifier = Modifier.size(36.dp)
                        ) { Icon(Icons.Outlined.Add, contentDescription = "Phóng to") }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegacyExternalCard(
    fileName: String,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Outlined.Description,
            contentDescription = null,
            tint = colorScheme.primary,
            modifier = Modifier.size(56.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Định dạng cũ chưa hỗ trợ xem trực tiếp",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = fileName,
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onOpenExternal,
                colors = ButtonDefaults.buttonColors(containerColor = colorScheme.primary)
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Mở bằng app khác")
            }
            OutlinedButton(onClick = onShare) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Chia sẻ")
            }
        }
    }
}

@Composable
private fun OversizedWarningCard(
    sizeBytes: Long,
    onProceed: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Tệp khá lớn (${VideoAdvisor.formatSize(sizeBytes.toDouble())})",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Mở tệp > 25 MB trong WebView có thể chậm hoặc tốn RAM trên máy cấu hình thấp.",
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onProceed,
                colors = ButtonDefaults.buttonColors(containerColor = colorScheme.primary)
            ) { Text("Vẫn mở") }
            OutlinedButton(onClick = onOpenExternal) { Text("Mở ngoài") }
        }
    }
}

@Composable
private fun TxtOfflineViewer(
    uri: Uri,
    searchQuery: String,
    zoomScale: Float,
    onZoomChange: (Float) -> Unit,
    onMatchCount: (Int) -> Unit,
    onCopyText: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val latestZoom by rememberUpdatedState(zoomScale)
    var content by remember(uri) { mutableStateOf<String?>(null) }
    var loadError by remember(uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            runCatching { DocumentsCore.readTextPreview(context, uri, maxChars = 200_000) }
        }.onSuccess { text ->
            content = text.ifEmpty { "(Tệp trống)" }
            loadError = null
        }.onFailure { err ->
            loadError = err.localizedMessage ?: "Không đọc được tệp"
        }
    }

    val (highlighted, matchCount) = remember(content, searchQuery) {
        val raw = content.orEmpty()
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            buildAnnotatedString { append(raw) } to 0
        } else {
            val lowerRaw = raw.lowercase(Locale.ROOT)
            val lowerQ = q.lowercase(Locale.ROOT)
            var count = 0
            val result = buildAnnotatedString {
                append(raw)
                var pos = 0
                while (true) {
                    val idx = lowerRaw.indexOf(lowerQ, pos)
                    if (idx < 0) break
                    addStyle(
                        SpanStyle(
                            background = Color(0xFFFDE047),
                            color = Color(0xFF111111)
                        ),
                        idx,
                        idx + q.length
                    )
                    count++
                    pos = idx + q.length
                }
            }
            result to count
        }
    }

    LaunchedEffect(matchCount) {
        onMatchCount(matchCount)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            val zoomChange = event.calculateZoom()
                            if (zoomChange != 1f) {
                                onZoomChange((latestZoom * zoomChange).coerceIn(0.6f, 3.0f))
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        when {
            loadError != null -> Text(
                text = loadError.orEmpty(),
                color = colorScheme.error,
                modifier = Modifier.padding(20.dp)
            )
            content == null -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = colorScheme.primary
            )
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(onClick = {
                            onCopyText(content.orEmpty())
                            onShowMessage("Đã sao chép văn bản")
                        }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sao chép")
                        }
                    }
                    SelectionContainer {
                        Text(
                            text = highlighted,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = (13f * zoomScale).coerceIn(9f, 36f).sp,
                                lineHeight = (19f * zoomScale).coerceIn(13f, 52f).sp
                            ),
                            color = colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfRendererViewer(
    uri: Uri,
    zoomScale: Float,
    onZoomChange: (Float) -> Unit,
    onOpenExternal: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    val mutex = remember(uri) { Mutex() }

    var pfd by remember(uri) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var renderer by remember(uri) { mutableStateOf<PdfRenderer?>(null) }
    var pageCount by remember(uri) { mutableIntStateOf(0) }
    var pageRatios by remember(uri) { mutableStateOf<Map<Int, Float>>(emptyMap()) }
    var loadError by remember(uri) { mutableStateOf<String?>(null) }
    var panX by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(zoomScale) {
        if (zoomScale <= 1.02f) panX = 0f
    }

    LaunchedEffect(uri) {
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val fd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: error("Không mở được tệp PDF")
                val r = PdfRenderer(fd)
                fd to r
            }
        }
        opened.onSuccess { (fd, r) ->
            pfd = fd
            renderer = r
            pageCount = r.pageCount
            loadError = if (r.pageCount == 0) "Tệp PDF không có trang nào" else null
        }.onFailure { err ->
            loadError = err.localizedMessage ?: "Không mở được PDF (có thể tệp đặt mật khẩu)"
        }
    }

    DisposableEffect(uri) {
        onDispose {
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
        }
    }

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    val latestZoom by rememberUpdatedState(zoomScale)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            val zoomChange = event.calculateZoom()
                            val pan = event.calculatePan()
                            val nextZoom = (latestZoom * zoomChange).coerceIn(0.6f, 3.0f)
                            if (zoomChange != 1f) onZoomChange(nextZoom)
                            if (nextZoom > 1.02f) {
                                panX = (panX + pan.x).coerceIn(-600f * nextZoom, 600f * nextZoom)
                            }
                            event.changes.forEach { it.consume() }
                        } else if (pressed == 1 && latestZoom > 1.02f) {
                            val pan = event.calculatePan()
                            if (kotlin.math.abs(pan.x) > kotlin.math.abs(pan.y) * 1.2f) {
                                panX = (panX + pan.x).coerceIn(-600f * latestZoom, 600f * latestZoom)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        when {
            loadError != null -> Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = loadError.orEmpty(), color = colorScheme.error)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onOpenExternal) { Text("Mở bằng ứng dụng khác") }
            }
            pageCount == 0 -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = colorScheme.primary
            )
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp)
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panX
                        },
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(count = pageCount, key = { it }) { idx ->
                        val activeRenderer = renderer
                        var bmp by remember(uri, idx) { mutableStateOf<Bitmap?>(null) }

                        LaunchedEffect(activeRenderer, idx) {
                            val r = activeRenderer ?: return@LaunchedEffect
                            val rendered = withContext(Dispatchers.IO) {
                                mutex.withLock {
                                    runCatching {
                                        r.openPage(idx).use { page ->
                                            val ratio = page.width.toFloat() / page.height.toFloat().coerceAtLeast(1f)
                                            val targetW = 1280
                                            val targetH = (targetW / ratio).toInt().coerceIn(200, 2600)
                                            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                            Canvas(out).drawColor(AndroidColor.WHITE)
                                            page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            out to ratio
                                        }
                                    }.getOrNull()
                                }
                            }
                            if (rendered != null) {
                                pageRatios = pageRatios + (idx to rendered.second)
                                bmp = rendered.first
                            }
                        }

                        DisposableEffect(uri, idx) {
                            onDispose {
                                bmp?.let { if (!it.isRecycled) it.recycle() }
                            }
                        }

                        val aspect = pageRatios[idx] ?: 0.707f
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.White,
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspect)
                        ) {
                            val cur = bmp
                            if (cur != null && !cur.isRecycled) {
                                Image(
                                    bitmap = cur.asImageBitmap(),
                                    contentDescription = "Trang ${idx + 1}",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.dp,
                                        color = colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.68f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Text(
                        text = "$currentPage / $pageCount",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebOfficeViewer(
    doc: DeviceDocument,
    mode: OfficeViewMode,
    isDarkTheme: Boolean,
    onWebViewReady: (WebView?) -> Unit
) {
    val context = LocalContext.current
    val initialUrl = remember(doc.uri, mode) {
        OfficeViewerCore.buildViewerUrl(mode, doc.name, isDarkTheme)
    }

    var webView by remember(doc.uri) { mutableStateOf<WebView?>(null) }

    DisposableEffect(doc.uri) {
        onDispose {
            onWebViewReady(null)
            webView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            webView = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                setBackgroundColor(if (isDarkTheme) AndroidColor.parseColor("#0F0E11") else AndroidColor.parseColor("#F4F2F4"))
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        return true
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse {
                        val reqUri = request?.url
                            ?: return forbiddenResponse()
                        val host = reqUri.host
                        val path = reqUri.path
                        if (OfficeViewerCore.isLocalDocRequest(host, path)) {
                            return runCatching {
                                val stream = ctx.contentResolver.openInputStream(doc.uri)
                                    ?: return notFoundResponse()
                                WebResourceResponse(
                                    doc.mimeType.ifBlank { "application/octet-stream" },
                                    null,
                                    200,
                                    "OK",
                                    mapOf("Cache-Control" to "no-store"),
                                    stream
                                )
                            }.getOrElse { notFoundResponse() }
                        }
                        val assetPath = OfficeViewerCore.resolveSafeAssetPath(host, path)
                            ?: return forbiddenResponse()
                        return runCatching {
                            val stream = ctx.assets.open(assetPath)
                            WebResourceResponse(
                                OfficeViewerCore.mimeForAsset(assetPath),
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Cache-Control" to "no-store"),
                                stream
                            )
                        }.getOrElse { notFoundResponse() }
                    }
                }
                loadUrl(initialUrl)
                webView = this
                onWebViewReady(this)
            }
        }
    )
}

private fun forbiddenResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    403,
    "Forbidden",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0))
)

private fun notFoundResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    404,
    "Not Found",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0))
)
