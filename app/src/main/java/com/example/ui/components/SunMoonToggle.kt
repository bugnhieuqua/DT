package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated Sun <-> Moon toggle drawn purely with Compose Canvas (+0 MB assets).
 * - OFF (Moon): calm midnight sky with tiny stars and a crescent moon thumb.
 * - ON (Sun): warm Berry Rose-Coral-Amber sky with soft clouds and a glowing rotating sun thumb.
 */
@Composable
fun SunMoonToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    contentDescriptionLabel: String = "Bong bóng ứng dụng",
    testTag: String = "sun_moon_toggle"
) {
    val haptic = LocalHapticFeedback.current
    val trackW = if (compact) 54.dp else 64.dp
    val trackH = if (compact) 30.dp else 34.dp
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "sunMoonProgress"
    )
    val startTrackColor by animateColorAsState(
        targetValue = if (checked) Color(0xFFE11D48) else Color(0xFF1E293B),
        animationSpec = tween(260),
        label = "skyStart"
    )
    val endTrackColor by animateColorAsState(
        targetValue = if (checked) Color(0xFFF59E0B) else Color(0xFF0F172A),
        animationSpec = tween(260),
        label = "skyEnd"
    )

    Box(
        modifier = modifier
            .widthIn(min = trackW)
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .semantics { contentDescription = contentDescriptionLabel }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = trackW, height = trackH)) {
            val w = size.width
            val h = size.height
            val pad = 4.dp.toPx()
            val radius = (h - pad * 2) / 2f

            // Sky pill track
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(startTrackColor, endTrackColor)),
                cornerRadius = CornerRadius(h / 2f, h / 2f)
            )

            // Subtle stars when Moon (OFF)
            val starAlpha = (1f - progress).coerceIn(0f, 1f)
            if (starAlpha > 0.02f) {
                drawCircle(Color.White.copy(alpha = 0.9f * starAlpha), radius = 1.6.dp.toPx(), center = Offset(w * 0.68f, h * 0.30f))
                drawCircle(Color.White.copy(alpha = 0.7f * starAlpha), radius = 1.2.dp.toPx(), center = Offset(w * 0.80f, h * 0.56f))
                drawCircle(Color(0xFFFDE68A).copy(alpha = 0.85f * starAlpha), radius = 1.4.dp.toPx(), center = Offset(w * 0.60f, h * 0.66f))
            }

            // Soft clouds when Sun (ON)
            val cloudAlpha = progress.coerceIn(0f, 1f)
            if (cloudAlpha > 0.02f) {
                drawCircle(Color.White.copy(alpha = 0.85f * cloudAlpha), radius = 4.5.dp.toPx(), center = Offset(w * 0.25f, h * 0.63f))
                drawCircle(Color.White.copy(alpha = 0.90f * cloudAlpha), radius = 5.5.dp.toPx(), center = Offset(w * 0.34f, h * 0.58f))
                drawCircle(Color.White.copy(alpha = 0.78f * cloudAlpha), radius = 4.0.dp.toPx(), center = Offset(w * 0.43f, h * 0.65f))
            }

            // Thumb position
            val minCx = pad + radius
            val maxCx = w - pad - radius
            val cx = minCx + (maxCx - minCx) * progress
            val cy = h / 2f
            val center = Offset(cx, cy)

            rotate(degrees = progress * 180f, pivot = center) {
                if (progress >= 0.45f) {
                    val rayAlpha = ((progress - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    val innerR = radius * 0.88f
                    val outerR = radius * 1.18f
                    for (i in 0 until 8) {
                        val angle = i * (PI / 4.0)
                        drawLine(
                            color = Color(0xFFFEF08A).copy(alpha = 0.9f * rayAlpha),
                            start = Offset(cx + (cos(angle) * innerR).toFloat(), cy + (sin(angle) * innerR).toFloat()),
                            end = Offset(cx + (cos(angle) * outerR).toFloat(), cy + (sin(angle) * outerR).toFloat()),
                            strokeWidth = 1.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                // Main orb (silver Moon -> golden Sun)
                val orbColor = if (progress > 0.5f) Color(0xFFFDE047) else Color(0xFFF1F5F9)
                drawCircle(color = orbColor, radius = radius * if (progress > 0.5f) 0.76f else 0.92f, center = center)

                // Crescent cutout overlay when Moon
                val crescentAlpha = (1f - progress * 1.4f).coerceIn(0f, 1f)
                if (crescentAlpha > 0.02f) {
                    drawCircle(
                        color = Color(0xFF1E293B).copy(alpha = crescentAlpha),
                        radius = radius * 0.70f,
                        center = Offset(cx + radius * 0.38f, cy - radius * 0.22f)
                    )
                }
            }
        }
    }
}
