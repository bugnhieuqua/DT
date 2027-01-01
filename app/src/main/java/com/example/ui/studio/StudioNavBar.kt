package com.example.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay

data class NavTabItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val runningPercent: Int? = null
)

/**
 * Zalo-clean Icon-Only Bottom Navigation Bar:
 * - Active tab renders a solid brand-colored circular pill with crisp white icon.
 * - Floating tooltip pill appears on hover or tap/long-press (~1.2s auto-hide) with 0px shift.
 */
@Composable
fun StudioBottomNavBar(
    tabs: List<NavTabItem>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    applyNavigationBarPadding: Boolean = true
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colorScheme.surface
    ) {
        Column(modifier = if (applyNavigationBarPadding) Modifier.navigationBarsPadding() else Modifier) {
            HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    IconOnlyNavItem(
                        tab = tab,
                        isSelected = tab.id == activeTabId,
                        tooltipAbove = true,
                        onHeader = false,
                        onSelect = { onSelectTab(tab.id) }
                    )
                }
            }
        }
    }
}

@Composable
fun StudioInlineTopNav(
    tabs: List<NavTabItem>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            IconOnlyNavItem(
                tab = tab,
                isSelected = tab.id == activeTabId,
                tooltipAbove = false,
                onHeader = true,
                onSelect = { onSelectTab(tab.id) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconOnlyNavItem(
    tab: NavTabItem,
    isSelected: Boolean,
    tooltipAbove: Boolean,
    onHeader: Boolean,
    onSelect: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current

    var isHovered by remember { mutableStateOf(false) }
    var touchTooltipTrigger by remember { mutableIntStateOf(0) }
    var showTouchTooltip by remember { mutableStateOf(false) }

    LaunchedEffect(touchTooltipTrigger) {
        if (touchTooltipTrigger > 0) {
            showTouchTooltip = true
            delay(1200L)
            showTouchTooltip = false
        }
    }

    val tooltipVisible = isHovered || showTouchTooltip

    val circleBg by animateColorAsState(
        targetValue = when {
            onHeader && isSelected -> Color.White
            onHeader && isHovered -> Color.White.copy(alpha = 0.22f)
            onHeader -> Color.Transparent
            isSelected -> colorScheme.primary
            isHovered -> colorScheme.surfaceVariant
            else -> Color.Transparent
        },
        animationSpec = tween(160),
        label = "navCircleBg"
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            onHeader && isSelected -> colorScheme.primary
            onHeader -> Color.White.copy(alpha = 0.92f)
            isSelected -> Color.White
            isHovered -> colorScheme.onBackground
            else -> colorScheme.onSurfaceVariant
        },
        animationSpec = tween(160),
        label = "navIconTint"
    )

    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 48.dp)
            .pointerInput(tab.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> isHovered = true
                            PointerEventType.Exit -> isHovered = false
                        }
                    }
                }
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = {
                    touchTooltipTrigger++
                    onSelect()
                },
                onLongClick = { touchTooltipTrigger++ }
            )
            .semantics {
                contentDescription = tab.label
                selected = isSelected
            }
            .testTag("nav_tab_${tab.id}"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(circleBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }

        // Background task running indicator (%)
        if (tab.runningPercent != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 1.dp, end = 1.dp),
                shape = CircleShape,
                color = if (onHeader) Color.White else colorScheme.onBackground
            ) {
                Text(
                    text = "${tab.runningPercent.coerceIn(0, 99)}%",
                    color = if (onHeader) colorScheme.primary else colorScheme.background,
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }

        if (tooltipVisible) {
            val yOffsetPx = with(density) {
                if (tooltipAbove) (-46).dp.roundToPx() else 46.dp.roundToPx()
            }
            Popup(
                alignment = Alignment.Center,
                offset = IntOffset(0, yOffsetPx),
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false
                )
            ) {
                AnimatedVisibility(
                    visible = tooltipVisible,
                    enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.92f, animationSpec = tween(120)),
                    exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.94f, animationSpec = tween(160))
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colorScheme.onBackground,
                        border = BorderStroke(1.dp, colorScheme.outlineVariant),
                        shadowElevation = 6.dp
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.background,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
