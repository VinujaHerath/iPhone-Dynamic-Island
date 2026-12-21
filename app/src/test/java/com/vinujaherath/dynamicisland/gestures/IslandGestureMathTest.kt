package com.vinujaherath.dynamicisland.gestures

import com.vinujaherath.dynamicisland.debug.Phase2Samples
import com.vinujaherath.dynamicisland.engine.ActivityCategory
import com.vinujaherath.dynamicisland.engine.ActivityLimits
import com.vinujaherath.dynamicisland.engine.ActivityPriorityQueue
import com.vinujaherath.dynamicisland.engine.ActivityRecord
import com.vinujaherath.dynamicisland.engine.ArbitrationInput
import com.vinujaherath.dynamicisland.engine.ContentState
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.FakeIslandClock
import com.vinujaherath.dynamicisland.engine.StaticAttributes
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.geometry.IslandConfiguration
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import com.vinujaherath.dynamicisland.physics.SpringPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IslandGestureMathTest {

    private fun frameFor(
        state: IslandPresentationState,
        scale: Float = 1f,
    ): IslandHullFrame {
        val engine = DynamicIslandMotionEngine(
            initialState = state,
            initialPreset = SpringPreset.Snappy,
            initialConfiguration = IslandConfiguration(scale = scale),
        )
        return engine.frameState.value
    }

    private fun sampleRecords(now: Long = 10_000L): Pair<ActivityRecord, ActivityRecord> {
        val timer = ActivityRecord(
            staticAttributes = StaticAttributes(
                activityId = "act-timer",
                appId = "com.timer",
                appName = "Timer",
                deepLinkUri = "clock://timer/1",
                category = ActivityCategory.UserInitiatedTask,
                payload = StaticPayload.Timer("Kitchen", 60_000L),
            ),
            contentState = ContentState(
                timestampEpochMs = now,
                payload = DynamicPayload.Timer(isPaused = false),
            ),
            createdAtEpochMs = now,
            lastUpdatedAtEpochMs = now,
            activeExpiresAtEpochMs = now + ActivityLimits.ACTIVE_TTL_MS,
            serializedByteSize = 180,
        )
        val music = ActivityRecord(
            staticAttributes = StaticAttributes(
                activityId = "act-music",
                appId = "com.music",
                appName = "Music",
                deepLinkUri = "music://now-playing",
                category = ActivityCategory.AsyncTelemetry,
                payload = StaticPayload.Media("t1", "Midnight City", "M83"),
            ),
            contentState = ContentState(
                timestampEpochMs = now,
                payload = DynamicPayload.Media(isPlaying = true),
            ),
            createdAtEpochMs = now,
            lastUpdatedAtEpochMs = now,
            activeExpiresAtEpochMs = now + ActivityLimits.ACTIVE_TTL_MS,
            serializedByteSize = 180,
        )
        return timer to music
    }

    @Test
    fun `hit envelopes enforce minimum 44dp height and non-overlapping primary vs detached orb targeting`() {
        // Idle visual pill is 126 x 37 dp -> hit envelope extends vertically to >= 44 dp
        val idleFrame = frameFor(IslandPresentationState.Idle)
        val idleEnv = IslandGestureMath.computeHitEnvelopes(idleFrame)
        assertEquals(37f, idleFrame.mainSlot.bounds.height, 0.01f)
        assertEquals(44f, idleEnv.mainPillRect.height, 0.01f)
        assertEquals(126f, idleEnv.mainPillRect.width, 0.01f)
        assertTrue(idleEnv.orbRects.isEmpty())

        // Compact visual pill is 230 x 37 dp -> 230 x 44 dp envelope
        val compactFrame = frameFor(IslandPresentationState.Compact)
        val compactEnv = IslandGestureMath.computeHitEnvelopes(compactFrame)
        assertEquals(230f, compactEnv.mainPillRect.width, 0.01f)
        assertEquals(44f, compactEnv.mainPillRect.height, 0.01f)

        // MinimalSplit (9 dp gap): primary pill (178 x 37) + detached orb (37 x 37) both >= 44 dp tall with zero overlap
        val splitFrame = frameFor(IslandPresentationState.MinimalSplit(orbGapDp = 9f))
        val splitEnv = IslandGestureMath.computeHitEnvelopes(splitFrame)
        assertEquals(1, splitEnv.orbRects.size)
        val orbRect = splitEnv.orbRects.first()
        assertEquals(44f, splitEnv.mainPillRect.height, 0.01f)
        assertEquals(44f, orbRect.width, 0.01f)
        assertEquals(44f, orbRect.height, 0.01f)
        assertTrue(
            "Orb hit envelope left (${orbRect.left}) must not overlap primary pill right (${splitEnv.mainPillRect.right})",
            orbRect.left >= splitEnv.mainPillRect.right,
        )

        // Even at tight 4 dp gap, primary pill and detached orb envelopes never overlap ambiguously
        val tightSplit = frameFor(IslandPresentationState.MinimalSplit(orbGapDp = 4f))
        val tightEnv = IslandGestureMath.computeHitEnvelopes(tightSplit)
        assertTrue(tightEnv.orbRects.first().left >= tightEnv.mainPillRect.right)
        assertEquals(44f, tightEnv.orbRects.first().width, 0.01f)

        // Hit-testing centers targets PrimaryPill vs DetachedOrb(0) independently
        assertEquals(
            IslandHitTarget.PrimaryPill,
            IslandGestureMath.hitTest(splitFrame.mainSlot.bounds.centerX, 18.5f, splitFrame),
        )
        assertEquals(
            IslandHitTarget.DetachedOrb(0),
            IslandGestureMath.hitTest(splitFrame.detachedOrbs.first().bounds.centerX, 18.5f, splitFrame),
        )
        assertEquals(
            IslandHitTarget.Outside,
            IslandGestureMath.hitTest(0f, 90f, splitFrame),
        )

        // Responsive scale scales hit envelopes cleanly
        val narrowScale = IslandMetrics.computeResponsiveScale(340f)
        val scaledEnv = IslandGestureMath.computeHitEnvelopes(frameFor(IslandPresentationState.Idle, scale = narrowScale))
        assertEquals(44f * narrowScale, scaledEnv.mainPillRect.height, 0.05f)
    }

    @Test
    fun `tap vs haptic touch long-press honors Fast, Default, Slow timings and both polarities across both slots`() {
        val queue = ActivityPriorityQueue()
        val (timer, music) = sampleRecords()
        // MinimalSplit: slot[0] = timer (primary pill), slot[1] = music (detached orb)
        val splitSnap = queue.arbitrate(ArbitrationInput(10_000L, listOf(timer, music)))

        // 1. AppleDefault + Fast (250 ms) on DetachedOrb (slot[1] = music)
        val fastApple = GestureConfig(polarity = GesturePolarity.AppleDefault, hapticTouchSpeed = HapticTouchSpeed.Fast)
        val orbShortTap = IslandGestureMath.classifyTapOrHold(IslandHitTarget.DetachedOrb(0), splitSnap, 249L, fastApple)
        assertEquals(
            GestureAction.LaunchDeepLink(activityId = "act-music", uri = "music://now-playing", slotIndex = 1),
            orbShortTap,
        )
        val orbLongPress = IslandGestureMath.classifyTapOrHold(IslandHitTarget.DetachedOrb(0), splitSnap, 250L, fastApple)
        assertEquals(
            GestureAction.ExpandSlot(activityId = "act-music", slotIndex = 1),
            orbLongPress,
        )

        // 2. Default (400 ms) vs Slow (600 ms) thresholds on PrimaryPill (slot[0] = timer)
        val defaultApple = GestureConfig(polarity = GesturePolarity.AppleDefault, hapticTouchSpeed = HapticTouchSpeed.Default)
        assertTrue(IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, splitSnap, 399L, defaultApple) is GestureAction.LaunchDeepLink)
        assertEquals(
            GestureAction.ExpandSlot(activityId = "act-timer", slotIndex = 0),
            IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, splitSnap, 400L, defaultApple),
        )

        val slowApple = GestureConfig(polarity = GesturePolarity.AppleDefault, hapticTouchSpeed = HapticTouchSpeed.Slow)
        assertTrue(IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, splitSnap, 599L, slowApple) is GestureAction.LaunchDeepLink)
        assertTrue(IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, splitSnap, 600L, slowApple) is GestureAction.ExpandSlot)

        // 3. TapToExpand polarity inverts short tap vs sustained hold on both primary pill and detached orb
        val tapExpand = GestureConfig(polarity = GesturePolarity.TapToExpand, hapticTouchSpeed = HapticTouchSpeed.Default)
        assertEquals(
            GestureAction.ExpandSlot(activityId = "act-music", slotIndex = 1),
            IslandGestureMath.classifyTapOrHold(IslandHitTarget.DetachedOrb(0), splitSnap, 120L, tapExpand),
        )
        assertEquals(
            GestureAction.LaunchDeepLink(activityId = "act-music", uri = "music://now-playing", slotIndex = 1),
            IslandGestureMath.classifyTapOrHold(IslandHitTarget.DetachedOrb(0), splitSnap, 400L, tapExpand),
        )
    }

    @Test
    fun `horizontal swipe classifies inward vs outward accurately from left flank, right flank, and detached orb`() {
        val cfg = GestureConfig()

        // Started on left flank (x = -80 dp): swiping right (+dx) moves toward center -> Inward; left (-dx) -> Outward
        assertEquals(
            HorizontalSwipeDirection.Inward,
            IslandGestureMath.classifyHorizontalSwipe(startXDp = -80f, dxDp = 34f, dyDp = 6f, vxDpPerSec = 150f, config = cfg),
        )
        assertEquals(
            HorizontalSwipeDirection.Outward,
            IslandGestureMath.classifyHorizontalSwipe(startXDp = -80f, dxDp = -34f, dyDp = 4f, vxDpPerSec = -180f, config = cfg),
        )

        // Started on right flank / detached orb (x = +90 dp): swiping left (-dx) -> Inward; right (+dx) -> Outward
        assertEquals(
            HorizontalSwipeDirection.Inward,
            IslandGestureMath.classifyHorizontalSwipe(startXDp = 90f, dxDp = -32f, dyDp = 5f, vxDpPerSec = -160f, config = cfg),
        )
        assertEquals(
            HorizontalSwipeDirection.Outward,
            IslandGestureMath.classifyHorizontalSwipe(startXDp = 90f, dxDp = 32f, dyDp = 5f, vxDpPerSec = 160f, config = cfg),
        )

        // High-velocity short flick (> 200 dp/s, > 10 dp slop) qualifies even below 28 dp travel
        assertEquals(
            HorizontalSwipeDirection.Inward,
            IslandGestureMath.classifyHorizontalSwipe(startXDp = 85f, dxDp = -16f, dyDp = 2f, vxDpPerSec = -420f, config = cfg),
        )

        // Vertically dominant drag is rejected (not a horizontal swipe)
        assertNull(
            IslandGestureMath.classifyHorizontalSwipe(startXDp = 85f, dxDp = -30f, dyDp = -35f, vxDpPerSec = -300f, config = cfg),
        )
    }

    @Test
    fun `expanded vertical drag computes exact rubber-band resistance and collapses on displacement or flick velocity`() {
        // Exact rubber-band formula: rawDy / (1 + |rawDy| / 120)
        assertEquals(60f, IslandGestureMath.rubberBand(120f, 120f), 1e-4f)
        assertEquals(40f, IslandGestureMath.rubberBand(60f, 120f), 1e-4f)
        assertEquals(-40f, IslandGestureMath.rubberBand(-60f, 120f), 1e-4f)

        // Upward drag compresses height smoothly toward 37 dp
        val upVis = IslandGestureMath.computeExpandedVerticalDragVisual(rawDyDp = -50f, expandedHeightDp = 156f)
        assertEquals(-50f, upVis.deltaHeightDp, 1e-4f)
        assertEquals(0f, upVis.offsetYDp, 1e-4f)

        // Downward drag applies soft rubber-band resistance
        val downVis = IslandGestureMath.computeExpandedVerticalDragVisual(rawDyDp = 120f, expandedHeightDp = 156f)
        assertTrue(downVis.deltaHeightDp > 0f && downVis.deltaHeightDp < 60f)
        assertTrue(downVis.offsetYDp > 0f && downVis.offsetYDp < 40f)

        // Collapse on displacement (> 36 dp upward) even with zero velocity
        assertTrue(IslandGestureMath.shouldCollapseExpandedOnRelease(rawDyDp = -37f, vyDpPerSec = 0f))
        assertFalse(IslandGestureMath.shouldCollapseExpandedOnRelease(rawDyDp = -35f, vyDpPerSec = -100f))

        // Collapse on fast upward flick (< -450 dp/s) even with tiny displacement
        assertTrue(IslandGestureMath.shouldCollapseExpandedOnRelease(rawDyDp = -12f, vyDpPerSec = -460f))
        assertFalse(IslandGestureMath.shouldCollapseExpandedOnRelease(rawDyDp = -12f, vyDpPerSec = -440f))
        assertFalse(IslandGestureMath.shouldCollapseExpandedOnRelease(rawDyDp = 45f, vyDpPerSec = 500f))
    }

    @Test
    fun `top-bezel downward drag yields to notification shade and full-screen mode passes idle touches through`() = runTest {
        // 1. Top-bezel downward drag yields to Notification Shade instead of idle bounce
        assertTrue(
            IslandGestureMath.isTopBezelPullDown(
                startScreenYDp = 8f,
                dxDp = 6f,
                dyDp = 24f,
                topBezelZoneHeightDp = 22f,
            ),
        )
        // Below bezel strip or horizontally dominant does not trigger Notification Shade
        assertFalse(
            IslandGestureMath.isTopBezelPullDown(
                startScreenYDp = 30f,
                dxDp = 4f,
                dyDp = 24f,
                topBezelZoneHeightDp = 22f,
            ),
        )
        assertFalse(
            IslandGestureMath.isTopBezelPullDown(
                startScreenYDp = 8f,
                dxDp = 28f,
                dyDp = 18f,
                topBezelZoneHeightDp = 22f,
            ),
        )

        // 2. Full-Screen Mode collapses active panels to Idle and forwards idle touches through
        val clock = FakeIslandClock(100_000L)
        val controller = DynamicIslandController(scope = backgroundScope, clock = clock)
        Phase2Samples.startMusic(controller, clock)
        assertEquals(IslandPresentationState.Compact, controller.snapshot.value.targetPresentation)

        controller.setFullScreenMode(true)
        val fsSnap = controller.snapshot.value
        assertEquals(IslandPresentationState.Idle, fsSnap.targetPresentation)
        assertEquals(1, controller.activeRecordCount) // Still alive in registry!

        val fsConfig = GestureConfig(fullScreenMode = true)
        assertTrue(IslandGestureMath.shouldPassThroughIdleTouch(fsSnap, fsConfig))
        assertEquals(
            GestureAction.PassThrough,
            IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, fsSnap, 80L, fsConfig),
        )

        // Normal mode idle pill tap bounces and scrolls to top
        val normalIdleSnap = ActivityPriorityQueue().arbitrate(ArbitrationInput(100_000L, emptyList()))
        assertFalse(IslandGestureMath.shouldPassThroughIdleTouch(normalIdleSnap, GestureConfig(fullScreenMode = false)))
        assertEquals(
            GestureAction.IdleBounceAndScrollToTop,
            IslandGestureMath.classifyTapOrHold(IslandHitTarget.PrimaryPill, normalIdleSnap, 80L, GestureConfig(fullScreenMode = false)),
        )

        // Exiting Full-Screen Mode restores active panel cleanly
        controller.setFullScreenMode(false)
        assertEquals(IslandPresentationState.Compact, controller.snapshot.value.targetPresentation)

        controller.dispose()
    }

    @Test
    fun `live drag release handoff preserves visual position and directional minimize bends asymmetrically`() {
        val engine = DynamicIslandMotionEngine(
            initialState = IslandPresentationState.Expanded(heightDp = 156f),
            initialPreset = SpringPreset.Snappy,
        )

        // Apply live upward drag compression (-40 dp -> rendered height 116 dp)
        engine.setLiveInteractionOffset(deltaHeightDp = -40f, reducedMotion = false)
        assertEquals(116f, engine.frameState.value.mainSlot.bounds.height, 0.05f)

        // Release hands position seamlessly into the spring solver without snapping back to 156 dp
        engine.releaseLiveInteraction(heightVelocity = -600f, reducedMotion = false)
        assertEquals(116f, engine.frameState.value.mainSlot.bounds.height, 0.05f)
        assertFalse(engine.frameState.value.isSettled)

        // Directional minimize from Left bends rightward (+X), from Right bends leftward (-X)
        val leftEngine = DynamicIslandMotionEngine(initialState = IslandPresentationState.Compact)
        leftEngine.applyDirectionalMinimizeMomentum(MinimizeDirection.Left.horizontalSign, reducedMotion = false)
        leftEngine.stepFrame(1.0 / 60.0)
        assertTrue(
            "Minimizing from Left should bend island center rightward (+X)",
            leftEngine.frameState.value.mainSlot.bounds.centerX > 0f,
        )

        val rightEngine = DynamicIslandMotionEngine(initialState = IslandPresentationState.Compact)
        rightEngine.applyDirectionalMinimizeMomentum(MinimizeDirection.Right.horizontalSign, reducedMotion = false)
        rightEngine.stepFrame(1.0 / 60.0)
        assertTrue(
            "Minimizing from Right should bend island center leftward (-X)",
            rightEngine.frameState.value.mainSlot.bounds.centerX < 0f,
        )
    }
}
