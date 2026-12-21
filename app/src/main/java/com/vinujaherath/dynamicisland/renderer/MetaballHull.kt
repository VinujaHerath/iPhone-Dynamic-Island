package com.vinujaherath.dynamicisland.renderer

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vinujaherath.dynamicisland.geometry.ContinuousCorners
import com.vinujaherath.dynamicisland.geometry.ContinuousRoundedRectShape
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry
import kotlin.math.roundToInt

/**
 * Dual-Layer Liquid Metaball Hull renderer for the Dynamic Island.
 *
 * Architectural Separation:
 * - **Layer 1 (Pure-Black Liquid Hull):** Draws `#000000` (with optional `1 px` `rgba(255,255,255,0.12)`
 *   Dark Mode hairline keyline) over a generous bleed region anchored at top-center `(0, 0)` using
 *   the GPU AGSL fragment shader SDF (`sminCubicGrad` + analytical `|∇d|` AA) on Android 13+ (API 33+)
 *   and an analytical SDF + continuous-corner 2D fallback on API 26–32 and Compose Previews.
 * - **Layer 2 (Crisp Unblurred Content Slot Container):** Places unblurred child containers locked 1:1
 *   to `mainSlot.bounds` and `detachedOrbs[i].bounds` inside the Layout placement phase, eliminating
 *   1-frame lag and ensuring foreground typography/icons are never softened by liquid filtering.
 */
@Composable
fun MetaballHull(
    frameState: State<IslandHullFrame>,
    isDarkBackground: Boolean,
    modifier: Modifier = Modifier,
    topOriginPadding: Dp = 0.dp,
    showKeylineInDarkMode: Boolean = true,
    maxLayerHeight: Dp = 240.dp,
    mainSlotContent: @Composable BoxScope.(MainSlotGeometry) -> Unit = {},
    detachedOrbContent: @Composable BoxScope.(OrbGeometry) -> Unit = {},
) {
    val isInspection = LocalInspectionMode.current
    val useAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isInspection

    val agslRenderer = if (useAgsl) {
        remember { AgslMetaballRenderer() }
    } else {
        null
    }

    val fallbackPillPath = remember { Path() }
    val fallbackOrbPath = remember { Path() }
    val fallbackBridgePath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(topOriginPadding + maxLayerHeight),
    ) {
        // ---------------------------------------------------------------------
        // LAYER 1: Pure-Black Liquid Metaball Hull (GPU AGSL SDF / 2D Fallback)
        // ---------------------------------------------------------------------
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(topOriginPadding + maxLayerHeight),
        ) {
            val frame = frameState.value
            val originX = size.width * 0.5f
            val originY = topOriginPadding.toPx()

            val pill = frame.mainSlot.bounds
            val pillCx = originX + pill.centerX.dp.toPx()
            val pillCy = originY + pill.centerY.dp.toPx()
            val pillHalfW = (pill.width * 0.5f).dp.toPx()
            val pillHalfH = (pill.height * 0.5f).dp.toPx()
            val pillRadiusPx = frame.mainSlot.cornerRadiusDp.dp.toPx()

            val primaryOrb = frame.detachedOrbs.firstOrNull()
            val orbActive = primaryOrb != null && primaryOrb.visibility > 0.001f
            val orbCx = if (primaryOrb != null) originX + primaryOrb.bounds.centerX.dp.toPx() else pillCx
            val orbCy = if (primaryOrb != null) originY + primaryOrb.bounds.centerY.dp.toPx() else pillCy
            val orbHalfW = if (primaryOrb != null) (primaryOrb.bounds.width * 0.5f).dp.toPx() else 1f
            val orbHalfH = if (primaryOrb != null) (primaryOrb.bounds.height * 0.5f).dp.toPx() else 1f
            val orbRadiusPx = if (primaryOrb != null) primaryOrb.cornerRadiusDp.dp.toPx() else 1f
            val orbAlpha = primaryOrb?.visibility ?: 0f

            val smoothMinKPx = frame.smoothMinKDp.dp.toPx()
            val keylineAlpha = if (isDarkBackground && showKeylineInDarkMode) {
                IslandMetrics.DARK_KEYLINE_ALPHA
            } else {
                0f
            }

            if (agslRenderer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                agslRenderer.updateUniforms(
                    pillCenterX = pillCx,
                    pillCenterY = pillCy,
                    pillHalfW = pillHalfW,
                    pillHalfH = pillHalfH,
                    pillRadius = pillRadiusPx,
                    orbActive = orbActive,
                    orbCenterX = orbCx,
                    orbCenterY = orbCy,
                    orbHalfW = orbHalfW,
                    orbHalfH = orbHalfH,
                    orbRadius = orbRadiusPx,
                    orbAlpha = orbAlpha,
                    smoothMinKPx = smoothMinKPx,
                    hullAlpha = frame.hullAlpha,
                    keylineAlpha = keylineAlpha,
                    strokePx = IslandMetrics.DARK_KEYLINE_WIDTH_PX,
                )

                // Draw across full Canvas bleed region (>= 32 dp margin around max bounds)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRect(
                        0f,
                        0f,
                        size.width,
                        size.height,
                        agslRenderer.paint,
                    )
                }
            } else {
                drawFallbackHull(
                    pillCx = pillCx,
                    pillCy = pillCy,
                    pillHalfW = pillHalfW,
                    pillHalfH = pillHalfH,
                    pillRadiusPx = pillRadiusPx,
                    orbActive = orbActive,
                    orbCx = orbCx,
                    orbCy = orbCy,
                    orbHalfW = orbHalfW,
                    orbHalfH = orbHalfH,
                    orbRadiusPx = orbRadiusPx,
                    orbAlpha = orbAlpha,
                    smoothMinKPx = smoothMinKPx,
                    hullAlpha = frame.hullAlpha,
                    keylineAlpha = keylineAlpha,
                    pillPath = fallbackPillPath,
                    orbPath = fallbackOrbPath,
                    bridgePath = fallbackBridgePath,
                )
            }
        }

        // ---------------------------------------------------------------------
        // LAYER 2: Crisp Unblurred Content Slot Container (1:1 synchronized lock)
        // ---------------------------------------------------------------------
        val frame = frameState.value
        val mainSlot = frame.mainSlot
        val primaryOrb = frame.detachedOrbs.firstOrNull()

        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .height(topOriginPadding + maxLayerHeight),
            content = {
                Box(
                    modifier = Modifier
                        .clip(ContinuousRoundedRectShape(mainSlot.cornerRadiusDp.dp))
                        .graphicsLayer { alpha = frame.contentCrossFade },
                ) {
                    mainSlotContent(mainSlot)
                }

                if (primaryOrb != null && primaryOrb.visibility > 0.001f) {
                    Box(
                        modifier = Modifier
                            .clip(ContinuousRoundedRectShape(primaryOrb.cornerRadiusDp.dp))
                            .graphicsLayer {
                                alpha = primaryOrb.visibility * frame.contentCrossFade
                            },
                    ) {
                        detachedOrbContent(primaryOrb)
                    }
                }
            },
        ) { measurables, constraints ->
            val layoutWidth = constraints.maxWidth
            val layoutHeight = constraints.maxHeight
            val originXPx = layoutWidth * 0.5f
            val originYPx = topOriginPadding.toPx()

            val mainBounds = mainSlot.bounds
            val mainW = mainBounds.width.dp.toPx().roundToInt().coerceAtLeast(0)
            val mainH = mainBounds.height.dp.toPx().roundToInt().coerceAtLeast(0)
            val mainPlaceable = measurables[0].measure(Constraints.fixed(mainW, mainH))
            val mainX = (originXPx + mainBounds.left.dp.toPx()).roundToInt()
            val mainY = (originYPx + mainBounds.top.dp.toPx()).roundToInt()

            val orbPlaceable = if (measurables.size > 1 && primaryOrb != null) {
                val ob = primaryOrb.bounds
                val orbW = ob.width.dp.toPx().roundToInt().coerceAtLeast(0)
                val orbH = ob.height.dp.toPx().roundToInt().coerceAtLeast(0)
                Triple(
                    measurables[1].measure(Constraints.fixed(orbW, orbH)),
                    (originXPx + ob.left.dp.toPx()).roundToInt(),
                    (originYPx + ob.top.dp.toPx()).roundToInt(),
                )
            } else {
                null
            }

            layout(layoutWidth, layoutHeight) {
                mainPlaceable.placeRelative(mainX, mainY)
                orbPlaceable?.let { (placeable, x, y) ->
                    placeable.placeRelative(x, y)
                }
            }
        }
    }
}

private fun DrawScope.drawFallbackHull(
    pillCx: Float,
    pillCy: Float,
    pillHalfW: Float,
    pillHalfH: Float,
    pillRadiusPx: Float,
    orbActive: Boolean,
    orbCx: Float,
    orbCy: Float,
    orbHalfW: Float,
    orbHalfH: Float,
    orbRadiusPx: Float,
    orbAlpha: Float,
    smoothMinKPx: Float,
    hullAlpha: Float,
    keylineAlpha: Float,
    pillPath: Path,
    orbPath: Path,
    bridgePath: Path,
) {
    val fillColor = Color.Black.copy(alpha = hullAlpha)
    val keylineColor = Color.White.copy(alpha = keylineAlpha * hullAlpha)
    val keylineStroke = Stroke(width = IslandMetrics.DARK_KEYLINE_WIDTH_PX * 2f)

    ContinuousCorners.buildPath(
        left = pillCx - pillHalfW,
        top = pillCy - pillHalfH,
        right = pillCx + pillHalfW,
        bottom = pillCy + pillHalfH,
        cornerRadius = pillRadiusPx,
        into = pillPath,
    )

    if (orbActive) {
        val bridge = MetaballSdfMath.buildMeniscusBridgePath(
            pillCenterX = pillCx,
            pillCenterY = pillCy,
            pillHalfW = pillHalfW,
            pillHalfH = pillHalfH,
            pillRadius = pillRadiusPx,
            orbCenterX = orbCx,
            orbCenterY = orbCy,
            orbHalfW = orbHalfW,
            orbHalfH = orbHalfH,
            orbRadius = orbRadiusPx,
            smoothMinK = smoothMinKPx,
            into = bridgePath,
        )

        ContinuousCorners.buildPath(
            left = orbCx - orbHalfW,
            top = orbCy - orbHalfH,
            right = orbCx + orbHalfW,
            bottom = orbCy + orbHalfH,
            cornerRadius = orbRadiusPx,
            into = orbPath,
        )

        if (keylineAlpha > 0f) {
            bridge?.let { drawPath(path = it, color = keylineColor, style = keylineStroke) }
            drawPath(path = orbPath, color = keylineColor.copy(alpha = keylineAlpha * orbAlpha), style = keylineStroke)
            drawPath(path = pillPath, color = keylineColor, style = keylineStroke)
        }

        bridge?.let { drawPath(path = it, color = fillColor) }
        drawPath(path = orbPath, color = fillColor.copy(alpha = hullAlpha * orbAlpha))
        drawPath(path = pillPath, color = fillColor)
    } else {
        drawPath(path = pillPath, color = fillColor)
        if (keylineAlpha > 0f) {
            drawPath(path = pillPath, color = keylineColor, style = keylineStroke)
        }
    }
}

/**
 * Exposes whether the current device/runtime uses the hardware AGSL `RuntimeShader` SDF pipeline
 * or the 2D continuous-contour fallback (API 26–32 / Compose Preview).
 */
fun isAgslPipelineActive(isInspectionMode: Boolean): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isInspectionMode
