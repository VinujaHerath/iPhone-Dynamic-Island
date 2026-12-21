package com.vinujaherath.dynamicisland.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.ActivityAlertConfig
import com.vinujaherath.dynamicisland.engine.ActivityCategory
import com.vinujaherath.dynamicisland.engine.ActivityError
import com.vinujaherath.dynamicisland.engine.ActivityIntentCommand
import com.vinujaherath.dynamicisland.engine.ActivityStyle
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.engine.CallPhase
import com.vinujaherath.dynamicisland.engine.ContentState
import com.vinujaherath.dynamicisland.engine.DeliveryStage
import com.vinujaherath.dynamicisland.engine.DismissalPolicy
import com.vinujaherath.dynamicisland.engine.DynamicIslandController
import com.vinujaherath.dynamicisland.engine.DynamicPayload
import com.vinujaherath.dynamicisland.engine.IslandClock
import com.vinujaherath.dynamicisland.engine.PrivacyDotPlacement
import com.vinujaherath.dynamicisland.engine.ResolvedActivitySlot
import com.vinujaherath.dynamicisland.engine.StaticAttributes
import com.vinujaherath.dynamicisland.engine.StaticPayload
import com.vinujaherath.dynamicisland.engine.SystemAlert
import com.vinujaherath.dynamicisland.engine.SystemIslandClock
import com.vinujaherath.dynamicisland.engine.TimerInterval
import com.vinujaherath.dynamicisland.engine.ZeroPollingClock
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry
import java.util.Locale
import kotlin.math.max

/**
 * Sample activity identifiers and factories used exclusively by the Phase 2 debug harness.
 */
object Phase2Samples {
    const val APP_MUSIC = "com.example.music"
    const val APP_TIMER = "com.example.timer"
    const val APP_DELIVERY = "com.example.delivery"
    const val APP_CALL = "com.example.phone"

    const val ID_MUSIC = "act-music"
    const val ID_TIMER = "act-timer"
    const val ID_DELIVERY = "act-delivery"
    const val ID_CALL = "act-call"

    fun startMusic(controller: DynamicIslandController, clock: IslandClock = SystemIslandClock) {
        val now = clock.nowEpochMs()
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = ID_MUSIC,
                appId = APP_MUSIC,
                appName = "Music",
                deepLinkUri = "music://now-playing",
                category = ActivityCategory.AsyncTelemetry,
                style = ActivityStyle.Standard,
                payload = StaticPayload.Media(
                    trackId = "trk-01",
                    title = "Midnight City",
                    artist = "M83",
                    album = "Hurry Up, We're Dreaming",
                ),
            ),
            initialState = ContentState(
                timestampEpochMs = now,
                relevanceScore = 10.0,
                timerInterval = TimerInterval(
                    startEpochMs = now - 42_000L,
                    endEpochMs = now + 201_000L,
                    pauseEpochMs = null,
                    countsDown = false,
                ),
                payload = DynamicPayload.Media(
                    isPlaying = true,
                    playbackRate = 1f,
                    elapsedMs = 42_000L,
                    durationMs = 243_000L,
                    subtitle = "Lossless",
                ),
            ),
        )
    }

    fun startTimer(
        controller: DynamicIslandController,
        durationMs: Long = 75_000L,
        clock: IslandClock = SystemIslandClock,
    ) {
        val now = clock.nowEpochMs()
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = ID_TIMER,
                appId = APP_TIMER,
                appName = "Timer",
                deepLinkUri = "clock://timer/$ID_TIMER",
                category = ActivityCategory.UserInitiatedTask,
                style = ActivityStyle.Standard,
                payload = StaticPayload.Timer(
                    label = "Kitchen",
                    totalDurationMs = durationMs,
                ),
            ),
            initialState = ContentState(
                timestampEpochMs = now,
                relevanceScore = 15.0,
                timerInterval = TimerInterval(
                    startEpochMs = now,
                    endEpochMs = now + durationMs,
                    pauseEpochMs = null,
                    countsDown = true,
                ),
                payload = DynamicPayload.Timer(isPaused = false),
            ),
        )
    }

    fun startDelivery(controller: DynamicIslandController, clock: IslandClock = SystemIslandClock) {
        val now = clock.nowEpochMs()
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = ID_DELIVERY,
                appId = APP_DELIVERY,
                appName = "Delivery",
                deepLinkUri = "delivery://order/ORD-402",
                category = ActivityCategory.AsyncTelemetry,
                style = ActivityStyle.Standard,
                payload = StaticPayload.Delivery(
                    orderId = "ORD-402",
                    merchantName = "Blue Bottle",
                    itemSummary = "2 items",
                ),
            ),
            initialState = ContentState(
                timestampEpochMs = now,
                staleDateEpochMs = now + 45_000L,
                relevanceScore = 12.0,
                payload = DynamicPayload.Delivery(
                    stage = DeliveryStage.Preparing,
                    etaMinutes = 14,
                    statusText = "Preparing",
                    courierName = "Maya",
                    progress = 0.35f,
                ),
            ),
        )
    }

    fun advanceDeliveryStage(
        controller: DynamicIslandController,
        nextStageIndex: Int,
        clock: IslandClock = SystemIslandClock,
    ) {
        val current = controller.getActivity(ID_DELIVERY) ?: return
        val now = max(clock.nowEpochMs(), current.contentState.timestampEpochMs + 1L)
        val stages = DeliveryStage.entries
        val stage = stages[nextStageIndex % stages.size]
        val eta = when (stage) {
            DeliveryStage.Confirmed -> 18
            DeliveryStage.Preparing -> 14
            DeliveryStage.PickedUp -> 8
            DeliveryStage.Arriving -> 2
            DeliveryStage.Delivered -> 0
        }
        val progress = when (stage) {
            DeliveryStage.Confirmed -> 0.15f
            DeliveryStage.Preparing -> 0.35f
            DeliveryStage.PickedUp -> 0.65f
            DeliveryStage.Arriving -> 0.90f
            DeliveryStage.Delivered -> 1.0f
        }
        controller.updateActivity(
            activityId = ID_DELIVERY,
            newState = current.contentState.copy(
                timestampEpochMs = now,
                staleDateEpochMs = now + 45_000L,
                alertConfig = null,
                payload = DynamicPayload.Delivery(
                    stage = stage,
                    etaMinutes = eta,
                    statusText = stage.name,
                    courierName = "Maya",
                    progress = progress,
                ),
            ),
        )
    }

    fun setDeliveryStaleNow(controller: DynamicIslandController, clock: IslandClock = SystemIslandClock) {
        val current = controller.getActivity(ID_DELIVERY) ?: return
        val now = max(clock.nowEpochMs(), current.contentState.timestampEpochMs + 1L)
        controller.updateActivity(
            activityId = ID_DELIVERY,
            newState = current.contentState.copy(
                timestampEpochMs = now,
                staleDateEpochMs = now,
                alertConfig = null,
            ),
        )
    }

    fun sendDeliveryAlertUpdate(controller: DynamicIslandController, clock: IslandClock = SystemIslandClock) {
        val current = controller.getActivity(ID_DELIVERY) ?: return
        val now = max(clock.nowEpochMs(), current.contentState.timestampEpochMs + 1L)
        controller.updateActivity(
            activityId = ID_DELIVERY,
            newState = current.contentState.copy(
                timestampEpochMs = now,
                staleDateEpochMs = now + 60_000L,
                relevanceScore = 30.0,
                alertConfig = ActivityAlertConfig(
                    title = "Driver Arriving",
                    body = "Maya is 1 min away",
                    expandDurationMs = 4_000L,
                ),
                payload = DynamicPayload.Delivery(
                    stage = DeliveryStage.Arriving,
                    etaMinutes = 1,
                    statusText = "Arriving",
                    courierName = "Maya",
                    progress = 0.95f,
                ),
            ),
        )
    }

    fun startCall(controller: DynamicIslandController, clock: IslandClock = SystemIslandClock) {
        val now = clock.nowEpochMs()
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = ID_CALL,
                appId = APP_CALL,
                appName = "Phone",
                deepLinkUri = "tel://+15550199",
                category = ActivityCategory.RealTimeSession,
                style = ActivityStyle.Standard,
                payload = StaticPayload.Call(
                    callerName = "Alex Chen",
                    callerHandle = "Mobile",
                    isVideo = false,
                ),
            ),
            initialState = ContentState(
                timestampEpochMs = now,
                relevanceScore = 50.0,
                timerInterval = TimerInterval(
                    startEpochMs = now,
                    endEpochMs = null,
                    pauseEpochMs = null,
                    countsDown = false,
                ),
                payload = DynamicPayload.Call(
                    phase = CallPhase.Connected,
                    isMuted = false,
                    isSpeakerOn = false,
                ),
            ),
        )
    }

    fun triggerOversizedPayloadTest(
        controller: DynamicIslandController,
        clock: IslandClock = SystemIslandClock,
    ) {
        val now = clock.nowEpochMs()
        val hugeText = "X".repeat(4_500)
        controller.startActivity(
            attributes = StaticAttributes(
                activityId = "act-oversized-$now",
                appId = APP_DELIVERY,
                appName = "StressTest",
                deepLinkUri = "test://4kb",
                category = ActivityCategory.AsyncTelemetry,
                payload = StaticPayload.Delivery(
                    orderId = "BIG",
                    merchantName = "Overflow Merchant",
                    itemSummary = hugeText,
                ),
            ),
            initialState = ContentState(
                timestampEpochMs = now,
                payload = DynamicPayload.Delivery(
                    stage = DeliveryStage.Confirmed,
                    etaMinutes = 5,
                    statusText = "Testing 4KB ceiling",
                ),
            ),
        )
    }

    fun triggerDuplicateTimestampTest(
        controller: DynamicIslandController,
        clock: IslandClock = SystemIslandClock,
    ) {
        val target = controller.allActivities().firstOrNull { !it.isEnded }
        if (target != null) {
            // Re-submit the exact current timestampEpochMs to trigger StaleOrDuplicateTimestamp
            controller.updateActivity(
                activityId = target.activityId,
                newState = target.contentState,
            )
        } else {
            startDelivery(controller, clock)
            val created = controller.getActivity(ID_DELIVERY) ?: return
            controller.updateActivity(
                activityId = ID_DELIVERY,
                newState = created.contentState,
            )
        }
    }
}

/**
 * Minimal unblurred Layer 2 diagnostic labels for Phase 2 Engine verification.
 * Intentionally plain monospace tags/timers—polished Phase 3 UI cards come next.
 */
@Composable
fun EngineMainSlotLabel(
    slotGeometry: MainSlotGeometry,
    snapshot: ArbitrationSnapshot,
    clockNowMs: Long,
) {
    val activeAlert = snapshot.activeSystemAlert
    val expanded = snapshot.expandedSlot
    val primary = snapshot.primarySlot

    Box(modifier = Modifier.fillMaxSize()) {
        // Privacy indicator rendered inside camera bridge ONLY when completely Idle
        if (snapshot.privacyDotPlacement == PrivacyDotPlacement.InsideBridge) {
            val dotColor = if (snapshot.privacySensors.cameraActive) {
                Color(0xFF30D158) // Camera green
            } else {
                Color(0xFFFF9F0A) // Microphone orange
            }
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            return@Box
        }

        when {
            activeAlert != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = activeAlert.title.uppercase(Locale.US),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = activeAlert.subtitle,
                        color = Color(0xFFA8C7FA),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
            }

            expanded != null -> {
                val timerText = formatSlotTimer(expanded, clockNowMs)
                val statusTag = buildSlotSummaryTag(expanded, clockNowMs)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = expanded.record.staticAttributes.appName.uppercase(Locale.US),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (expanded.isAlertExpanded) {
                                "TIER 2 ALERT"
                            } else {
                                expanded.record.staticAttributes.category.name.uppercase(Locale.US)
                            },
                            color = if (expanded.isAlertExpanded) Color(0xFFFFD60A) else Color(0xFF81C784),
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = statusTag,
                            color = if (expanded.isStale) Color(0xFFFFB74D) else Color.White.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (timerText != null) {
                            Text(
                                text = "NATIVE CLOCK: $timerText",
                                color = Color(0xFFA8C7FA),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }

                    Text(
                        text = String.format(
                            Locale.US,
                            "SCORE %.1f • %d B • %s",
                            expanded.effectiveRelevanceScore,
                            expanded.record.serializedByteSize,
                            if (expanded.isStale) "STALE" else "FRESH",
                        ),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            primary != null -> {
                val leadingLabel = shortAppCode(primary)
                val trailingLabel = formatSlotTimer(primary, clockNowMs)
                    ?: if (primary.isStale) "STALE" else shortDynamicStatus(primary)

                if (slotGeometry.leadingWing.width >= 30f * slotGeometry.scale) {
                    Text(
                        text = leadingLabel,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 10.dp),
                    )
                }
                if (slotGeometry.trailingWing.width >= 30f * slotGeometry.scale) {
                    Text(
                        text = trailingLabel,
                        color = if (primary.isStale) Color(0xFFFFB74D) else Color(0xFFA8C7FA),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun EngineOrbSlotLabel(
    @Suppress("UNUSED_PARAMETER") orbGeometry: OrbGeometry,
    snapshot: ArbitrationSnapshot,
    clockNowMs: Long,
) {
    val orbSlot = snapshot.detachedOrbSlots.firstOrNull() ?: return
    val text = formatSlotTimer(orbSlot, clockNowMs)?.takeLast(5)
        ?: if (orbSlot.isStale) "!" else shortAppCode(orbSlot)
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (orbSlot.isStale) Color(0xFFFFB74D) else Color.White,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Renders the relocated privacy dot in the outer status-bar strip whenever any activity or alert
 * occupies the Dynamic Island (`PrivacyDotPlacement.OutsideStatusBar`).
 */
@Composable
fun OutsideStatusBarPrivacyDot(
    snapshot: ArbitrationSnapshot,
    frame: IslandHullFrame,
    topOriginPadding: Dp,
    maxViewportWidthDp: Float,
    modifier: Modifier = Modifier,
) {
    if (snapshot.privacyDotPlacement != PrivacyDotPlacement.OutsideStatusBar) return
    val dotColor = if (snapshot.privacySensors.cameraActive) {
        Color(0xFF30D158)
    } else {
        Color(0xFFFF9F0A)
    }
    val rightEdgeDp = max(
        frame.mainSlot.bounds.right,
        frame.detachedOrbs.maxOfOrNull { it.bounds.right } ?: frame.mainSlot.bounds.right,
    )
    val clampedX = (rightEdgeDp + 10f).coerceAtMost(maxViewportWidthDp * 0.5f - 10f)
    val yCenter = topOriginPadding + (frame.mainSlot.cameraDeadZone.height * 0.5f).dp - 3.5.dp
    Box(
        modifier = modifier
            .offset(x = clampedX.dp, y = yCenter)
            .size(7.dp)
            .clip(CircleShape)
            .background(dotColor),
    )
}

@Composable
fun EngineTelemetryPanel(
    frame: IslandHullFrame,
    snapshot: ArbitrationSnapshot,
    clockNowMs: Long,
    isAgslActive: Boolean,
    isDarkTheme: Boolean,
    showSlotGuides: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onToggleSlotGuides: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryText = snapshot.activeSystemAlert?.let { "T1:${it.title}" }
        ?: snapshot.expandedSlot?.let { "EXP:${shortAppCode(it)}${if (it.isStale) "[STALE]" else ""}" }
        ?: snapshot.primarySlot?.let {
            val t = formatSlotTimer(it, clockNowMs)?.let { tm -> " $tm" }.orEmpty()
            "${shortAppCode(it)}$t${if (it.isStale) "[STALE]" else ""}"
        }
        ?: "NONE"

    val orbText = snapshot.detachedOrbSlots.firstOrNull()?.let {
        val t = formatSlotTimer(it, clockNowMs)?.let { tm -> " $tm" }.orEmpty()
        "${shortAppCode(it)}$t${if (it.isStale) "[STALE]" else ""}"
    } ?: "NONE"

    val tickerLabel = if (snapshot.hasActiveVisibleTimer) "CLOCK: 1 Hz" else "CLOCK: 0 Hz"

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = snapshot.activeTier.name.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "$tickerLabel • ${if (frame.isSettled) "0Hz" else "SPRING"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EngineSmallPill(
                        label = if (showSlotGuides) "L2 On" else "L2",
                        selected = showSlotGuides,
                        onClick = onToggleSlotGuides,
                    )
                    EngineSmallPill(
                        label = if (isDarkTheme) "Dark" else "Light",
                        selected = isDarkTheme,
                        onClick = { onToggleTheme(!isDarkTheme) },
                    )
                }
            }

            Text(
                text = "Primary: $primaryText  |  Orb: $orbText  |  Overflow: ${snapshot.overflowStack.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val dismissedCount = snapshot.dismissedActivityIds.size
            val suppressedCount = snapshot.suppressedActivityIds.size
            Text(
                text = "Privacy: ${snapshot.privacyDotPlacement.name} • Suppressed: $suppressedCount • Dismissed: $dismissedCount • ${if (isAgslActive) "AGSL" else "2D"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Phase2EngineControls(
    controller: DynamicIslandController,
    snapshot: ArbitrationSnapshot,
    lastError: ActivityError?,
    differentiateWithoutColor: Boolean,
    onToggleDifferentiateWithoutColor: (Boolean) -> Unit,
    clock: IslandClock = SystemIslandClock,
) {
    var deliveryStageIdx by remember { mutableIntStateOf(1) }
    var silentActive by remember { mutableStateOf(true) }
    var selectedForegroundApp by remember { mutableStateOf<String?>(null) }

    val musicRec = controller.getActivity(Phase2Samples.ID_MUSIC)?.takeIf { !it.isEnded }
    val timerRec = controller.getActivity(Phase2Samples.ID_TIMER)?.takeIf { !it.isEnded }
    val deliveryRec = controller.getActivity(Phase2Samples.ID_DELIVERY)?.takeIf { !it.isEnded }
    val callRec = controller.getActivity(Phase2Samples.ID_CALL)?.takeIf { !it.isEnded }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Validation error banner
        if (lastError != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFDC2626).copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { controller.clearLastError() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "REJECTED: ${lastError.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFEF4444),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "CLEAR",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFEF4444),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        // Quick Expanded Card Inspection Toggle (temporary until Phase 4 Haptic Touch lands)
        val isExpanded = snapshot.expandedSlot != null
        val canToggleExpand = isExpanded || snapshot.primarySlot != null
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("LIVE ACTIVITIES (START / UPDATE / END)")
            EngineSmallPill(
                label = if (isExpanded) "Collapse" else "Expand Primary",
                selected = isExpanded,
                onClick = {
                    if (canToggleExpand) {
                        controller.toggleExpandPrimary()
                    }
                },
            )
        }

        ActivityRow(
            title = "Music",
            badge = "Async • 156dp",
            isRunning = musicRec != null,
        ) {
            val isPlaying = (musicRec?.contentState?.payload as? DynamicPayload.Media)?.isPlaying == true
            if (musicRec == null) {
                EngineActionChip("Start") { Phase2Samples.startMusic(controller, clock) }
            } else {
                EngineActionChip(if (isPlaying) "Pause" else "Play") {
                    controller.dispatchCommand(
                        ActivityIntentCommand.SetPlaybackState(
                            activityId = Phase2Samples.ID_MUSIC,
                            isPlaying = !isPlaying,
                        ),
                    )
                }
                EngineActionChip("Expand") { controller.expandActivity(Phase2Samples.ID_MUSIC) }
                EngineActionChip("End") {
                    controller.endActivity(Phase2Samples.ID_MUSIC, DismissalPolicy.DefaultLinger)
                }
            }
        }

        ActivityRow(
            title = "Timer",
            badge = "Task • 108dp",
            isRunning = timerRec != null,
        ) {
            val isPaused = (timerRec?.contentState?.payload as? DynamicPayload.Timer)?.isPaused == true
            if (timerRec == null) {
                EngineActionChip("Start 75s") { Phase2Samples.startTimer(controller, 75_000L, clock) }
                EngineActionChip("Urgent 45s") { Phase2Samples.startTimer(controller, 45_000L, clock) }
            } else {
                EngineActionChip(if (isPaused) "Resume" else "Pause") {
                    controller.dispatchCommand(
                        ActivityIntentCommand.SetTimerPaused(
                            activityId = Phase2Samples.ID_TIMER,
                            paused = !isPaused,
                        ),
                    )
                }
                EngineActionChip("Expand") { controller.expandActivity(Phase2Samples.ID_TIMER) }
                EngineActionChip("End") {
                    controller.endActivity(Phase2Samples.ID_TIMER, DismissalPolicy.Immediate)
                }
            }
        }

        ActivityRow(
            title = "Delivery",
            badge = "Async • 136dp",
            isRunning = deliveryRec != null,
        ) {
            if (deliveryRec == null) {
                EngineActionChip("Start") {
                    deliveryStageIdx = 1
                    Phase2Samples.startDelivery(controller, clock)
                }
            } else {
                EngineActionChip("Update") {
                    deliveryStageIdx += 1
                    Phase2Samples.advanceDeliveryStage(controller, deliveryStageIdx, clock)
                }
                EngineActionChip("Set Stale Now") {
                    Phase2Samples.setDeliveryStaleNow(controller, clock)
                }
                EngineActionChip("Send Alert Update") {
                    Phase2Samples.sendDeliveryAlertUpdate(controller, clock)
                }
                EngineActionChip("End") {
                    controller.endActivity(Phase2Samples.ID_DELIVERY, DismissalPolicy.DefaultLinger)
                }
            }
        }

        ActivityRow(
            title = "Phone Call",
            badge = "RealTime • 116dp",
            isRunning = callRec != null,
        ) {
            val isMuted = (callRec?.contentState?.payload as? DynamicPayload.Call)?.isMuted == true
            if (callRec == null) {
                EngineActionChip("Start") { Phase2Samples.startCall(controller, clock) }
            } else {
                val isCallExpanded = snapshot.expandedSlot?.activityId == Phase2Samples.ID_CALL
                EngineActionChip(if (isCallExpanded) "Collapse" else "Expand") {
                    if (isCallExpanded) controller.collapseExpanded()
                    else controller.expandActivity(Phase2Samples.ID_CALL)
                }
                EngineActionChip(if (isMuted) "Unmute" else "Mute") {
                    controller.dispatchCommand(
                        ActivityIntentCommand.SetCallMuted(
                            activityId = Phase2Samples.ID_CALL,
                            muted = !isMuted,
                        ),
                    )
                }
                EngineActionChip("End") {
                    controller.dispatchCommand(ActivityIntentCommand.EndCall(Phase2Samples.ID_CALL))
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 2. Tier 1 System Alerts
        SectionHeader("TIER 1 SYSTEM ALERTS (FIFO PREEMPTION)")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EngineActionChip("AirPods") {
                controller.enqueueSystemAlert(
                    SystemAlert.AirPodsConnected(deviceName = "AirPods Pro", batteryPercent = 88),
                )
            }
            EngineActionChip("Charging") {
                controller.enqueueSystemAlert(SystemAlert.Charging(percent = 82))
            }
            EngineActionChip("Low Battery") {
                controller.enqueueSystemAlert(SystemAlert.LowBattery(percent = 20))
            }
            EngineActionChip("Face ID") {
                controller.enqueueSystemAlert(SystemAlert.FaceId(verified = true))
            }
            EngineActionChip("Silent Toggle") {
                controller.enqueueSystemAlert(SystemAlert.SilentMode(isSilent = silentActive))
                silentActive = !silentActive
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 3. Validation Stress Tests
        SectionHeader("VALIDATION GUARDS")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EngineActionChip("Test >4KB Payload") {
                Phase2Samples.triggerOversizedPayloadTest(controller, clock)
            }
            EngineActionChip("Test Duplicate Timestamp") {
                Phase2Samples.triggerDuplicateTimestampTest(controller, clock)
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 4. Foreground App Suppression
        SectionHeader("FOREGROUND APP SUPPRESSION")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "None" to null,
                "Music" to Phase2Samples.APP_MUSIC,
                "Timer" to Phase2Samples.APP_TIMER,
                "Delivery" to Phase2Samples.APP_DELIVERY,
            ).forEach { (label, appId) ->
                EngineSmallPill(
                    label = label,
                    selected = selectedForegroundApp == appId,
                    onClick = {
                        selectedForegroundApp = appId
                        controller.setForegroundApp(appId)
                    },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 5. Reversible Dismissal + Privacy Indicators
        SectionHeader("DISMISSAL STACK & PRIVACY ANTI-SPOOFING")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EngineActionChip("Dismiss Inward") { controller.dismissTopVisible() }
            EngineActionChip("Restore Outward (${snapshot.dismissedActivityIds.size})") {
                controller.restoreLastDismissed()
            }
            EngineSmallPill(
                label = if (snapshot.privacySensors.cameraActive) "Camera: ON" else "Camera: OFF",
                selected = snapshot.privacySensors.cameraActive,
                onClick = {
                    controller.setPrivacySensors(
                        cameraActive = !snapshot.privacySensors.cameraActive,
                        microphoneActive = snapshot.privacySensors.microphoneActive,
                    )
                },
            )
            EngineSmallPill(
                label = if (snapshot.privacySensors.microphoneActive) "Mic: ON" else "Mic: OFF",
                selected = snapshot.privacySensors.microphoneActive,
                onClick = {
                    controller.setPrivacySensors(
                        cameraActive = snapshot.privacySensors.cameraActive,
                        microphoneActive = !snapshot.privacySensors.microphoneActive,
                    )
                },
            )
            EngineSmallPill(
                label = if (differentiateWithoutColor) "Diff Without Color: ON" else "Diff Without Color",
                selected = differentiateWithoutColor,
                onClick = { onToggleDifferentiateWithoutColor(!differentiateWithoutColor) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityRow(
    title: String,
    badge: String,
    isRunning: Boolean,
    actions: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isRunning) Color(0xFF22C55E) else MaterialTheme.colorScheme.outline),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = badge,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions()
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EngineActionChip(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun EngineSmallPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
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
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

private fun formatSlotTimer(slot: ResolvedActivitySlot, nowEpochMs: Long): String? {
    val interval = slot.record.contentState.timerInterval ?: return null
    return ZeroPollingClock.computeSnapshot(interval, nowEpochMs).formattedText
}

private fun shortAppCode(slot: ResolvedActivitySlot): String = when (slot.record.staticAttributes.payload) {
    is StaticPayload.Media -> "MUS"
    is StaticPayload.Timer -> "TMR"
    is StaticPayload.Delivery -> "DLV"
    is StaticPayload.Call -> "CALL"
}

private fun shortDynamicStatus(slot: ResolvedActivitySlot): String = when (val p = slot.record.contentState.payload) {
    is DynamicPayload.Media -> if (p.isPlaying) "PLAY" else "HOLD"
    is DynamicPayload.Timer -> if (p.isPaused) "PAUS" else "RUN"
    is DynamicPayload.Delivery -> "${p.etaMinutes}m"
    is DynamicPayload.Call -> if (p.isMuted) "MUTE" else "LIVE"
}

private fun buildSlotSummaryTag(slot: ResolvedActivitySlot, nowEpochMs: Long): String {
    if (slot.isStale) return "Updating… (STALE)"
    val alert = slot.record.contentState.alertConfig
    if (slot.isAlertExpanded && alert != null) {
        return "${alert.title} — ${alert.body}"
    }
    return when (val sp = slot.record.staticAttributes.payload) {
        is StaticPayload.Media -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Media
            "${sp.title} • ${if (dp?.isPlaying == true) "Playing" else "Paused"}"
        }

        is StaticPayload.Timer -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Timer
            val t = formatSlotTimer(slot, nowEpochMs) ?: "00:00"
            "${sp.label} • $t${if (dp?.isPaused == true) " (Paused)" else ""}"
        }

        is StaticPayload.Delivery -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Delivery
            "${sp.merchantName} • ${dp?.statusText ?: ""} (${dp?.etaMinutes ?: 0}m)"
        }

        is StaticPayload.Call -> {
            val dp = slot.record.contentState.payload as? DynamicPayload.Call
            "${sp.callerName} • ${if (dp?.isMuted == true) "Muted" else dp?.phase?.name ?: "Live"}"
        }
    }
}
