package com.vinujaherath.dynamicisland.engine

import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import com.vinujaherath.dynamicisland.physics.SpringPreset
import com.vinujaherath.dynamicisland.physics.VelocityInjection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Stateful controller bridging [ActivityRegistry], [ActivityPriorityQueue], [ZeroPollingClock],
 * Tier 1/2 timed windows, and Phase 1's [DynamicIslandMotionEngine].
 *
 * Battery & Scheduling Guarantee:
 * - Zero polling loops: schedules at most one single-shot wakeup coroutine for the earliest
 *   upcoming `staleDateEpochMs`, `alertExpandUntilEpochMs`, countdown `< 60s` urgency boundary,
 *   8-hour active TTL, or 4-hour post-end linger expiry.
 * - Tier 1 alerts run sequentially from a FIFO queue and automatically restore underlying
 *   Live Activities once drained.
 */
class DynamicIslandController(
    private val scope: CoroutineScope,
    private val motionEngine: DynamicIslandMotionEngine? = null,
    private val clock: IslandClock = SystemIslandClock,
    private val priorityQueue: ActivityPriorityQueue = ActivityPriorityQueue(),
    private val registry: ActivityRegistry = ActivityRegistry(),
    private val maxVisibleSlots: Int = IslandMetrics.DEFAULT_MAX_CONCURRENT_SLOTS,
    initialSpringPreset: SpringPreset = SpringPreset.Snappy,
    initialReducedMotion: Boolean = false,
    initialMotionBridgeEnabled: Boolean = true,
    private val expandedHeightResolver: (ResolvedActivitySlot) -> Float = ::defaultExpandedHeightForSlot,
) {
    private val tier1Queue = ArrayDeque<SystemAlert>()
    private var foregroundAppId: String? = null
    private var dismissedActivityIds: List<String> = emptyList()
    private var explicitExpandedActivityId: String? = null
    private var collapsedRealTimeIds: MutableSet<String> = LinkedHashSet()
    private var privacySensors: PrivacySensorState = PrivacySensorState()
    private var fullScreenMode: Boolean = false
    private var pendingVelocityInjection: VelocityInjection? = null

    private var springPreset: SpringPreset = initialSpringPreset
    private var reducedMotion: Boolean = initialReducedMotion
    private var motionBridgeEnabled: Boolean = initialMotionBridgeEnabled
    private var lastAppliedPresentation: IslandPresentationState? = null

    private var tier1TimerJob: Job? = null
    private var nextDeadlineJob: Job? = null

    private val _snapshot = MutableStateFlow(computeSnapshot())
    val snapshot: StateFlow<ArbitrationSnapshot> = _snapshot.asStateFlow()

    private val _lastError = MutableStateFlow<ActivityError?>(null)
    val lastError: StateFlow<ActivityError?> = _lastError.asStateFlow()

    val activeRecordCount: Int get() = registry.activeRecords().size

    fun allActivities(): List<ActivityRecord> = registry.allRecords()

    fun getActivity(activityId: String): ActivityRecord? = registry.get(activityId)

    fun clearLastError() {
        _lastError.value = null
    }

    /**
     * Enables or pauses driving Phase 1's [DynamicIslandMotionEngine] (used by the debug harness
     * to switch cleanly between Phase 1 manual physics scrubbing and Phase 2 live engine mode).
     */
    fun setMotionBridgeEnabled(enabled: Boolean) {
        motionBridgeEnabled = enabled
        if (enabled) {
            syncMotionEngine(force = true)
        }
    }

    fun updateMotionSettings(
        preset: SpringPreset = this.springPreset,
        reducedMotion: Boolean = this.reducedMotion,
    ) {
        this.springPreset = preset
        this.reducedMotion = reducedMotion
    }

    // -------------------------------------------------------------------------
    // Activity Lifecycle Operations
    // -------------------------------------------------------------------------

    fun startActivity(
        attributes: StaticAttributes,
        initialState: ContentState,
    ): ActivityResult<ActivityRecord> {
        val now = clock.nowEpochMs()
        val result = registry.start(attributes, initialState, now)
        when (result) {
            is ActivityResult.Success -> {
                _lastError.value = null
                collapsedRealTimeIds.remove(attributes.activityId)
                dismissedActivityIds = dismissedActivityIds.filterNot { it == attributes.activityId }
                reconcileAndPublish()
            }

            is ActivityResult.Failure -> {
                _lastError.value = result.error
            }
        }
        return result
    }

    fun updateActivity(
        activityId: String,
        newState: ContentState,
    ): ActivityResult<ActivityRecord> {
        val now = clock.nowEpochMs()
        val result = registry.update(activityId, newState, now)
        when (result) {
            is ActivityResult.Success -> {
                _lastError.value = null
                if (newState.alertConfig != null) {
                    // Alerting update surfaces activity even if previously hidden/collapsed
                    dismissedActivityIds = dismissedActivityIds.filterNot { it == activityId }
                    collapsedRealTimeIds.remove(activityId)
                }
                reconcileAndPublish()
            }

            is ActivityResult.Failure -> {
                _lastError.value = result.error
            }
        }
        return result
    }

    fun endActivity(
        activityId: String,
        policy: DismissalPolicy = DismissalPolicy.DefaultLinger,
    ): ActivityResult<ActivityRecord> {
        val now = clock.nowEpochMs()
        val result = registry.end(activityId, now, policy)
        when (result) {
            is ActivityResult.Success -> {
                _lastError.value = null
                if (explicitExpandedActivityId == activityId) {
                    explicitExpandedActivityId = null
                }
                collapsedRealTimeIds.remove(activityId)
                dismissedActivityIds = dismissedActivityIds.filterNot { it == activityId }
                reconcileAndPublish()
            }

            is ActivityResult.Failure -> {
                _lastError.value = result.error
            }
        }
        return result
    }

    /**
     * Executes an explicit idempotent [ActivityIntentCommand] against an active activity.
     */
    fun dispatchCommand(command: ActivityIntentCommand): ActivityResult<ActivityRecord> {
        val now = clock.nowEpochMs()
        val current = registry.get(command.activityId)
            ?: return ActivityResult.Failure(ActivityError.ActivityNotFound(command.activityId))
                .also { _lastError.value = it.error }

        val nextTimestamp = max(now, current.contentState.timestampEpochMs + 1L)

        return when (command) {
            is ActivityIntentCommand.SetPlaybackState -> {
                val payload = current.contentState.payload as? DynamicPayload.Media
                    ?: return ActivityResult.Failure(
                        ActivityError.PayloadDomainMismatch("media", current.contentState.payload.domainKey),
                    ).also { _lastError.value = it.error }
                val updatedTimer = current.contentState.timerInterval?.let { interval ->
                    if (command.isPlaying) interval.resumedAt(now) else interval.pausedAt(now)
                }
                updateActivity(
                    activityId = command.activityId,
                    newState = current.contentState.copy(
                        timestampEpochMs = nextTimestamp,
                        alertConfig = null,
                        timerInterval = updatedTimer,
                        payload = payload.copy(
                            isPlaying = command.isPlaying,
                            playbackRate = if (command.isPlaying) 1f else 0f,
                        ),
                    ),
                )
            }

            is ActivityIntentCommand.SetTimerPaused -> {
                val payload = current.contentState.payload as? DynamicPayload.Timer
                    ?: return ActivityResult.Failure(
                        ActivityError.PayloadDomainMismatch("timer", current.contentState.payload.domainKey),
                    ).also { _lastError.value = it.error }
                val updatedTimer = current.contentState.timerInterval?.let { interval ->
                    if (command.paused) interval.pausedAt(now) else interval.resumedAt(now)
                }
                updateActivity(
                    activityId = command.activityId,
                    newState = current.contentState.copy(
                        timestampEpochMs = nextTimestamp,
                        alertConfig = null,
                        timerInterval = updatedTimer,
                        payload = payload.copy(isPaused = command.paused),
                    ),
                )
            }

            is ActivityIntentCommand.SetCallMuted -> {
                val payload = current.contentState.payload as? DynamicPayload.Call
                    ?: return ActivityResult.Failure(
                        ActivityError.PayloadDomainMismatch("call", current.contentState.payload.domainKey),
                    ).also { _lastError.value = it.error }
                updateActivity(
                    activityId = command.activityId,
                    newState = current.contentState.copy(
                        timestampEpochMs = nextTimestamp,
                        alertConfig = null,
                        payload = payload.copy(isMuted = command.muted),
                    ),
                )
            }

            is ActivityIntentCommand.SetCallSpeaker -> {
                val payload = current.contentState.payload as? DynamicPayload.Call
                    ?: return ActivityResult.Failure(
                        ActivityError.PayloadDomainMismatch("call", current.contentState.payload.domainKey),
                    ).also { _lastError.value = it.error }
                updateActivity(
                    activityId = command.activityId,
                    newState = current.contentState.copy(
                        timestampEpochMs = nextTimestamp,
                        alertConfig = null,
                        payload = payload.copy(isSpeakerOn = command.speakerOn),
                    ),
                )
            }

            is ActivityIntentCommand.EndCall -> endActivity(
                activityId = command.activityId,
                policy = DismissalPolicy.Immediate,
            )

            is ActivityIntentCommand.AcknowledgeDeliveryUpdate -> {
                registry.clearAlertWindow(command.activityId)
                if (explicitExpandedActivityId == command.activityId) {
                    explicitExpandedActivityId = null
                }
                reconcileAndPublish()
                ActivityResult.Success(registry.get(command.activityId) ?: current)
            }

            is ActivityIntentCommand.EndActivity -> endActivity(
                activityId = command.activityId,
                policy = command.policy,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Tier 1 System Alerts (FIFO Queue + Auto-Dismiss)
    // -------------------------------------------------------------------------

    fun enqueueSystemAlert(alert: SystemAlert) {
        val wasEmpty = tier1Queue.isEmpty()
        tier1Queue.addLast(alert)
        reconcileAndPublish()
        if (wasEmpty) {
            scheduleActiveTier1AlertTimeout()
        }
    }

    fun dismissCurrentSystemAlert() {
        if (tier1Queue.isEmpty()) return
        tier1TimerJob?.cancel()
        tier1TimerJob = null
        tier1Queue.removeFirst()
        reconcileAndPublish()
        if (tier1Queue.isNotEmpty()) {
            scheduleActiveTier1AlertTimeout()
        }
    }

    // -------------------------------------------------------------------------
    // Expansion, Suppression, Reversible Dismissal, Transient Hooks & Privacy
    // -------------------------------------------------------------------------

    fun expandActivity(activityId: String) {
        val record = registry.get(activityId) ?: return
        if (record.isEnded) return
        explicitExpandedActivityId = activityId
        collapsedRealTimeIds.remove(activityId)
        reconcileAndPublish()
    }

    fun collapseExpanded(velocityInjection: VelocityInjection? = null) {
        val expanded = _snapshot.value.expandedSlot ?: return
        val id = expanded.activityId
        pendingVelocityInjection = velocityInjection
        if (expanded.record.staticAttributes.style == ActivityStyle.Transient) {
            endActivity(id, DismissalPolicy.Immediate)
            return
        }
        registry.clearAlertWindow(id)
        if (expanded.record.staticAttributes.category == ActivityCategory.RealTimeSession) {
            collapsedRealTimeIds.add(id)
        }
        explicitExpandedActivityId = null
        reconcileAndPublish()
    }

    /**
     * Enables or disables Full-Screen Video/Game mode: active panels collapse cleanly to Idle
     * without ending background activities so idle touches pass straight through to the app.
     */
    fun setFullScreenMode(enabled: Boolean) {
        if (fullScreenMode == enabled) return
        fullScreenMode = enabled
        if (enabled) {
            explicitExpandedActivityId = null
        }
        reconcileAndPublish()
    }

    /**
     * Ends all registered activities immediately and clears transient/dismissed state
     * (used by one-tap Playground scenario switching).
     */
    fun clearAllActivities() {
        val ids = registry.allRecords().map { it.activityId }
        val now = clock.nowEpochMs()
        for (id in ids) {
            registry.end(id, now, DismissalPolicy.Immediate)
        }
        tier1TimerJob?.cancel()
        tier1TimerJob = null
        tier1Queue.clear()
        explicitExpandedActivityId = null
        collapsedRealTimeIds.clear()
        dismissedActivityIds = emptyList()
        foregroundAppId = null
        _lastError.value = null
        reconcileAndPublish()
    }

    /**
     * Convenience toggle for Phase 3 inspection (until Phase 4 Haptic Touch gestures land):
     * collapses the active Expanded card if one is open, otherwise expands the current primary slot.
     */
    fun toggleExpandPrimary() {
        val current = _snapshot.value
        if (current.expandedSlot != null) {
            collapseExpanded()
        } else {
            val primaryId = current.primarySlot?.activityId ?: return
            expandActivity(primaryId)
        }
    }

    fun onTappedOutside() {
        val expanded = _snapshot.value.expandedSlot ?: return
        if (expanded.record.staticAttributes.style == ActivityStyle.Transient) {
            endActivity(expanded.activityId, DismissalPolicy.Immediate)
        } else {
            collapseExpanded()
        }
    }

    fun onScreenLocked() {
        val now = clock.nowEpochMs()
        val terminated = registry.terminateAllTransient(now)
        if (terminated.isNotEmpty()) {
            for (id in terminated) {
                if (explicitExpandedActivityId == id) explicitExpandedActivityId = null
                collapsedRealTimeIds.remove(id)
                dismissedActivityIds = dismissedActivityIds.filterNot { it == id }
            }
            reconcileAndPublish()
        }
    }

    fun setForegroundApp(appId: String?) {
        if (foregroundAppId == appId) return
        foregroundAppId = appId
        reconcileAndPublish()
    }

    /**
     * Reversible inward dismissal (Phase 4 horizontal inward swipe):
     * Hides detached orb first, then primary pill—without terminating standard activities.
     * Transient sessions terminate immediately when dismissed.
     */
    fun dismissTopVisible(): String? {
        val current = _snapshot.value
        val expanded = current.expandedSlot
        if (expanded != null && expanded.record.staticAttributes.style == ActivityStyle.Transient) {
            endActivity(expanded.activityId, DismissalPolicy.Immediate)
            return expanded.activityId
        }
        if (expanded != null) {
            collapseExpanded()
            return expanded.activityId
        }

        val (dismissedId, nextDismissed) = priorityQueue.computeDismissTopVisible(
            snapshot = current,
            currentDismissed = dismissedActivityIds,
        )
        if (dismissedId != null) {
            val targetRecord = registry.get(dismissedId)
            if (targetRecord?.staticAttributes?.style == ActivityStyle.Transient) {
                endActivity(dismissedId, DismissalPolicy.Immediate)
            } else {
                dismissedActivityIds = nextDismissed
                reconcileAndPublish()
            }
        }
        return dismissedId
    }

    /**
     * Reversible outward restoration (Phase 4 horizontal outward swipe):
     * Restores the most recently dismissed active activity in reverse LIFO order.
     */
    fun restoreLastDismissed(): String? {
        val activeIds = registry.activeRecords().mapTo(HashSet()) { it.activityId }
        val (restoredId, nextDismissed) = priorityQueue.computeRestoreLastDismissed(
            currentDismissed = dismissedActivityIds,
            activeActivityIds = activeIds,
        )
        if (restoredId != null) {
            dismissedActivityIds = nextDismissed
            reconcileAndPublish()
        }
        return restoredId
    }

    fun setPrivacySensors(cameraActive: Boolean, microphoneActive: Boolean) {
        val next = PrivacySensorState(
            cameraActive = cameraActive,
            microphoneActive = microphoneActive,
        )
        if (privacySensors == next) return
        privacySensors = next
        reconcileAndPublish()
    }

    /**
     * Re-evaluates staleness, alert timeouts, urgency boundaries, and TTLs at `clock.nowEpochMs()`.
     */
    fun refreshAtNow() {
        reconcileAndPublish()
    }

    fun dispose() {
        tier1TimerJob?.cancel()
        nextDeadlineJob?.cancel()
    }

    // -------------------------------------------------------------------------
    // Internal Arbitration, Single-Shot Wakeups & Motion Engine Synchronization
    // -------------------------------------------------------------------------

    private fun reconcileAndPublish() {
        val now = clock.nowEpochMs()
        registry.reconcileExpirations(now)
        val nextSnapshot = computeSnapshot(now)
        _snapshot.value = nextSnapshot
        scheduleNextSingleShotWakeup(now)
        syncMotionEngine(force = false)
    }

    private fun computeSnapshot(now: Long = clock.nowEpochMs()): ArbitrationSnapshot {
        val input = ArbitrationInput(
            nowEpochMs = now,
            activities = registry.allRecords(),
            tier1AlertQueue = tier1Queue.toList(),
            foregroundAppId = foregroundAppId,
            dismissedActivityIds = dismissedActivityIds,
            explicitExpandedActivityId = explicitExpandedActivityId,
            collapsedRealTimeIds = collapsedRealTimeIds.toSet(),
            privacySensors = privacySensors,
            maxVisibleSlots = maxVisibleSlots,
            fullScreenCollapseActive = fullScreenMode,
        )
        return priorityQueue.arbitrate(input)
    }

    private fun scheduleActiveTier1AlertTimeout() {
        tier1TimerJob?.cancel()
        val activeAlert = tier1Queue.firstOrNull() ?: return
        tier1TimerJob = scope.launch {
            delay(activeAlert.durationMs.coerceAtLeast(0L))
            if (tier1Queue.firstOrNull() == activeAlert) {
                tier1Queue.removeFirst()
                reconcileAndPublish()
                if (tier1Queue.isNotEmpty()) {
                    scheduleActiveTier1AlertTimeout()
                }
            }
        }
    }

    /**
     * Schedules exactly ONE coroutine wakeup at the earliest upcoming deadline across all
     * activities: `staleDateEpochMs`, `alertExpandUntilEpochMs`, countdown `< 60s` urgency entry,
     * 8-hour active TTL, and 4-hour post-end linger purge.
     */
    private fun scheduleNextSingleShotWakeup(now: Long) {
        nextDeadlineJob?.cancel()
        val deadlines = ArrayList<Long?>()
        for (record in registry.allRecords()) {
            if (!record.isEnded) {
                deadlines.add(record.contentState.staleDateEpochMs)
                deadlines.add(record.alertExpandUntilEpochMs)
                deadlines.add(record.activeExpiresAtEpochMs)
                val timer = record.contentState.timerInterval
                if (timer != null && timer.countsDown && timer.pauseEpochMs == null && timer.endEpochMs != null) {
                    val urgencyCrossAt = timer.endEpochMs - DefaultDynamicUrgencyScorer.URGENT_COUNTDOWN_THRESHOLD_MS
                    if (urgencyCrossAt > now) {
                        deadlines.add(urgencyCrossAt)
                    }
                    if (timer.endEpochMs > now) {
                        deadlines.add(timer.endEpochMs)
                    }
                }
            } else {
                deadlines.add(record.dismissAfterEpochMs)
            }
        }

        val nextWakeup = ZeroPollingClock.earliestFutureDeadline(deadlines, now) ?: run {
            nextDeadlineJob = null
            return
        }
        val waitMs = (nextWakeup - now).coerceAtLeast(0L)
        nextDeadlineJob = scope.launch {
            delay(waitMs)
            reconcileAndPublish()
        }
    }

    private fun syncMotionEngine(force: Boolean) {
        val engine = motionEngine ?: return
        if (!motionBridgeEnabled) return
        val currentSnapshot = _snapshot.value
        val baseTarget = currentSnapshot.targetPresentation
        val target = if (baseTarget is IslandPresentationState.Expanded && currentSnapshot.expandedSlot != null) {
            val dynamicHeight = expandedHeightResolver(currentSnapshot.expandedSlot).coerceIn(
                IslandMetrics.EXPANDED_MIN_HEIGHT_DP,
                IslandMetrics.EXPANDED_MAX_HEIGHT_DP,
            )
            IslandPresentationState.Expanded(heightDp = dynamicHeight)
        } else {
            baseTarget
        }
        val velocity = pendingVelocityInjection
        pendingVelocityInjection = null
        if (!force && velocity == null && target == lastAppliedPresentation) return
        lastAppliedPresentation = target
        engine.transitionTo(
            state = target,
            preset = springPreset,
            reducedMotion = reducedMotion,
            velocityInjection = velocity,
        )
    }
}

/**
 * Default per-domain expanded card heights within Apple's `84..160 dp` envelope.
 */
internal fun defaultExpandedHeightForSlot(slot: ResolvedActivitySlot): Float =
    when (slot.record.staticAttributes.payload) {
        is StaticPayload.Timer -> 108f
        is StaticPayload.Call -> 116f
        is StaticPayload.Delivery -> 136f
        is StaticPayload.Media -> 156f
    }
