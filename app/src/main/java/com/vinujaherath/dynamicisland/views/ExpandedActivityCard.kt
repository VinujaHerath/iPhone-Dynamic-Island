package com.vinujaherath.dynamicisland.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.ActivityIntentCommand
import com.vinujaherath.dynamicisland.engine.DeliveryStage
import com.vinujaherath.dynamicisland.engine.DismissalPolicy
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.ResolvedActivitySlot
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.engine.ZeroPollingClock
import com.vinujaherath.dynamicisland.geometry.ContinuousRoundedRectShape
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.RectDp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Natural expanded card heights per Live Activity domain within Apple's `84..160 dp` HIG envelope.
 */
object ExpandedDomainHeights {
    const val TIMER_DP: Float = 108f
    const val CALL_DP: Float = 116f
    const val DELIVERY_DP: Float = 136f
    const val MEDIA_DP: Float = 156f

    fun heightFor(payload: StaticPayload): Float = when (payload) {
        is StaticPayload.Timer -> TIMER_DP
        is StaticPayload.Call -> CALL_DP
        is StaticPayload.Delivery -> DELIVERY_DP
        is StaticPayload.Media -> MEDIA_DP
    }.coerceIn(IslandMetrics.EXPANDED_MIN_HEIGHT_DP, IslandMetrics.EXPANDED_MAX_HEIGHT_DP)

    fun heightFor(slot: ResolvedActivitySlot): Float =
        heightFor(slot.record.staticAttributes.payload)
}

/**
 * Sensor-aware geometric inputs for the 4-region Expanded layout solver (all coordinates
 * relative to the expanded card's own top-left `(0, 0)`).
 */
@Immutable
data class ExpandedLayoutMetrics(
    val cardWidthDp: Float,
    val cardHeightDp: Float,
    val outerRadiusDp: Float,
    val scale: Float = 1f,
    val cameraDeadZoneLeftDp: Float,
    val cameraDeadZoneRightDp: Float,
    val cameraDeadZoneBottomDp: Float,
    val outerHorizontalPaddingDp: Float = 20f,
    val topHuggingPaddingDp: Float = 14f,
    val bottomPaddingDp: Float = 14f,
    val sensorClearanceDp: Float = 6f,
    val regionGapDp: Float = 8f,
) {
    companion object {
        fun fromMainSlot(
            slotGeometry: MainSlotGeometry,
            outerHorizontalPaddingDp: Float = 20f,
            topHuggingPaddingDp: Float = 14f,
            bottomPaddingDp: Float = 14f,
        ): ExpandedLayoutMetrics {
            val b = slotGeometry.bounds
            val cam = slotGeometry.cameraDeadZone
            return ExpandedLayoutMetrics(
                cardWidthDp = b.width,
                cardHeightDp = b.height,
                outerRadiusDp = slotGeometry.cornerRadiusDp,
                scale = slotGeometry.scale,
                cameraDeadZoneLeftDp = cam.left - b.left,
                cameraDeadZoneRightDp = cam.right - b.left,
                cameraDeadZoneBottomDp = cam.bottom - b.top,
                outerHorizontalPaddingDp = outerHorizontalPaddingDp,
                topHuggingPaddingDp = topHuggingPaddingDp,
                bottomPaddingDp = bottomPaddingDp,
            )
        }
    }
}

/**
 * Pure, deterministic placement plan produced by [ExpandedLayoutMath.computePlan]
 * and executed directly by [ExpandedSensorHuggingLayout].
 */
@Immutable
data class ExpandedPlacementPlan(
    val leadingRect: RectDp,
    val trailingRect: RectDp,
    val centerRect: RectDp,
    val bottomRect: RectDp,
    val leadingDroppedBelowSensor: Boolean,
    val trailingDroppedBelowSensor: Boolean,
    val innerCornerRadiusDp: Float,
)

/**
 * Pure Kotlin 4-region sensor-hugging placement solver modeled after SwiftUI's
 * `DynamicIslandExpandedRegion` (`.leading`, `.trailing`, `.center`, `.bottom`).
 *
 * Guarantees:
 * - Zero overlap with the physical `126 × 37 dp` camera dead-zone.
 * - Leading & trailing wrap snugly at `topHuggingPaddingDp` (~14 dp) beside the sensor band
 *   (no wasted "forehead"), dropping cleanly beneath `cameraDeadZoneBottomDp` whenever
 *   `belowIfTooWide` is enabled and desired width exceeds the flanking width.
 * - Concentric inner corner radius computed strictly via [IslandMetrics.concentricRadius].
 */
object ExpandedLayoutMath {

    fun computePlan(
        metrics: ExpandedLayoutMetrics,
        leadingDesiredWidthDp: Float,
        leadingHeightDp: Float,
        leadingBelowIfTooWide: Boolean = false,
        leadingPriority: Int = 0,
        trailingDesiredWidthDp: Float,
        trailingHeightDp: Float,
        trailingBelowIfTooWide: Boolean = false,
        trailingPriority: Int = 0,
        centerDesiredWidthDp: Float = 0f,
        centerHeightDp: Float = 0f,
        bottomHeightDp: Float = 0f,
    ): ExpandedPlacementPlan {
        val s = metrics.scale.coerceAtLeast(0.25f)
        val padX = metrics.outerHorizontalPaddingDp * s
        val topY = metrics.topHuggingPaddingDp * s
        val bottomPad = metrics.bottomPaddingDp * s
        val clearance = metrics.sensorClearanceDp * s
        val gap = metrics.regionGapDp * s

        val fullInnerW = (metrics.cardWidthDp - 2f * padX).coerceAtLeast(0f)
        val flankLeftMax = (metrics.cameraDeadZoneLeftDp - padX - clearance).coerceAtLeast(0f)
        val flankRightMax = (metrics.cardWidthDp - padX - metrics.cameraDeadZoneRightDp - clearance).coerceAtLeast(0f)

        val leadingDropped = leadingBelowIfTooWide && leadingDesiredWidthDp > flankLeftMax
        val trailingDropped = trailingBelowIfTooWide && trailingDesiredWidthDp > flankRightMax
        val belowSensorY = max(metrics.cameraDeadZoneBottomDp + clearance, topY)

        val leadingRect: RectDp
        val trailingRect: RectDp

        when {
            leadingDropped && trailingDropped -> {
                val availW = (fullInnerW - gap).coerceAtLeast(0f)
                val (leadW, trailW) = allocateSharedRowWidths(
                    availW = availW,
                    leadDesired = leadingDesiredWidthDp,
                    leadPriority = leadingPriority,
                    trailDesired = trailingDesiredWidthDp,
                    trailPriority = trailingPriority,
                )
                leadingRect = RectDp(
                    left = padX,
                    top = belowSensorY,
                    width = leadW,
                    height = leadingHeightDp.coerceAtLeast(0f),
                )
                trailingRect = RectDp(
                    left = metrics.cardWidthDp - padX - trailW,
                    top = belowSensorY,
                    width = trailW,
                    height = trailingHeightDp.coerceAtLeast(0f),
                )
            }

            leadingDropped -> {
                val trailW = min(trailingDesiredWidthDp.coerceAtLeast(0f), flankRightMax)
                trailingRect = RectDp(
                    left = metrics.cardWidthDp - padX - trailW,
                    top = topY,
                    width = trailW,
                    height = trailingHeightDp.coerceAtLeast(0f),
                )
                val leadW = min(leadingDesiredWidthDp.coerceAtLeast(0f), fullInnerW)
                leadingRect = RectDp(
                    left = padX,
                    top = belowSensorY,
                    width = leadW,
                    height = leadingHeightDp.coerceAtLeast(0f),
                )
            }

            trailingDropped -> {
                val leadW = min(leadingDesiredWidthDp.coerceAtLeast(0f), flankLeftMax)
                leadingRect = RectDp(
                    left = padX,
                    top = topY,
                    width = leadW,
                    height = leadingHeightDp.coerceAtLeast(0f),
                )
                val trailW = min(trailingDesiredWidthDp.coerceAtLeast(0f), fullInnerW)
                trailingRect = RectDp(
                    left = metrics.cardWidthDp - padX - trailW,
                    top = belowSensorY,
                    width = trailW,
                    height = trailingHeightDp.coerceAtLeast(0f),
                )
            }

            else -> {
                val leadW = min(leadingDesiredWidthDp.coerceAtLeast(0f), flankLeftMax)
                val trailW = min(trailingDesiredWidthDp.coerceAtLeast(0f), flankRightMax)
                leadingRect = RectDp(
                    left = padX,
                    top = topY,
                    width = leadW,
                    height = leadingHeightDp.coerceAtLeast(0f),
                )
                trailingRect = RectDp(
                    left = metrics.cardWidthDp - padX - trailW,
                    top = topY,
                    width = trailW,
                    height = trailingHeightDp.coerceAtLeast(0f),
                )
            }
        }

        // Center region: positioned directly below the sensor band (or below any dropped header row),
        // respecting tall flanking regions (such as 52 dp concentric Media artwork) to avoid overlap.
        val centerRect = if (centerHeightDp <= 0.1f) {
            RectDp(left = metrics.cardWidthDp * 0.5f, top = belowSensorY, width = 0f, height = 0f)
        } else {
            val centerY = when {
                leadingDropped && trailingDropped -> max(leadingRect.bottom, trailingRect.bottom) + gap
                leadingDropped -> leadingRect.bottom + gap
                trailingDropped -> trailingRect.bottom + gap
                else -> belowSensorY
            }
            val centerMinLeft = if (!leadingDropped && leadingRect.bottom > centerY) {
                leadingRect.right + gap
            } else {
                padX
            }
            val centerMaxRight = if (!trailingDropped && trailingRect.bottom > centerY) {
                trailingRect.left - gap
            } else {
                metrics.cardWidthDp - padX
            }
            val availCenterW = (centerMaxRight - centerMinLeft).coerceAtLeast(0f)
            val resolvedCenterW = if (centerDesiredWidthDp <= 0f) {
                availCenterW
            } else {
                min(centerDesiredWidthDp, availCenterW)
            }
            RectDp(
                left = centerMinLeft,
                top = centerY,
                width = resolvedCenterW,
                height = centerHeightDp,
            )
        }

        // Bottom region: full inner width, anchored cleanly above bottomPad without overlapping above rows
        val contentFloor = max(
            max(leadingRect.bottom, trailingRect.bottom),
            centerRect.bottom,
        )
        val bottomRect = if (bottomHeightDp <= 0.1f) {
            RectDp(left = padX, top = metrics.cardHeightDp - bottomPad, width = fullInnerW, height = 0f)
        } else {
            val idealY = metrics.cardHeightDp - bottomPad - bottomHeightDp
            val safeY = max(idealY, contentFloor + gap * 0.5f).coerceAtMost(
                (metrics.cardHeightDp - bottomHeightDp).coerceAtLeast(0f),
            )
            RectDp(
                left = padX,
                top = safeY,
                width = fullInnerW,
                height = bottomHeightDp,
            )
        }

        val innerRadius = IslandMetrics.concentricRadius(metrics.outerRadiusDp, padX)

        return ExpandedPlacementPlan(
            leadingRect = leadingRect,
            trailingRect = trailingRect,
            centerRect = centerRect,
            bottomRect = bottomRect,
            leadingDroppedBelowSensor = leadingDropped,
            trailingDroppedBelowSensor = trailingDropped,
            innerCornerRadiusDp = innerRadius,
        )
    }

    private fun allocateSharedRowWidths(
        availW: Float,
        leadDesired: Float,
        leadPriority: Int,
        trailDesired: Float,
        trailPriority: Int,
    ): Pair<Float, Float> {
        val ld = leadDesired.coerceAtLeast(0f)
        val td = trailDesired.coerceAtLeast(0f)
        return when {
            leadPriority > trailPriority -> {
                val minOther = min(td, availW * 0.44f)
                val lw = ld.coerceAtMost((availW - minOther).coerceAtLeast(0f))
                lw to (availW - lw).coerceAtLeast(0f)
            }

            trailPriority > leadPriority -> {
                val minOther = min(ld, availW * 0.44f)
                val tw = td.coerceAtMost((availW - minOther).coerceAtLeast(0f))
                (availW - tw).coerceAtLeast(0f) to tw
            }

            else -> {
                val half = availW * 0.5f
                half to half
            }
        }
    }
}

/**
 * Custom Compose 4-region sensor-hugging [Layout] executing [ExpandedLayoutMath.computePlan].
 */
@Composable
fun ExpandedSensorHuggingLayout(
    slotGeometry: MainSlotGeometry,
    modifier: Modifier = Modifier,
    outerHorizontalPaddingDp: Float = 20f,
    topHuggingPaddingDp: Float = 14f,
    bottomPaddingDp: Float = 14f,
    leadingBelowIfTooWide: Boolean = false,
    leadingPriority: Int = 0,
    trailingBelowIfTooWide: Boolean = false,
    trailingPriority: Int = 0,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    center: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
) {
    val metrics = ExpandedLayoutMetrics.fromMainSlot(
        slotGeometry = slotGeometry,
        outerHorizontalPaddingDp = outerHorizontalPaddingDp,
        topHuggingPaddingDp = topHuggingPaddingDp,
        bottomPaddingDp = bottomPaddingDp,
    )

    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            Box { leading() }
            Box { trailing() }
            Box { center() }
            Box { bottom() }
        },
    ) { measurables, constraints ->
        val cardW = constraints.maxWidth
        val cardH = constraints.maxHeight
        val pxToDp = { px: Int -> px.toDp().value }
        val dpToPxInt = { dpVal: Float -> dpVal.dp.toPx().roundToInt().coerceAtLeast(0) }

        val looseConstraints = Constraints(
            minWidth = 0,
            maxWidth = cardW,
            minHeight = 0,
            maxHeight = cardH,
        )

        // Probe natural intrinsic sizes so belowIfTooWide & row heights resolve accurately
        val leadProbeW = pxToDp(measurables[0].maxIntrinsicWidth(cardH))
        val leadProbeH = pxToDp(measurables[0].minIntrinsicHeight(dpToPxInt(leadProbeW.coerceAtLeast(1f))))
        val trailProbeW = pxToDp(measurables[1].maxIntrinsicWidth(cardH))
        val trailProbeH = pxToDp(measurables[1].minIntrinsicHeight(dpToPxInt(trailProbeW.coerceAtLeast(1f))))
        val centerProbeW = pxToDp(measurables[2].maxIntrinsicWidth(cardH))
        val centerProbeH = pxToDp(measurables[2].minIntrinsicHeight(cardW))
        val bottomProbeH = pxToDp(measurables[3].minIntrinsicHeight(cardW))

        val plan = ExpandedLayoutMath.computePlan(
            metrics = metrics.copy(
                cardWidthDp = pxToDp(cardW),
                cardHeightDp = pxToDp(cardH),
            ),
            leadingDesiredWidthDp = leadProbeW,
            leadingHeightDp = leadProbeH,
            leadingBelowIfTooWide = leadingBelowIfTooWide,
            leadingPriority = leadingPriority,
            trailingDesiredWidthDp = trailProbeW,
            trailingHeightDp = trailProbeH,
            trailingBelowIfTooWide = trailingBelowIfTooWide,
            trailingPriority = trailingPriority,
            centerDesiredWidthDp = centerProbeW,
            centerHeightDp = centerProbeH,
            bottomHeightDp = bottomProbeH,
        )

        val leadPlaceable = measurables[0].measure(
            looseConstraints.copy(
                maxWidth = dpToPxInt(plan.leadingRect.width),
                maxHeight = (cardH - dpToPxInt(plan.leadingRect.top)).coerceAtLeast(0),
            ),
        )
        val trailPlaceable = measurables[1].measure(
            looseConstraints.copy(
                maxWidth = dpToPxInt(plan.trailingRect.width),
                maxHeight = (cardH - dpToPxInt(plan.trailingRect.top)).coerceAtLeast(0),
            ),
        )
        val centerPlaceable = measurables[2].measure(
            looseConstraints.copy(
                maxWidth = dpToPxInt(plan.centerRect.width),
                maxHeight = (cardH - dpToPxInt(plan.centerRect.top)).coerceAtLeast(0),
            ),
        )
        val bottomPlaceable = measurables[3].measure(
            looseConstraints.copy(
                minWidth = dpToPxInt(plan.bottomRect.width),
                maxWidth = dpToPxInt(plan.bottomRect.width),
                maxHeight = (cardH - dpToPxInt(plan.bottomRect.top)).coerceAtLeast(0),
            ),
        )

        layout(cardW, cardH) {
            leadPlaceable.placeRelative(
                x = dpToPxInt(plan.leadingRect.left),
                y = dpToPxInt(plan.leadingRect.top),
            )
            // Right-align trailing placeable cleanly inside its resolved bounding box
            val trailRightX = dpToPxInt(plan.trailingRect.right) - trailPlaceable.width
            trailPlaceable.placeRelative(
                x = trailRightX.coerceAtLeast(dpToPxInt(plan.trailingRect.left)),
                y = dpToPxInt(plan.trailingRect.top),
            )
            if (centerPlaceable.width > 0 && centerPlaceable.height > 0) {
                centerPlaceable.placeRelative(
                    x = dpToPxInt(plan.centerRect.left),
                    y = dpToPxInt(plan.centerRect.top),
                )
            }
            if (bottomPlaceable.height > 0) {
                val bottomY = (cardH - dpToPxInt(metrics.bottomPaddingDp * metrics.scale) - bottomPlaceable.height)
                    .coerceAtLeast(dpToPxInt(plan.bottomRect.top))
                    .coerceAtMost((cardH - bottomPlaceable.height).coerceAtLeast(0))
                bottomPlaceable.placeRelative(
                    x = dpToPxInt(plan.bottomRect.left),
                    y = bottomY,
                )
            }
        }
    }
}

/**
 * Domain router rendering the appropriate 4-region sensor-hugging Expanded card with
 * strict concentric geometry and idempotent [ActivityIntentCommand] buttons.
 */
@Composable
fun ExpandedActivityCard(
    slot: ResolvedActivitySlot,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    reducedMotion: Boolean,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sp = slot.record.staticAttributes.payload
    val dp = slot.record.contentState.payload

    when {
        sp is StaticPayload.Media && dp is DynamicPayload.Media -> {
            ExpandedMediaCard(
                slot = slot,
                staticPayload = sp,
                dynamicPayload = dp,
                slotGeometry = slotGeometry,
                clockNowMs = clockNowMs,
                reducedMotion = reducedMotion,
                onCommand = onCommand,
                modifier = modifier,
            )
        }

        sp is StaticPayload.Timer && dp is DynamicPayload.Timer -> {
            ExpandedTimerCard(
                slot = slot,
                staticPayload = sp,
                dynamicPayload = dp,
                slotGeometry = slotGeometry,
                clockNowMs = clockNowMs,
                onCommand = onCommand,
                modifier = modifier,
            )
        }

        sp is StaticPayload.Delivery && dp is DynamicPayload.Delivery -> {
            ExpandedDeliveryCard(
                slot = slot,
                staticPayload = sp,
                dynamicPayload = dp,
                slotGeometry = slotGeometry,
                onCommand = onCommand,
                modifier = modifier,
            )
        }

        sp is StaticPayload.Call && dp is DynamicPayload.Call -> {
            ExpandedCallCard(
                slot = slot,
                staticPayload = sp,
                dynamicPayload = dp,
                slotGeometry = slotGeometry,
                clockNowMs = clockNowMs,
                onCommand = onCommand,
                modifier = modifier,
            )
        }
    }
}

// =============================================================================
// 1. Expanded Media Card (~156 dp)
// =============================================================================

@Composable
private fun ExpandedMediaCard(
    slot: ResolvedActivitySlot,
    staticPayload: StaticPayload.Media,
    dynamicPayload: DynamicPayload.Media,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    reducedMotion: Boolean,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val accent = if (slot.isStale) StaleMuted else Color(staticPayload.accentColorArgb)
    val outerPad = 20f
    val artCornerDp = IslandMetrics.concentricRadius(
        outerRadius = IslandMetrics.EXPANDED_OUTER_RADIUS_DP,
        margin = outerPad + 8f,
    ) // 16 dp concentric squircle for 52 dp artwork inset inside 44 dp hull

    var skipVisualFeedback by remember { mutableIntStateOf(0) }

    val interval = slot.record.contentState.timerInterval
    val elapsedMs: Long
    val totalMs: Long
    val progress: Float
    if (interval != null && interval.endEpochMs != null) {
        val snap = ZeroPollingClock.computeSnapshot(interval, clockNowMs)
        elapsedMs = snap.displayMillis
        totalMs = (interval.endEpochMs - interval.startEpochMs).coerceAtLeast(1_000L)
        progress = snap.progress ?: 0f
    } else {
        elapsedMs = dynamicPayload.elapsedMs.coerceAtLeast(0L)
        totalMs = dynamicPayload.durationMs.coerceAtLeast(1_000L)
        progress = (elapsedMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    }
    val remainingMs = (totalMs - elapsedMs).coerceAtLeast(0L)

    ExpandedSensorHuggingLayout(
        slotGeometry = slotGeometry,
        outerHorizontalPaddingDp = outerPad,
        topHuggingPaddingDp = 16f,
        bottomPaddingDp = 12f,
        leadingBelowIfTooWide = false,
        trailingBelowIfTooWide = false,
        modifier = modifier,
        leading = {
            // Spatial continuity: Artwork stays on the leading side (same as Compact)
            AlbumArtworkTile(
                accentColor = accent,
                size = (52f * s).dp,
                cornerRadius = (artCornerDp * s).dp,
                isPlaying = dynamicPayload.isPlaying && !slot.isStale,
            )
        },
        trailing = {
            // Spatial continuity: Waveform stays on the trailing side (same as Compact)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((6f * s).dp),
                modifier = Modifier.padding(top = (4f * s).dp),
            ) {
                AudioEqualizerCanvas(
                    barCount = 5,
                    accentColor = accent,
                    isPlaying = dynamicPayload.isPlaying && !slot.isStale,
                    reducedMotion = reducedMotion,
                    modifier = Modifier.size(width = (24f * s).dp, height = (18f * s).dp),
                )
            }
        },
        center = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy((1f * s).dp),
            ) {
                Text(
                    text = if (slot.isStale) "Updating…" else staticPayload.title,
                    color = if (slot.isStale) StaleMuted else Color.White,
                    fontSize = (14.5f * s).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val artistLine = if (skipVisualFeedback != 0) {
                    "${staticPayload.artist} • ${if (skipVisualFeedback > 0) "Next" else "Prev"}"
                } else {
                    staticPayload.artist
                }
                Text(
                    text = artistLine,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = (12f * s).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        bottom = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy((6f * s).dp),
            ) {
                // Tabular timestamps + concentric progress capsule
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((8f * s).dp),
                ) {
                    Text(
                        text = if (slot.isStale) "—" else ZeroPollingClock.formatSeconds(elapsedMs / 1_000L),
                        style = tabularMetricStyle(Color.White.copy(alpha = 0.56f), 10.5f * s, FontWeight.Medium),
                    )
                    val trackCorner = IslandMetrics.concentricRadius(
                        IslandMetrics.EXPANDED_OUTER_RADIUS_DP,
                        20f,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height((5f * s).dp)
                            .clip(ContinuousRoundedRectShape((trackCorner * s).dp))
                            .background(Color.White.copy(alpha = 0.18f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (slot.isStale) 0f else progress)
                                .height((5f * s).dp)
                                .clip(ContinuousRoundedRectShape((trackCorner * s).dp))
                                .background(if (dynamicPayload.isPlaying) Color.White else Color.White.copy(alpha = 0.55f)),
                        )
                    }
                    Text(
                        text = if (slot.isStale) "—" else "-${ZeroPollingClock.formatSeconds(remainingMs / 1_000L)}",
                        style = tabularMetricStyle(Color.White.copy(alpha = 0.56f), 10.5f * s, FontWeight.Medium),
                    )
                }

                // Interactive media transport controls (>= 44 dp hit envelopes)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TransportIconButton(
                        sizeDp = 44f * s,
                        onClick = { skipVisualFeedback = -1 },
                    ) {
                        SkipTrackGlyph(isForward = false, color = Color.White.copy(alpha = 0.88f))
                    }

                    TransportIconButton(
                        sizeDp = 44f * s,
                        onClick = {
                            skipVisualFeedback = 0
                            onCommand(
                                ActivityIntentCommand.SetPlaybackState(
                                    activityId = slot.activityId,
                                    isPlaying = !dynamicPayload.isPlaying,
                                ),
                            )
                        },
                    ) {
                        PlayPauseGlyph(isPlaying = dynamicPayload.isPlaying, color = Color.White)
                    }

                    TransportIconButton(
                        sizeDp = 44f * s,
                        onClick = { skipVisualFeedback = 1 },
                    ) {
                        SkipTrackGlyph(isForward = true, color = Color.White.copy(alpha = 0.88f))
                    }
                }
            }
        },
    )
}

// =============================================================================
// 2. Expanded Timer Card (~108 dp)
// =============================================================================

@Composable
private fun ExpandedTimerCard(
    slot: ResolvedActivitySlot,
    staticPayload: StaticPayload.Timer,
    dynamicPayload: DynamicPayload.Timer,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val btnRadius = IslandMetrics.concentricRadius(IslandMetrics.EXPANDED_OUTER_RADIUS_DP, 20f) // 24 dp
    val timeText = if (slot.isStale) {
        "—"
    } else {
        slot.record.contentState.timerInterval?.let {
            ZeroPollingClock.computeSnapshot(it, clockNowMs).formattedText
        } ?: "00:00"
    }

    ExpandedSensorHuggingLayout(
        slotGeometry = slotGeometry,
        outerHorizontalPaddingDp = 18f,
        topHuggingPaddingDp = 14f,
        bottomPaddingDp = 14f,
        leadingBelowIfTooWide = true,
        trailingBelowIfTooWide = true,
        leadingPriority = 0,
        trailingPriority = 1,
        modifier = modifier,
        leading = {
            // Circular Pause/Resume + Dismiss x buttons (>= 44 dp touch targets, concentric 24 dp radius)
            Row(
                horizontalArrangement = Arrangement.spacedBy((10f * s).dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = (2f * s).dp),
            ) {
                ConcentricActionButton(
                    sizeDp = 46f * s,
                    cornerRadiusDp = btnRadius * s,
                    containerColor = TimerAmber.copy(alpha = if (dynamicPayload.isPaused) 0.34f else 0.24f),
                    onClick = {
                        onCommand(
                            ActivityIntentCommand.SetTimerPaused(
                                activityId = slot.activityId,
                                paused = !dynamicPayload.isPaused,
                            ),
                        )
                    },
                ) {
                    PlayPauseGlyph(
                        isPlaying = !dynamicPayload.isPaused,
                        color = TimerAmber,
                    )
                }

                ConcentricActionButton(
                    sizeDp = 46f * s,
                    cornerRadiusDp = btnRadius * s,
                    containerColor = Color.White.copy(alpha = 0.16f),
                    onClick = {
                        onCommand(
                            ActivityIntentCommand.EndActivity(
                                activityId = slot.activityId,
                                policy = DismissalPolicy.Immediate,
                            ),
                        )
                    },
                ) {
                    CloseCrossGlyph(color = Color.White.copy(alpha = 0.9f))
                }
            }
        },
        trailing = {
            // Spatial continuity: Countdown remains on the trailing side (same as Compact)
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (slot.isStale) {
                        "Updating…"
                    } else if (dynamicPayload.isPaused) {
                        "${staticPayload.label} • Paused"
                    } else {
                        staticPayload.label
                    },
                    color = if (slot.isStale) StaleMuted else TimerAmber.copy(alpha = 0.85f),
                    fontSize = (11.5f * s).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Text(
                    text = timeText,
                    style = tabularMetricStyle(
                        color = if (slot.isStale) StaleMuted else TimerAmber,
                        fontSizeSp = 33f * s,
                        fontWeight = FontWeight.Light,
                    ),
                    maxLines = 1,
                )
            }
        },
    )
}

// =============================================================================
// 3. Expanded Delivery Card (~136 dp)
// =============================================================================

@Composable
private fun ExpandedDeliveryCard(
    slot: ResolvedActivitySlot,
    staticPayload: StaticPayload.Delivery,
    dynamicPayload: DynamicPayload.Delivery,
    slotGeometry: MainSlotGeometry,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val accent = if (slot.isStale) StaleMuted else Color(staticPayload.accentColorArgb)
    val pillRadius = IslandMetrics.concentricRadius(IslandMetrics.EXPANDED_OUTER_RADIUS_DP, 16f) // 28 dp
    val alert = slot.record.contentState.alertConfig

    ExpandedSensorHuggingLayout(
        slotGeometry = slotGeometry,
        outerHorizontalPaddingDp = 18f,
        topHuggingPaddingDp = 12f,
        bottomPaddingDp = 12f,
        leadingBelowIfTooWide = false,
        trailingBelowIfTooWide = false,
        modifier = modifier,
        leading = {
            // Sensor-flanking top-left: brand glyph + merchant short name
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((6f * s).dp),
            ) {
                DeliveryBrandGlyph(accentColor = accent, size = (24f * s).dp)
                Text(
                    text = staticPayload.merchantName,
                    color = Color.White,
                    fontSize = (12f * s).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailing = {
            // Sensor-flanking top-right: live ETA pill or muted Updating… stale badge
            Box(
                modifier = Modifier
                    .clip(ContinuousRoundedRectShape((IslandMetrics.concentricRadius(44f, 20f) * s).dp))
                    .background(accent.copy(alpha = 0.20f))
                    .padding(horizontal = (9f * s).dp, vertical = (4f * s).dp),
            ) {
                Text(
                    text = if (slot.isStale) "Updating…" else "${dynamicPayload.etaMinutes} min",
                    style = tabularMetricStyle(
                        color = accent,
                        fontSizeSp = 11.5f * s,
                    ),
                    maxLines = 1,
                )
            }
        },
        center = {
            val headline = when {
                slot.isStale -> "Updating order status…"
                slot.isAlertExpanded && alert != null -> "${alert.title} • ${alert.body}"
                else -> "${dynamicPayload.statusText} • ${dynamicPayload.courierName.ifBlank { staticPayload.itemSummary }}"
            }
            Text(
                text = headline,
                color = if (slot.isStale) StaleMuted else Color.White.copy(alpha = 0.92f),
                fontSize = (13f * s).sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        bottom = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((12f * s).dp),
            ) {
                // Single-Canvas 4-stop horizontal progress timeline (Prep -> Picked Up -> On the Way -> Arriving)
                DeliveryTimelineCanvas(
                    stage = dynamicPayload.stage,
                    progress = dynamicPayload.progress,
                    accentColor = accent,
                    isStale = slot.isStale,
                    modifier = Modifier
                        .weight(1f)
                        .height((34f * s).dp),
                )

                val isDone = dynamicPayload.stage == DeliveryStage.Delivered
                Box(
                    modifier = Modifier
                        .height((34f * s).dp)
                        .clip(ContinuousRoundedRectShape((pillRadius * s).dp))
                        .background(accent.copy(alpha = 0.24f))
                        .clickable {
                            if (isDone) {
                                onCommand(
                                    ActivityIntentCommand.EndActivity(
                                        activityId = slot.activityId,
                                        policy = DismissalPolicy.Immediate,
                                    ),
                                )
                            } else {
                                onCommand(ActivityIntentCommand.AcknowledgeDeliveryUpdate(slot.activityId))
                            }
                        }
                        .padding(horizontal = (13f * s).dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isDone) "Done" else "Acknowledge",
                        color = if (slot.isStale) Color.White.copy(alpha = 0.72f) else accent,
                        fontSize = (11.5f * s).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        },
    )
}

@Composable
private fun DeliveryTimelineCanvas(
    stage: DeliveryStage,
    progress: Float,
    accentColor: Color,
    isStale: Boolean,
    modifier: Modifier = Modifier,
) {
    val activeStopIndex = when (stage) {
        DeliveryStage.Confirmed, DeliveryStage.Preparing -> 0
        DeliveryStage.PickedUp -> 1
        DeliveryStage.Arriving -> 2
        DeliveryStage.Delivered -> 3
    }
    val fraction = if (isStale) 0.15f else progress.coerceIn(0.1f, 1f)

    Canvas(modifier = modifier) {
        val stopCount = 4
        val pad = 8.dp.toPx()
        val cy = size.height * 0.5f
        val startX = pad
        val endX = (size.width - pad).coerceAtLeast(startX + 1f)
        val span = endX - startX
        val trackStroke = 3.2.dp.toPx()

        // Base track
        drawLine(
            color = Color.White.copy(alpha = 0.18f),
            start = Offset(startX, cy),
            end = Offset(endX, cy),
            strokeWidth = trackStroke,
            cap = StrokeCap.Round,
        )

        // Active filled segment
        drawLine(
            color = if (isStale) StaleMuted.copy(alpha = 0.45f) else accentColor,
            start = Offset(startX, cy),
            end = Offset(startX + span * fraction, cy),
            strokeWidth = trackStroke,
            cap = StrokeCap.Round,
        )

        // 4 stop markers
        for (i in 0 until stopCount) {
            val x = startX + span * (i.toFloat() / (stopCount - 1).toFloat())
            val reached = !isStale && i <= activeStopIndex
            val isCurrent = !isStale && i == activeStopIndex
            drawCircle(
                color = Color.Black,
                radius = if (isCurrent) 6.dp.toPx() else 4.2.dp.toPx(),
                center = Offset(x, cy),
            )
            drawCircle(
                color = if (reached) accentColor else Color.White.copy(alpha = 0.30f),
                radius = if (isCurrent) 4.4.dp.toPx() else 2.8.dp.toPx(),
                center = Offset(x, cy),
            )
        }
    }
}

// =============================================================================
// 4. Expanded Phone Call Card (~116 dp)
// =============================================================================

@Composable
private fun ExpandedCallCard(
    slot: ResolvedActivitySlot,
    staticPayload: StaticPayload.Call,
    dynamicPayload: DynamicPayload.Call,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val btnRadius = IslandMetrics.concentricRadius(IslandMetrics.EXPANDED_OUTER_RADIUS_DP, 20f) // 24 dp
    val durationText = slot.record.contentState.timerInterval?.let {
        ZeroPollingClock.computeSnapshot(it, clockNowMs).formattedText
    } ?: "00:00"

    ExpandedSensorHuggingLayout(
        slotGeometry = slotGeometry,
        outerHorizontalPaddingDp = 16f,
        topHuggingPaddingDp = 14f,
        bottomPaddingDp = 14f,
        leadingBelowIfTooWide = true,
        trailingBelowIfTooWide = true,
        leadingPriority = 1,
        trailingPriority = 0,
        modifier = modifier,
        leading = {
            // Spatial continuity: Caller avatar + identity stay on the leading side
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((10f * s).dp),
                modifier = Modifier.padding(top = (4f * s).dp),
            ) {
                Box(
                    modifier = Modifier
                        .size((44f * s).dp)
                        .clip(ContinuousRoundedRectShape((btnRadius * s).dp))
                        .background(CallGreen.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneHandsetGlyph(
                        tint = if (dynamicPayload.isMuted) TimerAmber else CallGreen,
                        size = (24f * s).dp,
                        showCircleBackdrop = false,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy((1f * s).dp)) {
                    Text(
                        text = staticPayload.callerName,
                        color = Color.White,
                        fontSize = (14.5f * s).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (dynamicPayload.isMuted) "$durationText • Muted" else "$durationText • ${staticPayload.callerHandle}",
                        style = tabularMetricStyle(
                            color = if (dynamicPayload.isMuted) TimerAmber else CallGreen,
                            fontSizeSp = 12f * s,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        trailing = {
            // 3 circular >= 44 dp interactive controls: Mute, Speaker, End Call
            Row(
                horizontalArrangement = Arrangement.spacedBy((8f * s).dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = (4f * s).dp),
            ) {
                ConcentricActionButton(
                    sizeDp = 44f * s,
                    cornerRadiusDp = btnRadius * s,
                    containerColor = if (dynamicPayload.isMuted) Color.White else Color.White.copy(alpha = 0.16f),
                    onClick = {
                        onCommand(
                            ActivityIntentCommand.SetCallMuted(
                                activityId = slot.activityId,
                                muted = !dynamicPayload.isMuted,
                            ),
                        )
                    },
                ) {
                    MicrophoneGlyph(
                        isMuted = dynamicPayload.isMuted,
                        color = if (dynamicPayload.isMuted) Color.Black else Color.White,
                    )
                }

                ConcentricActionButton(
                    sizeDp = 44f * s,
                    cornerRadiusDp = btnRadius * s,
                    containerColor = if (dynamicPayload.isSpeakerOn) Color.White else Color.White.copy(alpha = 0.16f),
                    onClick = {
                        onCommand(
                            ActivityIntentCommand.SetCallSpeaker(
                                activityId = slot.activityId,
                                speakerOn = !dynamicPayload.isSpeakerOn,
                            ),
                        )
                    },
                ) {
                    SpeakerGlyph(
                        isSpeakerOn = dynamicPayload.isSpeakerOn,
                        color = if (dynamicPayload.isSpeakerOn) Color.Black else Color.White,
                    )
                }

                ConcentricActionButton(
                    sizeDp = 44f * s,
                    cornerRadiusDp = btnRadius * s,
                    containerColor = AlertRed,
                    onClick = {
                        onCommand(ActivityIntentCommand.EndCall(slot.activityId))
                    },
                ) {
                    EndCallHangupGlyph(color = Color.White)
                }
            }
        },
    )
}

// =============================================================================
// Interactive Button & Minimal Vector Glyph Primitives
// =============================================================================

@Composable
private fun ConcentricActionButton(
    sizeDp: Float,
    cornerRadiusDp: Float,
    containerColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(ContinuousRoundedRectShape(cornerRadiusDp.dp))
            .background(containerColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun TransportIconButton(
    sizeDp: Float,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlayPauseGlyph(isPlaying: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        if (isPlaying) {
            val barW = w * 0.25f
            drawRoundRect(color, Offset(w * 0.18f, h * 0.14f), Size(barW, h * 0.72f), CornerRadius(barW * 0.35f))
            drawRoundRect(color, Offset(w * 0.57f, h * 0.14f), Size(barW, h * 0.72f), CornerRadius(barW * 0.35f))
        } else {
            val tri = Path().apply {
                moveTo(w * 0.24f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.50f)
                lineTo(w * 0.24f, h * 0.86f)
                close()
            }
            drawPath(tri, color)
        }
    }
}

@Composable
private fun SkipTrackGlyph(isForward: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        if (isForward) {
            val t1 = Path().apply {
                moveTo(w * 0.10f, h * 0.22f)
                lineTo(w * 0.52f, h * 0.50f)
                lineTo(w * 0.10f, h * 0.78f)
                close()
            }
            val t2 = Path().apply {
                moveTo(w * 0.50f, h * 0.22f)
                lineTo(w * 0.92f, h * 0.50f)
                lineTo(w * 0.50f, h * 0.78f)
                close()
            }
            drawPath(t1, color)
            drawPath(t2, color)
        } else {
            val t1 = Path().apply {
                moveTo(w * 0.90f, h * 0.22f)
                lineTo(w * 0.48f, h * 0.50f)
                lineTo(w * 0.90f, h * 0.78f)
                close()
            }
            val t2 = Path().apply {
                moveTo(w * 0.50f, h * 0.22f)
                lineTo(w * 0.08f, h * 0.50f)
                lineTo(w * 0.50f, h * 0.78f)
                close()
            }
            drawPath(t1, color)
            drawPath(t2, color)
        }
    }
}

@Composable
private fun CloseCrossGlyph(color: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val pad = size.width * 0.22f
        val stroke = 2.2.dp.toPx()
        drawLine(color, Offset(pad, pad), Offset(size.width - pad, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(pad, size.height - pad), stroke, StrokeCap.Round)
    }
}

@Composable
private fun MicrophoneGlyph(isMuted: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.6.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.35f, h * 0.12f),
            size = Size(w * 0.30f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.15f),
        )
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.28f),
            size = Size(w * 0.52f, h * 0.40f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(color, Offset(w * 0.50f, h * 0.68f), Offset(w * 0.50f, h * 0.86f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.34f, h * 0.86f), Offset(w * 0.66f, h * 0.86f), stroke, StrokeCap.Round)
        if (isMuted) {
            drawLine(color, Offset(w * 0.16f, h * 0.18f), Offset(w * 0.84f, h * 0.82f), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun SpeakerGlyph(isSpeakerOn: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val cone = Path().apply {
            moveTo(w * 0.14f, h * 0.38f)
            lineTo(w * 0.34f, h * 0.38f)
            lineTo(w * 0.56f, h * 0.18f)
            lineTo(w * 0.56f, h * 0.82f)
            lineTo(w * 0.34f, h * 0.62f)
            lineTo(w * 0.14f, h * 0.62f)
            close()
        }
        drawPath(cone, color)
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = color.copy(alpha = if (isSpeakerOn) 1f else 0.72f),
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(w * 0.48f, h * 0.30f),
            size = Size(w * 0.28f, h * 0.40f),
            style = stroke,
        )
        if (isSpeakerOn) {
            drawArc(
                color = color,
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(w * 0.54f, h * 0.18f),
                size = Size(w * 0.40f, h * 0.64f),
                style = stroke,
            )
        }
    }
}

@Composable
private fun EndCallHangupGlyph(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.58f)
            cubicTo(w * 0.28f, h * 0.38f, w * 0.72f, h * 0.38f, w * 0.86f, h * 0.58f)
            lineTo(w * 0.78f, h * 0.68f)
            lineTo(w * 0.66f, h * 0.60f)
            cubicTo(w * 0.56f, h * 0.53f, w * 0.44f, h * 0.53f, w * 0.34f, h * 0.60f)
            lineTo(w * 0.22f, h * 0.68f)
            close()
        }
        drawPath(path, color)
    }
}
