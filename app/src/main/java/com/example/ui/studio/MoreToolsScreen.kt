package com.example.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.components.StudioFlatSection
import com.example.ui.components.StudioSectionBand
import com.example.ui.components.SunMoonToggle

/**
 * Zalo-style flat "Xem thêm" screen exposing every individual tool openly in one place.
 */
@Composable
fun MoreToolsScreen(
    onSelectTool: (StudioTool) -> Unit,
    bubbleEnabled: Boolean = false,
    onToggleBubble: (Boolean) -> Unit = {},
    isCheckingUpdate: Boolean = false,
    onCheckUpdate: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val grouped = remember {
        ToolRegistry.searchableEntries
            .groupBy { it.category.ifBlank { "Khác" } }
            .entries
            .toList()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        val isExpanded = maxWidth >= 600.dp
        val columns = if (isExpanded) 4 else 3

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = if (isExpanded) 1040.dp else 640.dp)
            ) {
                grouped.forEachIndexed { idx, (category, tools) ->
                    StudioFlatSection(verticalPadding = 10) {
                        Text(
                            text = category,
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        tools.chunked(columns).forEach { rowTools ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                rowTools.forEach { tool ->
                                    MoreToolTile(
                                        tool = tool,
                                        onClick = { onSelectTool(tool) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columns - rowTools.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (idx < grouped.lastIndex) {
                        StudioSectionBand()
                    }
                }
                StudioSectionBand()
                StudioFlatSection(verticalPadding = 10) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Bong bóng ứng dụng",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = if (bubbleEnabled) "Đang bật - chạm bong bóng mở cửa sổ nổi" else "Tắt (bật để mở nhanh kiểu Messenger)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SunMoonToggle(
                            checked = bubbleEnabled,
                            onCheckedChange = onToggleBubble,
                            contentDescriptionLabel = "Bật tắt bong bóng ứng dụng",
                            testTag = "bubble_sun_moon_toggle"
                        )
                    }
                }
                StudioSectionBand()
                StudioFlatSection(verticalPadding = 10) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Phiên bản v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = onCheckUpdate,
                            enabled = !isCheckingUpdate
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Kiểm tra cập nhật")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreToolTile(
    tool: StudioTool,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isReady = tool.status == ToolStatus.READY

    Column(
        modifier = modifier
            .heightIn(min = 90.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag("more_tool_${tool.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    if (isReady) colorScheme.primary.copy(alpha = 0.10f)
                    else colorScheme.surfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = tool.icon,
                contentDescription = null,
                tint = if (isReady) colorScheme.primary else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = tool.shortTitle,
            style = MaterialTheme.typography.bodySmall,
            color = if (isReady) colorScheme.onSurface else colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!isReady) {
            Text(
                text = "Sắp có",
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}
