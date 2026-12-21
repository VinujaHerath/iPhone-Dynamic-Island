package com.vinujaherath.dynamicisland.geometry

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

/**
 * Continuous-curvature corner geometry matching Apple UIKit's `.continuous` corner profile.
 *
 * Unlike standard rounded rectangles that jump discontinuously from curvature `kappa = 0` on
 * straight edges to `kappa = 1 / r` on circular arcs, each corner bridges the straight seams
 * with 3 cubic Bézier segments parameterized by Apple's reverse-engineered dimensionless constants
 * (verified `kappa = 0.000000` at straight-edge joins, smoothly peaking at `~1.0732 / r`).
 *
 * As `r` approaches `min(width, height) / 2` (capsule / circular orb shapes), the curve
 * smoothly blends into exact 3-segment circular cubic Béziers so endcaps never pinch or invert.
 */
object ContinuousCorners {

    // UIKit .continuous corner normalized constants (in radius = 1 units from corner vertex)
    private const val UIKIT_C0 = 1.528665f
    private const val UIKIT_C1 = 1.08849296f
    private const val UIKIT_C2 = 0.86840694f
    private const val UIKIT_C3 = 0.63149379f
    private const val UIKIT_C4 = 0.07491139f
    private const val UIKIT_C5 = 0.37282383f
    private const val UIKIT_C6 = 0.16905956f

    // Exact 3-segment de Casteljau subdivision of a quarter-circle cubic Bezier (k = 0.55228475)
    private const val CIRC_S1_X1 = 0.815905f
    private const val CIRC_S1_X2 = 0.643429f
    private const val CIRC_S1_Y2 = 0.049746f
    private const val CIRC_S1_X3 = 0.495281f
    private const val CIRC_S1_Y3 = 0.136529f
    private const val CIRC_S2_X1 = 0.347133f
    private const val CIRC_S2_Y1 = 0.223312f

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /**
     * Builds a clockwise continuous-curvature rounded rectangle [Path] over `[left, right] × [top, bottom]`.
     */
    fun buildPath(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        cornerRadius: Float,
        into: Path = Path(),
    ): Path {
        into.reset()
        val width = (right - left).coerceAtLeast(0f)
        val height = (bottom - top).coerceAtLeast(0f)
        if (width <= 0f || height <= 0f) return into

        val halfMinSide = min(width, height) * 0.5f
        val r = cornerRadius.coerceIn(0f, halfMinSide)
        if (r <= 0.01f) {
            into.moveTo(left, top)
            into.lineTo(right, top)
            into.lineTo(right, bottom)
            into.lineTo(left, bottom)
            into.close()
            return into
        }

        // Smooth blend from circular endcaps (ratio == 1.0) to full UIKit continuous corner (ratio >= 1.528665)
        val ratio = halfMinSide / r
        val blend = ((ratio - 1f) / (UIKIT_C0 - 1f)).coerceIn(0f, 1f)

        val c0 = lerp(1.0f, UIKIT_C0, blend) * r
        val c1 = lerp(CIRC_S1_X1, UIKIT_C1, blend) * r
        val c2 = lerp(CIRC_S1_X2, UIKIT_C2, blend) * r
        val s1Y2 = lerp(CIRC_S1_Y2, 0.0f, blend) * r
        val c3 = lerp(CIRC_S1_X3, UIKIT_C3, blend) * r
        val c4 = lerp(CIRC_S1_Y3, UIKIT_C4, blend) * r
        val c5 = lerp(CIRC_S2_X1, UIKIT_C5, blend) * r
        val c6 = lerp(CIRC_S2_Y1, UIKIT_C6, blend) * r

        // Start on top edge just before top-right corner
        into.moveTo(right - c0, top)

        // Top-Right corner
        into.cubicTo(right - c1, top, right - c2, top + s1Y2, right - c3, top + c4)
        into.cubicTo(right - c5, top + c6, right - c6, top + c5, right - c4, top + c3)
        into.cubicTo(right - s1Y2, top + c2, right, top + c1, right, top + c0)

        // Right straight edge
        into.lineTo(right, bottom - c0)

        // Bottom-Right corner
        into.cubicTo(right, bottom - c1, right - s1Y2, bottom - c2, right - c4, bottom - c3)
        into.cubicTo(right - c6, bottom - c5, right - c5, bottom - c6, right - c3, bottom - c4)
        into.cubicTo(right - c2, bottom - s1Y2, right - c1, bottom, right - c0, bottom)

        // Bottom straight edge
        into.lineTo(left + c0, bottom)

        // Bottom-Left corner
        into.cubicTo(left + c1, bottom, left + c2, bottom - s1Y2, left + c3, bottom - c4)
        into.cubicTo(left + c5, bottom - c6, left + c6, bottom - c5, left + c4, bottom - c3)
        into.cubicTo(left + s1Y2, bottom - c2, left, bottom - c1, left, bottom - c0)

        // Left straight edge
        into.lineTo(left, top + c0)

        // Top-Left corner
        into.cubicTo(left, top + c1, left + s1Y2, top + c2, left + c4, top + c3)
        into.cubicTo(left + c6, top + c5, left + c5, top + c6, left + c3, top + c4)
        into.cubicTo(left + c2, top + s1Y2, left + c1, top, left + c0, top)

        into.close()
        return into
    }
}

/**
 * Compose [Shape] using Apple's continuous-curvature 3-segment Bézier corners
 * so Layer 2 content slots clip identically to the Layer 1 liquid hull.
 */
class ContinuousRoundedRectShape(
    private val cornerRadius: Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radiusPx = with(density) { cornerRadius.toPx() }
        val path = ContinuousCorners.buildPath(
            left = 0f,
            top = 0f,
            right = size.width,
            bottom = size.height,
            cornerRadius = radiusPx,
        )
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuousRoundedRectShape) return false
        return cornerRadius == other.cornerRadius
    }

    override fun hashCode(): Int = cornerRadius.hashCode()
}
