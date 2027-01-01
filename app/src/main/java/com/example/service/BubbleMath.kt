package com.example.service

import kotlin.math.hypot

/**
 * Pure geometry helpers for the floating DT Studio bubble (snap-to-edge, bounds clamp, dismiss zone).
 */
object BubbleMath {

    fun snapToEdgeX(
        currentX: Int,
        bubbleWidthPx: Int,
        screenWidthPx: Int,
        marginPx: Int
    ): Int {
        val safeScreenW = screenWidthPx.coerceAtLeast(bubbleWidthPx + marginPx * 2)
        val centerX = currentX + bubbleWidthPx / 2
        val maxLeft = (safeScreenW - bubbleWidthPx - marginPx).coerceAtLeast(marginPx)
        return if (centerX < safeScreenW / 2) marginPx else maxLeft
    }

    fun clampY(
        y: Int,
        bubbleHeightPx: Int,
        screenHeightPx: Int,
        topSafePx: Int,
        bottomSafePx: Int
    ): Int {
        val maxY = (screenHeightPx - bubbleHeightPx - bottomSafePx).coerceAtLeast(topSafePx)
        return y.coerceIn(topSafePx, maxY)
    }

    fun isInsideDismissZone(
        bubbleCenterX: Float,
        bubbleCenterY: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        bottomMarginPx: Int,
        zoneRadiusPx: Float
    ): Boolean {
        val targetX = screenWidthPx / 2f
        val targetY = screenHeightPx - bottomMarginPx.toFloat()
        return hypot(bubbleCenterX - targetX, bubbleCenterY - targetY) <= zoneRadiusPx
    }
}
