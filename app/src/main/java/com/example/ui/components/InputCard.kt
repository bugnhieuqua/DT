package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.ClipboardSuggestion
import com.example.core.PlatformType
import com.example.core.PreviewState
import com.example.core.UrlParser
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle

/**
 * Zalo-clean Smart Link Input:
 * - Auto-detected preview card appears cleanly ABOVE the input box.
 * - Paste chip appears ONLY when clipboard has a NEW link.
 * - Clear 'x' icon sits INSIDE the text field (no wasted 3-button row underneath).
 * - Link checking runs automatically (debounced) with zero manual Check button.
 */
@Composable
fun InputCard(
    rawInput: String,
    parsedCount: Int,
    detectedPlatform: PlatformType?,
    previewState: PreviewState,
    isPreviewBannerVisible: Boolean,
    clipboardSuggestion: ClipboardSuggestion?,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    onInputChanged: (String) -> Unit,
    onClear: () -> Unit,
    onDismissPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    StudioFlatSection(modifier = modifier) {
        // 1. Link Preview ABOVE the input box (auto-hides after 4s while metadata stays cached)
        AnimatedVisibility(
            visible = isPreviewBannerVisible && previewState !is PreviewState.Idle,
            enter = expandVertically(spring()) + fadeIn(),
            exit = shrinkVertically(spring()) + fadeOut()
        ) {
            when (previewState) {
                PreviewState.Idle -> Unit
                PreviewState.Loading -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colorScheme.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.preview_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissPreview,
                            modifier = Modifier.size(28.dp).testTag("dismiss_preview_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.preview_close),
                                modifier = Modifier.size(16.dp),
                                tint = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is PreviewState.Loaded -> {
                    val preview = previewState.preview
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colorScheme.surfaceVariant)
                            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                            .testTag("preview_card"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!preview.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = preview.thumbnailUrl,
                                contentDescription = preview.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colorScheme.outline)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MusicNote,
                                    contentDescription = preview.platform.displayName,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = preview.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val metaParts = buildList {
                                add(preview.platform.displayName)
                                preview.durationSeconds?.let { add(UrlParser.formatSeconds(it)) }
                                preview.uploader?.takeIf { it.isNotBlank() }?.let { add(it) }
                            }
                            Text(
                                text = metaParts.joinToString(" - "),
                                style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = onDismissPreview,
                            modifier = Modifier.size(32.dp).testTag("dismiss_preview_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.preview_close),
                                modifier = Modifier.size(16.dp),
                                tint = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is PreviewState.Error -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(semantics.error.copy(alpha = 0.08f))
                            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${stringResource(R.string.preview_error_prefix)} ${previewState.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantics.error,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(
                            onClick = onDismissPreview,
                            modifier = Modifier.size(32.dp).testTag("dismiss_preview_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.preview_close),
                                modifier = Modifier.size(16.dp),
                                tint = semantics.error
                            )
                        }
                    }
                }
            }
        }

        // 2. Paste button ONLY visible when clipboard holds a NEW link
        AnimatedVisibility(
            visible = clipboardSuggestion != null,
            enter = expandVertically(spring()) + fadeIn(),
            exit = shrinkVertically(spring()) + fadeOut()
        ) {
            clipboardSuggestion?.let { suggestion ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clipboard_suggestion_banner"),
                    shape = RoundedCornerShape(10.dp),
                    color = colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp, bottom = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPaste,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${suggestion.platform.displayName} ${stringResource(R.string.clipboard_detected_suffix)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onAcceptClipboard,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 40.dp).testTag("clipboard_accept_button")
                        ) {
                            Text(
                                text = stringResource(R.string.btn_paste_short),
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = onDismissClipboard,
                            modifier = Modifier.size(36.dp).testTag("clipboard_dismiss_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.clipboard_dismiss),
                                modifier = Modifier.size(16.dp),
                                tint = colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        // 3. Single clean URL input with inline clear 'x' INSIDE the field
        OutlinedTextField(
            value = rawInput,
            onValueChange = onInputChanged,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("url_input_field"),
            placeholder = {
                Text(
                    text = stringResource(R.string.input_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Link,
                    contentDescription = null,
                    tint = if (detectedPlatform != null) colorScheme.primary else colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = {
                if (rawInput.isNotEmpty()) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("clear_input_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.btn_clear),
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colorScheme.primary,
                unfocusedBorderColor = colorScheme.outline,
                focusedContainerColor = colorScheme.surfaceVariant,
                unfocusedContainerColor = colorScheme.surfaceVariant
            ),
            minLines = 1,
            maxLines = 3
        )

        // Subtle inline platform / link count indicator only when detected
        if (detectedPlatform != null || parsedCount > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                detectedPlatform?.let {
                    Text(
                        text = it.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.primary
                    )
                }
                if (parsedCount > 1) {
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "$parsedCount link",
                        style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
