package com.vinujaherath.dynamicisland.gestures

import androidx.compose.runtime.Immutable
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.RectDp
import com.vinujaherath.dynamicisland.views.IslandContentMode
import com.vinujaherath.dynamicisland.views.resolveContentMode
import kotlin.math.abs
import kotlin.math.max

/**
 * Configurable tap vs. long-press gesture polarity for Compact and Minimal slots.
 */
enum class GesturePolarity(val label: String) {
    /** iOS shipping polarity: short tap launches deep link; sustained hold expands inline. */
    AppleDefault("Apple Default"),

    /** Alternative ergonomics: short tap expands inline; sustained hold launches deep link. */
    TapToExpand("Tap to Expand"),
}

/**
 * Accessibility-coupled Haptic Touch hold durations mirroring iOS 17 Touch settings.
 */
enum class HapticTouchSpeed(
    val label: String,
    val holdDurationMs: Long,
) {
    Fast("Fast", 250L),
    Default("Default", 400L),
    Slow("Slow", 600L),
}

/**
 * Screen-edge origin when simulating directional app-to-island minimization momentum.
 */
enum class MinimizeDirection(
    val label: String,
    val horizontalSign: Float,
) {
    Left("↙ Left", -1f),
    Center("↑ Center", 0f),
    Right("↘ Right", 1f),
}

@Immutable
data class GestureConfig(
    val polarity: GesturePolarity = GesturePolarity.AppleDefault,
    val hapticTouchSpeed: HapticTouchSpeed = HapticTouchSpeed.Default,
    val fullScreenMode: Boolean = false,
    val reducedMotion: Boolean = false,
    val touchSlopDp: Float = 10f,
    val horizontalSwipeDistanceDp: Float = 28f,
    val horizontalSwipeVelocityDpPerSec: Float = 200f,
    val expandedCollapseDistanceDp: Float = 36f,
    val expandedCollapseVelocityDpPerSec: Float = -450f,
    val topBezelStripDp: Float = 22f,
)

/**
 * Hit-test classification result within the Dynamic Island top-center spatial frame.
 */
sealed interface IslandHitTarget {
    data object PrimaryPill : IslandHitTarget
    data class DetachedOrb(val orbIndex: Int) : IslandHitTarget
    data object Outside : IslandHitTarget
}

/**
 * Ergonomic `>= 44 × 44 dp` touch envelopes derived from the live [IslandHullFrame].
 */
@Immutable
data class HitEnvelopes(
    val mainPillRect: RectDp,
    val orbRects: List<RectDp>,
)

/**
 * Visual feedback offsets produced during live Expanded card vertical dragging.
 */
@Immutable
data class ExpandedDragVisual(
    val deltaHeightDp: Float,
    val offsetYDp: Float,
)

/**
 * Horizontal lateral swipe direction relative to the fixed top-center origin (`x = 0`).
 */
enum class HorizontalSwipeDirection {
    Inward,
    Outward,
}

/**
 * Semantic action emitted by the gesture arbitration state machine.
 */
sealed interface GestureAction {
    data object None : GestureAction
    data object PassThrough : GestureAction
    data object NotificationShadePullDown : GestureAction
    data object IdleBounceAndScrollToTop : GestureAction
    data class LaunchDeepLink(
        val activityId: String,
        val uri: String,
        val slotIndex: Int,
    ) : GestureAction

    data class ExpandSlot(
        val activityId: String,
        val slotIndex: Int,
    ) : GestureAction

    data object CollapseExpanded : GestureAction
    data class VerticalFlickCollapse(val vyDpPerSec: Float) : GestureAction
    data class SwipeDismissInward(val impulseVelocityX: Float) : GestureAction
    data class SwipeRestoreOutward(val impulseVelocityX: Float) : GestureAction
    data object DismissTier1Alert : GestureAction
}

/**
 * Telemetry snapshot of the most recently recognized gesture for the Playground readout.
 */
@Immutable
data class GestureEventTelemetry(
    val label: String,
    val detail: String,
    val timestampMs: Long,
)

/**
 * Pure, deterministic JVM-testable geometry and gesture classification math:
 * - Minimum `44 × 44 dp` ergonomic hit envelopes with zero primary/orb overlap
 * - Top-bezel Notification Shade priority vs. idle pill bounce
 * - Full-screen idle touch pass-through arbitration
 * - Configurable polarity (`AppleDefault` / `TapToExpand`) and Haptic Touch thresholds
 * - Center-relative inward/outward horizontal swipe classification
 * - Expanded vertical drag rubber-banding (`rawDy / (1 + |rawDy| / 120)`) and flick collapse
 */
object IslandGestureMath {

    /**
     * Computes ergonomic touch envelopes of at least `44 × 44 dp` (scaled uniformly with
     * `frame.scale`) around the primary pill and each visible detached orb, guaranteeing
     * zero ambiguous overlap between adjacent slots.
     */
    fun computeHitEnvelopes(frame: IslandHullFrame): HitEnvelopes {
        val minTarget = IslandMetrics.MIN_TOUCH_TARGET_HEIGHT_DP * frame.scale
        val mainVis = frame.mainSlot.bounds

        val mainW = max(mainVis.width, minTarget)
        val mainH = max(mainVis.height, minTarget)
        val mainRect = RectDp(
            left = mainVis.centerX - mainW * 0.5f,
            top = mainVis.centerY - mainH * 0.5f,
            width = mainW,
            height = mainH,
        )

        val orbRects = frame.detachedOrbs
            .filter { it.visibility > 0.1f }
            .map { orb ->
                val ob = orb.bounds
                val targetW = max(ob.width, minTarget)
                val targetH = max(ob.height, minTarget)
                val desiredLeft = ob.centerX - targetW * 0.5f
                val midpointBarrier = (mainVis.right + ob.left) * 0.5f
                val safeLeft = if (desiredLeft < mainRect.right) {
                    max(midpointBarrier, mainRect.right)
                } else {
                    desiredLeft
                }
                RectDp(
                    left = safeLeft,
                    top = ob.centerY - targetH * 0.5f,
                    width = targetW,
                    height = targetH,
                )
            }

        return HitEnvelopes(
            mainPillRect = mainRect,
            orbRects = orbRects,
        )
    }

    /**
     * Hit-tests `(xDp, yDp)` (relative to the Dynamic Island's fixed top-center `(0, 0)` origin)
     * independently against each detached orb and the primary attached pill.
     */
    fun hitTest(
        xDp: Float,
        yDp: Float,
        frame: IslandHullFrame,
    ): IslandHitTarget {
        val envelopes = computeHitEnvelopes(frame)
        envelopes.orbRects.forEachIndexed { idx, rect ->
            if (rect.contains(xDp, yDp)) {
                return IslandHitTarget.DetachedOrb(idx)
            }
        }
        if (envelopes.mainPillRect.contains(xDp, yDp)) {
            return IslandHitTarget.PrimaryPill
        }
        return IslandHitTarget.Outside
    }

    /**
     * Full-Screen Video / Game Pass-Through Rule:
     * When [GestureConfig.fullScreenMode] is enabled and the island is Idle, touches over the
     * aperture pass straight through to the underlying viewport to prevent idle touch-stealing.
     */
    fun shouldPassThroughIdleTouch(
        snapshot: ArbitrationSnapshot,
        config: GestureConfig,
    ): Boolean = config.fullScreenMode && resolveContentMode(snapshot) == IslandContentMode.Idle

    /**
     * Top-Bezel Notification Shade Conflict Arbiter:
     * Downward vertical drags initiated in the top bezel strip above/along the upper edge of
     * the pill yield immediately to the Notification Shade instead of triggering an idle bounce.
     */
    fun isTopBezelPullDown(
        startScreenYDp: Float,
        dxDp: Float,
        dyDp: Float,
        topBezelZoneHeightDp: Float,
        touchSlopDp: Float = 10f,
    ): Boolean = startScreenYDp < topBezelZoneHeightDp &&
        dyDp > touchSlopDp &&
        dyDp > abs(dxDp) * 1.4f

    /**
     * Classifies a lateral gesture relative to island center (`x = 0`) into [HorizontalSwipeDirection.Inward]
     * (toward center) or [HorizontalSwipeDirection.Outward] (away from center), or `null` if the
     * gesture does not meet lateral dominance and distance/velocity thresholds.
     */
    fun classifyHorizontalSwipe(
        startXDp: Float,
        dxDp: Float,
        dyDp: Float,
        vxDpPerSec: Float,
        config: GestureConfig = GestureConfig(),
    ): HorizontalSwipeDirection? {
        if (abs(dxDp) <= config.touchSlopDp) return null
        if (abs(dxDp) <= abs(dyDp) * 1.25f) return null
        val meetsThreshold = abs(dxDp) > config.horizontalSwipeDistanceDp ||
            abs(vxDpPerSec) > config.horizontalSwipeVelocityDpPerSec
        if (!meetsThreshold) return null

        return when {
            startXDp > 8f -> if (dxDp < 0f) HorizontalSwipeDirection.Inward else HorizontalSwipeDirection.Outward
            startXDp < -8f -> if (dxDp > 0f) HorizontalSwipeDirection.Inward else HorizontalSwipeDirection.Outward
            else -> if (dxDp < 0f) HorizontalSwipeDirection.Inward else HorizontalSwipeDirection.Outward
        }
    }

    /**
     * Soft asymptotic rubber-band curve: `offset = rawOffset / (1 + |rawOffset| / dimension)`.
     */
    fun rubberBand(
        rawOffset: Float,
        dimension: Float = 120f,
    ): Float = rawOffset / (1f + abs(rawOffset) / dimension)

    /**
     * Computes live height compression (upward drag) or rubber-band stretch (downward drag)
     * while tracking a pointer vertically across an Expanded Dynamic Island card.
     */
    fun computeExpandedVerticalDragVisual(
        rawDyDp: Float,
        expandedHeightDp: Float,
    ): ExpandedDragVisual {
        return if (rawDyDp < 0f) {
            val maxCompress = (expandedHeightDp - IslandMetrics.COMPACT_HEIGHT_DP).coerceAtLeast(0f)
            val compress = (-rawDyDp).coerceAtMost(maxCompress)
            val excessUp = ((-rawDyDp) - maxCompress).coerceAtLeast(0f)
            val subtleUpOffset = if (excessUp > 0f) -rubberBand(excessUp, 120f) * 0.25f else 0f
            ExpandedDragVisual(
                deltaHeightDp = -compress,
                offsetYDp = subtleUpOffset,
            )
        } else {
            val damped = rubberBand(rawDyDp, 120f)
            ExpandedDragVisual(
                deltaHeightDp = damped * 0.65f,
                offsetYDp = damped * 0.35f,
            )
        }
    }

    /**
     * Evaluates whether releasing a vertical drag on an Expanded card should collapse the card
     * based on upward displacement (`> 36 dp`) or upward fling velocity (`< -450 dp/s`).
     */
    fun shouldCollapseExpandedOnRelease(
        rawDyDp: Float,
        vyDpPerSec: Float,
        config: GestureConfig = GestureConfig(),
    ): Boolean = (-rawDyDp) > config.expandedCollapseDistanceDp ||
        vyDpPerSec < config.expandedCollapseVelocityDpPerSec

    /**
     * Classifies a completed stationary tap or Haptic Touch hold against [target] and [snapshot],
     * honoring [GestureConfig.polarity], [GestureConfig.hapticTouchSpeed], and [GestureConfig.fullScreenMode].
     */
    fun classifyTapOrHold(
        target: IslandHitTarget,
        snapshot: ArbitrationSnapshot,
        holdDurationMs: Long,
        config: GestureConfig = GestureConfig(),
    ): GestureAction {
        val mode = resolveContentMode(snapshot)
        val isLongPress = holdDurationMs >= config.hapticTouchSpeed.holdDurationMs

        if (mode == IslandContentMode.Idle) {
            if (config.fullScreenMode) return GestureAction.PassThrough
            return if (target == IslandHitTarget.PrimaryPill && !isLongPress) {
                GestureAction.IdleBounceAndScrollToTop
            } else {
                GestureAction.None
            }
        }

        if (mode == IslandContentMode.Alert) {
            return if (target == IslandHitTarget.PrimaryPill && !isLongPress) {
                GestureAction.DismissTier1Alert
            } else {
                GestureAction.None
            }
        }

        if (mode == IslandContentMode.Expanded) {
            val expanded = snapshot.expandedSlot ?: return GestureAction.None
            return when (target) {
                IslandHitTarget.Outside -> GestureAction.CollapseExpanded
                IslandHitTarget.PrimaryPill -> {
                    if (!isLongPress) {
                        GestureAction.LaunchDeepLink(
                            activityId = expanded.activityId,
                            uri = expanded.record.staticAttributes.deepLinkUri,
                            slotIndex = 0,
                        )
                    } else {
                        GestureAction.None
                    }
                }

                is IslandHitTarget.DetachedOrb -> GestureAction.CollapseExpanded
            }
        }

        // Compact or MinimalSplit: independently target PrimaryPill (slot 0) vs DetachedOrb (slot 1+)
        val (slot, slotIndex) = when (target) {
            IslandHitTarget.PrimaryPill -> snapshot.primarySlot to 0
            is IslandHitTarget.DetachedOrb -> snapshot.detachedOrbSlots.getOrNull(target.orbIndex) to (target.orbIndex + 1)
            IslandHitTarget.Outside -> null to -1
        }
        if (slot == null) return GestureAction.None

        return when (config.polarity) {
            GesturePolarity.AppleDefault -> {
                if (isLongPress) {
                    GestureAction.ExpandSlot(slot.activityId, slotIndex)
                } else {
                    GestureAction.LaunchDeepLink(
                        activityId = slot.activityId,
                        uri = slot.record.staticAttributes.deepLinkUri,
                        slotIndex = slotIndex,
                    )
                }
            }

            GesturePolarity.TapToExpand -> {
                if (isLongPress) {
                    GestureAction.LaunchDeepLink(
                        activityId = slot.activityId,
                        uri = slot.record.staticAttributes.deepLinkUri,
                        slotIndex = slotIndex,
                    )
                } else {
                    GestureAction.ExpandSlot(slot.activityId, slotIndex)
                }
            }
        }
    }

    private fun RectDp.contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom
}
