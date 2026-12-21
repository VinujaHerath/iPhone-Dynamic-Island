package com.vinujaherath.dynamicisland.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroPollingClockTest {

    @Test
    fun `countdown snapshot computes exact remaining time, MM_SS and H_MM_SS formatting, and bounded progress`() {
        val clock = FakeIslandClock(100_000L)
        val start = clock.nowEpochMs()
        val interval = TimerInterval(
            startEpochMs = start,
            endEpochMs = start + 120_000L, // 2:00
            pauseEpochMs = null,
            countsDown = true,
        )

        val atStart = ZeroPollingClock.computeSnapshot(interval, clock.nowEpochMs())
        assertEquals(120_000L, atStart.displayMillis)
        assertEquals("02:00", atStart.formattedText)
        assertEquals(0.0f, atStart.progress!!, 1e-5f)
        assertFalse(atStart.isCompleted)

        clock.advanceBy(30_000L)
        val at30s = ZeroPollingClock.computeSnapshot(interval, clock.nowEpochMs())
        assertEquals(90_000L, at30s.displayMillis)
        assertEquals("01:30", at30s.formattedText)
        assertEquals(0.25f, at30s.progress!!, 1e-5f)
        assertFalse(at30s.isCompleted)

        // Sub-second before completion stays at 00:01 (never prematurely shows 00:00)
        clock.advanceBy(89_500L) // 500ms remaining
        val nearEnd = ZeroPollingClock.computeSnapshot(interval, clock.nowEpochMs())
        assertEquals(500L, nearEnd.displayMillis)
        assertEquals("00:01", nearEnd.formattedText)
        assertFalse(nearEnd.isCompleted)

        // Past end clamps cleanly to 00:00 and progress = 1.0
        clock.advanceBy(5_000L)
        val pastEnd = ZeroPollingClock.computeSnapshot(interval, clock.nowEpochMs())
        assertEquals(0L, pastEnd.displayMillis)
        assertEquals("00:00", pastEnd.formattedText)
        assertEquals(1.0f, pastEnd.progress!!, 1e-5f)
        assertTrue(pastEnd.isCompleted)

        // Multi-hour formatting uses H:MM:SS
        val longInterval = TimerInterval(
            startEpochMs = 0L,
            endEpochMs = 3_665_000L, // 1:01:05
            countsDown = true,
        )
        assertEquals("1:01:05", ZeroPollingClock.computeSnapshot(longInterval, 0L).formattedText)
    }

    @Test
    fun `elapsed timer handles both open-ended calls and bounded progress`() {
        val openEnded = TimerInterval(
            startEpochMs = 1_000L,
            endEpochMs = null,
            countsDown = false,
        )
        val s1 = ZeroPollingClock.computeSnapshot(openEnded, 66_400L) // 65.4s elapsed
        assertEquals(65_400L, s1.displayMillis)
        assertEquals("01:05", s1.formattedText)
        assertNull(s1.progress)
        assertFalse(s1.isCompleted)

        val bounded = TimerInterval(
            startEpochMs = 1_000L,
            endEpochMs = 101_000L,
            countsDown = false,
        )
        val sMid = ZeroPollingClock.computeSnapshot(bounded, 51_000L)
        assertEquals("00:50", sMid.formattedText)
        assertEquals(0.5f, sMid.progress!!, 1e-5f)
        assertFalse(sMid.isCompleted)

        val sOver = ZeroPollingClock.computeSnapshot(bounded, 200_000L)
        assertEquals("01:40", sOver.formattedText)
        assertEquals(1.0f, sOver.progress!!, 1e-5f)
        assertTrue(sOver.isCompleted)
    }

    @Test
    fun `paused interval freezes strictly at pauseEpochMs and resumes seamlessly`() {
        val clock = FakeIslandClock(10_000L)
        val running = TimerInterval(
            startEpochMs = 10_000L,
            endEpochMs = 70_000L, // 60s
            countsDown = true,
        )

        // Pause at t = 25s (45s remaining)
        clock.advanceBy(15_000L)
        val paused = running.pausedAt(clock.nowEpochMs())
        assertTrue(paused.isPaused)

        // Advance clock by 5 full minutes — frozen timer must not move!
        clock.advanceBy(300_000L)
        val frozenSnap = ZeroPollingClock.computeSnapshot(paused, clock.nowEpochMs())
        assertEquals(45_000L, frozenSnap.displayMillis)
        assertEquals("00:45", frozenSnap.formattedText)
        assertEquals(0.25f, frozenSnap.progress!!, 1e-5f)
        assertTrue(frozenSnap.isPaused)
        assertFalse(frozenSnap.isCompleted)

        // Resume at t = 325s -> still has exact 45s remaining, then counts down cleanly
        val resumed = paused.resumedAt(clock.nowEpochMs())
        assertFalse(resumed.isPaused)
        assertEquals("00:45", ZeroPollingClock.computeSnapshot(resumed, clock.nowEpochMs()).formattedText)

        clock.advanceBy(5_000L)
        assertEquals("00:40", ZeroPollingClock.computeSnapshot(resumed, clock.nowEpochMs()).formattedText)
    }

    @Test
    fun `staleness flips at exact staleDateEpochMs and wakeup computes earliest future deadline`() {
        val clock = FakeIslandClock(1_000_000L)
        val staleAt = 1_030_000L

        assertFalse(ZeroPollingClock.isStale(null, clock.nowEpochMs()))
        assertFalse(ZeroPollingClock.isStale(staleAt, clock.nowEpochMs()))

        clock.setNow(staleAt - 1L)
        assertFalse("1ms before staleDate must still be fresh", ZeroPollingClock.isStale(staleAt, clock.nowEpochMs()))

        clock.advanceBy(1L)
        assertTrue("Exact staleDateEpochMs must flip stale", ZeroPollingClock.isStale(staleAt, clock.nowEpochMs()))

        // Earliest future deadline skips past/equal/null values
        val next = ZeroPollingClock.earliestFutureDeadline(
            deadlines = listOf(null, staleAt - 500L, staleAt, staleAt + 12_000L, staleAt + 4_000L),
            nowEpochMs = staleAt,
        )
        assertEquals(staleAt + 4_000L, next)

        // Second-boundary alignment always lands cleanly in 1..1000ms
        assertEquals(1_000L, ZeroPollingClock.millisUntilNextSecondBoundary(5_000L))
        assertEquals(750L, ZeroPollingClock.millisUntilNextSecondBoundary(5_250L))
        assertEquals(1L, ZeroPollingClock.millisUntilNextSecondBoundary(5_999L))
    }
}
