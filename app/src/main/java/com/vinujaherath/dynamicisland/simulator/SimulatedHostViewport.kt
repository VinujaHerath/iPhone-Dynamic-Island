package com.vinujaherath.dynamicisland.simulator

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.gestures.GestureEventTelemetry

@Immutable
data class DeepLinkBannerEvent(
    val uri: String,
    val activityId: String,
    val slotIndex: Int,
    val timestampMs: Long,
)

@Immutable
private data class MockFeedCard(
    val category: String,
    val title: String,
    val subtitle: String,
    val accentColor: Color,
)

private val SampleFeedCards = listOf(
    MockFeedCard(
        category = "GESTURE LAB",
        title = "Scroll down, then tap 9:41 or the Idle pill",
        subtitle = "Tests status-bar & idle-pill Scroll-to-Top alongside active Live Activities.",
        accentColor = Color(0xFF0B57D0),
    ),
    MockFeedCard(
        category = "TOP-BEZEL CONFLICT",
        title = "Drag down from the top bezel edge",
        subtitle = "Downward drags in the top bezel strip yield immediately to the Notification Shade.",
        accentColor = Color(0xFF7C3AED),
    ),
    MockFeedCard(
        category = "SPLIT TARGETING",
        title = "Independently tap or hold the detached orb",
        subtitle = "In MinimalSplit, the 44 dp padded orb launches or expands the secondary activity.",
        accentColor = Color(0xFFFF9F0A),
    ),
    MockFeedCard(
        category = "SWIPE ARBITRATION",
        title = "Swipe inward to collapse, outward to restore",
        subtitle = "First inward swipe hides the detached orb; second hides the primary pill without ending tasks.",
        accentColor = Color(0xFF15803D),
    ),
    MockFeedCard(
        category = "VELOCITY INJECTION",
        title = "Flick an Expanded card upward to collapse",
        subtitle = "Tracks finger live, rubber-bands downward, and injects release vy into the RK4 spring.",
        accentColor = Color(0xFFE11D48),
    ),
    MockFeedCard(
        category = "FULL-SCREEN MODE",
        title = "Toggle Full-Screen Mode for idle pass-through",
        subtitle = "Collapses active panels and forwards touches right through the idle aperture zone.",
        accentColor = Color(0xFF0284C7),
    ),
    MockFeedCard(
        category = "DIRECTIONAL MOMENTUM",
        title = "Simulate app minimize from Left, Center, or Right",
        subtitle = "Asymmetric impulses bulge the trailing/leading flank and nudge status-bar icons.",
        accentColor = Color(0xFFD97706),
    ),
    MockFeedCard(
        category = "CONCENTRIC GEOMETRY",
        title = "Continuous curvature & 4-region sensor hugging",
        subtitle = "Every inner tile derives R_in = max(0, 44 - margin) clipped to UIKit 3-segment splines.",
        accentColor = Color(0xFF0D9488),
    ),
    MockFeedCard(
        category = "ZERO-POLLING CLOCK",
        title = "Native whole-second boundary ticking",
        subtitle = "Ticks at 1 Hz only while an unpaused timer is visible; drops to 0 Hz when idle or paused.",
        accentColor = Color(0xFF2563EB),
    ),
    MockFeedCard(
        category = "PRIVACY ANTI-SPOOFING",
        title = "Camera & Mic indicators relocate automatically",
        subtitle = "InsideBridge only when Idle; OutsideStatusBar whenever any Tier 1/2/3 content is visible.",
        accentColor = Color(0xFF16A34A),
    ),
)

/**
 * Scrollable mock OS host viewport sitting behind the Dynamic Island.
 * Demonstrates Scroll-to-Top, non-blocking deep-link banners, live gesture telemetry,
 * and an interactive Full-Screen Pass-Through touch-ripple surface directly beneath the idle island.
 */
@Composable
fun SimulatedHostViewport(
    listState: LazyListState,
    topOriginPadding: Dp,
    bottomDockClearance: Dp,
    fullScreenMode: Boolean,
    reducedMotion: Boolean,
    lastGesture: GestureEventTelemetry?,
    deepLinkBanner: DeepLinkBannerEvent?,
    onDismissDeepLink: () -> Unit,
    onFullScreenTouchHit: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        if (fullScreenMode) {
            FullScreenPassThroughSurface(
                topOriginPadding = topOriginPadding,
                bottomDockClearance = bottomDockClearance,
                reducedMotion = reducedMotion,
                onTouchHit = onFullScreenTouchHit,
            )
        } else {
            val firstVisibleIndex by remember(listState) {
                derivedStateOf { listState.firstVisibleItemIndex }
            }
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = topOriginPadding + 52.dp,
                    bottom = bottomDockClearance + 16.dp,
                    start = 14.dp,
                    end = 14.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "telemetry_header") {
                    GestureTelemetryPill(
                        lastGesture = lastGesture,
                        firstVisibleItemIndex = firstVisibleIndex,
                    )
                }

                item(key = "deeplink_banner") {
                    AnimatedVisibility(
                        visible = deepLinkBanner != null,
                        enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
                        exit = fadeOut(tween(150)) + slideOutVertically { -it / 2 },
                    ) {
                        deepLinkBanner?.let { event ->
                            DeepLinkBannerChip(
                                event = event,
                                onDismiss = onDismissDeepLink,
                            )
                        }
                    }
                }

                itemsIndexed(SampleFeedCards, key = { idx, _ -> "feed_$idx" }) { idx, card ->
                    FeedCardItem(index = idx + 1, card = card)
                }
            }
        }
    }
}

@Composable
private fun GestureTelemetryPill(
    lastGesture: GestureEventTelemetry?,
    firstVisibleItemIndex: Int,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = lastGesture?.label ?: "Gesture Monitor Ready",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = lastGesture?.detail ?: "Tap, hold, swipe inward/outward, or pull top bezel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "POS #$firstVisibleItemIndex",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DeepLinkBannerChip(
    event: DeepLinkBannerEvent,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onDismiss),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Deep Link → ${event.uri}",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Launched from Slot ${event.slotIndex} (${event.activityId}) · Tap to clear",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FeedCardItem(
    index: Int,
    card: MockFeedCard,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(card.accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$index",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = card.accentColor,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = card.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = card.accentColor,
                )
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Interactive full-screen video/game canvas sitting directly behind the Dynamic Island.
 * Proves that when `fullScreenMode == true`, touches directly over the idle island pass straight
 * through without being stolen by the aperture window.
 */
@Composable
private fun FullScreenPassThroughSurface(
    topOriginPadding: Dp,
    bottomDockClearance: Dp,
    reducedMotion: Boolean,
    onTouchHit: (Offset) -> Unit,
) {
    var hitCount by remember { mutableIntStateOf(0) }
    var lastTapOffset by remember { mutableStateOf<Offset?>(null) }
    var rippleNonce by remember { mutableIntStateOf(0) }
    val rippleProgress = remember { Animatable(1f) }

    LaunchedEffect(rippleNonce, reducedMotion) {
        if (lastTapOffset == null) return@LaunchedEffect
        if (reducedMotion) {
            rippleProgress.snapTo(0.6f)
        } else {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A1424), Color(0xFF101828), Color(0xFF0B1018)),
                ),
            )
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    hitCount += 1
                    lastTapOffset = offset
                    rippleNonce += 1
                    onTouchHit(offset)
                }
            },
    ) {
        // Target zone directly behind the top-center idle pill + expanding touch ripples
        Canvas(modifier = Modifier.fillMaxSize()) {
            val targetCenter = Offset(size.width * 0.5f, topOriginPadding.toPx() + 18.5.dp.toPx())
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            drawCircle(
                color = Color(0xFF38BDF8).copy(alpha = 0.45f),
                radius = 52.dp.toPx(),
                center = targetCenter,
                style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
            )
            drawCircle(
                color = Color(0xFF38BDF8).copy(alpha = 0.14f),
                radius = 52.dp.toPx(),
                center = targetCenter,
            )

            lastTapOffset?.let { tap ->
                val p = rippleProgress.value
                val alpha = if (reducedMotion) 0.55f else (1f - p).coerceIn(0f, 1f)
                if (alpha > 0.01f) {
                    drawCircle(
                        color = Color(0xFF34D399).copy(alpha = alpha),
                        radius = (14.dp.toPx() + p * 44.dp.toPx()),
                        center = tap,
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                    drawCircle(
                        color = Color(0xFF34D399).copy(alpha = alpha * 0.25f),
                        radius = (8.dp.toPx() + p * 22.dp.toPx()),
                        center = tap,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topOriginPadding + 84.dp, start = 24.dp, end = 24.dp, bottom = bottomDockClearance),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "FULL-SCREEN GAME / VIDEO PASS-THROUGH",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Color(0xFF38BDF8),
            )
            Text(
                text = "Tap directly over the Idle Dynamic Island",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            Text(
                text = "Active panels collapsed cleanly; idle touches pass straight through to the underlying canvas.",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = CircleShape,
                color = Color(0xFF34D399).copy(alpha = 0.18f),
                border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.5f)),
            ) {
                Text(
                    text = "PASS-THROUGH HITS: $hitCount",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFF34D399),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * Simulated Notification Shade pulled down from the top bezel strip above the Dynamic Island.
 * Displays active and Tier 4 overflow Live Activities without interfering with island gestures.
 */
@Composable
fun SimulatedNotificationShade(
    progress: Float,
    snapshot: ArbitrationSnapshot,
    topOriginPadding: Dp,
    onDismissShade: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (progress <= 0.01f) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onDismissShade),
    ) {
        Surface(
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
            color = Color(0xFF141820).copy(alpha = 0.96f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = -(1f - progress.coerceIn(0f, 1f)) * 220.dp.toPx()
                }
                .clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = topOriginPadding + 48.dp, start = 20.dp, end = 20.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Notification Center",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Text(
                            text = "Top-bezel drag prioritized over idle island bounce",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.62f),
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onDismissShade),
                    ) {
                        Text(
                            text = "Close",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                val allListed = snapshot.visibleSlots + snapshot.overflowStack
                if (allListed.isEmpty()) {
                    Text(
                        text = "No active or overflow Live Activities",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.56f),
                    )
                } else {
                    allListed.take(4).forEachIndexed { idx, slot ->
                        val tierTag = if (idx < snapshot.visibleSlots.size) "ISLAND SLOT $idx" else "TIER 4 OVERFLOW"
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${slot.record.staticAttributes.appName} (${slot.activityId})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                )
                                Text(
                                    text = tierTag,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = Color(0xFFA8C7FA),
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 40.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.35f)),
                )
            }
        }
    }
}
