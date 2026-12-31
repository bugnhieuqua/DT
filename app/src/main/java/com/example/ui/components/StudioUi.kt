package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalNhacSemanticColors
import com.example.ui.theme.studioCtaGradient

/**
 * Zalo-style flat tonal band separating major sections without heavy card borders.
 */
@Composable
fun StudioSectionBand(modifier: Modifier = Modifier) {
    val semantics = LocalNhacSemanticColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(7.dp)
            .background(semantics.sectionBand)
    )
}

/**
 * Clean flat white (Light) / charcoal (Dark) full-bleed section with generous padding.
 */
@Composable
fun StudioFlatSection(
    modifier: Modifier = Modifier,
    horizontalPadding: Int = 16,
    verticalPadding: Int = 14,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = horizontalPadding.dp, vertical = verticalPadding.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        content()
    }
}

/**
 * Extensible dropdown picker so adding new options never wraps or breaks horizontal layouts.
 */
@Composable
fun <T> StudioDropdownField(
    label: String,
    selectedText: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    selectedOption: T? = null,
    enabled: Boolean = true,
    testTag: String = ""
) {
    val colorScheme = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled) { expanded = true }
                .then(if (testTag.isNotBlank()) Modifier.testTag(testTag) else Modifier),
            shape = RoundedCornerShape(10.dp),
            color = colorScheme.surfaceVariant,
            border = BorderStroke(
                width = 1.dp,
                color = if (expanded) colorScheme.primary else colorScheme.outline
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (label.isNotBlank()) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = selectedText,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (enabled) colorScheme.onSurface else colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = label,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = colorScheme.surface
        ) {
            options.forEach { option ->
                val isSelected = selectedOption != null && option == selectedOption
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optionLabel(option),
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) colorScheme.primary else colorScheme.onSurface
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

/**
 * Shared full-width gradient primary CTA bar (turns solid danger red when cancelling).
 */
@Composable
fun StudioPrimaryBottomBar(
    label: String,
    enabled: Boolean,
    isDanger: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    testTag: String = ""
) {
    val colorScheme = MaterialTheme.colorScheme
    val semantics = LocalNhacSemanticColors.current

    Surface(modifier = Modifier.fillMaxWidth(), color = colorScheme.surface) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = colorScheme.outline)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                val shape = RoundedCornerShape(12.dp)
                val bgMod = if (isDanger) {
                    Modifier.background(semantics.error, shape)
                } else {
                    Modifier.background(studioCtaGradient(enabled, semantics.isDark), shape)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .then(bgMod)
                        .clickable(enabled = enabled || isDanger, onClick = onClick)
                        .then(if (testTag.isNotBlank()) Modifier.testTag(testTag) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    val fgColor = if (enabled || isDanger) Color.White else colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = fgColor,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
