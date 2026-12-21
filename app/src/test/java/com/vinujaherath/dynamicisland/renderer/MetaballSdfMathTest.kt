package com.vinujaherath.dynamicisland.renderer

import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class MetaballSdfMathTest {

    @Test
    fun `analytical gradient of sdSquircleBoxGrad matches finite differences across all shapes`() {
        val eps = 1e-3f
        val shapes = listOf(
            Triple(63f, 18.5f, 18.5f),   // Idle capsule
            Triple(185.5f, 80f, 44f),    // Expanded squircle
            Triple(90f, 90f, 44f),       // Square alert squircle
            Triple(18.5f, 18.5f, 18.5f), // Circular orb
        )

        for ((bx, by, r) in shapes) {
            for (ix in -15..15 step 3) {
                for (iy in -15..15 step 3) {
                    val px = ix * (bx / 15f) + 0.37f
                    val py = iy * (by / 15f) + 0.29f
                    val sample = MetaballSdfMath.sdSquircleBoxGrad(px, py, bx, by, r)
                    if (abs(sample.d) < 4f) {
                        val dx = (
                            MetaballSdfMath.sdSquircleBoxGrad(px + eps, py, bx, by, r).d -
                                MetaballSdfMath.sdSquircleBoxGrad(px - eps, py, bx, by, r).d
                            ) / (2f * eps)
                        val dy = (
                            MetaballSdfMath.sdSquircleBoxGrad(px, py + eps, bx, by, r).d -
                                MetaballSdfMath.sdSquircleBoxGrad(px, py - eps, bx, by, r).d
                            ) / (2f * eps)
                        val err = hypot(sample.gx - dx, sample.gy - dy)
                        assertTrue("Gradient mismatch ($err) at ($px,$py) for ($bx,$by,$r)", err < 2e-2f)
                    }
                }
            }
        }
    }

    @Test
    fun `cubic polynomial smin pinches off cleanly at exact gap = k div 3 = 8dp`() {
        val k = IslandMetrics.SMOOTH_MIN_K_DP // 24.0 dp
        val pillHalfW = 89f
        val pillHalfH = 18.5f
        val pillRadius = 18.5f
        val orbHalfW = 18.5f
        val orbHalfH = 18.5f
        val orbRadius = 18.5f

        fun midpointDistance(gap: Float): SdfSample {
            val orbCx = pillHalfW + gap + orbHalfW
            val midX = pillHalfW + gap * 0.5f
            val a = MetaballSdfMath.sdSquircleBoxGrad(midX, 0f, pillHalfW, pillHalfH, pillRadius)
            val b = MetaballSdfMath.sdSquircleBoxGrad(midX - orbCx, 0f, orbHalfW, orbHalfH, orbRadius)
            return MetaballSdfMath.sminCubicGrad(a, b, k)
        }

        assertTrue("gap=0dp should be bridged (d < 0)", midpointDistance(0f).d < 0f)
        assertTrue("gap=4dp should be bridged (d < 0)", midpointDistance(4f).d < 0f)
        assertTrue("gap=7.5dp should still pinch-connect (d < 0)", midpointDistance(7.5f).d < 0f)
        assertEquals("gap=8.0dp is exact pinch-off threshold (d == 0)", 0f, midpointDistance(8.0f).d, 1e-4f)
        assertTrue("gap=8.5dp should sever (d > 0)", midpointDistance(8.5f).d > 0f)
        assertTrue("gap=12dp should sever (d > 0)", midpointDistance(12f).d > 0f)
    }

    @Test
    fun `cubic smin has strictly zero far-edge distortion outside radius k`() {
        val k = 24f
        val a = SdfSample(d = 0f, gx = 1f, gy = 0f)
        val b = SdfSample(d = 24.5f, gx = -1f, gy = 0f)
        val res = MetaballSdfMath.sminCubicGrad(a, b, k)
        assertEquals(0f, res.d, 1e-6f)
        assertEquals(1f, res.gx, 1e-6f)
        assertEquals(0f, res.gy, 1e-6f)
    }

    @Test
    fun `compressed gradient at pinched neck is below unity proving analytical normalization necessity`() {
        val k = IslandMetrics.SMOOTH_MIN_K_DP
        val pillHalfW = 89f
        val orbHalfW = 18.5f
        val gap = 4f
        val orbCx = pillHalfW + gap + orbHalfW
        val midX = pillHalfW + gap * 0.5f

        // Binary search upper waist y where d == 0
        var lo = 0f
        var hi = 18.5f
        repeat(30) {
            val mid = 0.5f * (lo + hi)
            val a = MetaballSdfMath.sdSquircleBoxGrad(midX, mid, pillHalfW, 18.5f, 18.5f)
            val b = MetaballSdfMath.sdSquircleBoxGrad(midX - orbCx, mid, orbHalfW, 18.5f, 18.5f)
            val s = MetaballSdfMath.sminCubicGrad(a, b, k)
            if (s.d <= 0f) lo = mid else hi = mid
        }

        val a = MetaballSdfMath.sdSquircleBoxGrad(midX, lo, pillHalfW, 18.5f, 18.5f)
        val b = MetaballSdfMath.sdSquircleBoxGrad(midX - orbCx, lo, orbHalfW, 18.5f, 18.5f)
        val waist = MetaballSdfMath.sminCubicGrad(a, b, k)
        val gradMag = hypot(waist.gx, waist.gy)
        assertTrue("Neck waist gradient magnitude ($gradMag) should be compressed below 0.6", gradMag < 0.6f)
    }

    @Test
    fun `fallback meniscus contour generates below 8dp and disappears past pinch-off`() {
        val bridged = MetaballSdfMath.computeMeniscusContour(
            pillCenterX = 0f,
            pillCenterY = 18.5f,
            pillHalfW = 89f,
            pillHalfH = 18.5f,
            pillRadius = 18.5f,
            orbCenterX = 89f + 4f + 18.5f,
            orbCenterY = 18.5f,
            orbHalfW = 18.5f,
            orbHalfH = 18.5f,
            orbRadius = 18.5f,
            smoothMinK = 24f,
        )
        assertNotNull(bridged)
        assertTrue(bridged!!.topPoints.isNotEmpty())
        assertEquals(bridged.topPoints.size, bridged.bottomPoints.size)

        val severed = MetaballSdfMath.computeMeniscusContour(
            pillCenterX = 0f,
            pillCenterY = 18.5f,
            pillHalfW = 89f,
            pillHalfH = 18.5f,
            pillRadius = 18.5f,
            orbCenterX = 89f + 9f + 18.5f,
            orbCenterY = 18.5f,
            orbHalfW = 18.5f,
            orbHalfH = 18.5f,
            orbRadius = 18.5f,
            smoothMinK = 24f,
        )
        assertNull(severed)
    }
}
