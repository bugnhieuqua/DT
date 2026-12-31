package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Berry Rose - Crimson signature brand gradient (Zalo-clean flat canvas + single bold gradient accent)
val BrandRose = Color(0xFFE11D48)
val BrandCoralPink = Color(0xFFFB7185)
val BrandRoseDeep = Color(0xFF9F1239)
val BrandRoseSoftLight = Color(0xFFFFF1F2)
val BrandRoseSoftDark = Color(0xFF2D121B)

// Light palette - Zalo-inspired crisp white canvas with thin neutral divider bands
val LightBackground = Color(0xFFFFFFFF)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF6F4F5)
val LightSectionBand = Color(0xFFF2F0F2)
val LightOutline = Color(0xFFEBE6E8)
val LightOutlineStrong = Color(0xFFD8D0D4)
val LightOnBackground = Color(0xFF111113)
val LightOnSurfaceVariant = Color(0xFF6B6570)
val LightAccent = BrandRose
val LightAccentContainer = BrandRoseSoftLight
val LightOnAccentContainer = BrandRoseDeep

// Dark palette - Calm obsidian charcoal with soft berry accent
val DarkBackground = Color(0xFF0F0E11)
val DarkSurface = Color(0xFF16141A)
val DarkSurfaceVariant = Color(0xFF1F1C24)
val DarkSectionBand = Color(0xFF09080B)
val DarkOutline = Color(0xFF292430)
val DarkOutlineStrong = Color(0xFF3A3343)
val DarkOnBackground = Color(0xFFFAFAFC)
val DarkOnSurfaceVariant = Color(0xFFA099A8)
val DarkAccent = BrandCoralPink
val DarkAccentContainer = BrandRoseSoftDark
val DarkOnAccentContainer = Color(0xFFFECDD3)

// Semantic colors (restrained)
val StatusSuccessDark = Color(0xFF34D399)
val StatusSuccessLight = Color(0xFF059669)
val StatusWarningDark = Color(0xFFFBBF24)
val StatusWarningLight = Color(0xFFD97706)
val StatusErrorDark = Color(0xFFEF4444)
val StatusErrorLight = Color(0xFFDC2626)

fun studioHeaderGradient(isDark: Boolean): Brush {
    return if (isDark) {
        Brush.horizontalGradient(listOf(BrandRoseDeep, BrandRose))
    } else {
        Brush.horizontalGradient(listOf(BrandRose, BrandCoralPink))
    }
}

fun studioCtaGradient(enabled: Boolean, isDark: Boolean): Brush {
    return if (!enabled) {
        val disabled = if (isDark) Color(0xFF26232C) else Color(0xFFE4E0E2)
        Brush.horizontalGradient(listOf(disabled, disabled))
    } else {
        studioHeaderGradient(isDark)
    }
}
