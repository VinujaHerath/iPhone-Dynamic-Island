package com.vinujaherath.dynamicisland.engine

import androidx.compose.runtime.Immutable
import kotlin.math.min

/**
 * Hard ActivityKit / Dynamic Island system constraints enforced locally before rendering.
 */
object ActivityLimits {
    /** Hard 4 KB UTF-8 ceiling across combined StaticAttributes + ContentState payload. */
    const val PAYLOAD_LIMIT_BYTES: Int = 4_096

    /** Maximum concurrent active Live Activities permitted per owning app. */
    const val MAX_PER_APP: Int = 5

    /** Maximum concurrent active Live Activities permitted device-wide. */
    const val MAX_GLOBAL: Int = 12

    /** Maximum time an active Live Activity may occupy the Dynamic Island (8 hours). */
    const val ACTIVE_TTL_MS: Long = 8L * 3_600L * 1_000L

    /** Maximum post-end linger window inside the Lock Screen / overflow stack (4 hours). */
    const val ENDED_LINGER_MS: Long = 4L * 3_600L * 1_000L

    /** Default auto-expand duration for Tier 2 alerting Live Activity updates. */
    const val DEFAULT_ALERT_EXPAND_DURATION_MS: Long = 4_000L
}

/**
 * Semantic category governing base priority tiering in [ActivityPriorityQueue].
 * Lower [tierRank] wins.
 */
enum class ActivityCategory(val tierRank: Int) {
    /** Active calls, turn-by-turn guidance, active recording. */
    RealTimeSession(tierRank = 0),

    /** User-started timers, stopwatches, active workouts. */
    UserInitiatedTask(tierRank = 1),

    /** Deliveries, rideshares, Now Playing media, live scores. */
    AsyncTelemetry(tierRank = 2),
}

/**
 * Presentation lifecycle style matching ActivityKit's standard vs. iOS 18 transient sessions.
 */
enum class ActivityStyle {
    /** Persistent Live Activity surviving collapse/dismissal until ended or 8h TTL. */
    Standard,

    /** Short-lived expanded session that auto-terminates on dismissal, outside tap, or screen lock. */
    Transient,
}

/**
 * Post-end retention policy in the Tier 4 overflow / Lock Screen stack.
 */
sealed interface DismissalPolicy {
    /** Remove from both Dynamic Island and overflow stack immediately upon ending. */
    data object Immediate : DismissalPolicy

    /** Retain in the overflow / Lock Screen stack for up to [ActivityLimits.ENDED_LINGER_MS] (4 hours). */
    data object DefaultLinger : DismissalPolicy

    /** Retain in the overflow stack until [epochMs], clamped to at most 4 hours post-end. */
    data class After(val epochMs: Long) : DismissalPolicy
}

/**
 * Immutable creation-time attributes persisted locally once per Live Activity.
 */
@Immutable
data class StaticAttributes(
    val activityId: String,
    val appId: String,
    val appName: String,
    val deepLinkUri: String,
    val category: ActivityCategory,
    val style: ActivityStyle = ActivityStyle.Standard,
    val payload: StaticPayload,
)

/**
 * Typed immutable domain payloads supplied once at activity start for Phases 3 & 4.
 */
sealed interface StaticPayload {
    val domainKey: String

    @Immutable
    data class Media(
        val trackId: String,
        val title: String,
        val artist: String,
        val album: String = "",
        val accentColorArgb: Long = 0xFFFA2D48L,
    ) : StaticPayload {
        override val domainKey: String get() = "media"
    }

    @Immutable
    data class Timer(
        val label: String,
        val totalDurationMs: Long,
        val accentColorArgb: Long = 0xFFFF9F0AL,
    ) : StaticPayload {
        override val domainKey: String get() = "timer"
    }

    @Immutable
    data class Delivery(
        val orderId: String,
        val merchantName: String,
        val itemSummary: String,
        val accentColorArgb: Long = 0xFF34C759L,
    ) : StaticPayload {
        override val domainKey: String get() = "delivery"
    }

    @Immutable
    data class Call(
        val callerName: String,
        val callerHandle: String,
        val isVideo: Boolean = false,
        val accentColorArgb: Long = 0xFF30D158L,
    ) : StaticPayload {
        override val domainKey: String get() = "call"
    }
}

/**
 * Optional alerting configuration on a [ContentState] update that claims Tier 2
 * temporary expanded Dynamic Island attention instead of firing a separate notification banner.
 */
@Immutable
data class ActivityAlertConfig(
    val title: String,
    val body: String,
    val expandDurationMs: Long = ActivityLimits.DEFAULT_ALERT_EXPAND_DURATION_MS,
)

/**
 * Lightweight mutable telemetry payload pushed on state changes.
 * Every update must carry a strictly increasing [timestampEpochMs].
 */
@Immutable
data class ContentState(
    val timestampEpochMs: Long,
    val staleDateEpochMs: Long? = null,
    val relevanceScore: Double = 0.0,
    val timerInterval: TimerInterval? = null,
    val alertConfig: ActivityAlertConfig? = null,
    val payload: DynamicPayload,
)

enum class DeliveryStage {
    Confirmed,
    Preparing,
    PickedUp,
    Arriving,
    Delivered,
}

enum class CallPhase {
    Ringing,
    Connected,
    OnHold,
}

/**
 * Typed mutable domain payloads matching [StaticPayload] domains.
 */
sealed interface DynamicPayload {
    val domainKey: String

    @Immutable
    data class Media(
        val isPlaying: Boolean,
        val playbackRate: Float = 1f,
        val elapsedMs: Long = 0L,
        val durationMs: Long = 0L,
        val subtitle: String = "",
    ) : DynamicPayload {
        override val domainKey: String get() = "media"
    }

    @Immutable
    data class Timer(
        val isPaused: Boolean,
        val isRinging: Boolean = false,
        val note: String = "",
    ) : DynamicPayload {
        override val domainKey: String get() = "timer"
    }

    @Immutable
    data class Delivery(
        val stage: DeliveryStage,
        val etaMinutes: Int,
        val statusText: String,
        val courierName: String = "",
        val progress: Float = 0f,
    ) : DynamicPayload {
        override val domainKey: String get() = "delivery"
    }

    @Immutable
    data class Call(
        val phase: CallPhase,
        val isMuted: Boolean = false,
        val isSpeakerOn: Boolean = false,
        val audioQualityLabel: String = "HD",
    ) : DynamicPayload {
        override val domainKey: String get() = "call"
    }
}

/**
 * Idempotent action command contract for Phase 3 interactive controls & App Intents.
 * Every command specifies an explicit target state rather than a blind toggle so
 * concurrent clicks or dropped updates remain race-free.
 */
sealed interface ActivityIntentCommand {
    val activityId: String

    data class SetPlaybackState(
        override val activityId: String,
        val isPlaying: Boolean,
    ) : ActivityIntentCommand

    data class SetTimerPaused(
        override val activityId: String,
        val paused: Boolean,
    ) : ActivityIntentCommand

    data class SetCallMuted(
        override val activityId: String,
        val muted: Boolean,
    ) : ActivityIntentCommand

    data class SetCallSpeaker(
        override val activityId: String,
        val speakerOn: Boolean,
    ) : ActivityIntentCommand

    data class EndCall(
        override val activityId: String,
    ) : ActivityIntentCommand

    data class AcknowledgeDeliveryUpdate(
        override val activityId: String,
    ) : ActivityIntentCommand

    data class EndActivity(
        override val activityId: String,
        val policy: DismissalPolicy = DismissalPolicy.Immediate,
    ) : ActivityIntentCommand
}

/**
 * Stored registry record tracking an activity's immutable attributes, latest state,
 * TTL boundaries, alert-expand deadline, and serialized UTF-8 footprint.
 */
@Immutable
data class ActivityRecord(
    val staticAttributes: StaticAttributes,
    val contentState: ContentState,
    val createdAtEpochMs: Long,
    val lastUpdatedAtEpochMs: Long,
    val activeExpiresAtEpochMs: Long,
    val alertExpandUntilEpochMs: Long? = null,
    val endedAtEpochMs: Long? = null,
    val dismissAfterEpochMs: Long? = null,
    val serializedByteSize: Int,
) {
    val activityId: String get() = staticAttributes.activityId
    val appId: String get() = staticAttributes.appId
    val isEnded: Boolean get() = endedAtEpochMs != null

    fun isStaleAt(nowEpochMs: Long): Boolean =
        !isEnded && ZeroPollingClock.isStale(contentState.staleDateEpochMs, nowEpochMs)

    fun isAlertWindowActiveAt(nowEpochMs: Long): Boolean =
        !isEnded && alertExpandUntilEpochMs != null && nowEpochMs < alertExpandUntilEpochMs

    fun isActiveTtlExpiredAt(nowEpochMs: Long): Boolean =
        !isEnded && nowEpochMs >= activeExpiresAtEpochMs

    fun isLingerExpiredAt(nowEpochMs: Long): Boolean =
        isEnded && dismissAfterEpochMs != null && nowEpochMs >= dismissAfterEpochMs
}

/**
 * Typed system constraint errors returned inside [ActivityResult.Failure].
 */
sealed interface ActivityError {
    val message: String

    data class PayloadTooLarge(
        val actualBytes: Int,
        val limitBytes: Int = ActivityLimits.PAYLOAD_LIMIT_BYTES,
    ) : ActivityError {
        override val message: String =
            "Payload too large ($actualBytes B > $limitBytes B limit)"
    }

    data class StaleOrDuplicateTimestamp(
        val activityId: String,
        val incomingEpochMs: Long,
        val currentEpochMs: Long,
    ) : ActivityError {
        override val message: String =
            "Stale/duplicate timestamp for '$activityId' ($incomingEpochMs <= $currentEpochMs)"
    }

    data class TargetMaximumExceeded(
        val appId: String,
        val activeCount: Int,
        val limit: Int = ActivityLimits.MAX_PER_APP,
    ) : ActivityError {
        override val message: String =
            "App '$appId' reached per-app active limit ($activeCount/$limit)"
    }

    data class GlobalMaximumExceeded(
        val activeCount: Int,
        val limit: Int = ActivityLimits.MAX_GLOBAL,
    ) : ActivityError {
        override val message: String =
            "Device reached global active Live Activity limit ($activeCount/$limit)"
    }

    data class DuplicateActivityId(val activityId: String) : ActivityError {
        override val message: String = "Activity '$activityId' is already registered"
    }

    data class ActivityNotFound(val activityId: String) : ActivityError {
        override val message: String = "Activity '$activityId' not found"
    }

    data class ActivityAlreadyEnded(val activityId: String) : ActivityError {
        override val message: String = "Activity '$activityId' has already ended"
    }

    data class PayloadDomainMismatch(
        val staticDomain: String,
        val dynamicDomain: String,
    ) : ActivityError {
        override val message: String =
            "Static payload '$staticDomain' does not match dynamic payload '$dynamicDomain'"
    }
}

sealed interface ActivityResult<out T> {
    data class Success<T>(val value: T) : ActivityResult<T>
    data class Failure(val error: ActivityError) : ActivityResult<Nothing>
}

/**
 * Deterministic UTF-8 canonical JSON serializer used to enforce ActivityKit's 4,096-byte
 * combined payload ceiling on both local starts and updates without Android runtime dependencies.
 */
object ActivityPayloadCodec {

    fun estimateByteSize(
        attributes: StaticAttributes,
        state: ContentState,
    ): Int = serializeToJson(attributes, state).toByteArray(Charsets.UTF_8).size

    fun serializeToJson(
        attributes: StaticAttributes,
        state: ContentState,
    ): String = buildString(256) {
        append('{')
        append("\"static\":{")
        appendField("activityId", attributes.activityId)
        append(',')
        appendField("appId", attributes.appId)
        append(',')
        appendField("appName", attributes.appName)
        append(',')
        appendField("deepLinkUri", attributes.deepLinkUri)
        append(',')
        appendField("category", attributes.category.name)
        append(',')
        appendField("style", attributes.style.name)
        append(",\"payload\":")
        appendStaticPayload(attributes.payload)
        append("},\"state\":{")
        append("\"timestampEpochMs\":").append(state.timestampEpochMs)
        if (state.staleDateEpochMs != null) {
            append(",\"staleDateEpochMs\":").append(state.staleDateEpochMs)
        }
        append(",\"relevanceScore\":").append(state.relevanceScore)
        val timer = state.timerInterval
        if (timer != null) {
            append(",\"timerInterval\":{")
            append("\"startEpochMs\":").append(timer.startEpochMs)
            if (timer.endEpochMs != null) {
                append(",\"endEpochMs\":").append(timer.endEpochMs)
            }
            if (timer.pauseEpochMs != null) {
                append(",\"pauseEpochMs\":").append(timer.pauseEpochMs)
            }
            append(",\"countsDown\":").append(timer.countsDown)
            append('}')
        }
        val alert = state.alertConfig
        if (alert != null) {
            append(",\"alertConfig\":{")
            appendField("title", alert.title)
            append(',')
            appendField("body", alert.body)
            append(",\"expandDurationMs\":").append(alert.expandDurationMs)
            append('}')
        }
        append(",\"payload\":")
        appendDynamicPayload(state.payload)
        append("}}")
    }

    private fun StringBuilder.appendStaticPayload(payload: StaticPayload) {
        append('{')
        appendField("type", payload.domainKey)
        when (payload) {
            is StaticPayload.Media -> {
                append(',')
                appendField("trackId", payload.trackId)
                append(',')
                appendField("title", payload.title)
                append(',')
                appendField("artist", payload.artist)
                append(',')
                appendField("album", payload.album)
                append(",\"accentColorArgb\":").append(payload.accentColorArgb)
            }

            is StaticPayload.Timer -> {
                append(',')
                appendField("label", payload.label)
                append(",\"totalDurationMs\":").append(payload.totalDurationMs)
                append(",\"accentColorArgb\":").append(payload.accentColorArgb)
            }

            is StaticPayload.Delivery -> {
                append(',')
                appendField("orderId", payload.orderId)
                append(',')
                appendField("merchantName", payload.merchantName)
                append(',')
                appendField("itemSummary", payload.itemSummary)
                append(",\"accentColorArgb\":").append(payload.accentColorArgb)
            }

            is StaticPayload.Call -> {
                append(',')
                appendField("callerName", payload.callerName)
                append(',')
                appendField("callerHandle", payload.callerHandle)
                append(",\"isVideo\":").append(payload.isVideo)
                append(",\"accentColorArgb\":").append(payload.accentColorArgb)
            }
        }
        append('}')
    }

    private fun StringBuilder.appendDynamicPayload(payload: DynamicPayload) {
        append('{')
        appendField("type", payload.domainKey)
        when (payload) {
            is DynamicPayload.Media -> {
                append(",\"isPlaying\":").append(payload.isPlaying)
                append(",\"playbackRate\":").append(payload.playbackRate)
                append(",\"elapsedMs\":").append(payload.elapsedMs)
                append(",\"durationMs\":").append(payload.durationMs)
                append(',')
                appendField("subtitle", payload.subtitle)
            }

            is DynamicPayload.Timer -> {
                append(",\"isPaused\":").append(payload.isPaused)
                append(",\"isRinging\":").append(payload.isRinging)
                append(',')
                appendField("note", payload.note)
            }

            is DynamicPayload.Delivery -> {
                append(',')
                appendField("stage", payload.stage.name)
                append(",\"etaMinutes\":").append(payload.etaMinutes)
                append(',')
                appendField("statusText", payload.statusText)
                append(',')
                appendField("courierName", payload.courierName)
                append(",\"progress\":").append(payload.progress)
            }

            is DynamicPayload.Call -> {
                append(',')
                appendField("phase", payload.phase.name)
                append(",\"isMuted\":").append(payload.isMuted)
                append(",\"isSpeakerOn\":").append(payload.isSpeakerOn)
                append(',')
                appendField("audioQualityLabel", payload.audioQualityLabel)
            }
        }
        append('}')
    }

    private fun StringBuilder.appendField(key: String, value: String) {
        append('"').append(key).append("\":\"")
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }
}

/**
 * Pure, synchronous Live Activity registry enforcing every system invariant:
 * - 4 KB combined UTF-8 payload ceiling
 * - Monotonic update timestamps
 * - Per-app (`MAX_PER_APP = 5`) and device-wide (`MAX_GLOBAL = 12`) active caps
 * - 8-hour active TTL eviction and up to 4-hour post-end linger pruning
 * - Immediate auto-termination of [ActivityStyle.Transient] sessions upon dismissal / outside tap / lock
 */
class ActivityRegistry(
    private val maxPerApp: Int = ActivityLimits.MAX_PER_APP,
    private val maxGlobal: Int = ActivityLimits.MAX_GLOBAL,
    private val payloadLimitBytes: Int = ActivityLimits.PAYLOAD_LIMIT_BYTES,
) {
    private val records = LinkedHashMap<String, ActivityRecord>()

    fun allRecords(): List<ActivityRecord> = records.values.toList()

    fun activeRecords(): List<ActivityRecord> = records.values.filter { !it.isEnded }

    fun get(activityId: String): ActivityRecord? = records[activityId]

    fun start(
        attributes: StaticAttributes,
        initialState: ContentState,
        nowEpochMs: Long,
    ): ActivityResult<ActivityRecord> {
        reconcileExpirations(nowEpochMs)

        if (attributes.payload.domainKey != initialState.payload.domainKey) {
            return ActivityResult.Failure(
                ActivityError.PayloadDomainMismatch(
                    staticDomain = attributes.payload.domainKey,
                    dynamicDomain = initialState.payload.domainKey,
                ),
            )
        }

        val existing = records[attributes.activityId]
        if (existing != null && !existing.isEnded) {
            return ActivityResult.Failure(ActivityError.DuplicateActivityId(attributes.activityId))
        }

        val byteSize = ActivityPayloadCodec.estimateByteSize(attributes, initialState)
        if (byteSize > payloadLimitBytes) {
            return ActivityResult.Failure(
                ActivityError.PayloadTooLarge(actualBytes = byteSize, limitBytes = payloadLimitBytes),
            )
        }

        val currentActive = activeRecords()
        if (currentActive.size >= maxGlobal) {
            return ActivityResult.Failure(
                ActivityError.GlobalMaximumExceeded(activeCount = currentActive.size, limit = maxGlobal),
            )
        }

        val perAppActive = currentActive.count { it.appId == attributes.appId }
        if (perAppActive >= maxPerApp) {
            return ActivityResult.Failure(
                ActivityError.TargetMaximumExceeded(
                    appId = attributes.appId,
                    activeCount = perAppActive,
                    limit = maxPerApp,
                ),
            )
        }

        val alertUntil = initialState.alertConfig?.let { alert ->
            if (alert.expandDurationMs > 0L) nowEpochMs + alert.expandDurationMs else null
        }

        val record = ActivityRecord(
            staticAttributes = attributes,
            contentState = initialState,
            createdAtEpochMs = nowEpochMs,
            lastUpdatedAtEpochMs = nowEpochMs,
            activeExpiresAtEpochMs = nowEpochMs + ActivityLimits.ACTIVE_TTL_MS,
            alertExpandUntilEpochMs = alertUntil,
            endedAtEpochMs = null,
            dismissAfterEpochMs = null,
            serializedByteSize = byteSize,
        )
        records[attributes.activityId] = record
        return ActivityResult.Success(record)
    }

    fun update(
        activityId: String,
        newState: ContentState,
        nowEpochMs: Long,
    ): ActivityResult<ActivityRecord> {
        reconcileExpirations(nowEpochMs)

        val current = records[activityId]
            ?: return ActivityResult.Failure(ActivityError.ActivityNotFound(activityId))

        if (current.isEnded) {
            return ActivityResult.Failure(ActivityError.ActivityAlreadyEnded(activityId))
        }

        if (current.staticAttributes.payload.domainKey != newState.payload.domainKey) {
            return ActivityResult.Failure(
                ActivityError.PayloadDomainMismatch(
                    staticDomain = current.staticAttributes.payload.domainKey,
                    dynamicDomain = newState.payload.domainKey,
                ),
            )
        }

        if (newState.timestampEpochMs <= current.contentState.timestampEpochMs) {
            return ActivityResult.Failure(
                ActivityError.StaleOrDuplicateTimestamp(
                    activityId = activityId,
                    incomingEpochMs = newState.timestampEpochMs,
                    currentEpochMs = current.contentState.timestampEpochMs,
                ),
            )
        }

        val byteSize = ActivityPayloadCodec.estimateByteSize(current.staticAttributes, newState)
        if (byteSize > payloadLimitBytes) {
            return ActivityResult.Failure(
                ActivityError.PayloadTooLarge(actualBytes = byteSize, limitBytes = payloadLimitBytes),
            )
        }

        val alertUntil = when {
            newState.alertConfig != null && newState.alertConfig.expandDurationMs > 0L ->
                nowEpochMs + newState.alertConfig.expandDurationMs
            current.alertExpandUntilEpochMs != null && nowEpochMs < current.alertExpandUntilEpochMs ->
                current.alertExpandUntilEpochMs
            else -> null
        }

        val updated = current.copy(
            contentState = newState,
            lastUpdatedAtEpochMs = nowEpochMs,
            alertExpandUntilEpochMs = alertUntil,
            serializedByteSize = byteSize,
        )
        records[activityId] = updated
        return ActivityResult.Success(updated)
    }

    fun clearAlertWindow(activityId: String): ActivityRecord? {
        val current = records[activityId] ?: return null
        if (current.alertExpandUntilEpochMs == null) return current
        val updated = current.copy(alertExpandUntilEpochMs = null)
        records[activityId] = updated
        return updated
    }

    fun end(
        activityId: String,
        nowEpochMs: Long,
        policy: DismissalPolicy = DismissalPolicy.DefaultLinger,
    ): ActivityResult<ActivityRecord> {
        val current = records[activityId]
            ?: return ActivityResult.Failure(ActivityError.ActivityNotFound(activityId))

        // Transient sessions never linger after termination
        val effectivePolicy = if (current.staticAttributes.style == ActivityStyle.Transient) {
            DismissalPolicy.Immediate
        } else {
            policy
        }

        val maxLingerUntil = nowEpochMs + ActivityLimits.ENDED_LINGER_MS
        return when (effectivePolicy) {
            DismissalPolicy.Immediate -> {
                records.remove(activityId)
                ActivityResult.Success(
                    current.copy(
                        alertExpandUntilEpochMs = null,
                        endedAtEpochMs = nowEpochMs,
                        dismissAfterEpochMs = nowEpochMs,
                    ),
                )
            }

            DismissalPolicy.DefaultLinger -> {
                val ended = current.copy(
                    alertExpandUntilEpochMs = null,
                    endedAtEpochMs = nowEpochMs,
                    dismissAfterEpochMs = maxLingerUntil,
                )
                records[activityId] = ended
                ActivityResult.Success(ended)
            }

            is DismissalPolicy.After -> {
                val clampedDismissAt = min(effectivePolicy.epochMs, maxLingerUntil)
                if (clampedDismissAt <= nowEpochMs) {
                    records.remove(activityId)
                    ActivityResult.Success(
                        current.copy(
                            alertExpandUntilEpochMs = null,
                            endedAtEpochMs = nowEpochMs,
                            dismissAfterEpochMs = nowEpochMs,
                        ),
                    )
                } else {
                    val ended = current.copy(
                        alertExpandUntilEpochMs = null,
                        endedAtEpochMs = nowEpochMs,
                        dismissAfterEpochMs = clampedDismissAt,
                    )
                    records[activityId] = ended
                    ActivityResult.Success(ended)
                }
            }
        }
    }

    /**
     * Auto-terminates all [ActivityStyle.Transient] sessions (e.g., on screen lock or outside tap).
     * @return list of terminated activity IDs.
     */
    fun terminateAllTransient(nowEpochMs: Long): List<String> {
        val transientIds = records.values
            .filter { !it.isEnded && it.staticAttributes.style == ActivityStyle.Transient }
            .map { it.activityId }
        for (id in transientIds) {
            end(id, nowEpochMs, DismissalPolicy.Immediate)
        }
        return transientIds
    }

    /**
     * Enforces 8-hour active TTL eviction (transitioning active activities to a 4-hour Lock Screen
     * linger window) and prunes ended activities whose linger deadline has passed.
     * @return `true` if any record transitioned or was pruned.
     */
    fun reconcileExpirations(nowEpochMs: Long): Boolean {
        var changed = false
        val iterator = records.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val record = entry.value
            when {
                record.isActiveTtlExpiredAt(nowEpochMs) -> {
                    if (record.staticAttributes.style == ActivityStyle.Transient) {
                        iterator.remove()
                    } else {
                        entry.setValue(
                            record.copy(
                                alertExpandUntilEpochMs = null,
                                endedAtEpochMs = record.activeExpiresAtEpochMs,
                                dismissAfterEpochMs = record.activeExpiresAtEpochMs + ActivityLimits.ENDED_LINGER_MS,
                            ),
                        )
                    }
                    changed = true
                }

                record.isLingerExpiredAt(nowEpochMs) -> {
                    iterator.remove()
                    changed = true
                }

                record.alertExpandUntilEpochMs != null && nowEpochMs >= record.alertExpandUntilEpochMs -> {
                    entry.setValue(record.copy(alertExpandUntilEpochMs = null))
                    changed = true
                }
            }
        }
        return changed
    }
}
