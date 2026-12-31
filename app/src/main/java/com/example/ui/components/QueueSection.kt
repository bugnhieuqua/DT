package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.DownloadSessionState
import com.example.core.QueueItem
import com.example.core.QueueItemStatus
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.MonoMetricStyle

@Composable
fun QueueSection(
    sessionState: DownloadSessionState,
    onOpenItem: (QueueItem) -> Unit,
    onShareItem: (QueueItem) -> Unit,
    onRetryItem: (QueueItem) -> Unit,
    onClearQueue: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active progress telemetry panel (flat Zalo-style)
        AnimatedVisibility(
            visible = sessionState.isDownloading || sessionState.statusDetail.isNotBlank(),
            enter = expandVertically(spring()) + fadeIn(),
            exit = shrinkVertically(spring()) + fadeOut()
        ) {
            StudioFlatSection(modifier = Modifier.testTag("progress_card"), verticalPadding = 12) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = sessionState.statusDetail.ifBlank { stringResource(R.string.status_downloading) },
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (sessionState.totalItems > 0) {
                            Text(
                                text = "${sessionState.activeItemIndex}/${sessionState.totalItems}",
                                style = MonoMetricStyle,
                                color = colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }

                    if (sessionState.isDownloading) {
                        if (sessionState.progressPercent > 0f) {
                            LinearProgressIndicator(
                                progress = { (sessionState.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = colorScheme.primary,
                                trackColor = colorScheme.surfaceVariant,
                                strokeCap = StrokeCap.Round
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = colorScheme.primary,
                                trackColor = colorScheme.surfaceVariant,
                                strokeCap = StrokeCap.Round
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${sessionState.progressPercent.toInt()}%",
                                style = MonoMetricStyle,
                                color = colorScheme.onSurface
                            )
                            val rightMetric = buildList {
                                if (sessionState.speedText.isNotBlank()) add(sessionState.speedText)
                                if (sessionState.etaText.isNotBlank()) add("ETA ${sessionState.etaText}")
                            }.joinToString(" - ")
                            Text(
                                text = rightMetric,
                                style = MonoMetricStyle,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

        // Ephemeral Session Queue (flat Zalo-style)
        StudioFlatSection(verticalPadding = 12) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.queue_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    if (sessionState.items.isNotEmpty() && !sessionState.isDownloading) {
                        TextButton(
                            onClick = onClearQueue,
                            modifier = Modifier.testTag("clear_queue_button")
                        ) {
                            Text(stringResource(R.string.btn_clear_queue))
                        }
                    }
                }

                if (sessionState.items.isEmpty()) {
                    Text(
                        text = stringResource(R.string.queue_empty_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        sessionState.items.forEachIndexed { idx, item ->
                            QueueItemRow(
                                item = item,
                                isQueueBusy = sessionState.isDownloading,
                                onOpen = { onOpenItem(item) },
                                onShare = { onShareItem(item) },
                                onRetry = { onRetryItem(item) }
                            )
                            if (idx < sessionState.items.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = colorScheme.outline.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun QueueItemRow(
    item: QueueItem,
    isQueueBusy: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current
    val canOpen = item.status == QueueItemStatus.DONE && item.outputUri != null
    val canRetry = item.status == QueueItemStatus.FAILED

    val (statusLabel, statusColor) = when (item.status) {
        QueueItemStatus.PENDING -> stringResource(R.string.status_pending) to colorScheme.onSurfaceVariant
        QueueItemStatus.DOWNLOADING -> "${item.progressPercent.toInt()}%" to colorScheme.primary
        QueueItemStatus.DONE -> stringResource(R.string.status_done) to semantics.success
        QueueItemStatus.SKIPPED -> stringResource(R.string.status_skipped) to semantics.warning
        QueueItemStatus.FAILED -> stringResource(R.string.status_failed) to semantics.error
        QueueItemStatus.CANCELLED -> stringResource(R.string.status_cancelled) to colorScheme.onSurfaceVariant
    }

    val leadingIcon = when (item.status) {
        QueueItemStatus.DONE -> Icons.Outlined.CheckCircle
        QueueItemStatus.FAILED -> Icons.Outlined.ErrorOutline
        QueueItemStatus.DOWNLOADING -> Icons.Outlined.DownloadDone
        else -> Icons.Outlined.HourglassEmpty
    }

    Surface(
        onClick = onOpen,
        enabled = canOpen,
        color = colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_item_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = statusLabel,
                tint = statusColor,
                modifier = Modifier.size(20.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.savedDisplayName ?: item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = when {
                    !item.errorMessage.isNullOrBlank() -> item.errorMessage
                    !item.note.isNullOrBlank() -> item.note
                    canOpen -> {
                        val size = item.fileSizeBytes?.takeIf { it > 0L }?.let {
                            com.example.core.VideoAdvisor.formatSize(it.toDouble())
                        }
                        val loc = item.savedFolderLabel?.takeIf { it.isNotBlank() }
                            ?: if (item.format == com.example.core.MediaFormat.MP3) "Music/DT Studio" else "Movies/DT Studio"
                        if (size != null) "$size - $loc" else "$loc - ${stringResource(R.string.queue_tap_to_open)}"
                    }
                    else -> "${item.platform.displayName} - ${item.format.label}"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == QueueItemStatus.FAILED) semantics.error else colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (canOpen) {
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.testTag("queue_share_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = stringResource(R.string.queue_action_share),
                            tint = colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = stringResource(R.string.queue_tap_to_open),
                        tint = semantics.success,
                        modifier = Modifier.size(20.dp)
                    )
                } else if (canRetry) {
                    IconButton(
                        onClick = onRetry,
                        enabled = !isQueueBusy,
                        modifier = Modifier.testTag("queue_retry_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.queue_action_retry),
                            tint = if (!isQueueBusy) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Text(
                        text = statusLabel,
                        style = MonoMetricStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                        color = statusColor
                    )
                }
            }
        }
    }
}
