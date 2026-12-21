package com.example.service

/**
 * Pure density-aware boundary & edge-snap math for the floating bubble and expanded panel.
 * Respects status bars, navigation bars, and display cutouts without hardcoded screen sizes.
 */
object FloatingBoundsCalculator {

    data class Insets(
        val left: Int = 0,
        val top: Int = 0,
        val right: Int = 0,
        val bottom: Int = 0,
    )

    data class Position(val x: Int, val y: Int)

    fun clamp(
        x: Int,
        y: Int,
        viewWidth: Int,
        viewHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        insets: Insets,
        marginPx: Int,
    ): Position {
        val minX = insets.left + marginPx
        val maxX = (screenWidth - insets.right - viewWidth - marginPx).coerceAtLeast(minX)
        val minY = insets.top + marginPx
        val maxY = (screenHeight - insets.bottom - viewHeight - marginPx).coerceAtLeast(minY)
        return Position(
            x = x.coerceIn(minX, maxX),
            y = y.coerceIn(minY, maxY),
        )
    }

    fun snapTargetX(
        currentX: Int,
        viewWidth: Int,
        screenWidth: Int,
        insets: Insets,
        marginPx: Int,
    ): Int {
        val minX = insets.left + marginPx
        val maxX = (screenWidth - insets.right - viewWidth - marginPx).coerceAtLeast(minX)
        val usableCenter = insets.left + (screenWidth - insets.left - insets.right) / 2
        return if (currentX + viewWidth / 2 < usableCenter) minX else maxX
    }
}
