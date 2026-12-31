package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val NhacDarkColorScheme = darkColorScheme(
    primary = DarkAccent,
    onPrimary = Color.White,
    primaryContainer = DarkAccentContainer,
    onPrimaryContainer = DarkOnAccentContainer,
    secondary = DarkAccent,
    onSecondary = Color.White,
    secondaryContainer = DarkSurfaceVariant,
    onSecondaryContainer = DarkOnBackground,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = DarkSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineStrong,
    error = StatusErrorDark,
    onError = Color.White
)

private val NhacLightColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color.White,
    primaryContainer = LightAccentContainer,
    onPrimaryContainer = LightOnAccentContainer,
    secondary = LightAccent,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = LightOnBackground,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = LightSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineStrong,
    error = StatusErrorLight,
    onError = Color.White
)

data class NhacSemanticColors(
    val success: Color,
    val warning: Color,
    val error: Color,
    val sectionBand: Color,
    val headerGradient: Brush,
    val isDark: Boolean
)

val LocalNhacSemanticColors = staticCompositionLocalOf {
    NhacSemanticColors(
        success = StatusSuccessDark,
        warning = StatusWarningDark,
        error = StatusErrorDark,
        sectionBand = DarkSectionBand,
        headerGradient = studioHeaderGradient(true),
        isDark = true
    )
}

private val NhacShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun NhacTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NhacDarkColorScheme else NhacLightColorScheme
    val semanticColors = if (darkTheme) {
        NhacSemanticColors(
            success = StatusSuccessDark,
            warning = StatusWarningDark,
            error = StatusErrorDark,
            sectionBand = DarkSectionBand,
            headerGradient = studioHeaderGradient(true),
            isDark = true
        )
    } else {
        NhacSemanticColors(
            success = StatusSuccessLight,
            warning = StatusWarningLight,
            error = StatusErrorLight,
            sectionBand = LightSectionBand,
            headerGradient = studioHeaderGradient(false),
            isDark = false
        )
    }

    CompositionLocalProvider(LocalNhacSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = NhacShapes,
            content = content
        )
    }
}
