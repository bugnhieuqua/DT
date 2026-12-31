package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.AudioBitrate
import com.example.core.MediaFormat
import com.example.core.UrlParser
import com.example.core.VideoQuality
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle

/**
 * Zalo-clean flat options with extensible Dropdowns (no overflowing horizontal chip rows).
 */
@Composable
fun OptionsCard(
    format: MediaFormat,
    audioBitrate: AudioBitrate,
    videoQuality: VideoQuality,
    trimEnabled: Boolean,
    trimStart: String,
    trimEnd: String,
    trimError: String?,
    previewDurationSeconds: Long?,
    cookieFileName: String?,
    askSaveLocation: Boolean = true,
    customFolderLabel: String? = null,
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
    onPickCookies: () -> Unit,
    onClearCookies: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    StudioFlatSection(modifier = modifier, verticalPadding = 12) {
        // Row 1: 2 extensible Dropdowns (Format + Quality) - scales to unlimited formats/qualities cleanly
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StudioDropdownField(
                label = "Định dạng",
                selectedText = format.label,
                options = MediaFormat.entries,
                selectedOption = format,
                optionLabel = { it.label },
                onSelect = onFormatSelected,
                modifier = Modifier.weight(1f),
                testTag = "format_dropdown"
            )

            if (format == MediaFormat.MP3) {
                StudioDropdownField(
                    label = stringResource(R.string.quality_label),
                    selectedText = audioBitrate.label,
                    options = AudioBitrate.entries,
                    selectedOption = audioBitrate,
                    optionLabel = { it.label },
                    onSelect = onAudioBitrateSelected,
                    modifier = Modifier.weight(1f),
                    testTag = "quality_dropdown"
                )
            } else {
                StudioDropdownField(
                    label = stringResource(R.string.quality_label),
                    selectedText = videoQuality.label,
                    options = VideoQuality.entries,
                    selectedOption = videoQuality,
                    optionLabel = { it.label },
                    onSelect = onVideoQualitySelected,
                    modifier = Modifier.weight(1f),
                    testTag = "quality_dropdown"
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)

        // Row 2: Trim (1-line flat switch, expands only when enabled)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCut,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (trimEnabled) colorScheme.primary else colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.trim_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface
                    )
                }
                Switch(
                    checked = trimEnabled,
                    onCheckedChange = onTrimEnabledChanged,
                    modifier = Modifier.testTag("trim_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colorScheme.onPrimary,
                        checkedTrackColor = colorScheme.primary,
                        uncheckedThumbColor = colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = colorScheme.surfaceVariant,
                        uncheckedBorderColor = colorScheme.outlineVariant
                    )
                )
            }

            AnimatedVisibility(
                visible = trimEnabled,
                enter = expandVertically(spring()) + fadeIn(),
                exit = shrinkVertically(spring()) + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (previewDurationSeconds != null && previewDurationSeconds > 1L) {
                        val parsedStart = UrlParser.parseTimestampToSeconds(trimStart) ?: 0L
                        val parsedEnd = UrlParser.parseTimestampToSeconds(trimEnd) ?: previewDurationSeconds
                        val (safeStart, safeEnd) = UrlParser.clampTrimSliderRange(
                            parsedStart,
                            parsedEnd,
                            previewDurationSeconds
                        )
                        val clipLength = (safeEnd - safeStart).coerceAtLeast(1L)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${stringResource(R.string.trim_duration_label)} ${UrlParser.formatSeconds(clipLength)}",
                                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = colorScheme.primary
                            )
                            Text(
                                text = "00:00 - ${UrlParser.formatSeconds(previewDurationSeconds)}",
                                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        RangeSlider(
                            value = safeStart.toFloat()..safeEnd.toFloat(),
                            onValueChange = { range ->
                                onTrimSliderChanged(range.start.toLong(), range.endInclusive.toLong())
                            },
                            valueRange = 0f..previewDurationSeconds.toFloat(),
                            modifier = Modifier.fillMaxWidth().testTag("trim_range_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = colorScheme.primary,
                                activeTrackColor = colorScheme.primary,
                                inactiveTrackColor = colorScheme.surfaceVariant
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = trimStart,
                            onValueChange = onTrimStartChanged,
                            label = { Text(stringResource(R.string.trim_from)) },
                            placeholder = { Text(stringResource(R.string.trim_hint)) },
                            singleLine = true,
                            textStyle = MonoMetricStyle.copy(color = colorScheme.onSurface),
                            modifier = Modifier.weight(1f).testTag("trim_start_input"),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colorScheme.primary,
                                unfocusedBorderColor = colorScheme.outline
                            )
                        )
                        OutlinedTextField(
                            value = trimEnd,
                            onValueChange = onTrimEndChanged,
                            label = { Text(stringResource(R.string.trim_to)) },
                            placeholder = { Text(stringResource(R.string.trim_hint)) },
                            singleLine = true,
                            textStyle = MonoMetricStyle.copy(color = colorScheme.onSurface),
                            modifier = Modifier.weight(1f).testTag("trim_end_input"),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colorScheme.primary,
                                unfocusedBorderColor = colorScheme.outline
                            )
                        )
                    }
                    if (!trimError.isNullOrBlank()) {
                        Text(
                            text = trimError,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantics.error
                        )
                    }
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)

        // Row 3: Save location (1-line flat row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (askSaveLocation) colorScheme.primary else colorScheme.onSurfaceVariant
                )
                Column {
                    Text(
                        text = stringResource(R.string.save_ask_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface
                    )
                    val defaultDir = if (format == MediaFormat.MP3) "Music/DT Studio" else "Movies/DT Studio"
                    Text(
                        text = customFolderLabel ?: defaultDir,
                        style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                        color = if (customFolderLabel != null) colorScheme.primary else colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (customFolderLabel != null) {
                    IconButton(onClick = onClearSaveFolder, modifier = Modifier.testTag("clear_save_folder_button")) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.save_reset_default), modifier = Modifier.size(17.dp))
                    }
                } else if (!askSaveLocation) {
                    TextButton(
                        onClick = onPickSaveFolder,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.testTag("pick_save_folder_button")
                    ) {
                        Text(stringResource(R.string.save_change_short))
                    }
                }
                Switch(
                    checked = askSaveLocation,
                    onCheckedChange = onAskSaveLocationChanged,
                    modifier = Modifier.testTag("ask_save_location_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colorScheme.onPrimary,
                        checkedTrackColor = colorScheme.primary,
                        uncheckedThumbColor = colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = colorScheme.surfaceVariant,
                        uncheckedBorderColor = colorScheme.outlineVariant
                    )
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)

        // Row 4: Cookies (1-line flat row)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (cookieFileName != null) colorScheme.primary else colorScheme.onSurfaceVariant
                )
                Text(
                    text = cookieFileName ?: stringResource(R.string.cookies_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (cookieFileName != null) colorScheme.primary else colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (cookieFileName != null) {
                IconButton(onClick = onClearCookies, modifier = Modifier.size(36.dp).testTag("remove_cookies_button")) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cookies_remove), modifier = Modifier.size(17.dp))
                }
            } else {
                TextButton(
                    onClick = onPickCookies,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.testTag("pick_cookies_button")
                ) {
                    Text(stringResource(R.string.cookies_pick))
                }
            }
        }
    }
}
