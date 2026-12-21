package com.vinujaherath.dynamicisland.renderer

import androidx.compose.ui.graphics.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Signed distance value [d] paired with its analytical spatial gradient `([gx], [gy])`.
 *
 * Carrying exact gradients avoids screen-space derivatives (`fwidth`), which are unavailable in
 * Android AGSL `RuntimeShader`, while normalizing compressed liquid neck anti-aliasing uniformly.
 */
data class SdfSample(
    val d: Float,
    val gx: Float,
    val gy: Float,
)

/**
 * Pure Kotlin SDF reference math mirroring the GPU AGSL fragment shader in [MetaballSdfShader].
 * Used both for deterministic JVM unit tests and for the pre-API 33 / Compose Preview fallback.
 */
object MetaballSdfMath {

    /**
     * Continuous-curvature superellipse rounded box SDF with exact analytical gradient.
     *
     * Smoothly transitions superellipse exponent `n` from `2.0` (exact semicircular capsule when
     * `r == min(bx, by)`) to `2.5` with `rEff = min(1.2039 * r, min(bx, by))` when `min(bx, by) / r >= 1.528665`,
     * matching UIKit `.continuous` corners to within ~0.17 dp on a 44 dp corner radius.
     */
    fun sdSquircleBoxGrad(
        px: Float,
        py: Float,
        bx: Float,
        by: Float,
        r: Float,
    ): SdfSample {
        val minB = min(bx, by)
        val rClamped = r.coerceIn(0f, minB)
        if (rClamped <= 0.01f) {
            val dx = abs(px) - bx
            val dy = abs(py) - by
            val sx = if (px >= 0f) 1f else -1f
            val sy = if (py >= 0f) 1f else -1f
            return if (dx > 0f && dy > 0f) {
                val len = hypot(dx, dy)
                SdfSample(len, sx * dx / len, sy * dy / len)
            } else if (dx > dy) {
                SdfSample(dx, sx, 0f)
            } else {
                SdfSample(dy, 0f, sy)
            }
        }

        val ratio = minB / rClamped
        val blend = ((ratio - 1f) / 0.528665f).coerceIn(0f, 1f)
        val n = 2f + 0.5f * blend
        val rEff = min(rClamped * (1f + 0.2039f * blend), minB)

        val sx = if (px >= 0f) 1f else -1f
        val sy = if (py >= 0f) 1f else -1f
        val qx = abs(px) - (bx - rEff)
        val qy = abs(py) - (by - rEff)

        return if (qx > 1e-4f && qy > 1e-4f) {
            val m = max(qx, qy)
            val ux = qx / m
            val uy = qy / m
            val s = ux.toDouble().pow(n.toDouble()) + uy.toDouble().pow(n.toDouble())
            val lp = (m.toDouble() * s.pow(1.0 / n.toDouble())).toFloat()
            val d = lp - rEff
            val expM1 = (n - 1f).toDouble()
            val gx = (qx.toDouble() / lp.toDouble()).coerceAtLeast(1e-6).pow(expM1).toFloat() * sx
            val gy = (qy.toDouble() / lp.toDouble()).coerceAtLeast(1e-6).pow(expM1).toFloat() * sy
            SdfSample(d, gx, gy)
        } else if (qx > qy) {
            SdfSample(qx - rEff, sx, 0f)
        } else {
            SdfSample(qy - rEff, 0f, sy)
        }
    }

    /**
     * Inigo Quilez strictly local Cubic Polynomial Smooth Minimum (`smin`) with exact gradient:
     *
     * `h = max(k - |a - b|, 0) / k`
     * `d = min(a, b) - (1 / 6) * k * h³`
     * `∇d = (1 - w) * ∇d_min + w * ∇d_max`, where `w = 0.5 * h²`.
     *
     * Strictly zero distortion outside `|a - b| >= k`, and exact pinch-off when boundary gap `g >= k / 3`.
     */
    fun sminCubicGrad(
        a: SdfSample,
        b: SdfSample,
        k: Float,
    ): SdfSample {
        if (k <= 1e-4f) {
            return if (a.d <= b.d) a else b
        }
        val diff = abs(a.d - b.d)
        val h = max(k - diff, 0f) / k
        val d = min(a.d, b.d) - (1f / 6f) * k * h * h * h
        val w = 0.5f * h * h
        return if (a.d <= b.d) {
            SdfSample(
                d = d,
                gx = (1f - w) * a.gx + w * b.gx,
                gy = (1f - w) * a.gy + w * b.gy,
            )
        } else {
            SdfSample(
                d = d,
                gx = w * a.gx + (1f - w) * b.gx,
                gy = w * a.gy + (1f - w) * b.gy,
            )
        }
    }

    /**
     * Pure-Kotlin contour output for the upper and lower cubic `smin` meniscus edges.
     */
    data class MeniscusContour(
        val topPoints: List<Pair<Float, Float>>,
        val bottomPoints: List<Pair<Float, Float>>,
    )

    /**
     * Evaluates the exact cubic `smin` hourglass meniscus contour between the pill and detached orb,
     * returning `null` when severed (`gap >= smoothMinK / 3`).
     */
    fun computeMeniscusContour(
        pillCenterX: Float,
        pillCenterY: Float,
        pillHalfW: Float,
        pillHalfH: Float,
        pillRadius: Float,
        orbCenterX: Float,
        orbCenterY: Float,
        orbHalfW: Float,
        orbHalfH: Float,
        orbRadius: Float,
        smoothMinK: Float,
        samples: Int = 24,
    ): MeniscusContour? {
        if (smoothMinK <= 0.5f) return null
        val pillRight = pillCenterX + pillHalfW
        val orbLeft = orbCenterX - orbHalfW
        val gap = orbLeft - pillRight
        if (gap >= smoothMinK / 3f) return null

        val xStart = max(pillCenterX, pillRight - smoothMinK * 0.6f)
        val xEnd = min(orbCenterX, orbLeft + smoothMinK * 0.6f)
        if (xEnd <= xStart) return null

        val maxHalfY = max(pillHalfH, orbHalfH) + smoothMinK * 0.2f
        val topPts = ArrayList<Pair<Float, Float>>(samples + 1)
        val botPts = ArrayList<Pair<Float, Float>>(samples + 1)
        val centerAxisY = (pillCenterY + orbCenterY) * 0.5f

        for (i in 0..samples) {
            val t = i.toFloat() / samples.toFloat()
            val x = xStart + (xEnd - xStart) * t

            val centerEval = evalCombined(
                x, centerAxisY,
                pillCenterX, pillCenterY, pillHalfW, pillHalfH, pillRadius,
                orbCenterX, orbCenterY, orbHalfW, orbHalfH, orbRadius,
                smoothMinK,
            )
            if (centerEval.d > 0f) {
                return null
            }

            // Binary search upward boundary (y <= centerAxisY)
            var loTop = 0f
            var hiTop = maxHalfY
            repeat(14) {
                val mid = 0.5f * (loTop + hiTop)
                val v = evalCombined(
                    x, centerAxisY - mid,
                    pillCenterX, pillCenterY, pillHalfW, pillHalfH, pillRadius,
                    orbCenterX, orbCenterY, orbHalfW, orbHalfH, orbRadius,
                    smoothMinK,
                ).d
                if (v <= 0f) loTop = mid else hiTop = mid
            }
            topPts.add(x to (centerAxisY - loTop))

            // Binary search downward boundary (y >= centerAxisY)
            var loBot = 0f
            var hiBot = maxHalfY
            repeat(14) {
                val mid = 0.5f * (loBot + hiBot)
                val v = evalCombined(
                    x, centerAxisY + mid,
                    pillCenterX, pillCenterY, pillHalfW, pillHalfH, pillRadius,
                    orbCenterX, orbCenterY, orbHalfW, orbHalfH, orbRadius,
                    smoothMinK,
                ).d
                if (v <= 0f) loBot = mid else hiBot = mid
            }
            botPts.add(x to (centerAxisY + loBot))
        }

        return MeniscusContour(topPts, botPts)
    }

    /**
     * Builds the exact cubic `smin` hourglass meniscus bridge [Path] between the pill and detached orb
     * for pre-API 33 Canvas rendering and Compose Preview inspection.
     */
    fun buildMeniscusBridgePath(
        pillCenterX: Float,
        pillCenterY: Float,
        pillHalfW: Float,
        pillHalfH: Float,
        pillRadius: Float,
        orbCenterX: Float,
        orbCenterY: Float,
        orbHalfW: Float,
        orbHalfH: Float,
        orbRadius: Float,
        smoothMinK: Float,
        into: Path = Path(),
    ): Path? {
        val contour = computeMeniscusContour(
            pillCenterX = pillCenterX,
            pillCenterY = pillCenterY,
            pillHalfW = pillHalfW,
            pillHalfH = pillHalfH,
            pillRadius = pillRadius,
            orbCenterX = orbCenterX,
            orbCenterY = orbCenterY,
            orbHalfW = orbHalfW,
            orbHalfH = orbHalfH,
            orbRadius = orbRadius,
            smoothMinK = smoothMinK,
        ) ?: return null

        val topPts = contour.topPoints
        val botPts = contour.bottomPoints

        into.reset()
        into.moveTo(topPts[0].first, topPts[0].second)
        for (i in 1 until topPts.size) {
            into.lineTo(topPts[i].first, topPts[i].second)
        }
        for (i in botPts.lastIndex downTo 0) {
            into.lineTo(botPts[i].first, botPts[i].second)
        }
        into.close()
        return into
    }

    private fun evalCombined(
        x: Float,
        y: Float,
        pillCx: Float,
        pillCy: Float,
        pillBx: Float,
        pillBy: Float,
        pillR: Float,
        orbCx: Float,
        orbCy: Float,
        orbBx: Float,
        orbBy: Float,
        orbR: Float,
        k: Float,
    ): SdfSample {
        val a = sdSquircleBoxGrad(x - pillCx, y - pillCy, pillBx, pillBy, pillR)
        val b = sdSquircleBoxGrad(x - orbCx, y - orbCy, orbBx, orbBy, orbR)
        return sminCubicGrad(a, b, k)
    }
}
