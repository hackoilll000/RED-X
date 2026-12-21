package com.example

import com.example.service.FloatingBoundsCalculator
import com.example.service.FloatingBoundsCalculator.Insets
import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingBoundsCalculatorTest {

    @Test
    fun clamp_smallPhone_keepsBubbleInsideSystemBars() {
        val insets = Insets(left = 0, top = 72, right = 0, bottom = 120)
        val pos = FloatingBoundsCalculator.clamp(
            x = -50,
            y = 10,
            viewWidth = 110,
            viewHeight = 110,
            screenWidth = 720,
            screenHeight = 1280,
            insets = insets,
            marginPx = 12,
        )
        assertEquals(12, pos.x)
        assertEquals(84, pos.y)

        val bottomRight = FloatingBoundsCalculator.clamp(
            x = 900,
            y = 1500,
            viewWidth = 110,
            viewHeight = 110,
            screenWidth = 720,
            screenHeight = 1280,
            insets = insets,
            marginPx = 12,
        )
        assertEquals(720 - 110 - 12, bottomRight.x)
        assertEquals(1280 - 120 - 110 - 12, bottomRight.y)
    }

    @Test
    fun clamp_landscapeWithCutout_respectsAsymmetricLeftRightInsets() {
        val insets = Insets(left = 118, top = 48, right = 64, bottom = 48)
        val leftClamped = FloatingBoundsCalculator.clamp(
            x = 0,
            y = 500,
            viewWidth = 120,
            viewHeight = 120,
            screenWidth = 2400,
            screenHeight = 1080,
            insets = insets,
            marginPx = 16,
        )
        assertEquals(134, leftClamped.x)

        val rightClamped = FloatingBoundsCalculator.clamp(
            x = 2400,
            y = 500,
            viewWidth = 120,
            viewHeight = 120,
            screenWidth = 2400,
            screenHeight = 1080,
            insets = insets,
            marginPx = 16,
        )
        assertEquals(2400 - 64 - 120 - 16, rightClamped.x)
    }

    @Test
    fun clamp_tabletExpandedPanelWiderThanUsable_doesNotThrowOrInvertBounds() {
        val insets = Insets(left = 0, top = 60, right = 0, bottom = 80)
        val pos = FloatingBoundsCalculator.clamp(
            x = 400,
            y = 200,
            viewWidth = 1200,
            viewHeight = 180,
            screenWidth = 1000,
            screenHeight = 1600,
            insets = insets,
            marginPx = 20,
        )
        assertEquals(20, pos.x)
        assertEquals(200, pos.y)
    }

    @Test
    fun snapTargetX_snapsToNearestUsableEdgeWithCutoutOffset() {
        val insets = Insets(left = 100, top = 0, right = 20, bottom = 0)
        // Usable width = 1000 - 120 = 880, usable center = 100 + 440 = 540
        val leftSnap = FloatingBoundsCalculator.snapTargetX(
            currentX = 460, // center = 510 < 540
            viewWidth = 100,
            screenWidth = 1000,
            insets = insets,
            marginPx = 16,
        )
        assertEquals(116, leftSnap)

        val rightSnap = FloatingBoundsCalculator.snapTargetX(
            currentX = 500, // center = 550 >= 540
            viewWidth = 100,
            screenWidth = 1000,
            insets = insets,
            marginPx = 16,
        )
        assertEquals(1000 - 20 - 100 - 16, rightSnap)
    }
}
