package com.vinujaherath.dynamicisland.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityModelsTest {

    private fun sampleDeliveryAttrs(
        id: String,
        appId: String = "com.app.delivery",
        summary: String = "Coffee",
        style: ActivityStyle = ActivityStyle.Standard,
    ) = StaticAttributes(
        activityId = id,
        appId = appId,
        appName = "Delivery",
        deepLinkUri = "delivery://order/$id",
        category = ActivityCategory.AsyncTelemetry,
        style = style,
        payload = StaticPayload.Delivery(
            orderId = id,
            merchantName = "Cafe",
            itemSummary = summary,
        ),
    )

    private fun sampleDeliveryState(
        ts: Long,
        status: String = "Preparing",
        relevance: Double = 0.0,
    ) = ContentState(
        timestampEpochMs = ts,
        relevanceScore = relevance,
        payload = DynamicPayload.Delivery(
            stage = DeliveryStage.Preparing,
            etaMinutes = 10,
            statusText = status,
        ),
    )

    @Test
    fun `4KB UTF-8 payload ceiling passes under limit and rejects oversized start and update`() {
        val registry = ActivityRegistry()
        val now = 1_700_000_000_000L

        // Normal payload well below 4,096 bytes succeeds
        val okAttrs = sampleDeliveryAttrs("ok-1")
        val okState = sampleDeliveryState(now)
        val okBytes = ActivityPayloadCodec.estimateByteSize(okAttrs, okState)
        assertTrue("Baseline payload ($okBytes B) should be well below 4096 B", okBytes < 512)
        val okRes = registry.start(okAttrs, okState, now)
        assertTrue(okRes is ActivityResult.Success)
        assertEquals(okBytes, (okRes as ActivityResult.Success).value.serializedByteSize)

        // Multi-byte UTF-8 (emoji = 4 UTF-8 bytes each) exceeding 4,096 bytes fails cleanly on start
        val emojiPadding = "\uD83D\uDE80".repeat(1_050) // 4,200 UTF-8 bytes
        val bigAttrs = sampleDeliveryAttrs("big-1", summary = emojiPadding)
        val failStart = registry.start(bigAttrs, okState, now)
        assertTrue(failStart is ActivityResult.Failure)
        val startErr = (failStart as ActivityResult.Failure).error
        assertTrue(startErr is ActivityError.PayloadTooLarge)
        assertTrue((startErr as ActivityError.PayloadTooLarge).actualBytes > ActivityLimits.PAYLOAD_LIMIT_BYTES)
        assertEquals(ActivityLimits.PAYLOAD_LIMIT_BYTES, startErr.limitBytes)

        // Oversized update on existing activity is also rejected without mutating state
        val bigUpdate = sampleDeliveryState(now + 1_000L, status = "A".repeat(4_100))
        val failUpdate = registry.update("ok-1", bigUpdate, now + 1_000L)
        assertTrue(failUpdate is ActivityResult.Failure)
        assertTrue((failUpdate as ActivityResult.Failure).error is ActivityError.PayloadTooLarge)
        assertEquals("Preparing", (registry.get("ok-1")!!.contentState.payload as DynamicPayload.Delivery).statusText)
    }

    @Test
    fun `monotonic timestamp guard rejects duplicate or older update timestamps`() {
        val registry = ActivityRegistry()
        val t0 = 10_000L
        registry.start(sampleDeliveryAttrs("a1"), sampleDeliveryState(t0), t0)

        // Exact duplicate timestamp rejected
        val dupRes = registry.update("a1", sampleDeliveryState(t0, status = "Dup"), t0 + 100L)
        assertTrue(dupRes is ActivityResult.Failure)
        val dupErr = (dupRes as ActivityResult.Failure).error
        assertTrue(dupErr is ActivityError.StaleOrDuplicateTimestamp)
        assertEquals(t0, (dupErr as ActivityError.StaleOrDuplicateTimestamp).incomingEpochMs)

        // Older timestamp rejected
        val oldRes = registry.update("a1", sampleDeliveryState(t0 - 500L, status = "Old"), t0 + 200L)
        assertTrue(oldRes is ActivityResult.Failure)
        assertTrue((oldRes as ActivityResult.Failure).error is ActivityError.StaleOrDuplicateTimestamp)

        // Strictly advancing timestamp succeeds
        val okRes = registry.update("a1", sampleDeliveryState(t0 + 1L, status = "PickedUp"), t0 + 300L)
        assertTrue(okRes is ActivityResult.Success)
        assertEquals("PickedUp", (registry.get("a1")!!.contentState.payload as DynamicPayload.Delivery).statusText)
    }

    @Test
    fun `concurrency caps enforce MAX_PER_APP=5 and MAX_GLOBAL=12`() {
        val registry = ActivityRegistry()
        val now = 50_000L

        // 5 activities for app-1 succeed
        for (i in 1..ActivityLimits.MAX_PER_APP) {
            val res = registry.start(sampleDeliveryAttrs("app1-$i", appId = "app-1"), sampleDeliveryState(now), now)
            assertTrue("Activity $i for app-1 should succeed", res is ActivityResult.Success)
        }

        // 6th activity for app-1 rejected with TargetMaximumExceeded
        val sixth = registry.start(sampleDeliveryAttrs("app1-6", appId = "app-1"), sampleDeliveryState(now), now)
        assertTrue(sixth is ActivityResult.Failure)
        val perAppErr = (sixth as ActivityResult.Failure).error
        assertTrue(perAppErr is ActivityError.TargetMaximumExceeded)
        assertEquals("app-1", (perAppErr as ActivityError.TargetMaximumExceeded).appId)
        assertEquals(5, perAppErr.activeCount)

        // Fill remaining global slots across app-2 (5) and app-3 (2) -> total 12 active
        for (i in 1..5) {
            assertTrue(registry.start(sampleDeliveryAttrs("app2-$i", appId = "app-2"), sampleDeliveryState(now), now) is ActivityResult.Success)
        }
        for (i in 1..2) {
            assertTrue(registry.start(sampleDeliveryAttrs("app3-$i", appId = "app-3"), sampleDeliveryState(now), now) is ActivityResult.Success)
        }
        assertEquals(ActivityLimits.MAX_GLOBAL, registry.activeRecords().size)

        // 13th global activity from fresh app-4 rejected with GlobalMaximumExceeded
        val thirteenth = registry.start(sampleDeliveryAttrs("app4-1", appId = "app-4"), sampleDeliveryState(now), now)
        assertTrue(thirteenth is ActivityResult.Failure)
        val globalErr = (thirteenth as ActivityResult.Failure).error
        assertTrue(globalErr is ActivityError.GlobalMaximumExceeded)
        assertEquals(12, (globalErr as ActivityError.GlobalMaximumExceeded).activeCount)
    }

    @Test
    fun `transient style auto-terminates immediately on dismissal, outside tap, and screen lock`() = runTest {
        val clock = FakeIslandClock(100_000L)
        val controller = DynamicIslandController(scope = backgroundScope, clock = clock)

        // 1. Auto-terminate on outside tap
        val t1 = sampleDeliveryAttrs("tr-1", style = ActivityStyle.Transient)
        assertTrue(controller.startActivity(t1, sampleDeliveryState(clock.nowEpochMs())) is ActivityResult.Success)
        assertEquals("tr-1", controller.snapshot.value.expandedSlot?.activityId)

        controller.onTappedOutside()
        assertNull("Transient activity must be purged on outside tap", controller.getActivity("tr-1"))
        assertTrue("Transient activity must not linger in overflow", controller.snapshot.value.overflowStack.isEmpty())

        // 2. Auto-terminate on dismissTopVisible()
        val t2 = sampleDeliveryAttrs("tr-2", style = ActivityStyle.Transient)
        assertTrue(controller.startActivity(t2, sampleDeliveryState(clock.nowEpochMs())) is ActivityResult.Success)
        controller.dismissTopVisible()
        assertNull("Transient activity must terminate immediately on dismiss", controller.getActivity("tr-2"))

        // 3. Auto-terminate on screen lock
        val t3 = sampleDeliveryAttrs("tr-3", style = ActivityStyle.Transient)
        assertTrue(controller.startActivity(t3, sampleDeliveryState(clock.nowEpochMs())) is ActivityResult.Success)
        controller.onScreenLocked()
        assertNull("Transient activity must terminate immediately on screen lock", controller.getActivity("tr-3"))

        controller.dispose()
    }

    @Test
    fun `8-hour active TTL transitions into 4-hour post-end linger before final purge`() {
        val registry = ActivityRegistry()
        val startMs = 1_000_000L
        registry.start(sampleDeliveryAttrs("ttl-1"), sampleDeliveryState(startMs), startMs)

        // Just before 8 hours: still active
        val beforeTtl = startMs + ActivityLimits.ACTIVE_TTL_MS - 1L
        registry.reconcileExpirations(beforeTtl)
        assertTrue(!registry.get("ttl-1")!!.isEnded)

        // At exact 8 hours: evicted from active into 4-hour ended linger
        val atTtl = startMs + ActivityLimits.ACTIVE_TTL_MS
        assertTrue(registry.reconcileExpirations(atTtl))
        val lingering = registry.get("ttl-1")
        assertNotNull(lingering)
        assertTrue(lingering!!.isEnded)
        assertEquals(atTtl + ActivityLimits.ENDED_LINGER_MS, lingering.dismissAfterEpochMs)

        // At 12 hours total (8h + 4h): purged completely
        val atLingerEnd = atTtl + ActivityLimits.ENDED_LINGER_MS
        assertTrue(registry.reconcileExpirations(atLingerEnd))
        assertNull(registry.get("ttl-1"))
    }

    @Test
    fun `payload domain mismatch between static and dynamic payloads is rejected`() {
        val registry = ActivityRegistry()
        val now = 10_000L
        val mediaAttrs = StaticAttributes(
            activityId = "bad-1",
            appId = "com.music",
            appName = "Music",
            deepLinkUri = "music://1",
            category = ActivityCategory.AsyncTelemetry,
            payload = StaticPayload.Media(trackId = "1", title = "Song", artist = "Artist"),
        )
        val timerState = ContentState(
            timestampEpochMs = now,
            payload = DynamicPayload.Timer(isPaused = false),
        )
        val res = registry.start(mediaAttrs, timerState, now)
        assertTrue(res is ActivityResult.Failure)
        assertTrue((res as ActivityResult.Failure).error is ActivityError.PayloadDomainMismatch)
    }
}
