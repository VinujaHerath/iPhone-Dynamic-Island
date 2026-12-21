package com.vinujaherath.dynamicisland.views

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vinujaherath.dynamicisland.engine.SystemAlert
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry

/**
 * Tier 1 Transient System Alert views for every [SystemAlert] variant:
 * - [SystemAlert.Charging] & [SystemAlert.LowBattery] (`260 × 44 dp` banner)
 * - [SystemAlert.SilentMode] (`260 × 44 dp` banner)
 * - [SystemAlert.AirPodsConnected] (`260 × 44 dp` banner)
 * - [SystemAlert.FaceId] (`180 × 180 dp` square card, `R = 44 dp`)
 *
 * Every entrance animation is strictly one-shot (`<= 380 ms`) and stops at 0 Hz upon completion,
 * or snaps immediately when [reducedMotion] is enabled.
 */
@Composable
fun TransientAlertView(
    alert: SystemAlert,
    slotGeometry: MainSlotGeometry,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val scale = slotGeometry.scale
    when (alert) {
        is SystemAlert.Charging -> BatteryAlertBanner(
            label = "Charging",
            percent = alert.percent,
            accentColor = CallGreen,
            isCharging = true,
            labelColor = Color.White,
            reducedMotion = reducedMotion,
            scale = scale,
            modifier = modifier,
        )

        is SystemAlert.LowBattery -> BatteryAlertBanner(
            label = "Low Battery",
            percent = alert.percent,
            accentColor = AlertRed,
            isCharging = false,
            labelColor = AlertRed,
            reducedMotion = reducedMotion,
            scale = scale,
            modifier = modifier,
        )

        is SystemAlert.SilentMode -> SilentModeAlertBanner(
            isSilent = alert.isSilent,
            scale = scale,
            modifier = modifier,
        )

        is SystemAlert.AirPodsConnected -> AirPodsAlertBanner(
            deviceName = alert.deviceName,
            batteryPercent = alert.batteryPercent,
            reducedMotion = reducedMotion,
            scale = scale,
            modifier = modifier,
        )

        is SystemAlert.FaceId -> FaceIdSquareAlert(
            verified = alert.verified,
            reducedMotion = reducedMotion,
            scale = scale,
            modifier = modifier,
        )
    }
}

@Composable
private fun BatteryAlertBanner(
    label: String,
    percent: Int,
    accentColor: Color,
    isCharging: Boolean,
    labelColor: Color,
    reducedMotion: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val clampedTarget = (percent.coerceIn(0, 100) / 100f)
    val animatedFill = remember(label, percent, reducedMotion) {
        Animatable(if (reducedMotion) clampedTarget else (clampedTarget * 0.35f))
    }
    LaunchedEffect(clampedTarget, reducedMotion) {
        if (reducedMotion) {
            animatedFill.snapTo(clampedTarget)
        } else {
            animatedFill.animateTo(
                targetValue = clampedTarget,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            )
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = (16f * scale).dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = labelColor,
            fontSize = (13.5f * scale).sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((7f * scale).dp),
        ) {
            Text(
                text = "${percent.coerceIn(0, 100)}%",
                style = tabularMetricStyle(color = accentColor, fontSizeSp = 13.5f * scale),
                maxLines = 1,
            )
            AlertBatteryCapsule(
                fillFraction = animatedFill.value,
                accentColor = accentColor,
                showBolt = isCharging,
                width = (32f * scale).dp,
                height = (16f * scale).dp,
            )
        }
    }
}

@Composable
private fun AlertBatteryCapsule(
    fillFraction: Float,
    accentColor: Color,
    showBolt: Boolean,
    width: Dp,
    height: Dp,
) {
    Canvas(modifier = Modifier.size(width = width, height = height)) {
        val nubW = 2.dp.toPx()
        val nubGap = 1.4.dp.toPx()
        val bodyW = size.width - nubW - nubGap
        val strokeW = 1.3.dp.toPx()
        val corner = 4.2.dp.toPx()

        drawRoundRect(
            color = Color.White.copy(alpha = 0.34f),
            topLeft = Offset(strokeW * 0.5f, strokeW * 0.5f),
            size = Size(bodyW - strokeW, size.height - strokeW),
            cornerRadius = CornerRadius(corner),
            style = Stroke(width = strokeW),
        )

        val inset = 2.2.dp.toPx()
        val innerW = (bodyW - inset * 2f).coerceAtLeast(0f)
        val innerH = (size.height - inset * 2f).coerceAtLeast(0f)
        drawRoundRect(
            color = accentColor,
            topLeft = Offset(inset, inset),
            size = Size(innerW * fillFraction.coerceIn(0.08f, 1f), innerH),
            cornerRadius = CornerRadius(2.4.dp.toPx()),
        )

        val nubH = size.height * 0.36f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.42f),
            topLeft = Offset(bodyW + nubGap, (size.height - nubH) * 0.5f),
            size = Size(nubW, nubH),
            cornerRadius = CornerRadius(nubW * 0.5f),
        )

        if (showBolt) {
            val cx = bodyW * 0.5f
            val cy = size.height * 0.5f
            val bolt = Path().apply {
                moveTo(cx + 1.2.dp.toPx(), cy - 4.8.dp.toPx())
                lineTo(cx - 2.4.dp.toPx(), cy + 0.5.dp.toPx())
                lineTo(cx + 0.4.dp.toPx(), cy + 0.5.dp.toPx())
                lineTo(cx - 1.2.dp.toPx(), cy + 4.8.dp.toPx())
                lineTo(cx + 2.5.dp.toPx(), cy - 0.5.dp.toPx())
                lineTo(cx - 0.3.dp.toPx(), cy - 0.5.dp.toPx())
                close()
            }
            drawPath(bolt, Color.Black.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun SilentModeAlertBanner(
    isSilent: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val badgeBg = if (isSilent) AlertRed.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.18f)
    val tint = if (isSilent) AlertRed else Color.White

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = (12f * scale).dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = (38f * scale).dp, height = (26f * scale).dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size((16f * scale).dp)) {
                val w = size.width
                val h = size.height
                val bell = Path().apply {
                    moveTo(w * 0.50f, h * 0.14f)
                    cubicTo(w * 0.28f, h * 0.16f, w * 0.24f, h * 0.38f, w * 0.22f, h * 0.62f)
                    lineTo(w * 0.14f, h * 0.74f)
                    lineTo(w * 0.86f, h * 0.74f)
                    lineTo(w * 0.78f, h * 0.62f)
                    cubicTo(w * 0.76f, h * 0.38f, w * 0.72f, h * 0.16f, w * 0.50f, h * 0.14f)
                    close()
                }
                drawPath(bell, tint)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.5f, h * 0.84f))

                if (isSilent) {
                    val slashStroke = (w * 0.12f).coerceAtLeast(1.8f)
                    drawLine(
                        color = Color.Black,
                        start = Offset(w * 0.16f, h * 0.16f),
                        end = Offset(w * 0.84f, h * 0.84f),
                        strokeWidth = slashStroke + 1.8f,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.16f, h * 0.16f),
                        end = Offset(w * 0.84f, h * 0.84f),
                        strokeWidth = slashStroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        Text(
            text = if (isSilent) "Silent" else "Ring",
            color = tint,
            fontSize = (14f * scale).sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(end = (6f * scale).dp),
        )
    }
}

@Composable
private fun AirPodsAlertBanner(
    deviceName: String,
    batteryPercent: Int,
    reducedMotion: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val targetFrac = (batteryPercent.coerceIn(0, 100) / 100f)
    val animatedSweep = remember(batteryPercent, reducedMotion) {
        Animatable(if (reducedMotion) targetFrac else 0.1f)
    }
    LaunchedEffect(targetFrac, reducedMotion) {
        if (reducedMotion) {
            animatedSweep.snapTo(targetFrac)
        } else {
            animatedSweep.animateTo(
                targetValue = targetFrac,
                animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
            )
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = (12f * scale).dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((9f * scale).dp),
        ) {
            AirPodsSilhouetteGlyph(size = (26f * scale).dp)
            Text(
                text = deviceName,
                color = Color.White,
                fontSize = (13.5f * scale).sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier = Modifier.size((28f * scale).dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeW = 2.4.dp.toPx()
                val inset = strokeW * 0.5f
                val arcSize = Size(size.width - strokeW, size.height - strokeW)
                drawArc(
                    color = CallGreen.copy(alpha = 0.24f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
                drawArc(
                    color = CallGreen,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedSweep.value,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
            Text(
                text = "${batteryPercent.coerceIn(0, 100)}",
                style = tabularMetricStyle(color = CallGreen, fontSizeSp = 9.5f * scale),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AirPodsSilhouetteGlyph(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val white = Color.White
        val vent = Color(0xFF1C1C1E)

        // Left bud head + stem
        drawOval(white, Offset(w * 0.10f, h * 0.20f), Size(w * 0.34f, h * 0.32f))
        drawRoundRect(white, Offset(w * 0.28f, h * 0.42f), Size(w * 0.13f, h * 0.40f), CornerRadius(w * 0.06f))
        drawOval(vent, Offset(w * 0.17f, h * 0.28f), Size(w * 0.12f, h * 0.14f))

        // Right bud head + stem
        drawOval(white, Offset(w * 0.56f, h * 0.20f), Size(w * 0.34f, h * 0.32f))
        drawRoundRect(white, Offset(w * 0.59f, h * 0.42f), Size(w * 0.13f, h * 0.40f), CornerRadius(w * 0.06f))
        drawOval(vent, Offset(w * 0.71f, h * 0.28f), Size(w * 0.12f, h * 0.14f))
    }
}

@Composable
private fun FaceIdSquareAlert(
    verified: Boolean,
    reducedMotion: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val morph = remember(verified, reducedMotion) {
        Animatable(if (verified && reducedMotion) 1f else 0f)
    }

    LaunchedEffect(verified, reducedMotion) {
        if (!verified) {
            morph.snapTo(0f)
        } else if (reducedMotion) {
            morph.snapTo(1f)
        } else {
            morph.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            )
        }
    }

    val p = morph.value
    val tint = if (verified && p > 0.35f) CallGreen else Color(0xFF64D2FF)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = (28f * scale).dp, bottom = (18f * scale).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(modifier = Modifier.size((72f * scale).dp)) {
            val w = size.width
            val h = size.height
            val strokeW = (w * 0.068f).coerceAtLeast(3.dp.toPx())
            val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)

            val faceAlpha = (1f - p * 1.4f).coerceIn(0f, 1f)
            val checkAlpha = ((p - 0.3f) / 0.7f).coerceIn(0f, 1f)

            if (faceAlpha > 0.01f) {
                val faceColor = Color(0xFF64D2FF).copy(alpha = faceAlpha)
                val arm = w * 0.22f
                val inset = strokeW * 0.6f
                val cornerR = w * 0.18f

                // 4 rounded Face ID corner brackets
                // Top-left
                val tl = Path().apply {
                    moveTo(inset, inset + arm)
                    lineTo(inset, inset + cornerR)
                    quadraticTo(inset, inset, inset + cornerR, inset)
                    lineTo(inset + arm, inset)
                }
                // Top-right
                val tr = Path().apply {
                    moveTo(w - inset - arm, inset)
                    lineTo(w - inset - cornerR, inset)
                    quadraticTo(w - inset, inset, w - inset, inset + cornerR)
                    lineTo(w - inset, inset + arm)
                }
                // Bottom-right
                val br = Path().apply {
                    moveTo(w - inset, h - inset - arm)
                    lineTo(w - inset, h - inset - cornerR)
                    quadraticTo(w - inset, h - inset, w - inset - cornerR, h - inset)
                    lineTo(w - inset - arm, h - inset)
                }
                // Bottom-left
                val bl = Path().apply {
                    moveTo(inset + arm, h - inset)
                    lineTo(inset + cornerR, h - inset)
                    quadraticTo(inset, h - inset, inset, h - inset - cornerR)
                    lineTo(inset, h - inset - arm)
                }
                drawPath(tl, faceColor, style = stroke)
                drawPath(tr, faceColor, style = stroke)
                drawPath(br, faceColor, style = stroke)
                drawPath(bl, faceColor, style = stroke)

                // Eyes
                drawLine(faceColor, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.34f, h * 0.43f), strokeW, StrokeCap.Round)
                drawLine(faceColor, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.66f, h * 0.43f), strokeW, StrokeCap.Round)

                // Nose bridge
                val nose = Path().apply {
                    moveTo(w * 0.52f, h * 0.36f)
                    lineTo(w * 0.52f, h * 0.54f)
                    quadraticTo(w * 0.52f, h * 0.58f, w * 0.46f, h * 0.58f)
                }
                drawPath(nose, faceColor, style = stroke)

                // Smile arc
                drawArc(
                    color = faceColor,
                    startAngle = 25f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(w * 0.30f, h * 0.44f),
                    size = Size(w * 0.40f, h * 0.28f),
                    style = stroke,
                )
            }

            if (checkAlpha > 0.01f) {
                val ringColor = CallGreen.copy(alpha = checkAlpha)
                val r = (w * 0.43f)
                drawCircle(
                    color = CallGreen.copy(alpha = 0.16f * checkAlpha),
                    radius = r,
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * checkAlpha,
                    useCenter = false,
                    topLeft = Offset(w * 0.5f - r, h * 0.5f - r),
                    size = Size(r * 2f, r * 2f),
                    style = stroke,
                )

                // Crisp checkmark draw-on
                val check = Path().apply {
                    val p0 = Offset(w * 0.30f, h * 0.52f)
                    val p1 = Offset(w * 0.44f, h * 0.66f)
                    val p2 = Offset(w * 0.71f, h * 0.37f)
                    moveTo(p0.x, p0.y)
                    val seg1 = (checkAlpha * 2f).coerceIn(0f, 1f)
                    lineTo(
                        p0.x + (p1.x - p0.x) * seg1,
                        p0.y + (p1.y - p0.y) * seg1,
                    )
                    if (checkAlpha > 0.5f) {
                        val seg2 = ((checkAlpha - 0.5f) * 2f).coerceIn(0f, 1f)
                        lineTo(
                            p1.x + (p2.x - p1.x) * seg2,
                            p1.y + (p2.y - p1.y) * seg2,
                        )
                    }
                }
                drawPath(check, ringColor, style = stroke)
            }
        }

        Text(
            text = if (verified && p > 0.5f) "Face ID" else "Scanning",
            color = tint.copy(alpha = 0.92f),
            fontSize = (13f * scale).sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = (10f * scale).dp),
        )
    }
}
