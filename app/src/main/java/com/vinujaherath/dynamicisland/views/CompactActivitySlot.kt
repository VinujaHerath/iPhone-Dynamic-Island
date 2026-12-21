package com.vinujaherath.dynamicisland.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.ResolvedActivitySlot
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.engine.ZeroPollingClock
import com.vinujaherath.dynamicisland.geometry.ContinuousRoundedRectShape
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal val TimerAmber = Color(0xFFFF9F0A)
internal val CallGreen = Color(0xFF30D158)
internal val DeliveryGreen = Color(0xFF34C759)
internal val AlertRed = Color(0xFFFF453A)
internal val StaleMuted = Color(0xFF8E8E93)

/**
 * Compact presentation (`230 × 37 dp` reference: `52 dp` leading wing + `126 dp` camera dead-zone
 * + `52 dp` trailing wing, zero horizontal padding against the camera band).
 *
 * Renders high-contrast OLED-native leading identity cues and trailing live metrics across
 * Media, Timer, Delivery, and Call domains with tabular numerals (`tnum`).
 */
@Composable
fun CompactActivitySlot(
    slot: ResolvedActivitySlot,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val leadingWidthDp = slotGeometry.leadingWing.width
    val trailingWidthDp = slotGeometry.trailingWing.width
    val capInset = (8f * s).dp

    CompactFlankLayout(
        leadingWidthDp = leadingWidthDp,
        trailingWidthDp = trailingWidthDp,
        modifier = modifier.fillMaxSize(),
        leading = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = capInset),
                contentAlignment = Alignment.CenterStart,
            ) {
                CompactLeadingContent(
                    slot = slot,
                    clockNowMs = clockNowMs,
                    scale = s,
                )
            }
        },
        trailing = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = capInset),
                contentAlignment = Alignment.CenterEnd,
            ) {
                CompactTrailingContent(
                    slot = slot,
                    clockNowMs = clockNowMs,
                    reducedMotion = reducedMotion,
                    scale = s,
                )
            }
        },
    )
}

/**
 * Exact 2-wing layout anchoring [leading] strictly inside `[0, leadingWidthDp]` and [trailing]
 * strictly inside `[width - trailingWidthDp, width]`, leaving the central `126 dp` camera band
 * completely clear with zero camera-adjacent padding.
 */
@Composable
internal fun CompactFlankLayout(
    leadingWidthDp: Float,
    trailingWidthDp: Float,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            leading()
            trailing()
        },
    ) { measurables, constraints ->
        val totalW = constraints.maxWidth
        val totalH = constraints.maxHeight
        val leadW = leadingWidthDp.dp.toPx().roundToInt().coerceIn(0, totalW)
        val trailW = trailingWidthDp.dp.toPx().roundToInt().coerceIn(0, (totalW - leadW).coerceAtLeast(0))

        val leadPlaceable = measurables[0].measure(Constraints.fixed(leadW, totalH))
        val trailPlaceable = measurables[1].measure(Constraints.fixed(trailW, totalH))

        layout(totalW, totalH) {
            leadPlaceable.placeRelative(0, 0)
            trailPlaceable.placeRelative(totalW - trailW, 0)
        }
    }
}

@Composable
internal fun CompactLeadingContent(
    slot: ResolvedActivitySlot,
    clockNowMs: Long,
    scale: Float,
) {
    val iconSize = (24f * scale).dp
    when (val sp = slot.record.staticAttributes.payload) {
        is StaticPayload.Media -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Media
            AlbumArtworkTile(
                accentColor = Color(sp.accentColorArgb),
                size = iconSize,
                cornerRadius = (6f * scale).dp,
                isPlaying = dp?.isPlaying == true,
            )
        }

        is StaticPayload.Timer -> {
            val interval = slot.record.contentState.timerInterval
            val snap = interval?.let { ZeroPollingClock.computeSnapshot(it, clockNowMs) }
            val remainingFrac = if (snap?.progress != null) (1f - snap.progress).coerceIn(0f, 1f) else 1f
            val tint = if (slot.isStale) StaleMuted else TimerAmber
            TimerBadgeGlyph(
                progress = remainingFrac,
                accentColor = tint,
                size = iconSize,
            )
        }

        is StaticPayload.Delivery -> {
            val tint = if (slot.isStale) StaleMuted else Color(sp.accentColorArgb)
            DeliveryBrandGlyph(
                accentColor = tint,
                size = iconSize,
            )
        }

        is StaticPayload.Call -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Call
            val tint = when {
                slot.isStale -> StaleMuted
                dp?.isMuted == true -> TimerAmber
                else -> CallGreen
            }
            PhoneHandsetGlyph(
                tint = tint,
                size = iconSize,
            )
        }
    }
}

@Composable
private fun CompactTrailingContent(
    slot: ResolvedActivitySlot,
    clockNowMs: Long,
    reducedMotion: Boolean,
    scale: Float,
) {
    val sp = slot.record.staticAttributes.payload
    val dp = slot.record.contentState.payload
    when {
        sp is StaticPayload.Media && dp is DynamicPayload.Media -> {
            AudioEqualizerCanvas(
                barCount = 5,
                accentColor = if (slot.isStale) StaleMuted else Color(sp.accentColorArgb),
                isPlaying = dp.isPlaying && !slot.isStale,
                reducedMotion = reducedMotion,
                modifier = Modifier.size(width = (22f * scale).dp, height = (16f * scale).dp),
            )
        }

        sp is StaticPayload.Timer && dp is DynamicPayload.Timer -> {
            val text = if (slot.isStale) {
                "—"
            } else {
                slot.record.contentState.timerInterval?.let {
                    ZeroPollingClock.computeSnapshot(it, clockNowMs).formattedText
                } ?: "00:00"
            }
            Text(
                text = text,
                style = tabularMetricStyle(
                    color = when {
                        slot.isStale -> StaleMuted
                        dp.isPaused -> TimerAmber.copy(alpha = 0.6f)
                        else -> TimerAmber
                    },
                    fontSizeSp = 12.5f * scale,
                ),
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }

        sp is StaticPayload.Delivery && dp is DynamicPayload.Delivery -> {
            val text = if (slot.isStale) "—" else "${dp.etaMinutes}m"
            Text(
                text = text,
                style = tabularMetricStyle(
                    color = if (slot.isStale) StaleMuted else Color(sp.accentColorArgb),
                    fontSizeSp = 13f * scale,
                ),
                maxLines = 1,
            )
        }

        sp is StaticPayload.Call && dp is DynamicPayload.Call -> {
            val text = if (slot.isStale) {
                "—"
            } else {
                slot.record.contentState.timerInterval?.let {
                    ZeroPollingClock.computeSnapshot(it, clockNowMs).formattedText
                } ?: if (dp.isMuted) "MUTE" else "LIVE"
            }
            Text(
                text = text,
                style = tabularMetricStyle(
                    color = when {
                        slot.isStale -> StaleMuted
                        dp.isMuted -> TimerAmber
                        else -> CallGreen
                    },
                    fontSizeSp = 12.5f * scale,
                ),
                maxLines = 1,
            )
        }
    }
}

// =============================================================================
// Shared OLED-Native Vector Primitives (Spatial Continuity across Compact / Minimal / Expanded)
// =============================================================================

internal fun tabularMetricStyle(
    color: Color,
    fontSizeSp: Float,
    fontWeight: FontWeight = FontWeight.SemiBold,
): TextStyle = TextStyle(
    color = color,
    fontSize = fontSizeSp.sp,
    fontWeight = fontWeight,
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum",
    letterSpacing = (-0.2).sp,
)

/**
 * Animated multi-bar audio equalizer drawn in a single [Canvas].
 *
 * Battery discipline: runs a vsync phase loop ONLY while [isPlaying] is `true` and
 * [reducedMotion] is `false`. When paused or under Reduced Motion, cancels the loop (0 Hz)
 * and renders calm flat/dimmed resting bars.
 */
@Composable
internal fun AudioEqualizerCanvas(
    barCount: Int,
    accentColor: Color,
    isPlaying: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying, reducedMotion) {
        if (!isPlaying || reducedMotion) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val dt = ((nowNanos - lastNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05).toFloat()
            lastNanos = nowNanos
            phase = (phase + dt * 5.8f) % (2f * PI.toFloat() * 10f)
        }
    }

    val staticProfile = remember(barCount) {
        FloatArray(barCount) { idx ->
            val mid = (barCount - 1) * 0.5f
            val dist = kotlin.math.abs(idx - mid) / maxOf(mid, 1f)
            0.55f - dist * 0.25f
        }
    }

    Canvas(modifier = modifier) {
        val gap = (size.width / (barCount * 2.2f)).coerceAtLeast(1.4.dp.toPx())
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(1.8.dp.toPx())
        val barColor = if (isPlaying) accentColor else accentColor.copy(alpha = 0.42f)

        for (i in 0 until barCount) {
            val amplitude = when {
                !isPlaying -> 0.22f
                reducedMotion -> staticProfile[i]
                else -> {
                    val f1 = sin(phase * (1.15f + i * 0.23f) + i * 1.4f)
                    val f2 = sin(phase * 0.72f + i * 2.6f)
                    (0.24f + 0.76f * ((f1 * 0.62f + f2 * 0.38f) * 0.5f + 0.5f)).coerceIn(0.18f, 1f)
                }
            }
            val barH = (size.height * amplitude).coerceAtLeast(barWidth)
            val x = i * (barWidth + gap)
            val y = (size.height - barH) * 0.5f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth * 0.5f),
            )
        }
    }
}

/**
 * Unboxed concentric album artwork badge with multi-stop gradient and crisp vector music note.
 */
@Composable
internal fun AlbumArtworkTile(
    accentColor: Color,
    size: Dp,
    cornerRadius: Dp,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val secondary = Color(
        red = (accentColor.red * 0.42f + 0.16f).coerceIn(0f, 1f),
        green = (accentColor.green * 0.35f + 0.12f).coerceIn(0f, 1f),
        blue = (accentColor.blue * 0.75f + 0.25f).coerceIn(0f, 1f),
        alpha = 1f,
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(ContinuousRoundedRectShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(accentColor, secondary),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize(0.54f)) {
            val w = this.size.width
            val h = this.size.height
            val alpha = if (isPlaying) 0.96f else 0.72f
            val noteColor = Color.White.copy(alpha = alpha)

            // Twin beamed eighth-note vector
            val stemStroke = Stroke(width = (w * 0.13f).coerceAtLeast(1.4f), cap = StrokeCap.Round)
            drawLine(noteColor, Offset(w * 0.32f, h * 0.72f), Offset(w * 0.32f, h * 0.22f), stemStroke.width, StrokeCap.Round)
            drawLine(noteColor, Offset(w * 0.76f, h * 0.64f), Offset(w * 0.76f, h * 0.14f), stemStroke.width, StrokeCap.Round)
            drawLine(noteColor, Offset(w * 0.32f, h * 0.22f), Offset(w * 0.76f, h * 0.14f), (w * 0.18f).coerceAtLeast(2f), StrokeCap.Round)
            drawOval(noteColor, Offset(w * 0.14f, h * 0.64f), Size(w * 0.26f, h * 0.20f))
            drawOval(noteColor, Offset(w * 0.58f, h * 0.56f), Size(w * 0.26f, h * 0.20f))
        }
    }
}

/**
 * Circular radial progress ring + crisp centered stopwatch glyph for Timer slots.
 */
@Composable
internal fun TimerBadgeGlyph(
    progress: Float,
    accentColor: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val strokeW = (this.size.minDimension * 0.11f).coerceAtLeast(1.8.dp.toPx())
        val inset = strokeW * 0.5f
        val arcSize = Size(this.size.width - strokeW, this.size.height - strokeW)
        drawArc(
            color = accentColor.copy(alpha = 0.24f),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
        drawArc(
            color = accentColor,
            startAngle = -90f,
            sweepAngle = 360f * progress.coerceIn(0f, 1f),
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )

        // Centered miniature clock hand
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val handLen = this.size.minDimension * 0.22f
        val handStroke = (this.size.minDimension * 0.08f).coerceAtLeast(1.3.dp.toPx())
        drawLine(accentColor, Offset(cx, cy), Offset(cx, cy - handLen), handStroke, StrokeCap.Round)
        drawLine(accentColor, Offset(cx, cy), Offset(cx + handLen * 0.68f, cy + handLen * 0.35f), handStroke, StrokeCap.Round)
    }
}

/**
 * Unboxed courier/order bag glyph for Delivery slots.
 */
@Composable
internal fun DeliveryBrandGlyph(
    accentColor: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeW = (w * 0.09f).coerceAtLeast(1.4.dp.toPx())

        // Soft tinted circular backdrop
        drawCircle(color = accentColor.copy(alpha = 0.22f), radius = w * 0.48f)

        // Bag body
        drawRoundRect(
            color = accentColor,
            topLeft = Offset(w * 0.26f, h * 0.38f),
            size = Size(w * 0.48f, h * 0.38f),
            cornerRadius = CornerRadius(w * 0.10f),
        )
        // Handle arch
        drawArc(
            color = accentColor,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.36f, h * 0.22f),
            size = Size(w * 0.28f, h * 0.28f),
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
    }
}

/**
 * Crisp OLED-native phone handset glyph inside a subtle tinted circle.
 */
@Composable
internal fun PhoneHandsetGlyph(
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    showCircleBackdrop: Boolean = true,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (showCircleBackdrop) {
            drawCircle(color = tint.copy(alpha = 0.22f), radius = w * 0.48f)
        }
        val path = Path().apply {
            moveTo(w * 0.34f, h * 0.28f)
            cubicTo(w * 0.28f, h * 0.32f, w * 0.28f, h * 0.44f, w * 0.38f, h * 0.56f)
            cubicTo(w * 0.48f, h * 0.68f, w * 0.62f, h * 0.74f, w * 0.70f, h * 0.68f)
            lineTo(w * 0.74f, h * 0.62f)
            lineTo(w * 0.62f, h * 0.54f)
            lineTo(w * 0.56f, h * 0.59f)
            cubicTo(w * 0.50f, h * 0.56f, w * 0.44f, h * 0.50f, w * 0.41f, h * 0.44f)
            lineTo(w * 0.46f, h * 0.38f)
            lineTo(w * 0.38f, h * 0.26f)
            close()
        }
        drawPath(path = path, color = tint)
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = w * 0.04f, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )
    }
}
