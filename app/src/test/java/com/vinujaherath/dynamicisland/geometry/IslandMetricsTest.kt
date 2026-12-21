package com.vinujaherath.dynamicisland.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandMetricsTest {

    @Test
    fun `reference dimension presets match Apple Dynamic Island geometry contract`() {
        val idle = IslandMetrics.resolveTargetSpec(IslandPresentationState.Idle)
        assertEquals(0f, idle.pillCenterX, 1e-5f)
        assertEquals(126f, idle.pillWidth, 1e-5f)
        assertEquals(37f, idle.pillHeight, 1e-5f)
        assertEquals(18.5f, idle.pillRadius, 1e-5f)
        assertFalse(idle.orbVisible)

        val compact = IslandMetrics.resolveTargetSpec(IslandPresentationState.Compact)
        assertEquals(0f, compact.pillCenterX, 1e-5f)
        assertEquals(230f, compact.pillWidth, 1e-5f) // 52 + 126 + 52
        assertEquals(37f, compact.pillHeight, 1e-5f)
        assertEquals(18.5f, compact.pillRadius, 1e-5f)
        assertFalse(compact.orbVisible)

        val split = IslandMetrics.resolveTargetSpec(IslandPresentationState.MinimalSplit())
        assertEquals(178f, split.pillWidth, 1e-5f)
        assertEquals(37f, split.pillHeight, 1e-5f)
        // Primary pill covers camera housing [-63, +63] completely (left = -115, right = +63)
        val splitLeft = split.pillCenterX - split.pillWidth * 0.5f
        val splitRight = split.pillCenterX + split.pillWidth * 0.5f
        assertTrue(splitLeft <= -63f)
        assertEquals(63f, splitRight, 1e-5f)
        assertTrue(split.orbVisible)
        assertEquals(9f, split.orbGap, 1e-5f)
        assertEquals(37f, split.orbWidth, 1e-5f)

        val expandedMin = IslandMetrics.resolveTargetSpec(IslandPresentationState.Expanded(heightDp = 84f))
        assertEquals(371f, expandedMin.pillWidth, 1e-5f)
        assertEquals(84f, expandedMin.pillHeight, 1e-5f)
        assertEquals(44f, expandedMin.pillRadius, 1e-5f)

        val expandedClamped = IslandMetrics.resolveTargetSpec(IslandPresentationState.Expanded(heightDp = 300f))
        assertEquals(160f, expandedClamped.pillHeight, 1e-5f)

        val alertBanner = IslandMetrics.resolveTargetSpec(IslandPresentationState.Alert(AlertVariant.WideBanner))
        assertEquals(260f, alertBanner.pillWidth, 1e-5f)
        assertEquals(44f, alertBanner.pillHeight, 1e-5f)
        assertEquals(22f, alertBanner.pillRadius, 1e-5f)

        val alertSquare = IslandMetrics.resolveTargetSpec(IslandPresentationState.Alert(AlertVariant.SquareCard))
        assertEquals(180f, alertSquare.pillWidth, 1e-5f)
        assertEquals(180f, alertSquare.pillHeight, 1e-5f)
        assertEquals(44f, alertSquare.pillRadius, 1e-5f)
    }

    @Test
    fun `concentricRadius subtracts margin cleanly and clamps at zero`() {
        assertEquals(24f, IslandMetrics.concentricRadius(44f, 20f), 1e-5f)
        assertEquals(0f, IslandMetrics.concentricRadius(18.5f, 20f), 1e-5f)
        assertEquals(44f, IslandMetrics.concentricRadius(44f, 0f), 1e-5f)
    }

    @Test
    fun `responsive scale fits 371dp expanded card cleanly inside narrow viewports`() {
        assertEquals(1f, IslandMetrics.computeResponsiveScale(412f), 1e-5f)
        val scale360 = IslandMetrics.computeResponsiveScale(360f)
        assertTrue(scale360 < 1f)
        val scaledExpanded = IslandMetrics.resolveTargetSpec(
            state = IslandPresentationState.Expanded(160f),
            config = IslandConfiguration(scale = scale360),
        )
        assertTrue("Scaled expanded width should fit inside 360 - 24 = 336 dp", scaledExpanded.pillWidth <= 336.01f)
    }
}
