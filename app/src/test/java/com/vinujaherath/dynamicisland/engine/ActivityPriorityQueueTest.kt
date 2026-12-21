package com.vinujaherath.dynamicisland.engine

import com.vinujaherath.dynamicisland.debug.Phase2Samples
import com.vinujaherath.dynamicisland.geometry.AlertVariant
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityPriorityQueueTest {

    private val queue = ActivityPriorityQueue()

    private fun makeRecord(
        id: String,
        appId: String,
        category: ActivityCategory = ActivityCategory.AsyncTelemetry,
        style: ActivityStyle = ActivityStyle.Standard,
        createdAt: Long = 1_000L,
        updatedAt: Long = createdAt,
        relevanceScore: Double = 0.0,
        staleDate: Long? = null,
        timerInterval: TimerInterval? = null,
        alertExpandUntil: Long? = null,
        endedAt: Long? = null,
        dismissAfter: Long? = null,
    ): ActivityRecord {
        val attrs = when (category) {
            ActivityCategory.RealTimeSession -> StaticAttributes(
                activityId = id,
                appId = appId,
                appName = "Phone",
                deepLinkUri = "tel://$id",
                category = category,
                style = style,
                payload = StaticPayload.Call("Caller $id", "Mobile"),
            )

            ActivityCategory.UserInitiatedTask -> StaticAttributes(
                activityId = id,
                appId = appId,
                appName = "Timer",
                deepLinkUri = "clock://$id",
                category = category,
                style = style,
                payload = StaticPayload.Timer("Timer $id", 60_000L),
            )

            ActivityCategory.AsyncTelemetry -> StaticAttributes(
                activityId = id,
                appId = appId,
                appName = "App $appId",
                deepLinkUri = "app://$id",
                category = category,
                style = style,
                payload = StaticPayload.Delivery(id, "Shop", "Item"),
            )
        }
        val payload: DynamicPayload = when (category) {
            ActivityCategory.RealTimeSession -> DynamicPayload.Call(CallPhase.Connected)
            ActivityCategory.UserInitiatedTask -> DynamicPayload.Timer(isPaused = false)
            ActivityCategory.AsyncTelemetry -> DynamicPayload.Delivery(DeliveryStage.Preparing, 10, "Prep")
        }
        val state = ContentState(
            timestampEpochMs = updatedAt,
            staleDateEpochMs = staleDate,
            relevanceScore = relevanceScore,
            timerInterval = timerInterval,
            payload = payload,
        )
        return ActivityRecord(
            staticAttributes = attrs,
            contentState = state,
            createdAtEpochMs = createdAt,
            lastUpdatedAtEpochMs = updatedAt,
            activeExpiresAtEpochMs = createdAt + ActivityLimits.ACTIVE_TTL_MS,
            alertExpandUntilEpochMs = alertExpandUntil,
            endedAtEpochMs = endedAt,
            dismissAfterEpochMs = dismissAfter,
            serializedByteSize = 180,
        )
    }

    @Test
    fun `tier 1 alerts preempt live activities FIFO and restore underlying tasks once drained`() = runTest {
        val baseEpoch = 1_000_000L
        val virtualClock = object : IslandClock {
            override fun nowEpochMs(): Long = baseEpoch + testScheduler.currentTime
        }
        val motionEngine = DynamicIslandMotionEngine()
        val controller = DynamicIslandController(
            scope = backgroundScope,
            motionEngine = motionEngine,
            clock = virtualClock,
        )

        // Start 2 activities -> MinimalSplit
        Phase2Samples.startMusic(controller, virtualClock)
        Phase2Samples.startTimer(controller, 90_000L, virtualClock)
        assertTrue(controller.snapshot.value.targetPresentation is IslandPresentationState.MinimalSplit)

        // Enqueue 2 back-to-back Tier 1 alerts (Banner then Square)
        controller.enqueueSystemAlert(SystemAlert.AirPodsConnected("AirPods Pro", 92, durationMs = 2_000L))
        controller.enqueueSystemAlert(SystemAlert.FaceId(verified = true, durationMs = 1_500L))

        val snap1 = controller.snapshot.value
        assertEquals(PriorityTier.Tier1SystemAlert, snap1.activeTier)
        assertEquals("AirPods Pro", snap1.activeSystemAlert?.title)
        assertEquals(1, snap1.queuedSystemAlerts.size)
        assertEquals(IslandPresentationState.Alert(AlertVariant.WideBanner), snap1.targetPresentation)
        assertFalse("Ticker pauses while Tier 1 alert hides timer", snap1.hasActiveVisibleTimer)

        // Advance 2,000ms -> Face ID Square alert takes over
        advanceTimeBy(2_000L)
        runCurrent()
        val snap2 = controller.snapshot.value
        assertEquals("Face ID", snap2.activeSystemAlert?.title)
        assertEquals(IslandPresentationState.Alert(AlertVariant.SquareCard), snap2.targetPresentation)

        // Advance 1,500ms -> Queue drained, MinimalSplit restored seamlessly!
        advanceTimeBy(1_500L)
        runCurrent()
        val snap3 = controller.snapshot.value
        assertNull(snap3.activeSystemAlert)
        assertEquals(PriorityTier.Tier3PersistentSlots, snap3.activeTier)
        assertTrue(snap3.targetPresentation is IslandPresentationState.MinimalSplit)
        assertEquals(2, snap3.visibleSlots.size)
        assertTrue(snap3.hasActiveVisibleTimer)

        controller.dispose()
    }

    @Test
    fun `tier 2 real-time sessions and alerting updates auto-expand then settle`() {
        val now = 50_000L
        val music = makeRecord("music", "com.music", ActivityCategory.AsyncTelemetry, createdAt = 10_000L)
        val call = makeRecord("call", "com.phone", ActivityCategory.RealTimeSession, createdAt = 20_000L)

        // Active non-collapsed RealTimeSession auto-expands into Tier 2
        val snapCall = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = listOf(music, call)))
        assertEquals(PriorityTier.Tier2RealTimeOrAlert, snapCall.activeTier)
        assertEquals("call", snapCall.expandedSlot?.activityId)
        assertTrue(snapCall.targetPresentation is IslandPresentationState.Expanded)

        // Collapsing RealTimeSession settles into MinimalSplit with Call still owning Primary Slot 0
        val snapCollapsed = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music, call),
                collapsedRealTimeIds = setOf("call"),
            ),
        )
        assertNull(snapCollapsed.expandedSlot)
        assertTrue(snapCollapsed.targetPresentation is IslandPresentationState.MinimalSplit)
        assertEquals("call", snapCollapsed.primarySlot?.activityId)
        assertEquals("music", snapCollapsed.detachedOrbSlots.first().activityId)

        // Alerting Live Activity update (even on a 3rd overflow AsyncTelemetry activity) grabs Tier 2 Expanded!
        val deliveryAlert = makeRecord(
            id = "delivery",
            appId = "com.delivery",
            category = ActivityCategory.AsyncTelemetry,
            createdAt = 30_000L,
            updatedAt = 49_000L,
            alertExpandUntil = now + 4_000L,
        )
        val snapAlert = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music, call, deliveryAlert),
                collapsedRealTimeIds = setOf("call"),
            ),
        )
        assertEquals(PriorityTier.Tier2RealTimeOrAlert, snapAlert.activeTier)
        assertEquals("delivery", snapAlert.expandedSlot?.activityId)
        assertTrue(snapAlert.expandedSlot!!.isAlertExpanded)
        assertTrue(snapAlert.targetPresentation is IslandPresentationState.Expanded)

        // After alert window expires -> returns to MinimalSplit
        val snapAfterAlert = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now + 4_000L,
                activities = listOf(music, call, deliveryAlert),
                collapsedRealTimeIds = setOf("call"),
            ),
        )
        assertNull(snapAfterAlert.expandedSlot)
        assertTrue(snapAfterAlert.targetPresentation is IslandPresentationState.MinimalSplit)
    }

    @Test
    fun `intra-app relevanceScore and strict FIFO tiebreak vs dynamic urgency boost for under-60s timer`() {
        val now = 100_000L

        // Same app ("com.homeassistant"): older 5h print (created=10s) vs newer timer (created=20s, updated=90s)
        // With equal relevanceScore=0 and >60s remaining, strict FIFO keeps print-1 in Slot 0!
        val printJob = makeRecord(
            id = "print-5h",
            appId = "com.homeassistant",
            category = ActivityCategory.UserInitiatedTask,
            createdAt = 10_000L,
            updatedAt = 10_000L,
            relevanceScore = 0.0,
        )
        val timer2Min = makeRecord(
            id = "kitchen-timer",
            appId = "com.homeassistant",
            category = ActivityCategory.UserInitiatedTask,
            createdAt = 20_000L,
            updatedAt = 90_000L,
            relevanceScore = 0.0,
            timerInterval = TimerInterval(
                startEpochMs = 20_000L,
                endEpochMs = now + 90_000L, // 90s left (>= 60s -> no urgency boost yet)
                countsDown = true,
            ),
        )

        val fifoSnap = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = listOf(printJob, timer2Min)))
        assertEquals("print-5h", fifoSnap.primarySlot?.activityId)
        assertEquals("kitchen-timer", fifoSnap.detachedOrbSlots.first().activityId)

        // Explicit higher relevanceScore overrides FIFO within the same app
        val scoredTimer = timer2Min.copy(contentState = timer2Min.contentState.copy(relevanceScore = 25.0))
        val scoredSnap = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = listOf(printJob, scoredTimer)))
        assertEquals("kitchen-timer", scoredSnap.primarySlot?.activityId)

        // Advance time so un-scored kitchen-timer crosses < 60s remaining (45s left):
        // DynamicUrgencyScorer automatically promotes it above print-5h!
        val urgentNow = now + 45_000L // 45s left
        val urgentSnap = queue.arbitrate(ArbitrationInput(nowEpochMs = urgentNow, activities = listOf(printJob, timer2Min)))
        assertEquals("kitchen-timer", urgentSnap.primarySlot?.activityId)
        assertTrue(urgentSnap.primarySlot!!.effectiveRelevanceScore > 100.0)
    }

    @Test
    fun `tier 4 overflow auto-promotes when visible activity ends`() {
        val now = 200_000L
        val a = makeRecord("a", "app-a", ActivityCategory.UserInitiatedTask, createdAt = 1_000L, relevanceScore = 30.0)
        val b = makeRecord("b", "app-b", ActivityCategory.AsyncTelemetry, createdAt = 2_000L, relevanceScore = 20.0)
        val c = makeRecord("c", "app-c", ActivityCategory.AsyncTelemetry, createdAt = 3_000L, relevanceScore = 10.0)

        val snapFull = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = listOf(a, b, c)))
        assertEquals(listOf("a", "b"), snapFull.visibleSlots.map { it.activityId })
        assertEquals(listOf("c"), snapFull.overflowStack.map { it.activityId })

        // End "a" with DefaultLinger -> "b" promotes to Slot 0, "c" promotes to Slot 1, ended "a" lingers in overflow
        val endedA = a.copy(endedAtEpochMs = now, dismissAfterEpochMs = now + ActivityLimits.ENDED_LINGER_MS)
        val snapPromoted = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = listOf(endedA, b, c)))
        assertEquals(listOf("b", "c"), snapPromoted.visibleSlots.map { it.activityId })
        assertEquals(listOf("a"), snapPromoted.overflowStack.map { it.activityId })
        assertTrue(snapPromoted.overflowStack.first().isEndedLinger)
    }

    @Test
    fun `foreground app suppression excludes owning app activities without ending them`() {
        val now = 300_000L
        val music = makeRecord("music", "com.music", ActivityCategory.AsyncTelemetry, createdAt = 1_000L)
        val delivery = makeRecord("delivery", "com.delivery", ActivityCategory.AsyncTelemetry, createdAt = 2_000L)

        // While user is inside com.music, only com.delivery shows (Compact)
        val suppressedSnap = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music, delivery),
                foregroundAppId = "com.music",
            ),
        )
        assertEquals(listOf("delivery"), suppressedSnap.visibleSlots.map { it.activityId })
        assertEquals(setOf("music"), suppressedSnap.suppressedActivityIds)
        assertEquals(IslandPresentationState.Compact, suppressedSnap.targetPresentation)

        // Returning to Home Screen (foregroundAppId = null) brings music straight back into MinimalSplit
        val restoredSnap = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music, delivery),
                foregroundAppId = null,
            ),
        )
        assertEquals(2, restoredSnap.visibleSlots.size)
        assertTrue(restoredSnap.suppressedActivityIds.isEmpty())
        assertTrue(restoredSnap.targetPresentation is IslandPresentationState.MinimalSplit)
    }

    @Test
    fun `reversible inward dismissal hides orb first then primary pill and restores LIFO`() = runTest {
        val clock = FakeIslandClock(400_000L)
        val controller = DynamicIslandController(scope = backgroundScope, clock = clock)

        Phase2Samples.startMusic(controller, clock) // Slot 1 (Async)
        Phase2Samples.startTimer(controller, 90_000L, clock) // Slot 0 (UserInitiatedTask)

        val init = controller.snapshot.value
        assertEquals(listOf(Phase2Samples.ID_TIMER, Phase2Samples.ID_MUSIC), init.visibleSlots.map { it.activityId })

        // 1st inward dismiss hides detached orb (Music) -> Compact (Timer)
        assertEquals(Phase2Samples.ID_MUSIC, controller.dismissTopVisible())
        val afterFirst = controller.snapshot.value
        assertEquals(listOf(Phase2Samples.ID_TIMER), afterFirst.visibleSlots.map { it.activityId })
        assertEquals(IslandPresentationState.Compact, afterFirst.targetPresentation)
        assertNotNull("Activity stays alive in registry", controller.getActivity(Phase2Samples.ID_MUSIC))

        // 2nd inward dismiss hides primary pill (Timer) -> Idle
        assertEquals(Phase2Samples.ID_TIMER, controller.dismissTopVisible())
        val afterSecond = controller.snapshot.value
        assertTrue(afterSecond.visibleSlots.isEmpty())
        assertEquals(IslandPresentationState.Idle, afterSecond.targetPresentation)
        assertEquals(listOf(Phase2Samples.ID_MUSIC, Phase2Samples.ID_TIMER), afterSecond.dismissedActivityIds)

        // 1st outward restore brings back Timer (LIFO) -> Compact
        assertEquals(Phase2Samples.ID_TIMER, controller.restoreLastDismissed())
        assertEquals(listOf(Phase2Samples.ID_TIMER), controller.snapshot.value.visibleSlots.map { it.activityId })
        assertEquals(IslandPresentationState.Compact, controller.snapshot.value.targetPresentation)

        // 2nd outward restore brings back Music -> MinimalSplit
        assertEquals(Phase2Samples.ID_MUSIC, controller.restoreLastDismissed())
        assertEquals(
            listOf(Phase2Samples.ID_TIMER, Phase2Samples.ID_MUSIC),
            controller.snapshot.value.visibleSlots.map { it.activityId },
        )
        assertTrue(controller.snapshot.value.targetPresentation is IslandPresentationState.MinimalSplit)

        controller.dispose()
    }

    @Test
    fun `privacy indicator anti-spoofing relocates dot from InsideBridge to OutsideStatusBar`() {
        val now = 500_000L
        val music = makeRecord("music", "com.music", ActivityCategory.AsyncTelemetry, createdAt = 1_000L)

        // Sensors off -> None
        val offSnap = queue.arbitrate(ArbitrationInput(nowEpochMs = now, activities = emptyList()))
        assertEquals(PrivacyDotPlacement.None, offSnap.privacyDotPlacement)

        // Idle + mic active -> InsideBridge
        val idleMic = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = emptyList(),
                privacySensors = PrivacySensorState(cameraActive = false, microphoneActive = true),
            ),
        )
        assertEquals(PrivacyDotPlacement.InsideBridge, idleMic.privacyDotPlacement)

        // Active Tier 3 activity + mic active -> OutsideStatusBar
        val activeMic = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music),
                privacySensors = PrivacySensorState(cameraActive = false, microphoneActive = true),
            ),
        )
        assertEquals(PrivacyDotPlacement.OutsideStatusBar, activeMic.privacyDotPlacement)

        // Active activity foreground-suppressed (island visually Idle again) -> back to InsideBridge
        val suppressedMic = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(music),
                foregroundAppId = "com.music",
                privacySensors = PrivacySensorState(cameraActive = true, microphoneActive = false),
            ),
        )
        assertEquals(IslandPresentationState.Idle, suppressedMic.targetPresentation)
        assertEquals(PrivacyDotPlacement.InsideBridge, suppressedMic.privacyDotPlacement)

        // Tier 1 alert active + camera active -> OutsideStatusBar
        val tier1Camera = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = emptyList(),
                tier1AlertQueue = listOf(SystemAlert.Charging(80)),
                privacySensors = PrivacySensorState(cameraActive = true, microphoneActive = false),
            ),
        )
        assertEquals(PrivacyDotPlacement.OutsideStatusBar, tier1Camera.privacyDotPlacement)
    }

    @Test
    fun `controller single-shot staleness wakeup flips isStale automatically without polling`() = runTest {
        val baseEpoch = 2_000_000L
        val virtualClock = object : IslandClock {
            override fun nowEpochMs(): Long = baseEpoch + testScheduler.currentTime
        }
        val controller = DynamicIslandController(scope = backgroundScope, clock = virtualClock)

        val staleDelayMs = 15_000L
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = "del-1",
                appId = "com.delivery",
                appName = "Delivery",
                deepLinkUri = "delivery://1",
                category = ActivityCategory.AsyncTelemetry,
                payload = StaticPayload.Delivery("1", "Shop", "Latte"),
            ),
            initialState = ContentState(
                timestampEpochMs = virtualClock.nowEpochMs(),
                staleDateEpochMs = virtualClock.nowEpochMs() + staleDelayMs,
                payload = DynamicPayload.Delivery(DeliveryStage.PickedUp, 5, "On the way"),
            ),
        )

        assertFalse(controller.snapshot.value.primarySlot!!.isStale)

        // Advance just before staleDate
        advanceTimeBy(staleDelayMs - 1L)
        runCurrent()
        assertFalse(controller.snapshot.value.primarySlot!!.isStale)

        // Cross exact staleDateEpochMs -> single-shot wakeup fires and flips isStale automatically!
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(controller.snapshot.value.primarySlot!!.isStale)

        controller.dispose()
    }

    @Test
    fun `cross-app recency breaks ties across apps without violating comparator transitivity`() {
        val now = 600_000L
        val home1 = makeRecord("home-1", "com.home", ActivityCategory.AsyncTelemetry, createdAt = 100L, updatedAt = 100L)
        val home2 = makeRecord("home-2", "com.home", ActivityCategory.AsyncTelemetry, createdAt = 200L, updatedAt = 300L)
        val music = makeRecord("music-1", "com.music", ActivityCategory.AsyncTelemetry, createdAt = 150L, updatedAt = 200L)
        val delivery = makeRecord("del-1", "com.delivery", ActivityCategory.AsyncTelemetry, createdAt = 120L, updatedAt = 400L)

        // All tied on category=AsyncTelemetry and relevanceScore=0.0:
        // Cross-app champions (rank 0) ordered by appMaxUpdated DESC:
        // com.delivery (400) > com.home (300, FIFO winner home-1) > com.music (200) > com.home rank-1 (home-2)
        val snap = queue.arbitrate(
            ArbitrationInput(
                nowEpochMs = now,
                activities = listOf(home2, music, home1, delivery),
                maxVisibleSlots = 4,
            ),
        )
        assertEquals(
            listOf("del-1", "home-1", "music-1", "home-2"),
            snap.visibleSlots.map { it.activityId },
        )
    }

    @Test
    fun `idempotent ActivityIntentCommand preserves explicit target state across duplicate dispatches`() = runTest {
        val clock = FakeIslandClock(700_000L)
        val controller = DynamicIslandController(scope = backgroundScope, clock = clock)

        Phase2Samples.startTimer(controller, 60_000L, clock)
        clock.advanceBy(10_000L) // 50s remaining

        // Dispatch SetTimerPaused(true) twice at different timestamps -> idempotently frozen at 710_000L!
        assertTrue(controller.dispatchCommand(ActivityIntentCommand.SetTimerPaused(Phase2Samples.ID_TIMER, paused = true)) is ActivityResult.Success)
        clock.advanceBy(5_000L)
        assertTrue(controller.dispatchCommand(ActivityIntentCommand.SetTimerPaused(Phase2Samples.ID_TIMER, paused = true)) is ActivityResult.Success)

        val interval = controller.getActivity(Phase2Samples.ID_TIMER)!!.contentState.timerInterval!!
        assertEquals(710_000L, interval.pauseEpochMs)
        assertEquals("00:50", ZeroPollingClock.computeSnapshot(interval, clock.nowEpochMs()).formattedText)
        assertFalse("Paused timer disables host 1 Hz ticker", controller.snapshot.value.hasActiveVisibleTimer)

        // Resume explicitly -> ticks again from exact 00:50
        assertTrue(controller.dispatchCommand(ActivityIntentCommand.SetTimerPaused(Phase2Samples.ID_TIMER, paused = false)) is ActivityResult.Success)
        assertTrue(controller.snapshot.value.hasActiveVisibleTimer)
        val resumedInterval = controller.getActivity(Phase2Samples.ID_TIMER)!!.contentState.timerInterval!!
        assertEquals("00:50", ZeroPollingClock.computeSnapshot(resumedInterval, clock.nowEpochMs()).formattedText)

        controller.dispose()
    }
}
