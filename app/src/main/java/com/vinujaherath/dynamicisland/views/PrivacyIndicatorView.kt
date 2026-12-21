package com.vinujaherath.dynamicisland.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.ArbitrationSnapshot
import com.vinujaherath.dynamicisland.engine.PrivacyDotPlacement
import com.vinujaherath.dynamicisland.engine.PrivacySensorState
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import kotlin.math.max

/**
 * Rendered glyph geometry for the active privacy indicator.
 */
enum class PrivacyDotShape {
    None,
    Circle,
    RoundedSquare,
}

/**
 * Resolved sensor capture category. Camera takes precedence over microphone when both are active.
 */
enum class PrivacyIndicatorKind {
    None,
    Camera,
    Microphone,
}

/**
 * Pure visual contract produced by [PrivacyIndicatorResolver.resolve].
 */
@Immutable
data class PrivacyIndicatorVisualState(
    val kind: PrivacyIndicatorKind,
    val placement: PrivacyDotPlacement,
    val shape: PrivacyDotShape,
    val colorArgb: Long,
) {
    val isVisible: Boolean
        get() = kind != PrivacyIndicatorKind.None && placement != PrivacyDotPlacement.None
}

/**
 * Pure, JVM-testable resolver implementing Apple's anti-spoofing privacy indicator rules
 * and iOS *Differentiate Without Color* accessibility geometry:
 * - Camera active -> green circle (`#30D158`), taking precedence if both camera & mic are active.
 * - Microphone only -> orange circle (`#FF9F0A`), switching to a `6 × 6 dp` rounded orange square
 *   when [differentiateWithoutColor] is enabled.
 * - Strictly honors [PrivacyDotPlacement]: `InsideBridge` ONLY when the island is Idle, and
 *   `OutsideStatusBar` whenever any Tier 1/2/3 content occupies the Dynamic Island.
 */
object PrivacyIndicatorResolver {
    const val CAMERA_GREEN_ARGB: Long = 0xFF30D158L
    const val MICROPHONE_ORANGE_ARGB: Long = 0xFFFF9F0AL
    const val DOT_SIZE_DP: Float = 6f
    const val SQUARE_CORNER_RADIUS_DP: Float = 1.5f

    fun resolve(
        sensors: PrivacySensorState,
        placement: PrivacyDotPlacement,
        differentiateWithoutColor: Boolean,
    ): PrivacyIndicatorVisualState {
        if (!sensors.isAnyActive || placement == PrivacyDotPlacement.None) {
            return PrivacyIndicatorVisualState(
                kind = PrivacyIndicatorKind.None,
                placement = PrivacyDotPlacement.None,
                shape = PrivacyDotShape.None,
                colorArgb = 0L,
            )
        }

        return if (sensors.cameraActive) {
            PrivacyIndicatorVisualState(
                kind = PrivacyIndicatorKind.Camera,
                placement = placement,
                shape = PrivacyDotShape.Circle,
                colorArgb = CAMERA_GREEN_ARGB,
            )
        } else {
            PrivacyIndicatorVisualState(
                kind = PrivacyIndicatorKind.Microphone,
                placement = placement,
                shape = if (differentiateWithoutColor) {
                    PrivacyDotShape.RoundedSquare
                } else {
                    PrivacyDotShape.Circle
                },
                colorArgb = MICROPHONE_ORANGE_ARGB,
            )
        }
    }

    /**
     * Computes flanking status-bar visibility and subtle outward recoil derived directly from
     * live spring-animated hull bounds so status-bar icons never collide with the Dynamic Island.
     */
    fun computeStatusBarFlankLayout(
        viewportWidthDp: Float,
        hullLeftFromCenterDp: Float,
        hullRightFromCenterDp: Float,
        reducedMotion: Boolean,
    ): StatusBarFlankState {
        val halfViewport = viewportWidthDp * 0.5f
        val leftSpace = (halfViewport + hullLeftFromCenterDp).coerceAtLeast(0f)
        val rightSpace = (halfViewport - hullRightFromCenterDp).coerceAtLeast(0f)

        // Idle reference flank on a 393 dp viewport is ~133.5 dp; Compact/Split is ~81 dp; Expanded is ~11 dp.
        val timeAlpha = smoothRange(42f, 74f, leftSpace)
        val primaryRightAlpha = smoothRange(42f, 74f, rightSpace)
        val secondaryRightAlpha = smoothRange(86f, 114f, rightSpace)

        val leftNudgeDp = if (reducedMotion) 0f else -(1f - smoothRange(78f, 128f, leftSpace)) * 6f
        val rightNudgeDp = if (reducedMotion) 0f else (1f - smoothRange(78f, 128f, rightSpace)) * 6f

        return StatusBarFlankState(
            leftTimeAlpha = timeAlpha,
            rightPrimaryAlpha = primaryRightAlpha,
            rightSecondaryAlpha = secondaryRightAlpha,
            leftTranslationXDp = leftNudgeDp,
            rightTranslationXDp = rightNudgeDp,
        )
    }

    private fun smoothRange(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

@Immutable
data class StatusBarFlankState(
    val leftTimeAlpha: Float,
    val rightPrimaryAlpha: Float,
    val rightSecondaryAlpha: Float,
    val leftTranslationXDp: Float,
    val rightTranslationXDp: Float,
)

/**
 * Crisp `6 × 6 dp` privacy indicator glyph rendering either a circle or rounded square.
 */
@Composable
fun PrivacyIndicatorGlyph(
    visualState: PrivacyIndicatorVisualState,
    modifier: Modifier = Modifier,
    size: Dp = PrivacyIndicatorResolver.DOT_SIZE_DP.dp,
) {
    if (!visualState.isVisible) return
    val color = Color(visualState.colorArgb)
    Canvas(modifier = modifier.size(size)) {
        when (visualState.shape) {
            PrivacyDotShape.Circle -> {
                drawCircle(color = color, radius = this.size.minDimension * 0.5f)
            }

            PrivacyDotShape.RoundedSquare -> {
                val radius = PrivacyIndicatorResolver.SQUARE_CORNER_RADIUS_DP.dp.toPx()
                drawRoundRect(
                    color = color,
                    cornerRadius = CornerRadius(radius, radius),
                )
            }

            PrivacyDotShape.None -> Unit
        }
    }
}

/**
 * Renders the privacy dot strictly inside the idle black camera bridge when
 * `snapshot.privacyDotPlacement == PrivacyDotPlacement.InsideBridge`.
 */
@Composable
fun BridgePrivacyIndicator(
    snapshot: ArbitrationSnapshot,
    differentiateWithoutColor: Boolean,
    modifier: Modifier = Modifier,
) {
    if (snapshot.privacyDotPlacement != PrivacyDotPlacement.InsideBridge) return
    val visual = PrivacyIndicatorResolver.resolve(
        sensors = snapshot.privacySensors,
        placement = snapshot.privacyDotPlacement,
        differentiateWithoutColor = differentiateWithoutColor,
    )
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        PrivacyIndicatorGlyph(visualState = visual)
    }
}

/**
 * Simulated iOS-style top status bar flanking the Dynamic Island.
 *
 * - Left flank: tabular `9:41` clock.
 * - Right flank: cellular signal bars, Wi-Fi arcs, battery capsule, and the relocated
 *   `OutsideStatusBar` privacy indicator dot/square when any activity or alert occupies the island.
 * - Reacts frame-synchronously to [frame] hull bounds so secondary status icons smoothly fade
 *   and nudge outward as the Dynamic Island widens into Compact, MinimalSplit, or Expanded states.
 */
@Composable
fun SimulatedStatusBar(
    frame: IslandHullFrame,
    snapshot: ArbitrationSnapshot,
    isDarkBackground: Boolean,
    differentiateWithoutColor: Boolean,
    reducedMotion: Boolean,
    topOriginPadding: Dp,
    viewportWidthDp: Float,
    modifier: Modifier = Modifier,
    timeLabel: String = "9:41",
    onFlankTapScrollToTop: (() -> Unit)? = null,
) {
    val contentColor = if (isDarkBackground) Color.White else Color(0xFF111318)
    val hullLeft = frame.mainSlot.bounds.left
    val hullRight = max(
        frame.mainSlot.bounds.right,
        frame.detachedOrbs.maxOfOrNull { it.bounds.right } ?: frame.mainSlot.bounds.right,
    )
    val flank = PrivacyIndicatorResolver.computeStatusBarFlankLayout(
        viewportWidthDp = viewportWidthDp,
        hullLeftFromCenterDp = hullLeft,
        hullRightFromCenterDp = hullRight,
        reducedMotion = reducedMotion,
    )

    val privacyVisual = PrivacyIndicatorResolver.resolve(
        sensors = snapshot.privacySensors,
        placement = snapshot.privacyDotPlacement,
        differentiateWithoutColor = differentiateWithoutColor,
    )
    val showOutsideDot = privacyVisual.isVisible &&
        privacyVisual.placement == PrivacyDotPlacement.OutsideStatusBar

    val barHeight = (IslandMetrics.IDLE_HEIGHT_DP * frame.scale).dp
    val leftInteraction = remember { MutableInteractionSource() }
    val rightInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = topOriginPadding, start = 20.dp, end = 18.dp)
            .height(barHeight),
    ) {
        // Left flank: tabular 9:41 clock (tap triggers Scroll-to-Top)
        Text(
            text = timeLabel,
            style = TextStyle(
                color = contentColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                letterSpacing = (-0.2).sp,
            ),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .then(
                    if (onFlankTapScrollToTop != null && flank.leftTimeAlpha > 0.2f) {
                        Modifier.clickable(
                            interactionSource = leftInteraction,
                            indication = null,
                            onClick = onFlankTapScrollToTop,
                        )
                    } else {
                        Modifier
                    },
                )
                .graphicsLayer {
                    alpha = flank.leftTimeAlpha
                    translationX = flank.leftTranslationXDp.dp.toPx()
                }
                .padding(vertical = 6.dp, horizontal = 4.dp),
        )

        // Right flank: relocated privacy indicator + cellular/Wi-Fi/battery icons (tap triggers Scroll-to-Top)
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .then(
                    if (onFlankTapScrollToTop != null && flank.rightPrimaryAlpha > 0.2f) {
                        Modifier.clickable(
                            interactionSource = rightInteraction,
                            indication = null,
                            onClick = onFlankTapScrollToTop,
                        )
                    } else {
                        Modifier
                    },
                )
                .graphicsLayer {
                    translationX = flank.rightTranslationXDp.dp.toPx()
                }
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (showOutsideDot) {
                // Privacy indicator stays visible even when Expanded pushes secondary icons away
                PrivacyIndicatorGlyph(
                    visualState = privacyVisual,
                    size = 6.5.dp,
                )
            }

            if (flank.rightSecondaryAlpha > 0.02f) {
                Row(
                    modifier = Modifier.graphicsLayer { alpha = flank.rightSecondaryAlpha },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CellularBarsIcon(color = contentColor)
                    WifiArcsIcon(color = contentColor)
                }
            }

            if (flank.rightPrimaryAlpha > 0.02f) {
                StatusBatteryIcon(
                    color = contentColor,
                    level = 0.84f,
                    modifier = Modifier.graphicsLayer { alpha = flank.rightPrimaryAlpha },
                )
            }
        }
    }
}

@Composable
private fun CellularBarsIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(width = 16.dp, height = 11.dp)) {
        val barCount = 4
        val gap = 1.6.dp.toPx()
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        val heights = floatArrayOf(0.38f, 0.58f, 0.78f, 1.0f)
        for (i in 0 until barCount) {
            val h = size.height * heights[i]
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = if (i < 3) color else color.copy(alpha = 0.35f),
                topLeft = Offset(x, size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth * 0.45f),
            )
        }
    }
}

@Composable
private fun WifiArcsIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(width = 15.dp, height = 11.dp)) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.88f
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        val radii = floatArrayOf(size.height * 0.86f, size.height * 0.56f)
        for (r in radii) {
            drawArc(
                color = color,
                startAngle = 225f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = stroke,
            )
        }
        drawCircle(
            color = color,
            radius = 1.35.dp.toPx(),
            center = Offset(cx, cy - 0.8.dp.toPx()),
        )
    }
}

@Composable
private fun StatusBatteryIcon(
    color: Color,
    level: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(width = 24.dp, height = 11.5.dp)) {
        val nubWidth = 1.6.dp.toPx()
        val nubGap = 1.2.dp.toPx()
        val bodyWidth = size.width - nubWidth - nubGap
        val strokeWidth = 1.1.dp.toPx()
        val corner = 3.dp.toPx()

        drawRoundRect(
            color = color.copy(alpha = 0.42f),
            topLeft = Offset(strokeWidth * 0.5f, strokeWidth * 0.5f),
            size = Size(bodyWidth - strokeWidth, size.height - strokeWidth),
            cornerRadius = CornerRadius(corner),
            style = Stroke(width = strokeWidth),
        )

        val inset = 2.dp.toPx()
        val maxFillW = (bodyWidth - inset * 2f).coerceAtLeast(0f)
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size(maxFillW * level.coerceIn(0f, 1f), (size.height - inset * 2f).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(1.5.dp.toPx()),
        )

        val nubH = size.height * 0.38f
        drawRoundRect(
            color = color.copy(alpha = 0.45f),
            topLeft = Offset(bodyWidth + nubGap, (size.height - nubH) * 0.5f),
            size = Size(nubWidth, nubH),
            cornerRadius = CornerRadius(nubWidth * 0.5f),
        )
    }
}
