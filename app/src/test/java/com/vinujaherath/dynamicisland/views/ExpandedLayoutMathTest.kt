package com.vinujaherath.dynamicisland.views

import com.vinujaherath.dynamicisland.debug.Phase2Samples
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.engine.FakeIslandClock
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.RectDp
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpandedLayoutMathTest {

    private fun standardExpandedMetrics(
        heightDp: Float = 156f,
        outerPadDp: Float = 20f,
    ): ExpandedLayoutMetrics {
        val cardW = IslandMetrics.EXPANDED_WIDTH_DP // 371 dp
        val camW = IslandMetrics.CAMERA_DEAD_ZONE_WIDTH_DP // 126 dp
        val camLeft = (cardW - camW) * 0.5f // 122.5 dp
        val camRight = camLeft + camW // 248.5 dp
        return ExpandedLayoutMetrics(
            cardWidthDp = cardW,
            cardHeightDp = heightDp,
            outerRadiusDp = IslandMetrics.EXPANDED_OUTER_RADIUS_DP, // 44 dp
            scale = 1f,
            cameraDeadZoneLeftDp = camLeft,
            cameraDeadZoneRightDp = camRight,
            cameraDeadZoneBottomDp = IslandMetrics.CAMERA_DEAD_ZONE_HEIGHT_DP, // 37 dp
            outerHorizontalPaddingDp = outerPadDp,
            topHuggingPaddingDp = 14f,
            bottomPaddingDp = 14f,
        )
    }

    private fun rectsOverlap(a: RectDp, b: RectDp): Boolean {
        if (a.width <= 0f || a.height <= 0f || b.width <= 0f || b.height <= 0f) return false
        return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
    }

    @Test
    fun `flanking leading and trailing hug top sensor band with zero camera dead-zone collision`() {
        val metrics = standardExpandedMetrics(heightDp = 136f, outerPadDp = 20f)
        val cameraBand = RectDp(left = 122.5f, top = 0f, width = 126f, height = 37f)

        val plan = ExpandedLayoutMath.computePlan(
            metrics = metrics,
            leadingDesiredWidthDp = 86f,
            leadingHeightDp = 24f,
            leadingBelowIfTooWide = false,
            trailingDesiredWidthDp = 72f,
            trailingHeightDp = 24f,
            trailingBelowIfTooWide = false,
            centerDesiredWidthDp = 300f,
            centerHeightDp = 20f,
            bottomHeightDp = 36f,
        )

        // Sensor hugging (no forehead): leading & trailing start at topHuggingPaddingDp = 14 dp
        assertFalse(plan.leadingDroppedBelowSensor)
        assertFalse(plan.trailingDroppedBelowSensor)
        assertEquals(14f, plan.leadingRect.top, 1e-4f)
        assertEquals(14f, plan.trailingRect.top, 1e-4f)

        // Zero collision with physical 126 x 37 dp camera dead-zone across ALL 4 regions
        assertFalse("Leading must not collide with camera", rectsOverlap(plan.leadingRect, cameraBand))
        assertFalse("Trailing must not collide with camera", rectsOverlap(plan.trailingRect, cameraBand))
        assertFalse("Center must not collide with camera", rectsOverlap(plan.centerRect, cameraBand))
        assertFalse("Bottom must not collide with camera", rectsOverlap(plan.bottomRect, cameraBand))

        assertTrue(plan.leadingRect.right <= cameraBand.left)
        assertTrue(plan.trailingRect.left >= cameraBand.right)
        assertTrue(plan.centerRect.top >= cameraBand.bottom)
        assertEquals(24f, plan.innerCornerRadiusDp, 1e-4f) // concentricRadius(44, 20) == 24
    }

    @Test
    fun `belowIfTooWide drops wide leading and trailing headers below camera dead-zone without overlap`() {
        val metrics = standardExpandedMetrics(heightDp = 116f, outerPadDp = 16f)
        val cameraBand = RectDp(left = 122.5f, top = 0f, width = 126f, height = 37f)

        // Equal priority wide headers -> both drop below y = 37 dp and share horizontal width 50/50
        val equalPlan = ExpandedLayoutMath.computePlan(
            metrics = metrics,
            leadingDesiredWidthDp = 170f,
            leadingHeightDp = 48f,
            leadingBelowIfTooWide = true,
            leadingPriority = 0,
            trailingDesiredWidthDp = 150f,
            trailingHeightDp = 48f,
            trailingBelowIfTooWide = true,
            trailingPriority = 0,
        )

        assertTrue(equalPlan.leadingDroppedBelowSensor)
        assertTrue(equalPlan.trailingDroppedBelowSensor)
        assertTrue(equalPlan.leadingRect.top >= cameraBand.bottom)
        assertTrue(equalPlan.trailingRect.top >= cameraBand.bottom)
        assertFalse(rectsOverlap(equalPlan.leadingRect, cameraBand))
        assertFalse(rectsOverlap(equalPlan.trailingRect, cameraBand))
        assertFalse(rectsOverlap(equalPlan.leadingRect, equalPlan.trailingRect))
        assertEquals(equalPlan.leadingRect.width, equalPlan.trailingRect.width, 1e-3f)
        assertEquals(28f, equalPlan.innerCornerRadiusDp, 1e-4f) // concentricRadius(44, 16) == 28

        // Higher leading priority allocates more horizontal width to leading
        val weightedPlan = ExpandedLayoutMath.computePlan(
            metrics = metrics,
            leadingDesiredWidthDp = 185f,
            leadingHeightDp = 48f,
            leadingBelowIfTooWide = true,
            leadingPriority = 1,
            trailingDesiredWidthDp = 150f,
            trailingHeightDp = 48f,
            trailingBelowIfTooWide = true,
            trailingPriority = 0,
        )
        assertTrue(weightedPlan.leadingRect.width > weightedPlan.trailingRect.width)
        assertFalse(rectsOverlap(weightedPlan.leadingRect, weightedPlan.trailingRect))
    }

    @Test
    fun `center region insets cleanly beside tall flanking artwork without overlapping artwork or camera`() {
        val metrics = standardExpandedMetrics(heightDp = 156f, outerPadDp = 20f)
        val cameraBand = RectDp(left = 122.5f, top = 0f, width = 126f, height = 37f)

        // Media card: 52x52 dp artwork at y=14..66 on leading flank; center title/artist at y=43
        val plan = ExpandedLayoutMath.computePlan(
            metrics = metrics,
            leadingDesiredWidthDp = 52f,
            leadingHeightDp = 52f,
            leadingBelowIfTooWide = false,
            trailingDesiredWidthDp = 26f,
            trailingHeightDp = 20f,
            trailingBelowIfTooWide = false,
            centerDesiredWidthDp = 260f,
            centerHeightDp = 34f,
            bottomHeightDp = 52f,
        )

        assertFalse(rectsOverlap(plan.leadingRect, cameraBand))
        assertFalse(rectsOverlap(plan.centerRect, cameraBand))
        assertFalse("Center title must inset past tall flanking artwork", rectsOverlap(plan.centerRect, plan.leadingRect))
        assertTrue(plan.centerRect.left >= plan.leadingRect.right)
    }

    @Test
    fun `domain expanded heights stay inside 84-160dp envelope and drive motion engine dynamically`() = runTest {
        assertEquals(108f, ExpandedDomainHeights.heightFor(StaticPayload.Timer("Kitchen", 60_000L)), 1e-4f)
        assertEquals(116f, ExpandedDomainHeights.heightFor(StaticPayload.Call("Alex", "Mobile")), 1e-4f)
        assertEquals(136f, ExpandedDomainHeights.heightFor(StaticPayload.Delivery("1", "Shop", "Coffee")), 1e-4f)
        assertEquals(156f, ExpandedDomainHeights.heightFor(StaticPayload.Media("1", "Track", "Artist")), 1e-4f)

        // Verify DynamicIslandController bridges per-domain expanded height into DynamicIslandMotionEngine
        val clock = FakeIslandClock(500_000L)
        val motionEngine = DynamicIslandMotionEngine()
        val controller = DynamicIslandController(
            scope = backgroundScope,
            motionEngine = motionEngine,
            clock = clock,
            initialReducedMotion = true, // immediate snap for exact height verification
            expandedHeightResolver = ExpandedDomainHeights::heightFor,
        )

        Phase2Samples.startTimer(controller, 60_000L, clock)
        controller.toggleExpandPrimary()
        assertEquals(108f, motionEngine.frameState.value.mainSlot.bounds.height, 0.05f)

        Phase2Samples.startMusic(controller, clock)
        controller.expandActivity(Phase2Samples.ID_MUSIC)
        assertEquals(156f, motionEngine.frameState.value.mainSlot.bounds.height, 0.05f)

        Phase2Samples.startDelivery(controller, clock)
        controller.expandActivity(Phase2Samples.ID_DELIVERY)
        assertEquals(136f, motionEngine.frameState.value.mainSlot.bounds.height, 0.05f)

        Phase2Samples.startCall(controller, clock) // RealTimeSession auto-expands
        assertEquals(116f, motionEngine.frameState.value.mainSlot.bounds.height, 0.05f)

        controller.toggleExpandPrimary() // collapses back to MinimalSplit
        assertEquals(37f, motionEngine.frameState.value.mainSlot.bounds.height, 0.05f)

        controller.dispose()
    }
}
