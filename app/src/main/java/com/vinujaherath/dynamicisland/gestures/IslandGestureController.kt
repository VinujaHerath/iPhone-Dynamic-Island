package com.vinujaherath.dynamicisland.gestures

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import com.vinujaherath.dynamicisland.physics.VelocityInjection
import com.vinujaherath.dynamicisland.views.IslandContentMode
import com.vinujaherath.dynamicisland.views.resolveContentMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sign

private enum class ActiveDragMode {
    Undecided,
    TopBezelShade,
    HorizontalSwipe,
    ExpandedVertical,
}

/**
 * Callbacks bridging recognized Dynamic Island gestures into the surrounding host OS viewport.
 */
interface IslandHostCallbacks {
    fun onDeepLinkLaunched(activityId: String, uri: String, slotIndex: Int)
    fun onScrollToTopRequested(source: String)
    fun onNotificationShadeDrag(dragDp: Float)
    fun onNotificationShadeRelease(dragDp: Float, velocityYDpPerSec: Float)
    fun onGestureTelemetry(event: GestureEventTelemetry)
}

/**
 * Registers Android system Back handling and a non-intrusive outside-tap scrim whenever
 * an Expanded Dynamic Island card is open, cleanly dismissing it (and auto-terminating
 * `ActivityStyle.Transient` sessions).
 */
@Composable
fun ExpandedDismissalBackdrop(
    snapshot: ArbitrationSnapshot,
    controller: DynamicIslandController,
    onGestureTelemetry: (GestureEventTelemetry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isExpanded = snapshot.expandedSlot != null
    BackHandler(enabled = isExpanded) {
        controller.collapseExpanded()
        onGestureTelemetry(
            GestureEventTelemetry(
                label = "System Back Collapse",
                detail = "Dismissed Expanded card",
                timestampMs = System.currentTimeMillis(),
            ),
        )
    }

    if (isExpanded) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(controller) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startPos = down.position
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (!moved && !change.isConsumed) {
                                    change.consume()
                                    controller.onTappedOutside()
                                    onGestureTelemetry(
                                        GestureEventTelemetry(
                                            label = "Outside Tap Collapse",
                                            detail = "Dismissed Expanded card",
                                            timestampMs = System.currentTimeMillis(),
                                        ),
                                    )
                                }
                                break
                            }
                            if ((change.position - startPos).getDistance() > 16f) {
                                moved = true
                            }
                        }
                    }
                },
        )
    }
}

/**
 * Unified Compose `pointerInput` gesture arbitration modifier applied to the Dynamic Island
 * aperture overlay.
 *
 * Key guarantees:
 * - Preserves internal clicks on Phase 3 Expanded card buttons by checking `change.isConsumed` on
 *   tap release while still intercepting vertical drags past `touchSlopDp`.
 * - Passes touches straight through when outside the `>= 44 dp` hit envelopes (when not Expanded)
 *   or whenever `fullScreenMode == true` and the island is Idle.
 * - Prioritizes top-bezel downward pulls for the simulated Notification Shade over idle bounces.
 * - Injects instantaneous pointer velocity vectors directly into [DynamicIslandMotionEngine].
 */
@Composable
fun Modifier.dynamicIslandGestureController(
    enabled: Boolean,
    frameState: State<IslandHullFrame>,
    snapshot: ArbitrationSnapshot,
    config: GestureConfig,
    topOriginPadding: Dp,
    controller: DynamicIslandController,
    motionEngine: DynamicIslandMotionEngine,
    callbacks: IslandHostCallbacks,
): Modifier {
    if (!enabled) return this

    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current

    val currentSnapshot by rememberUpdatedState(snapshot)
    val currentConfig by rememberUpdatedState(config)
    val currentTopPaddingDp by rememberUpdatedState(topOriginPadding.value)
    val currentCallbacks by rememberUpdatedState(callbacks)

    return this.pointerInput(controller, motionEngine, density) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val snapAtDown = currentSnapshot
            val cfg = currentConfig
            val frameAtDown = frameState.value

            val originXPx = size.width * 0.5f
            val originYPx = currentTopPaddingDp * density.density
            val startXIslandDp = (down.position.x - originXPx) / density.density
            val startYIslandDp = (down.position.y - originYPx) / density.density
            val startScreenYDp = down.position.y / density.density
            val topBezelZoneDp = max(cfg.topBezelStripDp, currentTopPaddingDp + 6f)

            val hitTarget = IslandGestureMath.hitTest(startXIslandDp, startYIslandDp, frameAtDown)
            val modeAtDown = resolveContentMode(snapAtDown)
            val inTopBezel = startScreenYDp < topBezelZoneDp

            // Full-Screen Idle Pass-Through: never steal touches over the idle aperture
            if (IslandGestureMath.shouldPassThroughIdleTouch(snapAtDown, cfg) && !inTopBezel) {
                if (hitTarget == IslandHitTarget.PrimaryPill) {
                    currentCallbacks.onGestureTelemetry(
                        GestureEventTelemetry(
                            label = "Full-Screen Idle Pass-Through",
                            detail = "Touch forwarded to app beneath aperture",
                            timestampMs = System.currentTimeMillis(),
                        ),
                    )
                }
                return@awaitEachGesture
            }

            // Outside the >= 44 dp hit envelopes and outside the top bezel: do not interfere with host feed
            if (hitTarget == IslandHitTarget.Outside && !inTopBezel) {
                return@awaitEachGesture
            }

            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)

            var dragMode = ActiveDragMode.Undecided
            var longPressFired = false
            var swellApplied = false
            var releasedCleanly = false

            val canLongPressSlot = hitTarget != IslandHitTarget.Outside &&
                (modeAtDown == IslandContentMode.Compact || modeAtDown == IslandContentMode.MinimalSplit)
            val downTimeMs = down.uptimeMillis
            val holdThresholdMs = cfg.hapticTouchSpeed.holdDurationMs
            val swellDelayMs = 65L
            val expandedHeightRefDp = frameAtDown.mainSlot.bounds.height / frameAtDown.scale.coerceAtLeast(0.25f)

            try {
                while (true) {
                    val elapsedMs = (SystemClock.uptimeMillis() - downTimeMs).coerceAtLeast(0L)
                    val waitTimeoutMs: Long? = when {
                        dragMode != ActiveDragMode.Undecided || longPressFired || !canLongPressSlot -> null
                        !swellApplied && !cfg.reducedMotion -> (swellDelayMs - elapsedMs).coerceAtLeast(1L)
                        else -> (holdThresholdMs - elapsedMs).coerceAtLeast(1L)
                    }

                    val event = if (waitTimeoutMs != null) {
                        withTimeoutOrNull(waitTimeoutMs) {
                            awaitPointerEvent(pass = PointerEventPass.Main)
                        }
                    } else {
                        awaitPointerEvent(pass = PointerEventPass.Main)
                    }

                    if (event == null) {
                        val heldMs = (SystemClock.uptimeMillis() - downTimeMs).coerceAtLeast(0L)
                        if (!swellApplied && !cfg.reducedMotion && heldMs < holdThresholdMs) {
                            swellApplied = true
                            motionEngine.setLiveInteractionOffset(
                                deltaWidthDp = 6f,
                                deltaHeightDp = 2.5f,
                                reducedMotion = false,
                            )
                        } else if (!longPressFired) {
                            longPressFired = true
                            if (swellApplied) {
                                motionEngine.releaseLiveInteraction(reducedMotion = cfg.reducedMotion)
                                swellApplied = false
                            }
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            val holdAction = IslandGestureMath.classifyTapOrHold(
                                target = hitTarget,
                                snapshot = currentSnapshot,
                                holdDurationMs = holdThresholdMs,
                                config = cfg,
                            )
                            executeAction(
                                action = holdAction,
                                controller = controller,
                                motionEngine = motionEngine,
                                config = cfg,
                                callbacks = currentCallbacks,
                                telemetryDetail = "Hold ${holdThresholdMs}ms (${cfg.hapticTouchSpeed.label})",
                            )
                        }
                        continue
                    }

                    val change: PointerInputChange = event.changes.firstOrNull { it.id == down.id } ?: break
                    velocityTracker.addPosition(change.uptimeMillis, change.position)

                    val dxDp = (change.position.x - down.position.x) / density.density
                    val dyDp = (change.position.y - down.position.y) / density.density

                    if (!change.pressed) {
                        releasedCleanly = true
                        // Pointer lifted
                        val rawVel = velocityTracker.calculateVelocity()
                        val vxDp = (rawVel.x / density.density).coerceIn(-2400f, 2400f)
                        val vyDp = (rawVel.y / density.density).coerceIn(-2400f, 2400f)

                        when (dragMode) {
                            ActiveDragMode.TopBezelShade -> {
                                change.consume()
                                currentCallbacks.onNotificationShadeRelease(dyDp, vyDp)
                                currentCallbacks.onGestureTelemetry(
                                    GestureEventTelemetry(
                                        label = "Top-Bezel Pull-Down",
                                        detail = String.format(Locale.US, "Notification Shade · vy = %.0f dp/s", vyDp),
                                        timestampMs = System.currentTimeMillis(),
                                    ),
                                )
                            }

                            ActiveDragMode.ExpandedVertical -> {
                                change.consume()
                                val shouldCollapse = IslandGestureMath.shouldCollapseExpandedOnRelease(
                                    rawDyDp = dyDp,
                                    vyDpPerSec = vyDp,
                                    config = cfg,
                                )
                                if (shouldCollapse) {
                                    val clampedVy = vyDp.coerceIn(-1800f, -220f)
                                    motionEngine.releaseLiveInteraction(reducedMotion = cfg.reducedMotion)
                                    controller.collapseExpanded(
                                        velocityInjection = if (cfg.reducedMotion) {
                                            null
                                        } else {
                                            VelocityInjection(
                                                heightVelocity = clampedVy,
                                                offsetYVelocity = clampedVy * 0.22f,
                                            )
                                        },
                                    )
                                    currentCallbacks.onGestureTelemetry(
                                        GestureEventTelemetry(
                                            label = "Vertical Flick Collapse",
                                            detail = String.format(Locale.US, "vy = %.0f dp/s · dy = %.0f dp", clampedVy, dyDp),
                                            timestampMs = System.currentTimeMillis(),
                                        ),
                                    )
                                } else {
                                    motionEngine.releaseLiveInteraction(
                                        heightVelocity = (vyDp * 0.28f).coerceIn(-400f, 400f),
                                        offsetYVelocity = (vyDp * 0.14f).coerceIn(-200f, 200f),
                                        reducedMotion = cfg.reducedMotion,
                                    )
                                    currentCallbacks.onGestureTelemetry(
                                        GestureEventTelemetry(
                                            label = "Expanded Drag Rebound",
                                            detail = String.format(Locale.US, "Released at dy = %.0f dp", dyDp),
                                            timestampMs = System.currentTimeMillis(),
                                        ),
                                    )
                                }
                            }

                            ActiveDragMode.HorizontalSwipe -> {
                                change.consume()
                                val dir = IslandGestureMath.classifyHorizontalSwipe(
                                    startXDp = startXIslandDp,
                                    dxDp = dxDp,
                                    dyDp = dyDp,
                                    vxDpPerSec = vxDp,
                                    config = cfg,
                                )
                                motionEngine.releaseLiveInteraction(reducedMotion = cfg.reducedMotion)
                                when (dir) {
                                    HorizontalSwipeDirection.Inward -> {
                                        val dismissed = controller.dismissTopVisible()
                                        val impulseX = -sign(startXIslandDp.takeIf { abs(it) > 2f } ?: 1f) * 220f
                                        motionEngine.impulse(
                                            widthVelocity = -180f,
                                            offsetXVelocity = impulseX,
                                            reducedMotion = cfg.reducedMotion,
                                        )
                                        currentCallbacks.onGestureTelemetry(
                                            GestureEventTelemetry(
                                                label = "Inward Swipe Dismiss",
                                                detail = if (dismissed != null) {
                                                    String.format(Locale.US, "Hid slot · vx = %.0f dp/s", vxDp)
                                                } else {
                                                    "No visible slot to hide"
                                                },
                                                timestampMs = System.currentTimeMillis(),
                                            ),
                                        )
                                    }

                                    HorizontalSwipeDirection.Outward -> {
                                        val restored = controller.restoreLastDismissed()
                                        val impulseX = sign(dxDp.takeIf { abs(it) > 1f } ?: 1f) * 200f
                                        motionEngine.impulse(
                                            widthVelocity = 220f,
                                            offsetXVelocity = impulseX,
                                            reducedMotion = cfg.reducedMotion,
                                        )
                                        currentCallbacks.onGestureTelemetry(
                                            GestureEventTelemetry(
                                                label = "Outward Swipe Restore",
                                                detail = if (restored != null) {
                                                    String.format(Locale.US, "Restored LIFO · vx = %.0f dp/s", vxDp)
                                                } else {
                                                    "Dismissed stack empty"
                                                },
                                                timestampMs = System.currentTimeMillis(),
                                            ),
                                        )
                                    }

                                    null -> {
                                        motionEngine.impulse(
                                            offsetXVelocity = (vxDp * 0.15f).coerceIn(-160f, 160f),
                                            reducedMotion = cfg.reducedMotion,
                                        )
                                    }
                                }
                            }

                            ActiveDragMode.Undecided -> {
                                if (swellApplied) {
                                    motionEngine.releaseLiveInteraction(reducedMotion = cfg.reducedMotion)
                                    swellApplied = false
                                }
                                if (longPressFired) {
                                    change.consume()
                                } else if (!change.isConsumed && hitTarget != IslandHitTarget.Outside) {
                                    val tapAction = IslandGestureMath.classifyTapOrHold(
                                        target = hitTarget,
                                        snapshot = currentSnapshot,
                                        holdDurationMs = (change.uptimeMillis - downTimeMs).coerceAtLeast(0L),
                                        config = cfg,
                                    )
                                    if (tapAction != GestureAction.None && tapAction != GestureAction.PassThrough) {
                                        change.consume()
                                        executeAction(
                                            action = tapAction,
                                            controller = controller,
                                            motionEngine = motionEngine,
                                            config = cfg,
                                            callbacks = currentCallbacks,
                                            telemetryDetail = "Polarity: ${cfg.polarity.label}",
                                        )
                                    }
                                }
                            }
                        }
                        break
                    }

                    // Pointer still down & moving
                    if (longPressFired) {
                        change.consume()
                        continue
                    }

                    val distDp = hypot(dxDp, dyDp)
                    if (dragMode == ActiveDragMode.Undecided && distDp > cfg.touchSlopDp) {
                        if (swellApplied) {
                            motionEngine.setLiveInteractionOffset(reducedMotion = cfg.reducedMotion)
                            swellApplied = false
                        }

                        // Priority 1: Top-Bezel downward drag yields immediately to Notification Shade
                        if (IslandGestureMath.isTopBezelPullDown(startScreenYDp, dxDp, dyDp, topBezelZoneDp, cfg.touchSlopDp)) {
                            dragMode = ActiveDragMode.TopBezelShade
                            change.consume()
                            currentCallbacks.onNotificationShadeDrag(dyDp)
                            continue
                        }

                        // Priority 2: Expanded vertical drag tracks finger cleanly without eating taps
                        if (modeAtDown == IslandContentMode.Expanded &&
                            hitTarget == IslandHitTarget.PrimaryPill &&
                            abs(dyDp) > abs(dxDp) * 1.1f
                        ) {
                            dragMode = ActiveDragMode.ExpandedVertical
                            change.consume()
                            val dragVis = IslandGestureMath.computeExpandedVerticalDragVisual(dyDp, expandedHeightRefDp)
                            motionEngine.setLiveInteractionOffset(
                                deltaHeightDp = dragVis.deltaHeightDp,
                                offsetYDp = dragVis.offsetYDp,
                                reducedMotion = cfg.reducedMotion,
                            )
                            continue
                        }

                        // Priority 3: Horizontal swipe on Idle / Compact / MinimalSplit
                        if (hitTarget != IslandHitTarget.Outside &&
                            modeAtDown != IslandContentMode.Expanded &&
                            abs(dxDp) > abs(dyDp) * 1.25f
                        ) {
                            dragMode = ActiveDragMode.HorizontalSwipe
                            change.consume()
                            motionEngine.setLiveInteractionOffset(
                                offsetXDp = IslandGestureMath.rubberBand(dxDp * 0.22f, 32f),
                                reducedMotion = cfg.reducedMotion,
                            )
                            continue
                        }
                    } else if (dragMode != ActiveDragMode.Undecided) {
                        change.consume()
                        when (dragMode) {
                            ActiveDragMode.TopBezelShade -> currentCallbacks.onNotificationShadeDrag(dyDp)
                            ActiveDragMode.ExpandedVertical -> {
                                val dragVis = IslandGestureMath.computeExpandedVerticalDragVisual(dyDp, expandedHeightRefDp)
                                motionEngine.setLiveInteractionOffset(
                                    deltaHeightDp = dragVis.deltaHeightDp,
                                    offsetYDp = dragVis.offsetYDp,
                                    reducedMotion = cfg.reducedMotion,
                                )
                            }

                            ActiveDragMode.HorizontalSwipe -> {
                                motionEngine.setLiveInteractionOffset(
                                    offsetXDp = IslandGestureMath.rubberBand(dxDp * 0.22f, 32f),
                                    reducedMotion = cfg.reducedMotion,
                                )
                            }

                            ActiveDragMode.Undecided -> Unit
                        }
                    }
                }
            } finally {
                if (!releasedCleanly && (swellApplied || dragMode == ActiveDragMode.ExpandedVertical || dragMode == ActiveDragMode.HorizontalSwipe)) {
                    motionEngine.releaseLiveInteraction(reducedMotion = cfg.reducedMotion)
                }
            }
        }
    }
}

private fun executeAction(
    action: GestureAction,
    controller: DynamicIslandController,
    motionEngine: DynamicIslandMotionEngine,
    config: GestureConfig,
    callbacks: IslandHostCallbacks,
    telemetryDetail: String,
) {
    when (action) {
        is GestureAction.IdleBounceAndScrollToTop -> {
            motionEngine.impulse(
                widthVelocity = 230f,
                heightVelocity = -95f,
                reducedMotion = config.reducedMotion,
            )
            callbacks.onScrollToTopRequested("Idle Pill Tap")
            callbacks.onGestureTelemetry(
                GestureEventTelemetry(
                    label = "Idle Bounce · Scroll to Top",
                    detail = if (config.reducedMotion) "Reduced Motion (no bounce)" else "Elastic squish impulse",
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }

        is GestureAction.LaunchDeepLink -> {
            callbacks.onDeepLinkLaunched(action.activityId, action.uri, action.slotIndex)
            callbacks.onGestureTelemetry(
                GestureEventTelemetry(
                    label = "Deep Link Launch (Slot ${action.slotIndex})",
                    detail = "${action.uri} · $telemetryDetail",
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }

        is GestureAction.ExpandSlot -> {
            controller.expandActivity(action.activityId)
            callbacks.onGestureTelemetry(
                GestureEventTelemetry(
                    label = "Expanded Slot ${action.slotIndex}",
                    detail = "${action.activityId} · $telemetryDetail",
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }

        is GestureAction.CollapseExpanded -> {
            controller.collapseExpanded()
            callbacks.onGestureTelemetry(
                GestureEventTelemetry(
                    label = "Collapsed Expanded Card",
                    detail = telemetryDetail,
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }

        is GestureAction.DismissTier1Alert -> {
            controller.dismissCurrentSystemAlert()
            callbacks.onGestureTelemetry(
                GestureEventTelemetry(
                    label = "Dismissed Tier 1 Alert",
                    detail = "Restored underlying activities",
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }

        else -> Unit
    }
}
