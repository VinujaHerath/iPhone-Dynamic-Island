package com.vinujaherath.dynamicisland.simulator

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.debug.Phase2EngineControls
import com.vinujaherath.dynamicisland.engine.ActivityError
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.engine.SystemIslandClock
import com.vinujaherath.dynamicisland.geometry.AlertVariant
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.gestures.GesturePolarity
import com.vinujaherath.dynamicisland.gestures.HapticTouchSpeed
import com.vinujaherath.dynamicisland.gestures.MinimizeDirection
import com.vinujaherath.dynamicisland.physics.SpringPreset
import java.util.Locale
import kotlin.math.abs

enum class SimulatorTab(val label: String) {
    Playground("Playground"),
    Engine("Engine"),
    PhysicsLab("Physics Lab"),
}

enum class PlaygroundScenario(val label: String) {
    SoloMusic("Solo Music"),
    MusicTimerSplit("Music + Timer Split"),
    ThreeActivityOverflow("3-Activity Overflow"),
    IncomingCallPreemption("Incoming Call"),
    StaleDeliveryAlert("Stale Delivery Alert"),
    ResetIdle("Reset Idle"),
}

enum class PhysicsManualState(val label: String) {
    Idle("Idle"),
    Compact("Compact"),
    Minimal("Minimal (Split)"),
    Expanded("Expanded"),
    Alert("Alert"),
}

/**
 * Unified 3-tab bottom playground dock:
 * - **Tab 1 — Playground:** One-tap scenarios, directional minimize impulses, gesture polarity,
 *   Haptic Touch speed, spring presets, Full-Screen Mode, Light/Dark, Reduced Motion.
 * - **Tab 2 — Engine:** Full Phase 2 controls (all 4 domains, Tier 1 alerts, validation guards,
 *   foreground suppression, reversible dismissal, privacy dots + Differentiate Without Color).
 * - **Tab 3 — Physics Lab:** Full Phase 1 controls (manual state override, 0–24 dp Orb Gap
 *   meniscus scrubber, Layer 2 slot/concentric guide overlay, live ODE & SDF telemetry).
 */
@Composable
fun SimulatorDock(
    selectedTab: SimulatorTab,
    onSelectTab: (SimulatorTab) -> Unit,
    isDockExpanded: Boolean,
    onToggleDockExpanded: () -> Unit,
    // Shared state
    frame: IslandHullFrame,
    snapshot: ArbitrationSnapshot,
    lastError: ActivityError?,
    controller: DynamicIslandController,
    isAgslActive: Boolean,
    springPreset: SpringPreset,
    onSelectSpringPreset: (SpringPreset) -> Unit,
    reducedMotion: Boolean,
    onToggleReducedMotion: (Boolean) -> Unit,
    isDarkTheme: Boolean,
    onToggleDarkTheme: (Boolean) -> Unit,
    // Playground (Tab 1) state
    gesturePolarity: GesturePolarity,
    onSelectPolarity: (GesturePolarity) -> Unit,
    hapticTouchSpeed: HapticTouchSpeed,
    onSelectHapticSpeed: (HapticTouchSpeed) -> Unit,
    fullScreenMode: Boolean,
    onToggleFullScreenMode: (Boolean) -> Unit,
    onRunScenario: (PlaygroundScenario) -> Unit,
    onDirectionalMinimize: (MinimizeDirection) -> Unit,
    // Engine (Tab 2) state
    differentiateWithoutColor: Boolean,
    onToggleDifferentiateWithoutColor: (Boolean) -> Unit,
    // Physics Lab (Tab 3) state
    manualState: PhysicsManualState,
    manualGapDp: Float,
    isManualScrub: Boolean,
    expandedHeightDp: Float,
    alertVariant: AlertVariant,
    showSlotGuides: Boolean,
    onToggleSlotGuides: () -> Unit,
    onSelectManualState: (PhysicsManualState) -> Unit,
    onScrubOrbGap: (Float) -> Unit,
    onSelectExpandedHeight: (Float) -> Unit,
    onSelectAlertVariant: (AlertVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top bar: 3-tab selector + compact collapse/expand button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        SimulatorTab.entries.forEach { tab ->
                            val selected = tab == selectedTab
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .clickable {
                                        onSelectTab(tab)
                                        if (!isDockExpanded) onToggleDockExpanded()
                                    },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onToggleDockExpanded),
                ) {
                    Text(
                        text = if (isDockExpanded) "Hide" else "Show",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }

            if (isDockExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 315.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (selectedTab) {
                        SimulatorTab.Playground -> PlaygroundTabContent(
                            gesturePolarity = gesturePolarity,
                            onSelectPolarity = onSelectPolarity,
                            hapticTouchSpeed = hapticTouchSpeed,
                            onSelectHapticSpeed = onSelectHapticSpeed,
                            springPreset = springPreset,
                            onSelectSpringPreset = onSelectSpringPreset,
                            fullScreenMode = fullScreenMode,
                            onToggleFullScreenMode = onToggleFullScreenMode,
                            isDarkTheme = isDarkTheme,
                            onToggleDarkTheme = onToggleDarkTheme,
                            reducedMotion = reducedMotion,
                            onToggleReducedMotion = onToggleReducedMotion,
                            onRunScenario = onRunScenario,
                            onDirectionalMinimize = onDirectionalMinimize,
                        )

                        SimulatorTab.Engine -> {
                            EngineCompactTelemetryStrip(
                                frame = frame,
                                snapshot = snapshot,
                                isAgslActive = isAgslActive,
                            )
                            Phase2EngineControls(
                                controller = controller,
                                snapshot = snapshot,
                                lastError = lastError,
                                differentiateWithoutColor = differentiateWithoutColor,
                                onToggleDifferentiateWithoutColor = onToggleDifferentiateWithoutColor,
                                clock = SystemIslandClock,
                            )
                        }

                        SimulatorTab.PhysicsLab -> PhysicsLabTabContent(
                            frame = frame,
                            isAgslActive = isAgslActive,
                            manualState = manualState,
                            manualGapDp = manualGapDp,
                            isManualScrub = isManualScrub,
                            springPreset = springPreset,
                            reducedMotion = reducedMotion,
                            expandedHeightDp = expandedHeightDp,
                            alertVariant = alertVariant,
                            showSlotGuides = showSlotGuides,
                            onToggleSlotGuides = onToggleSlotGuides,
                            onSelectManualState = onSelectManualState,
                            onSelectPreset = onSelectSpringPreset,
                            onScrubOrbGap = onScrubOrbGap,
                            onToggleReducedMotion = onToggleReducedMotion,
                            onSelectExpandedHeight = onSelectExpandedHeight,
                            onSelectAlertVariant = onSelectAlertVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaygroundTabContent(
    gesturePolarity: GesturePolarity,
    onSelectPolarity: (GesturePolarity) -> Unit,
    hapticTouchSpeed: HapticTouchSpeed,
    onSelectHapticSpeed: (HapticTouchSpeed) -> Unit,
    springPreset: SpringPreset,
    onSelectSpringPreset: (SpringPreset) -> Unit,
    fullScreenMode: Boolean,
    onToggleFullScreenMode: (Boolean) -> Unit,
    isDarkTheme: Boolean,
    onToggleDarkTheme: (Boolean) -> Unit,
    reducedMotion: Boolean,
    onToggleReducedMotion: (Boolean) -> Unit,
    onRunScenario: (PlaygroundScenario) -> Unit,
    onDirectionalMinimize: (MinimizeDirection) -> Unit,
) {
    // 1. One-tap Scenarios
    DockSectionTitle("ONE-TAP SCENARIOS")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PlaygroundScenario.entries.forEach { scenario ->
            DockActionChip(
                label = scenario.label,
                emphasized = scenario != PlaygroundScenario.ResetIdle,
                onClick = { onRunScenario(scenario) },
            )
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // 2. Directional App-to-Island Minimize Momentum
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockSectionTitle("DIRECTIONAL MINIMIZE")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MinimizeDirection.entries.forEach { dir ->
                DockActionChip(
                    label = dir.label,
                    emphasized = false,
                    onClick = { onDirectionalMinimize(dir) },
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // 3. Gesture Polarity
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockSectionTitle("GESTURE POLARITY")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GesturePolarity.entries.forEach { polarity ->
                DockSelectableChip(
                    label = polarity.label,
                    selected = gesturePolarity == polarity,
                    onClick = { onSelectPolarity(polarity) },
                )
            }
        }
    }

    // 4. Haptic Touch Speed
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockSectionTitle("HAPTIC TOUCH")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HapticTouchSpeed.entries.forEach { speed ->
                DockSelectableChip(
                    label = "${speed.label} ${speed.holdDurationMs}ms",
                    selected = hapticTouchSpeed == speed,
                    onClick = { onSelectHapticSpeed(speed) },
                )
            }
        }
    }

    // 5. Spring Preset
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockSectionTitle("SPRING PRESET")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SpringPreset.entries.forEach { preset ->
                DockSelectableChip(
                    label = preset.label,
                    selected = springPreset == preset,
                    onClick = { onSelectSpringPreset(preset) },
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // 6. Environment Toggles (Full-Screen, Theme, Reduced Motion)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DockToggleChip(
            label = if (fullScreenMode) "Full-Screen Mode: ON" else "Full-Screen Mode",
            selected = fullScreenMode,
            onClick = { onToggleFullScreenMode(!fullScreenMode) },
        )
        DockToggleChip(
            label = if (isDarkTheme) "Theme: Dark" else "Theme: Light",
            selected = isDarkTheme,
            onClick = { onToggleDarkTheme(!isDarkTheme) },
        )
        DockToggleChip(
            label = if (reducedMotion) "Reduced Motion: ON" else "Reduced Motion",
            selected = reducedMotion,
            onClick = { onToggleReducedMotion(!reducedMotion) },
        )
    }
}

@Composable
private fun EngineCompactTelemetryStrip(
    frame: IslandHullFrame,
    snapshot: ArbitrationSnapshot,
    isAgslActive: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = String.format(
                    Locale.US,
                    "%s · Slots:%d · Overflow:%d · Privacy:%s",
                    snapshot.activeTier.name,
                    snapshot.visibleSlots.size,
                    snapshot.overflowStack.size,
                    snapshot.privacyDotPlacement.name,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Clock:%s · Spring:%s · Renderer:%s",
                    if (snapshot.hasActiveVisibleTimer) "1 Hz" else "0 Hz",
                    if (frame.isSettled) "0 Hz" else "ACTIVE",
                    if (isAgslActive) "AGSL SDF" else "2D SDF",
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhysicsLabTabContent(
    frame: IslandHullFrame,
    isAgslActive: Boolean,
    manualState: PhysicsManualState,
    manualGapDp: Float,
    isManualScrub: Boolean,
    springPreset: SpringPreset,
    reducedMotion: Boolean,
    expandedHeightDp: Float,
    alertVariant: AlertVariant,
    showSlotGuides: Boolean,
    onToggleSlotGuides: () -> Unit,
    onSelectManualState: (PhysicsManualState) -> Unit,
    onSelectPreset: (SpringPreset) -> Unit,
    onScrubOrbGap: (Float) -> Unit,
    onToggleReducedMotion: (Boolean) -> Unit,
    onSelectExpandedHeight: (Float) -> Unit,
    onSelectAlertVariant: (AlertVariant) -> Unit,
) {
    val s = frame.scale
    val pillW = frame.mainSlot.bounds.width / s
    val pillH = frame.mainSlot.bounds.height / s
    val pillR = frame.mainSlot.cornerRadiusDp / s
    val primaryOrb = frame.detachedOrbs.firstOrNull()
    val orbGapUnscaled = primaryOrb?.let { it.gapDp / s }
    val meniscus = when {
        primaryOrb == null -> "TUCKED"
        primaryOrb.isSevered -> "SEVERED"
        orbGapUnscaled != null && orbGapUnscaled >= 6.5f -> "PINCHING"
        else -> "BRIDGED"
    }

    // Live ODE & SDF telemetry readout
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${if (isAgslActive) "AGSL SDF" else "2D SDF"} · ${if (frame.isSettled) "SETTLED 0 Hz" else "SPRING ACTIVE"}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary,
                )
                DockToggleChip(
                    label = if (showSlotGuides) "L2 Guides: ON" else "L2 Guides",
                    selected = showSlotGuides,
                    onClick = onToggleSlotGuides,
                )
            }
            Text(
                text = String.format(
                    Locale.US,
                    "Pill %.1f×%.1f dp · R=%.1f · |v|=%.1f · Meniscus:%s",
                    pillW,
                    pillH,
                    pillR,
                    frame.peakVelocityDpPerSec,
                    meniscus,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    DockSectionTitle("MANUAL STATE OVERRIDE")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PhysicsManualState.entries.forEach { tab ->
            DockSelectableChip(
                label = tab.label,
                selected = manualState == tab && !isManualScrub,
                onClick = { onSelectManualState(tab) },
            )
        }
    }

    if (manualState == PhysicsManualState.Expanded && !isManualScrub) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DockSectionTitle("HEIGHT")
            listOf(84f, 124f, 160f).forEach { h ->
                DockToggleChip(
                    label = "${h.toInt()} dp",
                    selected = abs(expandedHeightDp - h) < 0.5f,
                    onClick = { onSelectExpandedHeight(h) },
                )
            }
        }
    } else if (manualState == PhysicsManualState.Alert && !isManualScrub) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DockSectionTitle("ALERT SHAPE")
            DockToggleChip(
                label = "Banner 260×44",
                selected = alertVariant == AlertVariant.WideBanner,
                onClick = { onSelectAlertVariant(AlertVariant.WideBanner) },
            )
            DockToggleChip(
                label = "Square 180×180",
                selected = alertVariant == AlertVariant.SquareCard,
                onClick = { onSelectAlertVariant(AlertVariant.SquareCard) },
            )
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockSectionTitle("SPRING PRESET")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SpringPreset.entries.forEach { preset ->
                DockSelectableChip(
                    label = preset.label,
                    selected = springPreset == preset,
                    onClick = { onSelectPreset(preset) },
                )
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockSectionTitle("MANUAL ORB GAP (0–24 DP MENISCUS SCRUB)")
            Text(
                text = String.format(Locale.US, "%.1f dp", manualGapDp),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = manualGapDp,
            onValueChange = onScrubOrbGap,
            valueRange = IslandMetrics.MANUAL_ORB_GAP_MIN_DP..IslandMetrics.MANUAL_ORB_GAP_MAX_DP,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0 dp (Merged)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("8.0 dp Pinch-off", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text("24 dp (Split)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Reduced Motion",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Bypasses spring oscillation and snaps/cross-fades cleanly",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(checked = reducedMotion, onCheckedChange = onToggleReducedMotion)
    }
}

@Composable
private fun DockSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DockSelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun DockActionChip(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun DockToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}
