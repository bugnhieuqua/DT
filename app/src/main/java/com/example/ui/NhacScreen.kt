package com.example.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.AudioBitrate
import com.example.core.ConflictResolution
import com.example.core.DownloadSessionState
import com.example.core.DriveFileKind
import com.example.core.EngineStatus
import com.example.core.MediaFormat
import com.example.core.PlatformType
import com.example.core.PlaylistEntry
import com.example.core.QueueItem
import com.example.core.RadioChoice
import com.example.core.VideoQuality
import com.example.ui.components.ConflictDecisionDialog
import com.example.ui.components.InputCard
import com.example.ui.components.OptionsCard
import com.example.ui.components.PlaylistPickerDialog
import com.example.ui.components.QueueSection
import com.example.ui.components.RadioDecisionDialog
import com.example.ui.components.SaveLocationDialog
import com.example.ui.components.StudioDropdownField
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioPrimaryBottomBar
import com.example.ui.components.StudioSectionBand
import com.example.ui.studio.ToolRegistry
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.tools.DriveFilesViewModel

enum class DownloadMode(val label: String) {
    MEDIA("Nhạc & Video"),
    DRIVE("Google Drive (Mọi tệp)")
}

/**
 * Unified Download Hub (Tải về):
 * - Combines Media (YT/TikTok/FB/Suno/Web) and Google Drive (All files) in one Zalo-clean flat view.
 * - Smart auto-check link input ('x' inside field, auto-preview, Paste only when clipboard has new link).
 * - Mode & Quality Dropdowns instead of overflowing chip walls.
 */
@Composable
fun NhacScreen(
    formState: NhacFormState,
    engineStatus: EngineStatus,
    sessionState: DownloadSessionState,
    driveViewModel: DriveFilesViewModel,
    initialModeHint: String? = null,
    modeHintSeq: Int = 0,
    onRetryEngineInit: () -> Unit,
    onInputChanged: (String) -> Unit,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    onClearInput: () -> Unit,
    onDismissPreview: () -> Unit,
    onFormatSelected: (MediaFormat) -> Unit,
    onAudioBitrateSelected: (AudioBitrate) -> Unit,
    onVideoQualitySelected: (VideoQuality) -> Unit,
    onTrimEnabledChanged: (Boolean) -> Unit,
    onTrimStartChanged: (String) -> Unit,
    onTrimEndChanged: (String) -> Unit,
    onTrimSliderChanged: (Long, Long) -> Unit,
    onAskSaveLocationChanged: (Boolean) -> Unit = {},
    onPickSaveFolder: () -> Unit = {},
    onClearSaveFolder: () -> Unit = {},
    onSaveLocationUseDefault: (Boolean) -> Unit = {},
    onSaveLocationUseCustom: (Boolean) -> Unit = {},
    onSaveLocationPickOther: (Boolean) -> Unit = {},
    onDismissSaveLocation: () -> Unit = {},
    onPickCookies: () -> Unit,
    onClearCookies: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenQueueItem: (QueueItem) -> Unit,
    onShareQueueItem: (QueueItem) -> Unit,
    onRetryQueueItem: (QueueItem) -> Unit,
    onClearQueue: () -> Unit = {},
    onRadioDecision: (RadioChoice) -> Unit = {},
    onPlaylistPickerDecision: (List<PlaylistEntry>?) -> Unit = {},
    onConflictDecision: (ConflictResolution, Boolean) -> Unit,
    onOpenUri: (Uri, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val driveState by driveViewModel.state.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(DownloadMode.MEDIA) }
    LaunchedEffect(modeHintSeq) {
        if (modeHintSeq > 0) {
            when (initialModeHint) {
                "drive" -> mode = DownloadMode.DRIVE
                "media" -> mode = DownloadMode.MEDIA
            }
        }
    }

    // Keep Drive URL synced + auto-switch Nhạc & Video <-> Google Drive with single auto-scan
    val firstUrl = formState.parsedUrls.firstOrNull()
    LaunchedEffect(firstUrl, formState.detectedPlatform) {
        if (firstUrl == null) return@LaunchedEffect
        if (formState.detectedPlatform == PlatformType.GOOGLE_DRIVE) {
            mode = DownloadMode.DRIVE
            driveViewModel.onScanIfChanged(firstUrl, onShowMessage)
        } else if (mode == DownloadMode.DRIVE) {
            mode = DownloadMode.MEDIA
            driveViewModel.onClearInput()
        }
    }
    val effectiveDriveMode = mode == DownloadMode.DRIVE

    formState.pendingSaveLocationPrompt?.let { prompt ->
        SaveLocationDialog(
            prompt = prompt,
            onUseDefault = onSaveLocationUseDefault,
            onUseCustom = onSaveLocationUseCustom,
            onPickOtherFolder = onSaveLocationPickOther,
            onDismiss = onDismissSaveLocation
        )
    }
    sessionState.pendingRadioPrompt?.let { prompt ->
        RadioDecisionDialog(prompt = prompt, onSelect = onRadioDecision)
    }
    sessionState.pendingPlaylistPickerPrompt?.let { prompt ->
        PlaylistPickerDialog(prompt = prompt, onResult = onPlaylistPickerDecision)
    }
    sessionState.pendingConflictPrompt?.let { prompt ->
        ConflictDecisionDialog(prompt = prompt, onSelect = onConflictDecision)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .imePadding()
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isExpanded = maxWidth >= 600.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = if (isExpanded) 1120.dp else 640.dp)
                ) {
                    EngineStatusBanner(engineStatus = engineStatus, onRetry = onRetryEngineInit)

                    // Shared Smart Auto-Check Link Input (preview ABOVE input, 'x' inside, Paste only on new link)
                    InputCard(
                        rawInput = formState.rawInput,
                        parsedCount = formState.parsedUrls.size,
                        detectedPlatform = formState.detectedPlatform,
                        previewState = formState.previewState,
                        isPreviewBannerVisible = formState.isPreviewBannerVisible,
                        clipboardSuggestion = formState.clipboardSuggestion,
                        onAcceptClipboard = {
                            onAcceptClipboard()
                            if (effectiveDriveMode) {
                                formState.clipboardSuggestion?.url?.let { driveViewModel.onUrlChanged(it) }
                            }
                        },
                        onDismissClipboard = onDismissClipboard,
                        onInputChanged = { text ->
                            onInputChanged(text)
                            driveViewModel.onUrlChanged(text)
                        },
                        onClear = {
                            onClearInput()
                            driveViewModel.onClearInput()
                        },
                        onDismissPreview = onDismissPreview
                    )

                    StudioSectionBand()

                    // Compact Source Mode Dropdown
                    StudioFlatSection(verticalPadding = 10) {
                        StudioDropdownField(
                            label = "Nguồn tải",
                            selectedText = mode.label,
                            options = DownloadMode.entries,
                            selectedOption = mode,
                            optionLabel = { it.label },
                            onSelect = { selected ->
                                mode = selected
                                if (selected == DownloadMode.DRIVE && formState.rawInput.isNotBlank()) {
                                    driveViewModel.onScanIfChanged(formState.rawInput, onShowMessage)
                                }
                            },
                            testTag = "download_mode_dropdown"
                        )
                    }

                    StudioSectionBand()

                    if (effectiveDriveMode) {
                        DrivePanelContent(
                            viewModel = driveViewModel,
                            rawInput = formState.rawInput,
                            onOpenUri = onOpenUri,
                            onShowMessage = onShowMessage
                        )
                    } else if (isExpanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            OptionsCard(
                                format = formState.format,
                                audioBitrate = formState.audioBitrate,
                                videoQuality = formState.videoQuality,
                                trimEnabled = formState.trimEnabled,
                                trimStart = formState.trimStart,
                                trimEnd = formState.trimEnd,
                                trimError = formState.trimError,
                                previewDurationSeconds = formState.previewDurationSeconds,
                                cookieFileName = formState.cookieFileName,
                                askSaveLocation = formState.askSaveLocation,
                                customFolderLabel = formState.customFolderLabel,
                                onFormatSelected = onFormatSelected,
                                onAudioBitrateSelected = onAudioBitrateSelected,
                                onVideoQualitySelected = onVideoQualitySelected,
                                onTrimEnabledChanged = onTrimEnabledChanged,
                                onTrimStartChanged = onTrimStartChanged,
                                onTrimEndChanged = onTrimEndChanged,
                                onTrimSliderChanged = onTrimSliderChanged,
                                onAskSaveLocationChanged = onAskSaveLocationChanged,
                                onPickSaveFolder = onPickSaveFolder,
                                onClearSaveFolder = onClearSaveFolder,
                                onPickCookies = onPickCookies,
                                onClearCookies = onClearCookies,
                                modifier = Modifier.weight(1f)
                            )
                            QueueSection(
                                sessionState = sessionState,
                                onOpenItem = onOpenQueueItem,
                                onShareItem = onShareQueueItem,
                                onRetryItem = onRetryQueueItem,
                                onClearQueue = onClearQueue,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        OptionsCard(
                            format = formState.format,
                            audioBitrate = formState.audioBitrate,
                            videoQuality = formState.videoQuality,
                            trimEnabled = formState.trimEnabled,
                            trimStart = formState.trimStart,
                            trimEnd = formState.trimEnd,
                            trimError = formState.trimError,
                            previewDurationSeconds = formState.previewDurationSeconds,
                            cookieFileName = formState.cookieFileName,
                            askSaveLocation = formState.askSaveLocation,
                            customFolderLabel = formState.customFolderLabel,
                            onFormatSelected = onFormatSelected,
                            onAudioBitrateSelected = onAudioBitrateSelected,
                            onVideoQualitySelected = onVideoQualitySelected,
                            onTrimEnabledChanged = onTrimEnabledChanged,
                            onTrimStartChanged = onTrimStartChanged,
                            onTrimEndChanged = onTrimEndChanged,
                            onTrimSliderChanged = onTrimSliderChanged,
                            onAskSaveLocationChanged = onAskSaveLocationChanged,
                            onPickSaveFolder = onPickSaveFolder,
                            onClearSaveFolder = onClearSaveFolder,
                            onPickCookies = onPickCookies,
                            onClearCookies = onClearCookies
                        )
                        StudioSectionBand()
                        QueueSection(
                            sessionState = sessionState,
                            onOpenItem = onOpenQueueItem,
                            onShareItem = onShareQueueItem,
                            onRetryItem = onRetryQueueItem,
                            onClearQueue = onClearQueue
                        )
                    }
                }
            }
        }

        // Single shared Gradient CTA bottom bar
        if (effectiveDriveMode) {
            when {
                driveState.isDownloading -> StudioPrimaryBottomBar(
                    label = stringResource(R.string.btn_cancel_download),
                    enabled = true,
                    isDanger = true,
                    icon = Icons.Outlined.Close,
                    onClick = driveViewModel::cancelCurrent
                )
                driveState.files.isEmpty() -> StudioPrimaryBottomBar(
                    label = if (driveState.isScanning) "Đang quét..." else "Quét Google Drive",
                    enabled = formState.rawInput.isNotBlank() && !driveState.isScanning,
                    icon = Icons.Outlined.Search,
                    onClick = {
                        driveViewModel.onUrlChanged(formState.rawInput)
                        driveViewModel.onScan(onShowMessage)
                    },
                    testTag = "drive_scan_button"
                )
                else -> StudioPrimaryBottomBar(
                    label = "Tải ${driveState.selectedIds.size} tệp",
                    enabled = driveState.selectedIds.isNotEmpty() && !driveState.isScanning,
                    icon = Icons.Outlined.Download,
                    onClick = { driveViewModel.onDownloadSelected(onShowMessage) }
                )
            }
        } else {
            val urlCount = formState.parsedUrls.size
            val ctaLabel = if (urlCount > 1) {
                "${stringResource(R.string.btn_download)} $urlCount mục (${formState.format.label})"
            } else {
                "${stringResource(R.string.btn_download)} ${formState.format.label}"
            }
            StudioPrimaryBottomBar(
                label = if (sessionState.isDownloading) stringResource(R.string.btn_cancel_download) else ctaLabel,
                enabled = urlCount > 0 && formState.trimError == null,
                isDanger = sessionState.isDownloading,
                icon = if (sessionState.isDownloading) Icons.Outlined.Close else Icons.Outlined.Download,
                onClick = if (sessionState.isDownloading) onCancelDownload else onStartDownload,
                testTag = if (sessionState.isDownloading) "cancel_download_button" else "start_download_button"
            )
        }
    }
}

@Composable
private fun DrivePanelContent(
    viewModel: DriveFilesViewModel,
    rawInput: String,
    onOpenUri: (Uri, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colorScheme = MaterialTheme.colorScheme

    val filtered = remember(state.files, state.filterKind, state.searchQuery) {
        val q = ToolRegistry.normalizeVietnamese(state.searchQuery)
        state.files.filter { f ->
            val kindOk = state.filterKind == DriveFileKind.ALL || f.kind == state.filterKind
            val queryOk = q.isEmpty() || ToolRegistry.normalizeVietnamese(f.name).contains(q)
            kindOk && queryOk
        }
    }

    StudioFlatSection {
        if (state.isScanning) {
            // Fixed: real indeterminate progress bar instead of fake stuck 0.5f
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colorScheme.primary)
            Text("Đang quét thư mục...", style = MaterialTheme.typography.bodySmall, color = colorScheme.onSurfaceVariant)
        } else if (state.isDownloading) {
            LinearProgressIndicator(
                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = colorScheme.primary
            )
            Text("${state.progressPercent.toInt()}% - ${state.statusText}", style = MonoMetricStyle, color = colorScheme.onSurfaceVariant)
        }

        if (state.files.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StudioDropdownField(
                    label = "Loại tệp",
                    selectedText = state.filterKind.label,
                    options = DriveFileKind.entries,
                    selectedOption = state.filterKind,
                    optionLabel = { it.label },
                    onSelect = viewModel::onFilterChanged,
                    modifier = Modifier.weight(0.9f)
                )
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::onSearchChanged,
                    modifier = Modifier.weight(1.1f).heightIn(min = 56.dp),
                    singleLine = true,
                    label = { Text("Tìm kiếm", maxLines = 1) },
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colorScheme.primary,
                        unfocusedBorderColor = colorScheme.outline
                    )
                )
            }

            val allVisSelected = filtered.isNotEmpty() && filtered.all { it.id in state.selectedIds }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${state.selectedIds.size}/${state.files.size}", style = MonoMetricStyle, color = colorScheme.primary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { viewModel.onScan(onShowMessage) },
                        enabled = !state.isScanning && !state.isDownloading,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Quét lại", modifier = Modifier.size(18.dp), tint = colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { viewModel.onSelectVisible(filtered.map { it.id }, !allVisSelected) }) {
                        Text(if (allVisSelected) "Bỏ chọn" else "Tất cả")
                    }
                }
            }

            filtered.forEachIndexed { idx, item ->
                val checked = item.id in state.selectedIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.onToggleSelect(item.id) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = checked, onCheckedChange = { viewModel.onToggleSelect(item.id) })
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildString {
                            append(item.kind.label)
                            item.sizeBytes?.takeIf { it > 0L }?.let {
                                append(" - ${com.example.core.VideoAdvisor.formatSize(it.toDouble())}")
                            }
                        }
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                if (idx < filtered.lastIndex) HorizontalDivider(color = colorScheme.outline)
            }
        } else if (!state.isScanning && rawInput.isBlank()) {
            Text(
                text = "Dán link tệp hoặc thư mục Google Drive công khai ở trên.",
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
        }

        if (state.savedResults.isNotEmpty()) {
            HorizontalDivider(color = colorScheme.outline)
            state.savedResults.forEach { (sr, mime, bytes) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            sr.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (bytes > 0L) {
                            Text(
                                com.example.core.VideoAdvisor.formatSize(bytes.toDouble()),
                                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    sr.uri?.let { u ->
                        IconButton(onClick = { onOpenUri(u, mime) }) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Mở", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineStatusBanner(
    engineStatus: EngineStatus,
    onRetry: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    AnimatedVisibility(
        visible = engineStatus is EngineStatus.Initializing || engineStatus is EngineStatus.Error,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        when (engineStatus) {
            EngineStatus.Initializing -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.primaryContainer)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = colorScheme.primary)
                    Text(
                        text = stringResource(R.string.engine_initializing),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onPrimaryContainer
                    )
                }
            }
            is EngineStatus.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(semantics.error.copy(alpha = 0.08f))
                        .padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${stringResource(R.string.engine_error_prefix)} ${engineStatus.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantics.error,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 40.dp).testTag("engine_retry_button")
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = semantics.error)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.engine_retry), color = semantics.error)
                    }
                }
            }
            else -> Unit
        }
    }
}
