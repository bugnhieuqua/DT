package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.core.ConflictResolution
import com.example.core.PendingConflictPrompt
import com.example.core.PendingPlaylistPickerPrompt
import com.example.core.PendingRadioPrompt
import com.example.core.PendingSaveLocationPrompt
import com.example.core.PlaylistEntry
import com.example.core.RadioChoice
import com.example.core.UrlParser
import com.example.ui.theme.MonoMetricStyle

@Composable
fun SaveLocationDialog(
    prompt: PendingSaveLocationPrompt,
    onUseDefault: (Boolean) -> Unit,
    onUseCustom: (Boolean) -> Unit,
    onPickOtherFolder: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var rememberChoice by remember(prompt.format, prompt.savedCustomTreeUri) { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.dialog_save_title),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onUseDefault(rememberChoice) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("save_default_button")
                    ) {
                        Text(
                            text = stringResource(R.string.dialog_save_default_btn, prompt.defaultFolderLabel),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!prompt.savedCustomTreeUri.isNullOrBlank() && !prompt.savedCustomFolderLabel.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onUseCustom(rememberChoice) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("save_recent_custom_button")
                        ) {
                            Text(
                                text = stringResource(R.string.dialog_save_default_btn, prompt.savedCustomFolderLabel),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { onPickOtherFolder(rememberChoice) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("save_pick_other_button")
                    ) {
                        Text(stringResource(R.string.dialog_save_pick_other))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = rememberChoice,
                            role = Role.Checkbox,
                            onValueChange = { rememberChoice = it }
                        )
                        .testTag("save_remember_checkbox"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = rememberChoice,
                        onCheckedChange = null
                    )
                    Text(
                        text = stringResource(R.string.dialog_save_remember),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .testTag("save_cancel_button")
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
fun RadioDecisionDialog(
    prompt: PendingRadioPrompt,
    onSelect: (RadioChoice) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { onSelect(RadioChoice.CANCEL) },
        containerColor = colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.dialog_radio_title),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = prompt.url,
                    style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onSelect(RadioChoice.SINGLE_VIDEO) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("radio_single_button")
                    ) {
                        Text(stringResource(R.string.dialog_radio_single))
                    }
                    OutlinedButton(
                        onClick = { onSelect(RadioChoice.PICK_FROM_MIX) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("radio_mix_list_button")
                    ) {
                        Text(stringResource(R.string.dialog_radio_pick_mix))
                    }
                    TextButton(
                        onClick = { onSelect(RadioChoice.CANCEL) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("radio_cancel_button")
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
fun PlaylistPickerDialog(
    prompt: PendingPlaylistPickerPrompt,
    onResult: (List<PlaylistEntry>?) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var searchQuery by remember(prompt.sourceUrl) { mutableStateOf("") }
    var selectedUrls by remember(prompt.sourceUrl) { mutableStateOf<Set<String>>(emptySet()) }

    val filteredEntries = remember(prompt.entries, searchQuery) {
        UrlParser.filterPlaylistEntries(prompt.entries, searchQuery)
    }
    val selectedCount = selectedUrls.size
    val totalCount = prompt.entries.size

    Dialog(
        onDismissRequest = { onResult(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .fillMaxHeight(0.84f)
                .testTag("playlist_picker_dialog"),
            shape = MaterialTheme.shapes.large,
            color = colorScheme.surface,
            border = BorderStroke(1.dp, colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxHeight()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 12.dp, bottom = 8.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (prompt.isRadioMix) {
                                stringResource(R.string.dialog_picker_mix_title)
                            } else {
                                stringResource(R.string.dialog_picker_title)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = prompt.playlistTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onResult(null) },
                        modifier = Modifier.testTag("picker_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.btn_cancel),
                            tint = colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Instant search field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("picker_search_input"),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.picker_search_placeholder),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("picker_search_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.btn_clear),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colorScheme.primary,
                        unfocusedBorderColor = colorScheme.outlineVariant
                    )
                )

                // Select All / Deselect All + Counter row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                val visibleUrls = filteredEntries.mapTo(HashSet()) { it.url }
                                selectedUrls = selectedUrls + visibleUrls
                            },
                            enabled = filteredEntries.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .testTag("picker_select_all_button")
                        ) {
                            Text(stringResource(R.string.picker_select_all))
                        }
                        TextButton(
                            onClick = {
                                selectedUrls = if (searchQuery.isBlank()) {
                                    emptySet()
                                } else {
                                    val visibleUrls = filteredEntries.mapTo(HashSet()) { it.url }
                                    selectedUrls - visibleUrls
                                }
                            },
                            enabled = selectedUrls.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .testTag("picker_deselect_all_button")
                        ) {
                            Text(stringResource(R.string.picker_deselect_all))
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (prompt.isLoadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(14.dp)
                                    .testTag("picker_loading_indicator"),
                                strokeWidth = 2.dp,
                                color = colorScheme.primary
                            )
                        }
                        Text(
                            text = stringResource(R.string.picker_selected_count, selectedCount, totalCount),
                            style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                            color = if (selectedCount > 0) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("picker_counter_text")
                        )
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)

                // Scrollable entry list
                if (filteredEntries.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = stringResource(R.string.picker_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("picker_entries_list")
                    ) {
                        itemsIndexed(
                            items = filteredEntries,
                            key = { _, item -> item.url }
                        ) { idx, entry ->
                            val isChecked = entry.url in selectedUrls
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .toggleable(
                                        value = isChecked,
                                        role = Role.Checkbox,
                                        onValueChange = { checked ->
                                            selectedUrls = if (checked) {
                                                selectedUrls + entry.url
                                            } else {
                                                selectedUrls - entry.url
                                            }
                                        }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null
                                )
                                Text(
                                    text = "${idx + 1}.",
                                    style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                    color = colorScheme.onSurfaceVariant
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                entry.durationSeconds?.takeIf { it > 0 }?.let { dur ->
                                    Text(
                                        text = UrlParser.formatSeconds(dur),
                                        style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (idx < filteredEntries.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = colorScheme.outline.copy(alpha = 0.5f)
                                )
                            }
                        }
                        if (prompt.isLoadingMore) {
                            item(key = "__picker_loading_more__") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp)
                                        .testTag("picker_loading_more"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = colorScheme.primary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.picker_loading_more),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Pinned bottom bar (never clipped)
                HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onResult(null) },
                        modifier = Modifier
                            .weight(0.85f)
                            .heightIn(min = 48.dp)
                            .testTag("picker_cancel_button")
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    Button(
                        onClick = {
                            val chosen = prompt.entries.filter { it.url in selectedUrls }
                            onResult(chosen)
                        },
                        enabled = selectedCount > 0,
                        modifier = Modifier
                            .weight(1.35f)
                            .heightIn(min = 48.dp)
                            .testTag("picker_download_selected_button")
                    ) {
                        Text(
                            text = if (selectedCount > 0) {
                                "${stringResource(R.string.picker_download_selected)} ($selectedCount)"
                            } else {
                                stringResource(R.string.picker_download_selected)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ConflictDecisionDialog(
    prompt: PendingConflictPrompt,
    onSelect: (ConflictResolution, Boolean) -> Unit
) {
    var applyToQueue by remember(prompt.fileName) { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = { onSelect(ConflictResolution.RENAME, applyToQueue) },
        containerColor = colorScheme.surface,
        title = {
            Text(
                text = stringResource(R.string.dialog_conflict_title),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.dialog_conflict_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${prompt.targetFolder}/${prompt.fileName}",
                    style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    color = colorScheme.onSurface
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = applyToQueue,
                            role = Role.Checkbox,
                            onValueChange = { applyToQueue = it }
                        )
                        .testTag("conflict_apply_all_checkbox"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = applyToQueue,
                        onCheckedChange = null
                    )
                    Text(
                        text = stringResource(R.string.dialog_conflict_apply_all),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onSelect(ConflictResolution.RENAME, applyToQueue) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("conflict_rename_button")
                    ) {
                        Text(stringResource(R.string.dialog_conflict_rename))
                    }
                    OutlinedButton(
                        onClick = { onSelect(ConflictResolution.OVERWRITE, applyToQueue) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("conflict_overwrite_button")
                    ) {
                        Text(stringResource(R.string.dialog_conflict_overwrite))
                    }
                    TextButton(
                        onClick = { onSelect(ConflictResolution.SKIP, applyToQueue) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("conflict_skip_button")
                    ) {
                        Text(stringResource(R.string.dialog_conflict_skip))
                    }
                }
            }
        },
        confirmButton = {}
    )
}
