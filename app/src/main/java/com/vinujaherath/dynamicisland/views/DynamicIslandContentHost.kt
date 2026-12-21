package com.vinujaherath.dynamicisland.views

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.unit.dp
import com.vinujaherath.dynamicisland.engine.ActivityIntentCommand
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.engine.IslandClock
import com.vinujaherath.dynamicisland.engine.SystemIslandClock
import com.vinujaherath.dynamicisland.engine.rememberHostSecondTick
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry

/**
 * High-level Layer 2 presentation mode derived deterministically from [ArbitrationSnapshot].
 */
enum class IslandContentMode {
    Idle,
    Compact,
    MinimalSplit,
    Expanded,
    Alert,
}

@Immutable
private data class MainContentTransitionKey(
    val mode: IslandContentMode,
    val entityId: String?,
)

/**
 * Pure helper mapping an [ArbitrationSnapshot] to its Layer 2 [IslandContentMode].
 */
fun resolveContentMode(snapshot: ArbitrationSnapshot): IslandContentMode = when {
    snapshot.activeSystemAlert != null -> IslandContentMode.Alert
    snapshot.expandedSlot != null -> IslandContentMode.Expanded
    snapshot.visibleSlots.size >= 2 -> IslandContentMode.MinimalSplit
    snapshot.visibleSlots.size == 1 -> IslandContentMode.Compact
    else -> IslandContentMode.Idle
}

/**
 * Battery-aware Layer 2 host clock wrapper.
 * Runs strictly at 0 Hz unless [isHostActive] is true AND [snapshot.hasActiveVisibleTimer] is true.
 */
@Composable
fun rememberIslandHostClock(
    isHostActive: Boolean,
    snapshot: ArbitrationSnapshot,
    clock: IslandClock = SystemIslandClock,
): State<Long> = rememberHostSecondTick(
    active = isHostActive && snapshot.hasActiveVisibleTimer,
    clock = clock,
)

/**
 * Layer 2 orchestrator for the main Dynamic Island hull slot.
 *
 * - Routes cleanly across [IslandContentMode.Idle], [IslandContentMode.Compact],
 *   [IslandContentMode.MinimalSplit], [IslandContentMode.Expanded], and [IslandContentMode.Alert].
 * - Applies crisp `180–220 ms` blur-scale-opacity micro-transitions on mode/activity swaps
 *   (strictly below Apple's 2-second cap, resting at 0 Hz with zero blur effect once settled).
 * - Under [reducedMotion], disables blur and scale motion in favor of calm opacity cross-fades.
 */
@Composable
fun DynamicIslandMainSlotHost(
    slotGeometry: MainSlotGeometry,
    snapshot: ArbitrationSnapshot,
    clockNowMs: Long,
    reducedMotion: Boolean,
    differentiateWithoutColor: Boolean,
    onCommand: (ActivityIntentCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = resolveContentMode(snapshot)
    val transitionKey = when (mode) {
        IslandContentMode.Alert -> MainContentTransitionKey(mode, snapshot.activeSystemAlert?.alertId)
        IslandContentMode.Expanded -> MainContentTransitionKey(mode, snapshot.expandedSlot?.activityId)
        IslandContentMode.MinimalSplit,
        IslandContentMode.Compact,
        -> MainContentTransitionKey(mode, snapshot.primarySlot?.activityId)
        IslandContentMode.Idle -> MainContentTransitionKey(mode, null)
    }

    // One-shot settle blur (6 dp -> 0 dp over 200 ms) on Android 12+ when motion is enabled
    val blurAnim = remember { Animatable(0f) }
    LaunchedEffect(transitionKey, reducedMotion) {
        if (reducedMotion || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            blurAnim.snapTo(0f)
        } else {
            blurAnim.snapTo(5.5f)
            blurAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            )
        }
    }

    val blurModifier = if (!reducedMotion && blurAnim.value > 0.1f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur(blurAnim.value.dp)
    } else {
        Modifier
    }

    AnimatedContent(
        targetState = transitionKey,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(durationMillis = 150)) togetherWith fadeOut(tween(durationMillis = 130))
            } else {
                (
                    fadeIn(tween(durationMillis = 210, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = 0.94f,
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        )
                    ) togetherWith (
                    fadeOut(tween(durationMillis = 140)) +
                        scaleOut(
                            targetScale = 0.96f,
                            animationSpec = tween(durationMillis = 140),
                        )
                    )
            }
        },
        label = "DynamicIslandMainContent",
        modifier = modifier
            .fillMaxSize()
            .then(blurModifier),
    ) { key ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (key.mode) {
                IslandContentMode.Idle -> {
                    BridgePrivacyIndicator(
                        snapshot = snapshot,
                        differentiateWithoutColor = differentiateWithoutColor,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                IslandContentMode.Alert -> {
                    val alert = snapshot.activeSystemAlert
                    if (alert != null) {
                        TransientAlertView(
                            alert = alert,
                            slotGeometry = slotGeometry,
                            reducedMotion = reducedMotion,
                        )
                    }
                }

                IslandContentMode.Expanded -> {
                    val expanded = snapshot.expandedSlot
                    if (expanded != null) {
                        ExpandedActivityCard(
                            slot = expanded,
                            slotGeometry = slotGeometry,
                            clockNowMs = clockNowMs,
                            reducedMotion = reducedMotion,
                            onCommand = onCommand,
                        )
                    }
                }

                IslandContentMode.MinimalSplit -> {
                    val primary = snapshot.primarySlot
                    if (primary != null) {
                        MinimalAttachedSlot(
                            slot = primary,
                            slotGeometry = slotGeometry,
                            clockNowMs = clockNowMs,
                        )
                    }
                }

                IslandContentMode.Compact -> {
                    val primary = snapshot.primarySlot
                    if (primary != null) {
                        CompactActivitySlot(
                            slot = primary,
                            slotGeometry = slotGeometry,
                            clockNowMs = clockNowMs,
                            reducedMotion = reducedMotion,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Layer 2 orchestrator for the detached trailing orb slot (`37 × 37 dp`).
 */
@Composable
fun DynamicIslandOrbSlotHost(
    orbGeometry: OrbGeometry,
    snapshot: ArbitrationSnapshot,
    clockNowMs: Long,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val orbSlot = snapshot.detachedOrbSlots.firstOrNull()
    val orbKey = orbSlot?.activityId

    AnimatedContent(
        targetState = orbKey,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(150)) togetherWith fadeOut(tween(130))
            } else {
                (fadeIn(tween(200)) + scaleIn(initialScale = 0.86f, animationSpec = tween(200))) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.88f, animationSpec = tween(140)))
            }
        },
        label = "DynamicIslandOrbContent",
        modifier = modifier.fillMaxSize(),
    ) { activeId ->
        val slot = snapshot.detachedOrbSlots.firstOrNull { it.activityId == activeId }
        if (slot != null) {
            MinimalOrbSlot(
                slot = slot,
                orbGeometry = orbGeometry,
                clockNowMs = clockNowMs,
                reducedMotion = reducedMotion,
            )
        }
    }
}
