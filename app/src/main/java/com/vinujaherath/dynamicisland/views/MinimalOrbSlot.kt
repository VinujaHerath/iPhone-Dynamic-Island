package com.vinujaherath.dynamicisland.views

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.ResolvedActivitySlot
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.engine.ZeroPollingClock
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry
import kotlin.math.PI
import kotlin.math.sin

/**
 * Attached minimal wing rendered inside the main pill's leading flank during `MinimalSplit` mode.
 * Preserves the central `126 dp` camera dead-zone with zero camera-adjacent padding.
 */
@Composable
fun MinimalAttachedSlot(
    slot: ResolvedActivitySlot,
    slotGeometry: MainSlotGeometry,
    clockNowMs: Long,
    modifier: Modifier = Modifier,
) {
    val s = slotGeometry.scale
    val capInset = (8f * s).dp

    CompactFlankLayout(
        leadingWidthDp = slotGeometry.leadingWing.width,
        trailingWidthDp = slotGeometry.trailingWing.width,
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
            // Trailing cap of attached pill hugs the camera housing in MinimalSplit
        },
    )
}

/**
 * Detached trailing orb (`37 × 37 dp` reference) displaying live state glyphs
 * rather than static app logos across all 4 Live Activity domains.
 */
@Composable
fun MinimalOrbSlot(
    slot: ResolvedActivitySlot,
    orbGeometry: OrbGeometry,
    clockNowMs: Long,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val scale = (orbGeometry.bounds.height / 37f).coerceAtLeast(0.5f)
    val sp = slot.record.staticAttributes.payload
    val dp = slot.record.contentState.payload

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        when {
            sp is StaticPayload.Media && dp is DynamicPayload.Media -> {
                AudioEqualizerCanvas(
                    barCount = 4,
                    accentColor = if (slot.isStale) StaleMuted else Color(sp.accentColorArgb),
                    isPlaying = dp.isPlaying && !slot.isStale,
                    reducedMotion = reducedMotion,
                    modifier = Modifier.size(width = (17f * scale).dp, height = (14f * scale).dp),
                )
            }

            sp is StaticPayload.Timer && dp is DynamicPayload.Timer -> {
                val snap = slot.record.contentState.timerInterval?.let {
                    ZeroPollingClock.computeSnapshot(it, clockNowMs)
                }
                val remainingFrac = if (snap?.progress != null) (1f - snap.progress).coerceIn(0f, 1f) else 1f
                val tint = when {
                    slot.isStale -> StaleMuted
                    dp.isPaused -> TimerAmber.copy(alpha = 0.55f)
                    else -> TimerAmber
                }
                OrbProgressRing(
                    progress = remainingFrac,
                    color = tint,
                    modifier = Modifier.fillMaxSize(),
                )
                val shortText = when {
                    slot.isStale -> "—"
                    snap == null -> "0s"
                    snap.displayMillis < 60_000L -> "${((snap.displayMillis + 999L) / 1_000L)}s"
                    else -> "${((snap.displayMillis + 59_999L) / 60_000L)}m"
                }
                Text(
                    text = shortText,
                    style = tabularMetricStyle(
                        color = tint,
                        fontSizeSp = 10f * scale,
                    ),
                    maxLines = 1,
                )
            }

            sp is StaticPayload.Delivery && dp is DynamicPayload.Delivery -> {
                val tint = if (slot.isStale) StaleMuted else Color(sp.accentColorArgb)
                OrbProgressRing(
                    progress = if (slot.isStale) 0.25f else dp.progress.coerceIn(0.08f, 1f),
                    color = tint,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    text = if (slot.isStale) "—" else "${dp.etaMinutes}m",
                    style = tabularMetricStyle(
                        color = tint,
                        fontSizeSp = 10f * scale,
                    ),
                    maxLines = 1,
                )
            }

            sp is StaticPayload.Call && dp is DynamicPayload.Call -> {
                val tint = when {
                    slot.isStale -> StaleMuted
                    dp.isMuted -> TimerAmber
                    else -> CallGreen
                }
                CallVoiceRingIndicator(
                    tint = tint,
                    isActive = !dp.isMuted && !slot.isStale,
                    reducedMotion = reducedMotion,
                    scale = scale,
                )
            }
        }
    }
}

@Composable
private fun OrbProgressRing(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeW = 2.4.dp.toPx()
        val inset = 2.6.dp.toPx()
        val arcSize = Size(
            (size.width - inset * 2f).coerceAtLeast(0f),
            (size.height - inset * 2f).coerceAtLeast(0f),
        )
        drawArc(
            color = color.copy(alpha = 0.22f),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 360f * progress.coerceIn(0f, 1f),
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
    }
}

/**
 * Live voice-level ring indicator for detached Call orbs.
 * Drops to 0 Hz static rendering when muted or when [reducedMotion] is enabled.
 */
@Composable
private fun CallVoiceRingIndicator(
    tint: Color,
    isActive: Boolean,
    reducedMotion: Boolean,
    scale: Float,
) {
    var pulse by remember { mutableFloatStateOf(0.5f) }

    LaunchedEffect(isActive, reducedMotion) {
        if (!isActive || reducedMotion) {
            pulse = 0.5f
            return@LaunchedEffect
        }
        var phase = 0f
        var lastNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val dt = ((nowNanos - lastNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05).toFloat()
            lastNanos = nowNanos
            phase = (phase + dt * 3.4f) % (2f * PI.toFloat())
            pulse = 0.5f + 0.5f * sin(phase)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val maxR = size.minDimension * 0.44f
            val innerR = size.minDimension * (0.32f + pulse * 0.09f)
            drawCircle(
                color = tint.copy(alpha = if (isActive) 0.16f + pulse * 0.14f else 0.12f),
                radius = maxR,
                style = Stroke(width = 1.4.dp.toPx()),
            )
            drawCircle(
                color = tint.copy(alpha = if (isActive) 0.30f else 0.18f),
                radius = innerR,
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }
        PhoneHandsetGlyph(
            tint = tint,
            size = (18f * scale).dp,
            showCircleBackdrop = false,
        )
    }
}
