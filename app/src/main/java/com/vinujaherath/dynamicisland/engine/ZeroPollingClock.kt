package com.vinujaherath.dynamicisland.engine

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Injectable epoch-millisecond clock enabling deterministic JVM testing without Thread.sleep.
 */
interface IslandClock {
    fun nowEpochMs(): Long
}

object SystemIslandClock : IslandClock {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
}

/**
 * Controllable deterministic clock for unit tests and time-lapse verification.
 */
class FakeIslandClock(initialEpochMs: Long = 1_700_000_000_000L) : IslandClock {
    @Volatile
    private var currentEpochMs: Long = initialEpochMs

    override fun nowEpochMs(): Long = currentEpochMs

    fun setNow(epochMs: Long) {
        currentEpochMs = epochMs
    }

    fun advanceBy(deltaMs: Long) {
        require(deltaMs >= 0L) { "Cannot advance FakeIslandClock backwards by $deltaMs ms" }
        currentEpochMs += deltaMs
    }
}

/**
 * Declarative epoch-anchored clock interval stored inside [ContentState].
 *
 * The host shell computes and ticks digits locally from fixed timestamps so third-party
 * activities never poll or push per-second updates.
 */
@Immutable
data class TimerInterval(
    val startEpochMs: Long,
    val endEpochMs: Long? = null,
    val pauseEpochMs: Long? = null,
    val countsDown: Boolean = true,
) {
    val isPaused: Boolean get() = pauseEpochMs != null

    /**
     * Returns an updated [TimerInterval] frozen at [nowEpochMs], or unchanged if already paused.
     */
    fun pausedAt(nowEpochMs: Long): TimerInterval =
        if (pauseEpochMs != null) this else copy(pauseEpochMs = nowEpochMs)

    /**
     * Resumes a paused [TimerInterval] at [nowEpochMs], shifting [startEpochMs] and [endEpochMs]
     * forward by the paused duration so remaining/elapsed time resumes seamlessly without jumping.
     */
    fun resumedAt(nowEpochMs: Long): TimerInterval {
        val pausedAt = pauseEpochMs ?: return this
        val pauseDelta = (nowEpochMs - pausedAt).coerceAtLeast(0L)
        return copy(
            startEpochMs = startEpochMs + pauseDelta,
            endEpochMs = endEpochMs?.let { it + pauseDelta },
            pauseEpochMs = null,
        )
    }
}

/**
 * Pure computed display snapshot for a [TimerInterval] at a specific epoch instant.
 */
@Immutable
data class TimerSnapshot(
    val displayMillis: Long,
    val formattedText: String,
    val progress: Float?,
    val isCompleted: Boolean,
    val isPaused: Boolean,
)

/**
 * Zero-polling clock math, monospaced formatting, local staleness detection, and
 * single-shot wakeup computation.
 */
object ZeroPollingClock {

    /**
     * Evaluates a [TimerInterval] at [nowEpochMs] with zero mutable state.
     *
     * - If `pauseEpochMs != null`, freezes strictly at `pauseEpochMs`.
     * - Countdowns (`countsDown == true`) round sub-second remaining values upward so `00:00`
     *   appears only once `effectiveNow >= endEpochMs`.
     * - Elapsed intervals (`countsDown == false`) floor sub-second elapsed values so `00:01`
     *   appears upon crossing the first full second.
     */
    fun computeSnapshot(
        interval: TimerInterval,
        nowEpochMs: Long,
    ): TimerSnapshot {
        val effectiveNow = interval.pauseEpochMs ?: nowEpochMs
        val isPaused = interval.pauseEpochMs != null
        val endMs = interval.endEpochMs

        if (interval.countsDown) {
            if (endMs == null) {
                return TimerSnapshot(
                    displayMillis = 0L,
                    formattedText = formatSeconds(0L),
                    progress = null,
                    isCompleted = true,
                    isPaused = isPaused,
                )
            }
            val totalDurationMs = (endMs - interval.startEpochMs).coerceAtLeast(0L)
            val remainingMs = (endMs - effectiveNow).coerceAtLeast(0L)
            val isCompleted = effectiveNow >= endMs
            val progress = if (totalDurationMs > 0L) {
                ((effectiveNow - interval.startEpochMs).toFloat() / totalDurationMs.toFloat())
                    .coerceIn(0f, 1f)
            } else {
                if (isCompleted) 1f else 0f
            }
            val displaySeconds = if (remainingMs == 0L) 0L else (remainingMs + 999L) / 1_000L
            return TimerSnapshot(
                displayMillis = remainingMs,
                formattedText = formatSeconds(displaySeconds),
                progress = progress,
                isCompleted = isCompleted,
                isPaused = isPaused,
            )
        } else {
            val rawElapsedMs = (effectiveNow - interval.startEpochMs).coerceAtLeast(0L)
            return if (endMs != null) {
                val totalDurationMs = (endMs - interval.startEpochMs).coerceAtLeast(0L)
                val clampedElapsedMs = rawElapsedMs.coerceAtMost(totalDurationMs)
                val isCompleted = effectiveNow >= endMs
                val progress = if (totalDurationMs > 0L) {
                    (clampedElapsedMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    if (isCompleted) 1f else 0f
                }
                TimerSnapshot(
                    displayMillis = clampedElapsedMs,
                    formattedText = formatSeconds(clampedElapsedMs / 1_000L),
                    progress = progress,
                    isCompleted = isCompleted,
                    isPaused = isPaused,
                )
            } else {
                TimerSnapshot(
                    displayMillis = rawElapsedMs,
                    formattedText = formatSeconds(rawElapsedMs / 1_000L),
                    progress = null,
                    isCompleted = false,
                    isPaused = isPaused,
                )
            }
        }
    }

    /**
     * Formats whole seconds into monospaced-friendly `MM:SS` or `H:MM:SS`.
     */
    fun formatSeconds(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3_600L
        val minutes = (safe % 3_600L) / 60L
        val seconds = safe % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Local staleness predicate evaluated without waking the owning app.
     */
    fun isStale(staleDateEpochMs: Long?, nowEpochMs: Long): Boolean =
        staleDateEpochMs != null && nowEpochMs >= staleDateEpochMs

    /**
     * Returns the earliest upcoming timestamp strictly greater than [nowEpochMs],
     * or `null` if no future wakeup is needed.
     */
    fun earliestFutureDeadline(deadlines: Iterable<Long?>, nowEpochMs: Long): Long? {
        var earliest: Long? = null
        for (deadline in deadlines) {
            if (deadline != null && deadline > nowEpochMs) {
                if (earliest == null || deadline < earliest) {
                    earliest = deadline
                }
            }
        }
        return earliest
    }

    /**
     * Delay in milliseconds until the exact next whole-second boundary (`1..1000 ms`).
     */
    fun millisUntilNextSecondBoundary(nowEpochMs: Long): Long {
        val rem = Math.floorMod(nowEpochMs, 1_000L)
        return 1_000L - rem
    }
}

/**
 * Battery-aware Compose host ticker for visible native timers.
 *
 * - Runs at **0 Hz** (suspended/unscheduled) whenever [active] is `false`.
 * - When [active] is `true`, sleeps directly to the next whole-second boundary
 *   (`1000 - (now % 1000) ms`) instead of polling on every display frame.
 */
@Composable
fun rememberHostSecondTick(
    active: Boolean,
    clock: IslandClock = SystemIslandClock,
): State<Long> {
    val tickState = remember(clock) { mutableLongStateOf(clock.nowEpochMs()) }
    LaunchedEffect(active, clock) {
        if (!active) return@LaunchedEffect
        tickState.longValue = clock.nowEpochMs()
        while (true) {
            val now = clock.nowEpochMs()
            delay(ZeroPollingClock.millisUntilNextSecondBoundary(now))
            tickState.longValue = clock.nowEpochMs()
        }
    }
    return tickState
}
