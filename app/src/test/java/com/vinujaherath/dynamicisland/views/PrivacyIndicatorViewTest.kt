package com.vinujaherath.dynamicisland.views

import com.vinujaherath.dynamicisland.engine.ActivityCategory
import com.vinujaherath.dynamicisland.engine.ActivityLimits
import com.vinujaherath.dynamicisland.engine.ActivityPriorityQueue
import com.vinujaherath.dynamicisland.engine.ActivityRecord
import com.vinujaherath.dynamicisland.engine.ArbitrationInput
import com.vinujaherath.dynamicisland.engine.ContentState
import com.vinujaherath.dynamicisland.engine.DeliveryStage
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.PrivacyDotPlacement
import com.vinujaherath.dynamicisland.engine.PrivacySensorState
import com.vinujaherath.dynamicisland.engine.StaticAttributes
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.engine.SystemAlert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyIndicatorViewTest {

    @Test
    fun `privacy resolver enforces placement, camera precedence, and differentiate-without-color square shape`() {
        // Inactive -> hidden
        val none = PrivacyIndicatorResolver.resolve(
            sensors = PrivacySensorState(cameraActive = false, microphoneActive = false),
            placement = PrivacyDotPlacement.None,
            differentiateWithoutColor = false,
        )
        assertFalse(none.isVisible)
        assertEquals(PrivacyDotShape.None, none.shape)

        // Idle + Microphone only + standard color mode -> orange Circle inside bridge
        val micCircle = PrivacyIndicatorResolver.resolve(
            sensors = PrivacySensorState(cameraActive = false, microphoneActive = true),
            placement = PrivacyDotPlacement.InsideBridge,
            differentiateWithoutColor = false,
        )
        assertTrue(micCircle.isVisible)
        assertEquals(PrivacyIndicatorKind.Microphone, micCircle.kind)
        assertEquals(PrivacyDotPlacement.InsideBridge, micCircle.placement)
        assertEquals(PrivacyDotShape.Circle, micCircle.shape)
        assertEquals(PrivacyIndicatorResolver.MICROPHONE_ORANGE_ARGB, micCircle.colorArgb)

        // Active activity + Microphone + Differentiate Without Color -> orange RoundedSquare outside status bar
        val micSquare = PrivacyIndicatorResolver.resolve(
            sensors = PrivacySensorState(cameraActive = false, microphoneActive = true),
            placement = PrivacyDotPlacement.OutsideStatusBar,
            differentiateWithoutColor = true,
        )
        assertTrue(micSquare.isVisible)
        assertEquals(PrivacyIndicatorKind.Microphone, micSquare.kind)
        assertEquals(PrivacyDotPlacement.OutsideStatusBar, micSquare.placement)
        assertEquals(PrivacyDotShape.RoundedSquare, micSquare.shape)
        assertEquals(PrivacyIndicatorResolver.MICROPHONE_ORANGE_ARGB, micSquare.colorArgb)

        // Both Camera and Microphone active -> Camera green Circle takes precedence even with Differentiate Without Color
        val cameraPrecedence = PrivacyIndicatorResolver.resolve(
            sensors = PrivacySensorState(cameraActive = true, microphoneActive = true),
            placement = PrivacyDotPlacement.OutsideStatusBar,
            differentiateWithoutColor = true,
        )
        assertTrue(cameraPrecedence.isVisible)
        assertEquals(PrivacyIndicatorKind.Camera, cameraPrecedence.kind)
        assertEquals(PrivacyDotShape.Circle, cameraPrecedence.shape)
        assertEquals(PrivacyIndicatorResolver.CAMERA_GREEN_ARGB, cameraPrecedence.colorArgb)
    }

    @Test
    fun `simulated status bar flanks fade secondary icons smoothly as hull widens and skip recoil under reduced motion`() {
        val viewportW = 393f

        // Idle (126 dp centered: [-63, +63]) -> full visibility, zero nudge
        val idleFlank = PrivacyIndicatorResolver.computeStatusBarFlankLayout(
            viewportWidthDp = viewportW,
            hullLeftFromCenterDp = -63f,
            hullRightFromCenterDp = 63f,
            reducedMotion = false,
        )
        assertEquals(1f, idleFlank.leftTimeAlpha, 1e-4f)
        assertEquals(1f, idleFlank.rightPrimaryAlpha, 1e-4f)
        assertEquals(1f, idleFlank.rightSecondaryAlpha, 1e-4f)
        assertEquals(0f, idleFlank.leftTranslationXDp, 1e-4f)
        assertEquals(0f, idleFlank.rightTranslationXDp, 1e-4f)

        // Compact (230 dp centered: [-115, +115]) -> flank space = 81.5 dp: secondary icons fade out, primary remains
        val compactFlank = PrivacyIndicatorResolver.computeStatusBarFlankLayout(
            viewportWidthDp = viewportW,
            hullLeftFromCenterDp = -115f,
            hullRightFromCenterDp = 115f,
            reducedMotion = false,
        )
        assertEquals(1f, compactFlank.leftTimeAlpha, 1e-4f)
        assertEquals(1f, compactFlank.rightPrimaryAlpha, 1e-4f)
        assertEquals(0f, compactFlank.rightSecondaryAlpha, 1e-4f)
        assertTrue("Left clock nudges gently outward", compactFlank.leftTranslationXDp < 0f)
        assertTrue("Right cluster nudges gently outward", compactFlank.rightTranslationXDp > 0f)

        // Reduced motion disables horizontal recoil nudges cleanly
        val reducedCompact = PrivacyIndicatorResolver.computeStatusBarFlankLayout(
            viewportWidthDp = viewportW,
            hullLeftFromCenterDp = -115f,
            hullRightFromCenterDp = 115f,
            reducedMotion = true,
        )
        assertEquals(0f, reducedCompact.leftTranslationXDp, 1e-4f)
        assertEquals(0f, reducedCompact.rightTranslationXDp, 1e-4f)

        // Expanded (371 dp centered: [-185.5, +185.5]) -> all standard status icons fade out cleanly
        val expandedFlank = PrivacyIndicatorResolver.computeStatusBarFlankLayout(
            viewportWidthDp = viewportW,
            hullLeftFromCenterDp = -185.5f,
            hullRightFromCenterDp = 185.5f,
            reducedMotion = false,
        )
        assertEquals(0f, expandedFlank.leftTimeAlpha, 1e-4f)
        assertEquals(0f, expandedFlank.rightPrimaryAlpha, 1e-4f)
        assertEquals(0f, expandedFlank.rightSecondaryAlpha, 1e-4f)
    }

    @Test
    fun `resolveContentMode maps every ArbitrationSnapshot tier accurately`() {
        val queue = ActivityPriorityQueue()
        val now = 10_000L
        val a1 = ActivityRecord(
            staticAttributes = StaticAttributes(
                activityId = "d1",
                appId = "app1",
                appName = "Delivery",
                deepLinkUri = "d://1",
                category = ActivityCategory.AsyncTelemetry,
                payload = StaticPayload.Delivery("1", "Cafe", "Latte"),
            ),
            contentState = ContentState(
                timestampEpochMs = now,
                payload = DynamicPayload.Delivery(DeliveryStage.Preparing, 10, "Prep"),
            ),
            createdAtEpochMs = now,
            lastUpdatedAtEpochMs = now,
            activeExpiresAtEpochMs = now + ActivityLimits.ACTIVE_TTL_MS,
            serializedByteSize = 180,
        )
        val a2 = a1.copy(staticAttributes = a1.staticAttributes.copy(activityId = "d2", appId = "app2"))

        assertEquals(IslandContentMode.Idle, resolveContentMode(queue.arbitrate(ArbitrationInput(now, emptyList()))))
        assertEquals(IslandContentMode.Compact, resolveContentMode(queue.arbitrate(ArbitrationInput(now, listOf(a1)))))
        assertEquals(IslandContentMode.MinimalSplit, resolveContentMode(queue.arbitrate(ArbitrationInput(now, listOf(a1, a2)))))
        assertEquals(
            IslandContentMode.Expanded,
            resolveContentMode(queue.arbitrate(ArbitrationInput(now, listOf(a1), explicitExpandedActivityId = "d1"))),
        )
        assertEquals(
            IslandContentMode.Alert,
            resolveContentMode(queue.arbitrate(ArbitrationInput(now, listOf(a1), tier1AlertQueue = listOf(SystemAlert.Charging(85))))),
        )
    }
}
