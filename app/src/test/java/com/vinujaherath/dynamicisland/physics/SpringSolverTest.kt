package com.vinujaherath.dynamicisland.physics

import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class SpringSolverTest {

    @Test
    fun `apple WWDC23 preset formulas match exact stiffness, dampingRatio, and damping`() {
        val smooth = SpringConfig.Smooth
        assertEquals(0.50f, smooth.duration, 1e-6f)
        assertEquals(0.00f, smooth.bounce, 1e-6f)
        assertEquals(1.0, smooth.dampingRatio, 1e-6)
        assertEquals(16.0 * PI * PI, smooth.stiffness, 1e-5)
        assertEquals(25.1327412287, smooth.damping, 1e-5)

        val snappy = SpringConfig.Snappy
        assertEquals(0.50f, snappy.duration, 1e-6f)
        assertEquals(0.15f, snappy.bounce, 1e-6f)
        assertEquals(0.85, snappy.dampingRatio, 1e-6)
        assertEquals(157.9136704174, snappy.stiffness, 1e-5)
        assertEquals(21.3628300444, snappy.damping, 1e-5)

        val bouncy = SpringConfig.Bouncy
        assertEquals(0.45f, bouncy.duration, 1e-6f)
        assertEquals(0.28f, bouncy.bounce, 1e-6f)
        assertEquals(0.72, bouncy.dampingRatio, 1e-6)
        assertEquals(194.9551486635, bouncy.stiffness, 1e-4)
        assertEquals(20.1061929830, bouncy.damping, 1e-4)

        val overdamped = SpringConfig(duration = 0.50f, bounce = -0.25f)
        assertEquals(1.0 / 0.75, overdamped.dampingRatio, 1e-6)
        assertEquals(33.5103216383, overdamped.damping, 1e-5)
    }

    @Test
    fun `smooth has zero overshoot while snappy and bouncy match expected overshoot profiles`() {
        fun maxOvershootRatio(config: SpringConfig): Double {
            val solver = SpringSolver(initialValue = 0.0, initialConfig = config)
            solver.setTarget(100.0)
            var maxVal = 0.0
            for (step in 0 until 600) {
                solver.step(1.0 / 120.0)
                if (solver.position > maxVal) maxVal = solver.position
                if (solver.isSettled) break
            }
            assertTrue("Spring should settle within 5s", solver.isSettled)
            assertEquals(100.0, solver.position, 1e-9)
            assertEquals(0.0, solver.velocity, 1e-9)
            return (maxVal - 100.0) / 100.0
        }

        val smoothOvershoot = maxOvershootRatio(SpringConfig.Smooth)
        assertTrue("Critically damped Smooth overshoot should be <= 0, was $smoothOvershoot", smoothOvershoot <= 1e-6)

        val snappyOvershoot = maxOvershootRatio(SpringConfig.Snappy)
        assertEquals(0.0063, snappyOvershoot, 0.0015)

        val bouncyOvershoot = maxOvershootRatio(SpringConfig.Bouncy)
        assertTrue("Bouncy overshoot should exceed 2%, was $bouncyOvershoot", bouncyOvershoot > 0.025)
    }

    @Test
    fun `mid-flight interruption preserves instantaneous position and velocity without snapping`() {
        val solver = SpringSolver(initialValue = 126.0, initialConfig = SpringConfig.Bouncy)
        solver.setTarget(371.0)

        // Advance ~120ms so velocity is substantial and position is mid-flight
        repeat(15) {
            assertTrue(solver.step(1.0 / 120.0))
        }
        val midPos = solver.position
        val midVel = solver.velocity
        assertTrue("Expected positive velocity mid-expansion", midVel > 100.0)
        assertTrue("Expected mid-flight position between 126 and 371", midPos in 130.0..360.0)

        // Interrupt mid-flight back toward 126 without specifying initialVelocity
        solver.setTarget(126.0, config = SpringConfig.Snappy)
        assertEquals(midPos, solver.position, 1e-12)
        assertEquals(midVel, solver.velocity, 1e-12)

        // Next small frame should briefly continue upward due to momentum before reversing smoothly
        solver.step(1.0 / 120.0)
        assertTrue("Momentum should carry forward slightly on first tick after reversal", solver.position > midPos)

        // Eventually settles cleanly at new target 126.0
        repeat(400) {
            if (!solver.step(1.0 / 120.0)) return@repeat
        }
        assertTrue(solver.isSettled)
        assertEquals(126.0, solver.position, 1e-9)
    }

    @Test
    fun `velocity injection via impulse and setTarget alters trajectory`() {
        val base = SpringSolver(initialValue = 160.0, initialConfig = SpringConfig.Snappy)
        val flung = SpringSolver(initialValue = 160.0, initialConfig = SpringConfig.Snappy)

        base.setTarget(37.0, initialVelocity = 0.0)
        flung.setTarget(37.0, initialVelocity = -900.0)

        base.step(1.0 / 60.0)
        flung.step(1.0 / 60.0)

        assertTrue("Negative fling velocity should collapse faster", flung.position < base.position - 5.0)

        // Also test additive impulse() API
        val imp = SpringSolver(initialValue = 126.0, initialConfig = SpringConfig.Smooth)
        imp.impulse(450.0)
        assertFalse(imp.isSettled)
        assertEquals(450.0, imp.velocity, 1e-9)
        imp.step(1.0 / 60.0)
        assertTrue(imp.position > 126.0)
    }

    @Test
    fun `clamping huge dt prevents instability or NaN after background pauses`() {
        val solver = SpringSolver(initialValue = 126.0, initialConfig = SpringConfig.Bouncy)
        solver.setTarget(371.0)
        val stillActive = solver.step(10.0) // 10-second tab-switch spike
        assertTrue(stillActive)
        assertTrue(solver.position.isFinite())
        assertTrue(solver.velocity.isFinite())
        assertTrue(abs(solver.position) < 1000.0)
    }

    @Test
    fun `reduced motion snaps geometry immediately with zero elastic oscillation`() {
        val solver = SpringSolver(initialValue = 126.0, initialConfig = SpringConfig.Bouncy)
        solver.setTarget(371.0, reducedMotion = true)
        assertTrue(solver.isSettled)
        assertEquals(371.0, solver.position, 1e-9)
        assertEquals(0.0, solver.velocity, 1e-9)

        val engine = DynamicIslandMotionEngine(initialState = IslandPresentationState.Idle)
        engine.transitionTo(
            state = IslandPresentationState.Expanded(heightDp = 160f),
            preset = SpringPreset.Bouncy,
            reducedMotion = true,
        )
        val frame = engine.frameState.value
        assertEquals(371f, frame.mainSlot.bounds.width, 0.01f)
        assertEquals(160f, frame.mainSlot.bounds.height, 0.01f)
        assertEquals(44f, frame.mainSlot.cornerRadiusDp, 0.01f)
        assertEquals(0f, frame.peakVelocityDpPerSec, 0.001f)
    }
}
