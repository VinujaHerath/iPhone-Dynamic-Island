package com.vinujaherath.dynamicisland.engine

import androidx.compose.runtime.Immutable
import com.vinujaherath.dynamicisland.geometry.AlertVariant
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState

/**
 * Presentation aspect ratio requested by a Tier 1 transient system alert.
 */
enum class AlertPresentationStyle {
    Banner,
    Square,
}

/**
 * Tier 1 — Transient System Hardware & Security Alerts that immediately preempt active Live Activities
 * and restore underlying tasks once drained.
 */
@Immutable
sealed interface SystemAlert {
    val alertId: String
    val title: String
    val subtitle: String
    val presentationStyle: AlertPresentationStyle
    val durationMs: Long

    @Immutable
    data class Charging(
        val percent: Int,
        override val alertId: String = "sys-charging",
        override val durationMs: Long = 2_600L,
    ) : SystemAlert {
        override val title: String = "Charging"
        override val subtitle: String = "${percent.coerceIn(0, 100)}%"
        override val presentationStyle: AlertPresentationStyle = AlertPresentationStyle.Banner
    }

    @Immutable
    data class LowBattery(
        val percent: Int,
        override val alertId: String = "sys-low-battery",
        override val durationMs: Long = 3_200L,
    ) : SystemAlert {
        override val title: String = "Low Battery"
        override val subtitle: String = "${percent.coerceIn(0, 100)}%"
        override val presentationStyle: AlertPresentationStyle = AlertPresentationStyle.Banner
    }

    @Immutable
    data class AirPodsConnected(
        val deviceName: String,
        val batteryPercent: Int,
        override val alertId: String = "sys-airpods",
        override val durationMs: Long = 2_800L,
    ) : SystemAlert {
        override val title: String = deviceName
        override val subtitle: String = "${batteryPercent.coerceIn(0, 100)}%"
        override val presentationStyle: AlertPresentationStyle = AlertPresentationStyle.Banner
    }

    @Immutable
    data class SilentMode(
        val isSilent: Boolean,
        override val alertId: String = "sys-silent",
        override val durationMs: Long = 2_200L,
    ) : SystemAlert {
        override val title: String = if (isSilent) "Silent" else "Ring"
        override val subtitle: String = if (isSilent) "Muted" else "On"
        override val presentationStyle: AlertPresentationStyle = AlertPresentationStyle.Banner
    }

    @Immutable
    data class FaceId(
        val verified: Boolean,
        override val alertId: String = "sys-faceid",
        override val durationMs: Long = 2_000L,
    ) : SystemAlert {
        override val title: String = "Face ID"
        override val subtitle: String = if (verified) "Verified" else "Scanning"
        override val presentationStyle: AlertPresentationStyle = AlertPresentationStyle.Square
    }
}

/**
 * Active hardware capture indicators governed by the privacy anti-spoofing rule.
 */
@Immutable
data class PrivacySensorState(
    val cameraActive: Boolean = false,
    val microphoneActive: Boolean = false,
) {
    val isAnyActive: Boolean get() = cameraActive || microphoneActive
}

/**
 * Privacy dot placement enforced by [ActivityPriorityQueue]:
 * - [None]: neither camera nor microphone is active.
 * - [InsideBridge]: permitted ONLY while the Dynamic Island is completely Idle.
 * - [OutsideStatusBar]: mandatory whenever any Tier 1/2/3 content occupies the island,
 *   preventing third-party Live Activities from spoofing active sensor dots.
 */
enum class PrivacyDotPlacement {
    None,
    InsideBridge,
    OutsideStatusBar,
}

enum class PriorityTier {
    Idle,
    Tier1SystemAlert,
    Tier2RealTimeOrAlert,
    Tier3PersistentSlots,
}

/**
 * Pluggable urgency scoring hook preventing static long-running background activities
 * from starving imminent deadlines under FIFO tie-breaking.
 */
fun interface DynamicUrgencyScorer {
    fun effectiveScore(record: ActivityRecord, nowEpochMs: Long): Double
}

/**
 * Default urgency scorer: preserves developer-supplied `relevanceScore` and boosts
 * unpaused countdown timers approaching `< 60s` remaining so imminent deadlines automatically
 * surface into the Dynamic Island.
 */
class DefaultDynamicUrgencyScorer(
    private val urgentThresholdMs: Long = URGENT_COUNTDOWN_THRESHOLD_MS,
    private val baseUrgencyBoost: Double = 100.0,
    private val maxProximityBonus: Double = 50.0,
) : DynamicUrgencyScorer {

    override fun effectiveScore(record: ActivityRecord, nowEpochMs: Long): Double {
        val base = record.contentState.relevanceScore
        if (record.isEnded) return base

        val timer = record.contentState.timerInterval ?: return base
        if (!timer.countsDown || timer.pauseEpochMs != null) return base
        val endMs = timer.endEpochMs ?: return base

        val remainingMs = endMs - nowEpochMs
        if (remainingMs in 0L until urgentThresholdMs) {
            val proximity = 1.0 - (remainingMs.toDouble() / urgentThresholdMs.toDouble())
            return base + baseUrgencyBoost + proximity * maxProximityBonus
        }
        return base
    }

    companion object {
        const val URGENT_COUNTDOWN_THRESHOLD_MS: Long = 60_000L
    }
}

/**
 * Immutable input snapshot consumed by [ActivityPriorityQueue.arbitrate].
 */
@Immutable
data class ArbitrationInput(
    val nowEpochMs: Long,
    val activities: List<ActivityRecord>,
    val tier1AlertQueue: List<SystemAlert> = emptyList(),
    val foregroundAppId: String? = null,
    val dismissedActivityIds: List<String> = emptyList(),
    val explicitExpandedActivityId: String? = null,
    val collapsedRealTimeIds: Set<String> = emptySet(),
    val privacySensors: PrivacySensorState = PrivacySensorState(),
    val maxVisibleSlots: Int = IslandMetrics.DEFAULT_MAX_CONCURRENT_SLOTS,
    val fullScreenCollapseActive: Boolean = false,
)

/**
 * Resolved metadata for a single arbitrated activity slot.
 */
@Immutable
data class ResolvedActivitySlot(
    val record: ActivityRecord,
    val effectiveRelevanceScore: Double,
    val isStale: Boolean,
    val isAlertExpanded: Boolean,
    val isEndedLinger: Boolean,
) {
    val activityId: String get() = record.activityId
}

/**
 * Deterministic output snapshot produced by [ActivityPriorityQueue.arbitrate].
 * Designed so increasing `maxVisibleSlots` from `2` (Standard) to `3` (iPhone 18 Pro)
 * requires zero structural changes.
 */
@Immutable
data class ArbitrationSnapshot(
    val evaluatedAtEpochMs: Long,
    val activeTier: PriorityTier,
    val activeSystemAlert: SystemAlert?,
    val queuedSystemAlerts: List<SystemAlert>,
    val expandedSlot: ResolvedActivitySlot?,
    val visibleSlots: List<ResolvedActivitySlot>,
    val overflowStack: List<ResolvedActivitySlot>,
    val suppressedActivityIds: Set<String>,
    val dismissedActivityIds: List<String>,
    val privacySensors: PrivacySensorState,
    val privacyDotPlacement: PrivacyDotPlacement,
    val targetPresentation: IslandPresentationState,
    val hasActiveVisibleTimer: Boolean,
) {
    val primarySlot: ResolvedActivitySlot? get() = visibleSlots.getOrNull(0)
    val detachedOrbSlots: List<ResolvedActivitySlot>
        get() = if (visibleSlots.size > 1) visibleSlots.drop(1) else emptyList()
}

/**
 * Pure, deterministic 4-tier priority arbitration engine for the Dynamic Island:
 *
 * - **Tier 1:** Transient system hardware/security alerts (`tier1AlertQueue`, FIFO preemption).
 * - **Tier 2:** Real-time sessions, `ActivityStyle.Transient` sessions, and active `alertExpandUntilEpochMs`
 *   alerting Live Activity updates claiming primary expanded attention.
 * - **Tier 3:** Persistent multi-app activities ranked by:
 *   1. Category priority (`RealTimeSession` > `UserInitiatedTask` > `AsyncTelemetry`)
 *   2. `effectiveRelevanceScore` descending (with pluggable [DynamicUrgencyScorer])
 *   3. Intra-app FIFO start order (`createdAtEpochMs` ascending) and cross-app interaction recency
 *      (`lastUpdatedAtEpochMs` descending) via a strictly transitive tuple ordering.
 * - **Tier 4:** Overflow / Lock Screen stack holding running activities beyond `maxVisibleSlots`
 *   plus lingering ended activities, auto-promoting when visible slots vacate.
 */
class ActivityPriorityQueue(
    private val urgencyScorer: DynamicUrgencyScorer = DefaultDynamicUrgencyScorer(),
) {

    fun arbitrate(input: ArbitrationInput): ArbitrationSnapshot {
        val now = input.nowEpochMs
        val maxSlots = input.maxVisibleSlots.coerceAtLeast(1)

        // Partition live active activities vs. lingering ended activities (filtering expired records)
        val activeNonExpired = ArrayList<ActivityRecord>()
        val lingeringEnded = ArrayList<ActivityRecord>()

        for (record in input.activities) {
            when {
                !record.isEnded && !record.isActiveTtlExpiredAt(now) -> activeNonExpired.add(record)
                record.isEnded && !record.isLingerExpiredAt(now) -> lingeringEnded.add(record)
                !record.isEnded && record.isActiveTtlExpiredAt(now) &&
                    record.staticAttributes.style != ActivityStyle.Transient -> {
                    val lingerUntil = record.activeExpiresAtEpochMs + ActivityLimits.ENDED_LINGER_MS
                    if (now < lingerUntil) {
                        lingeringEnded.add(
                            record.copy(
                                alertExpandUntilEpochMs = null,
                                endedAtEpochMs = record.activeExpiresAtEpochMs,
                                dismissAfterEpochMs = lingerUntil,
                            ),
                        )
                    }
                }
            }
        }

        val activeIdSet = activeNonExpired.mapTo(HashSet(activeNonExpired.size)) { it.activityId }
        val activeDismissedStack = input.dismissedActivityIds.filter { it in activeIdSet }
        val dismissedSet = activeDismissedStack.toHashSet()

        // Foreground suppression & user dismissal filtering
        val suppressedIds = LinkedHashSet<String>()
        val eligibleActive = ArrayList<ActivityRecord>()
        for (record in activeNonExpired) {
            if (input.foregroundAppId != null && record.appId == input.foregroundAppId) {
                suppressedIds.add(record.activityId)
            } else if (record.activityId !in dismissedSet) {
                eligibleActive.add(record)
            }
        }

        // Rank eligible active activities using strictly transitive Tier 3 ordering
        val rankedActive = rankActivities(eligibleActive, now)
        val rankedEndedLinger = rankActivities(lingeringEnded, now)

        val visibleSlots = if (input.fullScreenCollapseActive) emptyList() else rankedActive.take(maxSlots)
        val overflowStack = buildList {
            if (input.fullScreenCollapseActive) {
                addAll(rankedActive)
            } else if (rankedActive.size > maxSlots) {
                addAll(rankedActive.drop(maxSlots))
            }
            addAll(rankedEndedLinger)
        }

        // Tier 1: Transient system alerts preempt everything (FIFO)
        val activeAlert = input.tier1AlertQueue.firstOrNull()
        val queuedAlerts = if (input.tier1AlertQueue.size > 1) {
            input.tier1AlertQueue.drop(1)
        } else {
            emptyList()
        }

        // Tier 2: Alerting updates, Transient sessions, active non-collapsed RealTimeSession, or explicit expand
        val tier2AutoExpandCandidate = if (input.fullScreenCollapseActive) {
            null
        } else {
            resolveTier2AutoExpand(
                rankedActive = rankedActive,
                collapsedRealTimeIds = input.collapsedRealTimeIds,
                nowEpochMs = now,
            )
        }
        val explicitExpandCandidate = if (input.fullScreenCollapseActive) {
            null
        } else {
            input.explicitExpandedActivityId?.let { targetId ->
                rankedActive.firstOrNull { it.activityId == targetId }
            }
        }

        val expandedSlot: ResolvedActivitySlot? = if (activeAlert != null) {
            null
        } else {
            tier2AutoExpandCandidate ?: explicitExpandCandidate
        }

        val activeTier = when {
            activeAlert != null -> PriorityTier.Tier1SystemAlert
            tier2AutoExpandCandidate != null -> PriorityTier.Tier2RealTimeOrAlert
            visibleSlots.isNotEmpty() -> {
                if (visibleSlots.first().record.staticAttributes.category == ActivityCategory.RealTimeSession) {
                    PriorityTier.Tier2RealTimeOrAlert
                } else {
                    PriorityTier.Tier3PersistentSlots
                }
            }
            else -> PriorityTier.Idle
        }

        val targetPresentation = when {
            activeAlert != null -> {
                val variant = when (activeAlert.presentationStyle) {
                    AlertPresentationStyle.Banner -> AlertVariant.WideBanner
                    AlertPresentationStyle.Square -> AlertVariant.SquareCard
                }
                IslandPresentationState.Alert(variant = variant)
            }

            expandedSlot != null -> IslandPresentationState.Expanded(
                heightDp = IslandMetrics.EXPANDED_DEFAULT_HEIGHT_DP,
            )

            visibleSlots.size >= 2 -> IslandPresentationState.MinimalSplit()
            visibleSlots.size == 1 -> IslandPresentationState.Compact
            else -> IslandPresentationState.Idle
        }

        // Privacy Indicator Anti-Spoofing Rule
        val hasVisibleIslandContent = activeAlert != null || expandedSlot != null || visibleSlots.isNotEmpty()
        val privacyPlacement = when {
            !input.privacySensors.isAnyActive -> PrivacyDotPlacement.None
            !hasVisibleIslandContent -> PrivacyDotPlacement.InsideBridge
            else -> PrivacyDotPlacement.OutsideStatusBar
        }

        // Zero-polling host ticker active ONLY when an unpaused ticking timer is visually on-screen
        val onScreenSlots = when {
            activeAlert != null -> emptyList()
            expandedSlot != null -> listOf(expandedSlot)
            else -> visibleSlots
        }
        val hasActiveVisibleTimer = onScreenSlots.any { slot ->
            val timer = slot.record.contentState.timerInterval ?: return@any false
            if (timer.pauseEpochMs != null) return@any false
            if (timer.countsDown) {
                val endMs = timer.endEpochMs
                endMs != null && now < endMs
            } else {
                val endMs = timer.endEpochMs
                endMs == null || now < endMs
            }
        }

        return ArbitrationSnapshot(
            evaluatedAtEpochMs = now,
            activeTier = activeTier,
            activeSystemAlert = activeAlert,
            queuedSystemAlerts = queuedAlerts,
            expandedSlot = expandedSlot,
            visibleSlots = visibleSlots,
            overflowStack = overflowStack,
            suppressedActivityIds = suppressedIds,
            dismissedActivityIds = activeDismissedStack,
            privacySensors = input.privacySensors,
            privacyDotPlacement = privacyPlacement,
            targetPresentation = targetPresentation,
            hasActiveVisibleTimer = hasActiveVisibleTimer,
        )
    }

    /**
     * Pure helper for Phase 4 inward-swipe dismissal:
     * Hides the detached orb first (`visibleSlots.last()`), and on a subsequent call hides the
     * primary pill—without terminating the underlying activity record.
     */
    fun computeDismissTopVisible(
        snapshot: ArbitrationSnapshot,
        currentDismissed: List<String>,
    ): Pair<String?, List<String>> {
        val targetId = snapshot.visibleSlots.lastOrNull()?.activityId ?: return null to currentDismissed
        val updated = currentDismissed.filterNot { it == targetId } + targetId
        return targetId to updated
    }

    /**
     * Pure helper for Phase 4 outward-swipe restoration:
     * Pops the most recently dismissed still-active activity in exact reverse LIFO order.
     */
    fun computeRestoreLastDismissed(
        currentDismissed: List<String>,
        activeActivityIds: Set<String>,
    ): Pair<String?, List<String>> {
        val mutable = currentDismissed.toMutableList()
        while (mutable.isNotEmpty()) {
            val candidate = mutable.removeAt(mutable.lastIndex)
            if (candidate in activeActivityIds) {
                return candidate to mutable
            }
        }
        return null to emptyList()
    }

    private fun resolveTier2AutoExpand(
        rankedActive: List<ResolvedActivitySlot>,
        collapsedRealTimeIds: Set<String>,
        nowEpochMs: Long,
    ): ResolvedActivitySlot? {
        // 1. Alerting Live Activity updates currently inside their alertExpandUntilEpochMs window
        val alerting = rankedActive
            .filter { it.record.isAlertWindowActiveAt(nowEpochMs) }
            .maxByOrNull { it.record.lastUpdatedAtEpochMs }
        if (alerting != null) return alerting

        // 2. Short-lived iOS 18 ActivityStyle.Transient expanded sessions
        val transient = rankedActive.firstOrNull {
            it.record.staticAttributes.style == ActivityStyle.Transient
        }
        if (transient != null) return transient

        // 3. Active RealTimeSession activities that have not been explicitly collapsed by the user
        return rankedActive.firstOrNull {
            it.record.staticAttributes.category == ActivityCategory.RealTimeSession &&
                it.activityId !in collapsedRealTimeIds
        }
    }

    /**
     * Strictly transitive total ordering across all activities:
     * 1. `category.tierRank` ASC (`RealTimeSession` < `UserInitiatedTask` < `AsyncTelemetry`)
     * 2. `effectiveScore` DESC (higher score / urgency wins)
     * 3. Within each `(category, effectiveScore)` bucket:
     *    - Intra-app rank assigned strictly by **FIFO start order** (`createdAtEpochMs` ASC).
     *    - Across apps at the same intra-app rank, ordered by **most recent update/interaction**
     *      (`appMaxUpdatedAt` DESC), then `createdAtEpochMs` ASC, then `activityId` ASC.
     */
    private fun rankActivities(
        records: List<ActivityRecord>,
        nowEpochMs: Long,
    ): List<ResolvedActivitySlot> {
        if (records.isEmpty()) return emptyList()

        data class ScoredEntry(
            val record: ActivityRecord,
            val score: Double,
        )

        data class RankKey(
            val categoryRank: Int,
            val negScore: Double,
            val intraAppRank: Int,
            val negAppMaxUpdated: Long,
            val createdAt: Long,
            val activityId: String,
        ) : Comparable<RankKey> {
            override fun compareTo(other: RankKey): Int {
                categoryRank.compareTo(other.categoryRank).let { if (it != 0) return it }
                negScore.compareTo(other.negScore).let { if (it != 0) return it }
                intraAppRank.compareTo(other.intraAppRank).let { if (it != 0) return it }
                negAppMaxUpdated.compareTo(other.negAppMaxUpdated).let { if (it != 0) return it }
                createdAt.compareTo(other.createdAt).let { if (it != 0) return it }
                return activityId.compareTo(other.activityId)
            }
        }

        val scored = records.map { rec ->
            ScoredEntry(rec, urgencyScorer.effectiveScore(rec, nowEpochMs))
        }

        val keyById = HashMap<String, RankKey>(scored.size)
        val buckets = scored.groupBy { Pair(it.record.staticAttributes.category, it.score) }
        for ((bucketKey, entries) in buckets) {
            val (category, score) = bucketKey
            val byApp = entries.groupBy { it.record.appId }
            for ((_, appEntries) in byApp) {
                val appMaxUpdated = appEntries.maxOf { it.record.lastUpdatedAtEpochMs }
                val fifoSorted = appEntries.sortedWith(
                    compareBy<ScoredEntry> { it.record.createdAtEpochMs }
                        .thenBy { it.record.activityId },
                )
                fifoSorted.forEachIndexed { intraRank, entry ->
                    keyById[entry.record.activityId] = RankKey(
                        categoryRank = category.tierRank,
                        negScore = -score,
                        intraAppRank = intraRank,
                        negAppMaxUpdated = -appMaxUpdated,
                        createdAt = entry.record.createdAtEpochMs,
                        activityId = entry.record.activityId,
                    )
                }
            }
        }

        return scored
            .sortedBy { keyById.getValue(it.record.activityId) }
            .map { entry ->
                val rec = entry.record
                ResolvedActivitySlot(
                    record = rec,
                    effectiveRelevanceScore = entry.score,
                    isStale = rec.isStaleAt(nowEpochMs),
                    isAlertExpanded = rec.isAlertWindowActiveAt(nowEpochMs),
                    isEndedLinger = rec.isEnded,
                )
            }
    }
}
