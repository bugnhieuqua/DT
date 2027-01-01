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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.NhacApplication
import com.example.core.AdviceLevel
import com.example.core.CompressCodec
import com.example.core.CompressMode
import com.example.core.CompressOptions
import com.example.core.CompressPreset
import com.example.core.CompressResolution
import com.example.core.CompressionAdvice
import com.example.core.EngineStatus
import com.example.core.SelectedVideoItem
import com.example.core.UrlParser
import com.example.core.VideoAdvisor
import com.example.core.VideoCompressCore
import com.example.service.VideoCompressService
import com.example.service.VideoCompressSessionHolder
import com.example.service.VideoCompressSessionState
import com.example.service.VideoJobRequest
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioPrimaryBottomBar
import com.example.ui.components.StudioSectionBand
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VideoTaskMode(val label: String, val hint: String) {
    COMPRESS("Nén video", "compress"),
    EXTRACT_MP3("Tách MP3", "extract_mp3"),
    TRIM("Cắt nhanh", "trim"),
    CONCAT("Ghép video", "concat"),
    GIF("Tạo GIF", "gif")
}

data class VideoHubUiState(
    val mode: VideoTaskMode = VideoTaskMode.COMPRESS,
    val selectedVideos: List<SelectedVideoItem> = emptyList(),
    val isProbing: Boolean = false,
    val options: CompressOptions = CompressOptions(),
    val targetMbText: String = "25",
    val trimStartText: String = "00:00",
    val trimEndText: String = "00:15",
    val trimError: String? = null,
    val mp3BitrateKbps: Int = 192,
    val gifFps: Int = 15,
    val gifWidthPx: Int = 480,
    val advice: CompressionAdvice = VideoAdvisor.analyzeCompression(emptyList(), CompressOptions())
)

/**
 * Unified ViewModel for all 5 video tasks:
 * - Probes video metadata strictly on Dispatchers.IO (fixes main-thread ANR).
 * - Keeps selected files & settings across screen rotation.
 * - Dispatches every job through VideoCompressService foreground service.
 */
class VideoHubViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as NhacApplication
    val sessionState: StateFlow<VideoCompressSessionState> = VideoCompressSessionHolder.state

    private val _uiState = MutableStateFlow(VideoHubUiState())
    val uiState: StateFlow<VideoHubUiState> = _uiState.asStateFlow()

    fun applyModeHint(hint: String?) {
        if (hint.isNullOrBlank()) return
        VideoTaskMode.entries.firstOrNull { it.hint == hint }?.let { onModeSelected(it) }
    }

    fun onModeSelected(mode: VideoTaskMode) {
        _uiState.update { cur ->
            val nextEnd = if (mode == VideoTaskMode.GIF && cur.trimEndText == "00:15") "00:06" else cur.trimEndText
            cur.copy(mode = mode, trimEndText = nextEnd, trimError = null)
        }
    }

    fun onVideosPicked(uris: List<Uri>, replaceSingle: Boolean = false) {
        if (uris.isEmpty()) return
        _uiState.update { it.copy(isProbing = true) }
        viewModelScope.launch {
            val probed = withContext(Dispatchers.IO) {
                coroutineScope {
                    uris.map { uri ->
                        async { SelectedVideoItem(uri = uri, info = VideoCompressCore.probeUri(app, uri)) }
                    }.awaitAll()
                }
            }
            _uiState.update { cur ->
                val next = if (replaceSingle) probed.take(1) else (cur.selectedVideos + probed).distinctBy { it.uri }
                recomputeAdvice(cur.copy(selectedVideos = next, isProbing = false))
            }
        }
    }

    fun moveVideo(index: Int, delta: Int) {
        _uiState.update { cur ->
            val target = index + delta
            if (target !in cur.selectedVideos.indices) return@update cur
            val list = cur.selectedVideos.toMutableList()
            val moved = list.removeAt(index)
            list.add(target, moved)
            cur.copy(selectedVideos = list)
        }
    }

    fun onRemoveVideo(index: Int) {
        _uiState.update { cur ->
            recomputeAdvice(cur.copy(selectedVideos = cur.selectedVideos.filterIndexed { i, _ -> i != index }))
        }
    }

    fun onClearVideos() = _uiState.update { cur -> recomputeAdvice(cur.copy(selectedVideos = emptyList())) }

    fun onCompressModeSelected(mode: CompressMode) = _uiState.update { cur ->
        recomputeAdvice(cur.copy(options = cur.options.copy(mode = mode)))
    }

    fun onPresetSelected(preset: CompressPreset) = _uiState.update { cur ->
        recomputeAdvice(cur.copy(options = cur.options.copy(preset = preset)))
    }

    fun onTargetMbChanged(text: String) {
        val cleaned = text.filter { it.isDigit() || it == '.' }.take(6)
        val parsed = cleaned.toDoubleOrNull()
        _uiState.update { cur ->
            val nextOpts = if (parsed != null && parsed > 0.5) cur.options.copy(targetMb = parsed) else cur.options
            recomputeAdvice(cur.copy(targetMbText = cleaned, options = nextOpts))
        }
    }

    fun onResolutionSelected(res: CompressResolution) = _uiState.update { cur ->
        recomputeAdvice(cur.copy(options = cur.options.copy(resolution = res)))
    }

    fun onCodecSelected(codec: CompressCodec) = _uiState.update { cur ->
        recomputeAdvice(cur.copy(options = cur.options.copy(codec = codec)))
    }

    fun onMuteChanged(mute: Boolean) = _uiState.update { cur ->
        recomputeAdvice(cur.copy(options = cur.options.copy(mute = mute)))
    }

    fun onTrimEnabledChanged(enabled: Boolean) = _uiState.update { cur ->
        updateTrim(cur, enabled, cur.trimStartText, cur.trimEndText)
    }

    fun onTrimStartChanged(value: String) = _uiState.update { cur ->
        val shouldValidate = cur.options.trimEnabled || cur.mode == VideoTaskMode.TRIM || cur.mode == VideoTaskMode.GIF
        updateTrim(cur, shouldValidate, value, cur.trimEndText)
    }

    fun onTrimEndChanged(value: String) = _uiState.update { cur ->
        val shouldValidate = cur.options.trimEnabled || cur.mode == VideoTaskMode.TRIM || cur.mode == VideoTaskMode.GIF
        updateTrim(cur, shouldValidate, cur.trimStartText, value)
    }

    fun onMp3BitrateSelected(kbps: Int) = _uiState.update { it.copy(mp3BitrateKbps = kbps) }
    fun onGifFpsSelected(fps: Int) = _uiState.update { it.copy(gifFps = fps) }
    fun onGifWidthSelected(w: Int) = _uiState.update { it.copy(gifWidthPx = w) }

    fun onApplyAdvice() = _uiState.update { cur ->
        val nextOpts = VideoAdvisor.applySuggestion(cur.options, cur.advice)
        recomputeAdvice(cur.copy(options = nextOpts, targetMbText = cur.advice.suggestedMb?.toString() ?: cur.targetMbText))
    }

    fun onStart(onMessage: (String) -> Unit) {
        if (VideoCompressSessionHolder.state.value.isRunning) return
        val state = _uiState.value
        if (state.selectedVideos.isEmpty()) {
            onMessage("Chọn video")
            return
        }
        if (app.engineStatus.value !is EngineStatus.Ready) {
            onMessage("FFmpeg đang khởi tạo...")
            return
        }
        val first = state.selectedVideos.first()
        val maxDur = first.info.durationSec.takeIf { it > 0.5 }?.toLong()
        val job: VideoJobRequest = when (state.mode) {
            VideoTaskMode.COMPRESS -> {
                if (state.options.trimEnabled) {
                    val (_, err) = UrlParser.validateTrimRange(state.trimStartText, state.trimEndText, maxDur)
                    if (err != null) { onMessage(err); return }
                }
                if (state.options.mode == CompressMode.TARGET_MB && state.options.targetMb < 1.0) {
                    onMessage("Dung lượng mục tiêu từ 1 MB trở lên"); return
                }
                VideoJobRequest.Compress(state.selectedVideos, state.options)
            }
            VideoTaskMode.EXTRACT_MP3 -> {
                val (range, err) = if (state.options.trimEnabled) {
                    UrlParser.validateTrimRange(state.trimStartText, state.trimEndText, maxDur)
                } else (null to null)
                if (err != null) { onMessage(err); return }
                VideoJobRequest.ExtractMp3(first.uri, state.mp3BitrateKbps, range?.startSeconds?.toDouble(), range?.endSeconds?.toDouble())
            }
            VideoTaskMode.TRIM -> {
                val (range, err) = UrlParser.validateTrimRange(state.trimStartText, state.trimEndText, maxDur)
                if (err != null || range == null) { onMessage(err ?: "Mốc thời gian không hợp lệ"); return }
                VideoJobRequest.TrimFast(first.uri, range.startSeconds.toDouble(), range.endSeconds.toDouble())
            }
            VideoTaskMode.CONCAT -> {
                if (state.selectedVideos.size < 2) { onMessage("Chọn ít nhất 2 video"); return }
                VideoJobRequest.Concat(state.selectedVideos.map { it.uri })
            }
            VideoTaskMode.GIF -> {
                val (range, err) = UrlParser.validateTrimRange(state.trimStartText, state.trimEndText, maxDur)
                if (err != null) { onMessage(err); return }
                VideoJobRequest.ToGif(first.uri, range?.startSeconds?.toDouble(), range?.endSeconds?.toDouble(), state.gifFps, state.gifWidthPx)
            }
        }
        VideoCompressService.start(app, job)
    }

    fun onCancel() = VideoCompressService.cancel(app)
    fun onClearResults() = VideoCompressSessionHolder.clearResults()

    private fun updateTrim(cur: VideoHubUiState, validate: Boolean, start: String, end: String): VideoHubUiState {
        if (!validate) {
            return recomputeAdvice(cur.copy(trimStartText = start, trimEndText = end, trimError = null, options = cur.options.copy(trimEnabled = false, trimStartSec = null, trimEndSec = null)))
        }
        val maxDur = cur.selectedVideos.firstOrNull()?.info?.durationSec?.takeIf { it > 0.5 }?.toLong()
        val (range, err) = UrlParser.validateTrimRange(start, end, maxDur)
        return recomputeAdvice(
            cur.copy(
                trimStartText = start,
                trimEndText = end,
                trimError = err,
                options = cur.options.copy(
                    trimEnabled = validate && (cur.mode == VideoTaskMode.COMPRESS || cur.mode == VideoTaskMode.EXTRACT_MP3),
                    trimStartSec = range?.startSeconds?.toDouble(),
                    trimEndSec = range?.endSeconds?.toDouble()
                )
            )
        )
    }

    private fun recomputeAdvice(cur: VideoHubUiState): VideoHubUiState {
        return cur.copy(advice = VideoAdvisor.analyzeCompression(cur.selectedVideos.map { it.info }, cur.options))
    }
}

@Composable
fun VideoHubScreen(
    viewModel: VideoHubViewModel,
    initialModeHint: String? = null,
    onShowMessage: (String) -> Unit,
    onOpenUri: (Uri, String) -> Unit,
    onShareUri: (Uri, String, String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    LaunchedEffect(session.lastMessage) {
        session.lastMessage?.takeIf { it.isNotBlank() }?.let {
            onShowMessage(it)
            VideoCompressSessionHolder.clearMessage()
        }
    }

    val multiMode = state.mode == VideoTaskMode.COMPRESS || state.mode == VideoTaskMode.CONCAT
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.onVideosPicked(uris, replaceSingle = false)
    }
    val singlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onVideosPicked(listOf(uri), replaceSingle = true)
    }

    Column(modifier = Modifier.fillMaxSize().background(colorScheme.background)) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isExpanded = maxWidth >= 600.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(modifier = Modifier.fillMaxWidth().widthIn(max = if (isExpanded) 1120.dp else 640.dp)) {
                    // 1. Unified Task Mode Dropdown
                    StudioFlatSection(verticalPadding = 12) {
                        StudioDropdownField(
                            label = "Tác vụ",
                            selectedText = state.mode.label,
                            options = VideoTaskMode.entries,
                            selectedOption = state.mode,
                            optionLabel = { it.label },
                            onSelect = viewModel::onModeSelected,
                            testTag = "video_task_dropdown"
                        )
                    }

                    StudioSectionBand()

                    // 2. Shared Video Picker section
                    StudioFlatSection(verticalPadding = 12) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (multiMode) "Video (${state.selectedVideos.size})" else "Video",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (multiMode && state.selectedVideos.isNotEmpty()) {
                                    TextButton(onClick = viewModel::onClearVideos) { Text("Xóa") }
                                }
                                TextButton(
                                    onClick = {
                                        if (multiMode) multiPicker.launch(arrayOf("video/*"))
                                        else singlePicker.launch(arrayOf("video/*"))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier.testTag("pick_video_button")
                                ) {
                                    Icon(Icons.Outlined.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (state.selectedVideos.isEmpty()) "Chọn" else if (multiMode) "Thêm" else "Đổi")
                                }
                            }
                        }

                        if (state.isProbing) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
                        }

                        state.selectedVideos.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colorScheme.surfaceVariant)
                                    .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.info.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val meta = buildString {
                                        append(VideoAdvisor.formatSize(item.info.sizeBytes.toDouble()))
                                        if (item.info.width > 0) append(" - ${item.info.resolutionLabel()}")
                                        if (item.info.durationSec > 0.5) append(" - ${UrlParser.formatSeconds(item.info.durationSec.toLong())}")
                                    }
                                    Text(meta, style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
                                }
                                if (state.mode == VideoTaskMode.CONCAT) {
                                    IconButton(onClick = { viewModel.moveVideo(idx, -1) }, enabled = idx > 0, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Lên", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { viewModel.moveVideo(idx, 1) }, enabled = idx < state.selectedVideos.lastIndex, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Xuống", modifier = Modifier.size(16.dp))
                                    }
                                }
                                IconButton(onClick = { viewModel.onRemoveVideo(idx) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Gỡ", modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }

                    StudioSectionBand()

                    // 3. Mode-specific extensible Dropdown options
                    when (state.mode) {
                        VideoTaskMode.COMPRESS -> CompressOptionsSection(state, viewModel)
                        VideoTaskMode.EXTRACT_MP3 -> StudioFlatSection(verticalPadding = 12) {
                            StudioDropdownField(
                                label = "Bitrate",
                                selectedText = "${state.mp3BitrateKbps} kbps",
                                options = listOf(128, 192, 320),
                                selectedOption = state.mp3BitrateKbps,
                                optionLabel = { "$it kbps" },
                                onSelect = viewModel::onMp3BitrateSelected
                            )
                            HorizontalDivider(color = colorScheme.outline)
                            SwitchRow("Cắt đoạn", state.options.trimEnabled, viewModel::onTrimEnabledChanged)
                            if (state.options.trimEnabled) {
                                TrimInputs(state.trimStartText, viewModel::onTrimStartChanged, state.trimEndText, viewModel::onTrimEndChanged, state.trimError)
                            }
                        }
                        VideoTaskMode.TRIM -> StudioFlatSection(verticalPadding = 12) {
                            TrimInputs(state.trimStartText, viewModel::onTrimStartChanged, state.trimEndText, viewModel::onTrimEndChanged, state.trimError)
                        }
                        VideoTaskMode.CONCAT -> Unit
                        VideoTaskMode.GIF -> StudioFlatSection(verticalPadding = 12) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                StudioDropdownField(
                                    label = "FPS",
                                    selectedText = "${state.gifFps} fps",
                                    options = listOf(10, 15, 20),
                                    selectedOption = state.gifFps,
                                    optionLabel = { "$it fps" },
                                    onSelect = viewModel::onGifFpsSelected,
                                    modifier = Modifier.weight(1f)
                                )
                                StudioDropdownField(
                                    label = "Chiều rộng",
                                    selectedText = "${state.gifWidthPx}px",
                                    options = listOf(360, 480, 640),
                                    selectedOption = state.gifWidthPx,
                                    optionLabel = { "${it}px" },
                                    onSelect = viewModel::onGifWidthSelected,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            TrimInputs(state.trimStartText, viewModel::onTrimStartChanged, state.trimEndText, viewModel::onTrimEndChanged, state.trimError)
                        }
                    }

                    // 4. Progress & Results
                    if (session.isRunning || session.results.isNotEmpty() || session.simpleResult != null) {
                        StudioSectionBand()
                        StudioFlatSection(verticalPadding = 12) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Kết quả", style = MaterialTheme.typography.titleSmall)
                                if (!session.isRunning) {
                                    TextButton(onClick = viewModel::onClearResults) { Text("Dọn") }
                                }
                            }
                            if (session.isRunning) {
                                LinearProgressIndicator(
                                    progress = { (session.progressPercent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = colorScheme.primary
                                )
                                val metric = buildString {
                                    append("${session.progressPercent.toInt()}%")
                                    if (session.speedText.isNotBlank()) append(" - ${session.speedText}")
                                    if (session.etaText.isNotBlank()) append(" - ETA ${session.etaText}")
                                }
                                Text(metric, style = MonoMetricStyle, color = colorScheme.primary)
                            }
                            session.simpleResult?.let { sr ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sr.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(sr.folderLabel, style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
                                    }
                                    sr.uri?.let { u ->
                                        IconButton(onClick = { onOpenUri(u, session.simpleMimeType) }) {
                                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onShareUri(u, session.simpleMimeType, sr.displayName) }) {
                                            Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                            session.results.forEach { res ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(res.savedDisplayName.ifBlank { res.sourceName }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (res.errorMessage != null) {
                                            Text(res.errorMessage, style = MaterialTheme.typography.bodySmall, color = semantics.error)
                                        } else {
                                            Text(
                                                "-${res.savedPercent}% (${VideoAdvisor.formatSize(res.originalBytes.toDouble())} -> ${VideoAdvisor.formatSize(res.outputBytes.toDouble())})",
                                                style = MonoMetricStyle,
                                                color = semantics.success
                                            )
                                        }
                                    }
                                    res.outputUri?.let { u ->
                                        IconButton(onClick = { onOpenUri(u, "video/mp4") }) {
                                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onShareUri(u, "video/mp4", res.savedDisplayName) }) {
                                            Icon(Icons.Outlined.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val canStart = when (state.mode) {
            VideoTaskMode.CONCAT -> state.selectedVideos.size >= 2
            else -> state.selectedVideos.isNotEmpty()
        }
        StudioPrimaryBottomBar(
            label = if (session.isRunning) "Hủy (${session.progressPercent.toInt()}%)" else state.mode.label,
            enabled = canStart && (state.mode != VideoTaskMode.COMPRESS || state.trimError == null),
            isDanger = session.isRunning,
            icon = if (session.isRunning) Icons.Outlined.Close else Icons.Outlined.PlayArrow,
            onClick = if (session.isRunning) viewModel::onCancel else { { viewModel.onStart(onShowMessage) } },
            testTag = if (session.isRunning) "cancel_compress_button" else "start_compress_button"
        )
    }
}

@Composable
private fun CompressOptionsSection(state: VideoHubUiState, viewModel: VideoHubViewModel) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current
    val opts = state.options

    // Smart anti-pixelation advisor strip (shown compactly when videos are picked or danger)
    if (state.selectedVideos.isNotEmpty()) {
        val isDanger = state.advice.level == AdviceLevel.DANGER
        val accent = if (isDanger) semantics.error else colorScheme.primary
        StudioFlatSection(verticalPadding = 10) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.09f))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("video_advisor_card"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = buildString {
                            append(state.advice.badge)
                            if (state.advice.estimateText.isNotBlank()) append(" - ${state.advice.estimateText}")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = accent
                    )
                    Text(state.advice.message, style = MaterialTheme.typography.bodySmall, color = colorScheme.onSurface)
                }
                if (state.advice.hasSuggestion) {
                    TextButton(onClick = viewModel::onApplyAdvice, modifier = Modifier.testTag("advisor_apply_button")) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp), tint = accent)
                        Spacer(Modifier.width(4.dp))
                        Text("Áp dụng", color = accent)
                    }
                }
            }
        }
        StudioSectionBand()
    }

    // 2x2 extensible Dropdown grid (replaces 11 horizontal chips!)
    StudioFlatSection(verticalPadding = 12) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StudioDropdownField(
                label = "Chế độ",
                selectedText = opts.mode.label,
                options = CompressMode.entries,
                selectedOption = opts.mode,
                optionLabel = { it.label },
                onSelect = viewModel::onCompressModeSelected,
                modifier = Modifier.weight(1f)
            )
            if (opts.mode == CompressMode.CRF) {
                StudioDropdownField(
                    label = "Mức nén",
                    selectedText = opts.preset.label,
                    options = CompressPreset.entries,
                    selectedOption = opts.preset,
                    optionLabel = { it.label },
                    onSelect = viewModel::onPresetSelected,
                    modifier = Modifier.weight(1f)
                )
            } else {
                OutlinedTextField(
                    value = state.targetMbText,
                    onValueChange = viewModel::onTargetMbChanged,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Mục tiêu MB") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colorScheme.primary,
                        unfocusedBorderColor = colorScheme.outline
                    )
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StudioDropdownField(
                label = "Độ phân giải",
                selectedText = opts.resolution.label,
                options = CompressResolution.entries,
                selectedOption = opts.resolution,
                optionLabel = { it.label },
                onSelect = viewModel::onResolutionSelected,
                modifier = Modifier.weight(1f)
            )
            StudioDropdownField(
                label = "Codec",
                selectedText = opts.codec.label,
                options = CompressCodec.entries,
                selectedOption = opts.codec,
                optionLabel = { it.label },
                onSelect = viewModel::onCodecSelected,
                modifier = Modifier.weight(1f)
            )
        }

        HorizontalDivider(color = colorScheme.outline)
        SwitchRow("Tắt tiếng", opts.mute, viewModel::onMuteChanged)
        HorizontalDivider(color = colorScheme.outline)
        SwitchRow("Cắt đoạn", opts.trimEnabled, viewModel::onTrimEnabledChanged)
        if (opts.trimEnabled) {
            TrimInputs(state.trimStartText, viewModel::onTrimStartChanged, state.trimEndText, viewModel::onTrimEndChanged, state.trimError)
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        com.example.ui.components.SunMoonToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
            compact = true,
            contentDescriptionLabel = label
        )
    }
}

@Composable
private fun TrimInputs(
    start: String,
    onStart: (String) -> Unit,
    end: String,
    onEnd: (String) -> Unit,
    error: String?
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = start, onValueChange = onStart, label = { Text("Từ") },
            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp),
            textStyle = MonoMetricStyle.copy(color = colorScheme.onSurface)
        )
        OutlinedTextField(
            value = end, onValueChange = onEnd, label = { Text("Đến") },
            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp),
            textStyle = MonoMetricStyle.copy(color = colorScheme.onSurface)
        )
    }
    if (!error.isNullOrBlank()) {
        Text(error, style = MaterialTheme.typography.bodySmall, color = LocalNhacSemanticColors.current.error)
    }
}
