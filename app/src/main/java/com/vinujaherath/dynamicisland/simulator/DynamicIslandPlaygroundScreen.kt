package com.vinujaherath.dynamicisland.simulator

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.debug.Phase2Samples
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.engine.SystemIslandClock
import com.vinujaherath.dynamicisland.geometry.AlertVariant
import com.vinujaherath.dynamicisland.geometry.IslandConfiguration
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry
import com.vinujaherath.dynamicisland.gestures.ExpandedDismissalBackdrop
import com.vinujaherath.dynamicisland.gestures.GestureConfig
import com.vinujaherath.dynamicisland.gestures.GestureEventTelemetry
import com.vinujaherath.dynamicisland.gestures.GesturePolarity
import com.vinujaherath.dynamicisland.gestures.HapticTouchSpeed
import com.vinujaherath.dynamicisland.gestures.IslandHostCallbacks
import com.vinujaherath.dynamicisland.gestures.MinimizeDirection
import com.vinujaherath.dynamicisland.gestures.dynamicIslandGestureController
import com.vinujaherath.dynamicisland.physics.BindMotionEngine
import com.vinujaherath.dynamicisland.physics.DynamicIslandMotionEngine
import com.vinujaherath.dynamicisland.physics.SpringPreset
import com.vinujaherath.dynamicisland.renderer.MetaballHull
import com.vinujaherath.dynamicisland.renderer.isAgslPipelineActive
import com.vinujaherath.dynamicisland.views.DynamicIslandMainSlotHost
import com.vinujaherath.dynamicisland.views.DynamicIslandOrbSlotHost
import com.vinujaherath.dynamicisland.views.ExpandedDomainHeights
import com.vinujaherath.dynamicisland.views.SimulatedStatusBar
import com.vinujaherath.dynamicisland.views.rememberIslandHostClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Complete 4-Phase Interactive Dynamic Island Playground & Simulator:
 * - **Layer 0 (Host Viewport):** Scrollable mock app feed, deep-link banner, gesture telemetry,
 *   and interactive Full-Screen Video/Game Pass-Through touch surface.
 * - **Layer 1 & 2 (Dynamic Island):** AGSL cubic `smin` metaball hull + crisp unblurred Phase 3
 *   foreground views + `SimulatedStatusBar` + unified `IslandGestureController` state machine.
 * - **Top Overlay:** Pull-down simulated Notification Shade prioritized from the top bezel strip.
 * - **Bottom Dock:** 3-tab `SimulatorDock` (**Playground** | **Engine** | **Physics Lab**).
 */
@Composable
fun DynamicIslandPlaygroundScreen(
    isDarkTheme: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableStateOf(SimulatorTab.Playground) }
    var isDockExpanded by remember { mutableStateOf(true) }

    // Shared motion & accessibility state
    var springPreset by remember { mutableStateOf(SpringPreset.Snappy) }
    var reducedMotion by remember { mutableStateOf(false) }
    var differentiateWithoutColor by remember { mutableStateOf(false) }

    // Phase 4 gesture configuration
    var gesturePolarity by remember { mutableStateOf(GesturePolarity.AppleDefault) }
    var hapticTouchSpeed by remember { mutableStateOf(HapticTouchSpeed.Default) }
    var fullScreenMode by remember { mutableStateOf(false) }

    // Phase 1 Physics Lab manual state
    var manualState by remember { mutableStateOf(PhysicsManualState.Idle) }
    var manualGapDp by remember { mutableFloatStateOf(IslandMetrics.MINIMAL_ORB_DEFAULT_GAP_DP) }
    var isManualScrubActive by remember { mutableStateOf(false) }
    var expandedHeightDp by remember { mutableFloatStateOf(IslandMetrics.EXPANDED_DEFAULT_HEIGHT_DP) }
    var alertVariant by remember { mutableStateOf(AlertVariant.WideBanner) }
    var showSlotGuides by remember { mutableStateOf(false) }

    // Host viewport feedback state
    var lastGesture by remember { mutableStateOf<GestureEventTelemetry?>(null) }
    var deepLinkBanner by remember { mutableStateOf<DeepLinkBannerEvent?>(null) }
    val shadeProgress = remember { Animatable(0f) }

    val coroutineScope = rememberCoroutineScope()
    val feedListState = rememberLazyListState()

    val motionEngine = remember {
        DynamicIslandMotionEngine(
            initialState = IslandPresentationState.Idle,
            initialPreset = SpringPreset.Snappy,
        )
    }
    BindMotionEngine(motionEngine)

    val controller = remember(motionEngine) {
        DynamicIslandController(
            scope = coroutineScope,
            motionEngine = motionEngine,
            clock = SystemIslandClock,
            initialSpringPreset = SpringPreset.Snappy,
            initialReducedMotion = false,
            initialMotionBridgeEnabled = true,
            expandedHeightResolver = ExpandedDomainHeights::heightFor,
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    // Boot directly into a live interactive showcase (Music + Timer Split) so gestures work immediately
    LaunchedEffect(controller) {
        if (controller.activeRecordCount == 0) {
            Phase2Samples.startMusic(controller, SystemIslandClock)
            Phase2Samples.startTimer(controller, 95_000L, SystemIslandClock)
        }
    }

    // Auto-clear deep link toast after 3.5 seconds
    LaunchedEffect(deepLinkBanner) {
        val current = deepLinkBanner ?: return@LaunchedEffect
        delay(3_500L)
        if (deepLinkBanner == current) {
            deepLinkBanner = null
        }
    }

    val frame by motionEngine.frameState
    val engineSnapshot by controller.snapshot.collectAsState()
    val engineLastError by controller.lastError.collectAsState()

    val isPhysicsLabMode = selectedTab == SimulatorTab.PhysicsLab
    val isLiveIslandActive = !isPhysicsLabMode

    val hostClockNowMs by rememberIslandHostClock(
        isHostActive = isLiveIslandActive,
        snapshot = engineSnapshot,
        clock = SystemIslandClock,
    )

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val islandTopPadding = if (statusBarTop > 12.dp) statusBarTop else 14.dp
    val isInspection = LocalInspectionMode.current

    val gestureConfig = GestureConfig(
        polarity = gesturePolarity,
        hapticTouchSpeed = hapticTouchSpeed,
        fullScreenMode = fullScreenMode,
        reducedMotion = reducedMotion,
    )

    fun buildManualPresentation(state: PhysicsManualState): IslandPresentationState = when (state) {
        PhysicsManualState.Idle -> IslandPresentationState.Idle
        PhysicsManualState.Compact -> IslandPresentationState.Compact
        PhysicsManualState.Minimal -> IslandPresentationState.MinimalSplit(orbGapDp = manualGapDp)
        PhysicsManualState.Expanded -> IslandPresentationState.Expanded(heightDp = expandedHeightDp)
        PhysicsManualState.Alert -> IslandPresentationState.Alert(variant = alertVariant)
    }

    fun runScenario(scenario: PlaygroundScenario) {
        if (fullScreenMode) {
            fullScreenMode = false
            controller.setFullScreenMode(false)
        }
        controller.clearAllActivities()
        when (scenario) {
            PlaygroundScenario.SoloMusic -> {
                Phase2Samples.startMusic(controller, SystemIslandClock)
                lastGesture = GestureEventTelemetry("Scenario: Solo Music", "Compact 230×37 dp", System.currentTimeMillis())
            }

            PlaygroundScenario.MusicTimerSplit -> {
                Phase2Samples.startMusic(controller, SystemIslandClock)
                Phase2Samples.startTimer(controller, 75_000L, SystemIslandClock)
                lastGesture = GestureEventTelemetry("Scenario: Music + Timer Split", "Primary pill + detached orb", System.currentTimeMillis())
            }

            PlaygroundScenario.ThreeActivityOverflow -> {
                Phase2Samples.startMusic(controller, SystemIslandClock)
                Phase2Samples.startTimer(controller, 90_000L, SystemIslandClock)
                Phase2Samples.startDelivery(controller, SystemIslandClock)
                lastGesture = GestureEventTelemetry("Scenario: 3-Activity Overflow", "2 visible + 1 in Tier 4 overflow", System.currentTimeMillis())
            }

            PlaygroundScenario.IncomingCallPreemption -> {
                Phase2Samples.startMusic(controller, SystemIslandClock)
                Phase2Samples.startTimer(controller, 80_000L, SystemIslandClock)
                Phase2Samples.startCall(controller, SystemIslandClock)
                lastGesture = GestureEventTelemetry("Scenario: Incoming Call", "Tier 2 RealTimeSession auto-expanded", System.currentTimeMillis())
            }

            PlaygroundScenario.StaleDeliveryAlert -> {
                Phase2Samples.startMusic(controller, SystemIslandClock)
                Phase2Samples.startDelivery(controller, SystemIslandClock)
                Phase2Samples.sendDeliveryAlertUpdate(controller, SystemIslandClock)
                // Also mark stale shortly after the 4s alert window expires so user sees both transitions
                val cur = controller.getActivity(Phase2Samples.ID_DELIVERY)
                if (cur != null) {
                    val now = maxOf(SystemIslandClock.nowEpochMs(), cur.contentState.timestampEpochMs + 1L)
                    controller.updateActivity(
                        activityId = Phase2Samples.ID_DELIVERY,
                        newState = cur.contentState.copy(
                            timestampEpochMs = now,
                            staleDateEpochMs = now + 5_500L,
                        ),
                    )
                }
                lastGesture = GestureEventTelemetry("Scenario: Stale Delivery Alert", "Tier 2 4s expand → auto-stale at 5.5s", System.currentTimeMillis())
            }

            PlaygroundScenario.ResetIdle -> {
                lastGesture = GestureEventTelemetry("Scenario: Reset Idle", "All activities cleared", System.currentTimeMillis())
            }
        }
    }

    val hostCallbacks = remember(controller, motionEngine, feedListState) {
        object : IslandHostCallbacks {
            override fun onDeepLinkLaunched(activityId: String, uri: String, slotIndex: Int) {
                deepLinkBanner = DeepLinkBannerEvent(
                    uri = uri,
                    activityId = activityId,
                    slotIndex = slotIndex,
                    timestampMs = System.currentTimeMillis(),
                )
            }

            override fun onScrollToTopRequested(source: String) {
                coroutineScope.launch {
                    feedListState.animateScrollToItem(0)
                }
            }

            override fun onNotificationShadeDrag(dragDp: Float) {
                val p = (dragDp / 180f).coerceIn(0f, 1f)
                coroutineScope.launch {
                    shadeProgress.snapTo(p)
                }
            }

            override fun onNotificationShadeRelease(dragDp: Float, velocityYDpPerSec: Float) {
                val open = dragDp > 72f || velocityYDpPerSec > 380f
                coroutineScope.launch {
                    if (reducedMotion) {
                        shadeProgress.snapTo(if (open) 1f else 0f)
                    } else {
                        shadeProgress.animateTo(
                            targetValue = if (open) 1f else 0f,
                            animationSpec = tween(220),
                        )
                    }
                }
            }

            override fun onGestureTelemetry(event: GestureEventTelemetry) {
                lastGesture = event
            }
        }
    }

    LaunchedEffect(springPreset, reducedMotion) {
        controller.updateMotionSettings(preset = springPreset, reducedMotion = reducedMotion)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val viewportWidthDp = maxWidth.value
        val responsiveScale = remember(maxWidth) {
            IslandMetrics.computeResponsiveScale(viewportWidthDp)
        }

        LaunchedEffect(responsiveScale) {
            motionEngine.updateConfiguration(
                IslandConfiguration(
                    maxConcurrentSlots = IslandMetrics.DEFAULT_MAX_CONCURRENT_SLOTS,
                    scale = responsiveScale,
                    showDarkModeKeyline = true,
                    smoothMinRadiusDp = IslandMetrics.SMOOTH_MIN_K_DP,
                ),
            )
        }

        // LAYER 0: Scrollable Host OS Viewport (or Full-Screen Pass-Through Canvas)
        SimulatedHostViewport(
            listState = feedListState,
            topOriginPadding = islandTopPadding,
            bottomDockClearance = if (isDockExpanded) 380.dp else 88.dp,
            fullScreenMode = fullScreenMode && isLiveIslandActive,
            reducedMotion = reducedMotion,
            lastGesture = lastGesture,
            deepLinkBanner = deepLinkBanner,
            onDismissDeepLink = { deepLinkBanner = null },
            onFullScreenTouchHit = { pos ->
                lastGesture = GestureEventTelemetry(
                    label = "Full-Screen Canvas Hit",
                    detail = String.format(Locale.US, "Pass-through tap @ (%.0f, %.0f) px", pos.x, pos.y),
                    timestampMs = System.currentTimeMillis(),
                )
            },
        )

        // Expanded outside-tap dismissal & Android BackHandler
        if (isLiveIslandActive) {
            ExpandedDismissalBackdrop(
                snapshot = engineSnapshot,
                controller = controller,
                onGestureTelemetry = { lastGesture = it },
            )
        }

        // Simulated Status Bar flanking the Dynamic Island (left 9:41 & right icons support Scroll-to-Top)
        SimulatedStatusBar(
            frame = frame,
            snapshot = engineSnapshot,
            isDarkBackground = isDarkTheme || (fullScreenMode && isLiveIslandActive),
            differentiateWithoutColor = differentiateWithoutColor,
            reducedMotion = reducedMotion,
            topOriginPadding = islandTopPadding,
            viewportWidthDp = viewportWidthDp,
            onFlankTapScrollToTop = {
                if (!fullScreenMode) {
                    hostCallbacks.onScrollToTopRequested("Status Bar Flank")
                    lastGesture = GestureEventTelemetry(
                        label = "Status Bar Scroll-to-Top",
                        detail = "Flanking status bar tapped",
                        timestampMs = System.currentTimeMillis(),
                    )
                }
            },
        )

        // LAYER 1 & 2: Dynamic Island AGSL Metaball Hull + Crisp Unblurred Content + Gesture Controller
        MetaballHull(
            frameState = motionEngine.frameState,
            isDarkBackground = isDarkTheme || (fullScreenMode && isLiveIslandActive),
            topOriginPadding = islandTopPadding,
            showKeylineInDarkMode = true,
            maxLayerHeight = 200.dp,
            modifier = Modifier.dynamicIslandGestureController(
                enabled = isLiveIslandActive,
                frameState = motionEngine.frameState,
                snapshot = engineSnapshot,
                config = gestureConfig,
                topOriginPadding = islandTopPadding,
                controller = controller,
                motionEngine = motionEngine,
                callbacks = hostCallbacks,
            ),
            mainSlotContent = { slot ->
                if (isLiveIslandActive) {
                    DynamicIslandMainSlotHost(
                        slotGeometry = slot,
                        snapshot = engineSnapshot,
                        clockNowMs = hostClockNowMs,
                        reducedMotion = reducedMotion,
                        differentiateWithoutColor = differentiateWithoutColor,
                        onCommand = { command -> controller.dispatchCommand(command) },
                    )
                }
                if (showSlotGuides) {
                    MainSlotGeometryOverlay(slot = slot)
                }
            },
            detachedOrbContent = { orb ->
                if (isLiveIslandActive) {
                    DynamicIslandOrbSlotHost(
                        orbGeometry = orb,
                        snapshot = engineSnapshot,
                        clockNowMs = hostClockNowMs,
                        reducedMotion = reducedMotion,
                    )
                }
                if (showSlotGuides) {
                    OrbSlotGeometryOverlay(orb = orb)
                }
            },
        )

        // Pull-down Simulated Notification Shade (top-bezel priority)
        SimulatedNotificationShade(
            progress = shadeProgress.value,
            snapshot = engineSnapshot,
            topOriginPadding = islandTopPadding,
            onDismissShade = {
                coroutineScope.launch {
                    if (reducedMotion) shadeProgress.snapTo(0f) else shadeProgress.animateTo(0f, tween(200))
                }
            },
        )

        // Bottom 3-Tab Interactive Simulator Dock
        SimulatorDock(
            selectedTab = selectedTab,
            onSelectTab = { nextTab ->
                if (nextTab == selectedTab) return@SimulatorDock
                val wasPhysics = selectedTab == SimulatorTab.PhysicsLab
                val nowPhysics = nextTab == SimulatorTab.PhysicsLab
                selectedTab = nextTab
                if (nowPhysics && !wasPhysics) {
                    controller.setMotionBridgeEnabled(false)
                    if (isManualScrubActive) {
                        motionEngine.setManualOrbGap(manualGapDp, springPreset, reducedMotion)
                    } else {
                        motionEngine.transitionTo(buildManualPresentation(manualState), springPreset, reducedMotion)
                    }
                } else if (!nowPhysics && wasPhysics) {
                    isManualScrubActive = false
                    controller.setMotionBridgeEnabled(true)
                }
            },
            isDockExpanded = isDockExpanded,
            onToggleDockExpanded = { isDockExpanded = !isDockExpanded },
            frame = frame,
            snapshot = engineSnapshot,
            lastError = engineLastError,
            controller = controller,
            isAgslActive = isAgslPipelineActive(isInspection),
            springPreset = springPreset,
            onSelectSpringPreset = { preset ->
                springPreset = preset
                if (isPhysicsLabMode && !isManualScrubActive) {
                    motionEngine.transitionTo(buildManualPresentation(manualState), preset, reducedMotion)
                }
            },
            reducedMotion = reducedMotion,
            onToggleReducedMotion = { enabled ->
                reducedMotion = enabled
                if (isPhysicsLabMode) {
                    if (isManualScrubActive) {
                        motionEngine.setManualOrbGap(manualGapDp, springPreset, enabled)
                    } else {
                        motionEngine.transitionTo(buildManualPresentation(manualState), springPreset, enabled)
                    }
                }
            },
            isDarkTheme = isDarkTheme,
            onToggleDarkTheme = onToggleTheme,
            gesturePolarity = gesturePolarity,
            onSelectPolarity = { gesturePolarity = it },
            hapticTouchSpeed = hapticTouchSpeed,
            onSelectHapticSpeed = { hapticTouchSpeed = it },
            fullScreenMode = fullScreenMode,
            onToggleFullScreenMode = { enabled ->
                fullScreenMode = enabled
                controller.setFullScreenMode(enabled)
                lastGesture = GestureEventTelemetry(
                    label = if (enabled) "Full-Screen Mode Enabled" else "Full-Screen Mode Disabled",
                    detail = if (enabled) "Panels collapsed · idle aperture passes through" else "Live Activities restored",
                    timestampMs = System.currentTimeMillis(),
                )
            },
            onRunScenario = ::runScenario,
            onDirectionalMinimize = { direction ->
                if (fullScreenMode) {
                    fullScreenMode = false
                    controller.setFullScreenMode(false)
                }
                if (controller.activeRecordCount == 0) {
                    Phase2Samples.startMusic(controller, SystemIslandClock)
                }
                motionEngine.applyDirectionalMinimizeMomentum(
                    directionSign = direction.horizontalSign,
                    reducedMotion = reducedMotion,
                )
                lastGesture = GestureEventTelemetry(
                    label = "Directional Minimize (${direction.label})",
                    detail = if (reducedMotion) "Reduced Motion (no momentum)" else "Asymmetric flank impulse injected",
                    timestampMs = System.currentTimeMillis(),
                )
            },
            differentiateWithoutColor = differentiateWithoutColor,
            onToggleDifferentiateWithoutColor = { differentiateWithoutColor = it },
            manualState = manualState,
            manualGapDp = manualGapDp,
            isManualScrub = isManualScrubActive,
            expandedHeightDp = expandedHeightDp,
            alertVariant = alertVariant,
            showSlotGuides = showSlotGuides,
            onToggleSlotGuides = { showSlotGuides = !showSlotGuides },
            onSelectManualState = { state ->
                manualState = state
                isManualScrubActive = false
                if (state == PhysicsManualState.Minimal) {
                    manualGapDp = IslandMetrics.MINIMAL_ORB_DEFAULT_GAP_DP
                }
                motionEngine.transitionTo(buildManualPresentation(state), springPreset, reducedMotion)
            },
            onScrubOrbGap = { gap ->
                manualState = PhysicsManualState.Minimal
                isManualScrubActive = true
                manualGapDp = gap
                motionEngine.setManualOrbGap(gap, springPreset, reducedMotion)
            },
            onSelectExpandedHeight = { h ->
                expandedHeightDp = h
                manualState = PhysicsManualState.Expanded
                isManualScrubActive = false
                motionEngine.transitionTo(IslandPresentationState.Expanded(heightDp = h), springPreset, reducedMotion)
            },
            onSelectAlertVariant = { variant ->
                alertVariant = variant
                manualState = PhysicsManualState.Alert
                isManualScrubActive = false
                motionEngine.transitionTo(IslandPresentationState.Alert(variant = variant), springPreset, reducedMotion)
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun MainSlotGeometryOverlay(slot: MainSlotGeometry) {
    val accent = Color(0xFF4FC3F7)
    val deadZoneAccent = Color(0xFFFF6E6E)
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(
                width = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
            drawRoundRect(
                color = accent.copy(alpha = 0.7f),
                topLeft = Offset(0.5f, 0.5f),
                size = Size(size.width - 1f, size.height - 1f),
                cornerRadius = CornerRadius(slot.cornerRadiusDp.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
            val camX = (slot.cameraDeadZone.left - slot.bounds.left).dp.toPx()
            val camY = (slot.cameraDeadZone.top - slot.bounds.top).dp.toPx()
            val camW = slot.cameraDeadZone.width.dp.toPx()
            val camH = slot.cameraDeadZone.height.dp.toPx()
            drawRoundRect(
                color = deadZoneAccent.copy(alpha = 0.75f),
                topLeft = Offset(camX, camY),
                size = Size(camW, camH),
                cornerRadius = CornerRadius(18.5.dp.toPx() * slot.scale),
                style = stroke,
            )
            if (slot.bounds.height >= 72f * slot.scale) {
                val margin = 20f * slot.scale
                val marginPx = margin.dp.toPx()
                val innerRadius = IslandMetrics.concentricRadius(slot.cornerRadiusDp, margin).dp.toPx()
                if (size.width > marginPx * 2f && size.height > marginPx * 2f) {
                    drawRoundRect(
                        color = Color(0xFF81C784).copy(alpha = 0.7f),
                        topLeft = Offset(marginPx, marginPx),
                        size = Size(size.width - marginPx * 2f, size.height - marginPx * 2f),
                        cornerRadius = CornerRadius(innerRadius),
                        style = stroke,
                    )
                }
            }
        }
        if (slot.bounds.height >= 72f * slot.scale) {
            val innerR = IslandMetrics.concentricRadius(slot.cornerRadiusDp, 20f * slot.scale)
            Text(
                text = String.format(Locale.US, "LAYER 2 CRISP · R_in = %.0fdp", innerR / slot.scale),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun OrbSlotGeometryOverlay(@Suppress("UNUSED_PARAMETER") orb: OrbGeometry) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0xFF4FC3F7).copy(alpha = 0.85f),
                radius = (size.minDimension * 0.5f) - 1.dp.toPx(),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Text(
            text = "2",
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}
