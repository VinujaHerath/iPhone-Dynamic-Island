package com.vinujaherath.dynamicisland.physics

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure Kotlin real-time 2nd-order damped harmonic oscillator ODE solver:
 *
 * `m * x''(t) + c * x'(t) + k * (x(t) - target) = 0`
 *
 * Integrated with sub-stepped 4th-order Runge-Kutta (RK4) for phase accuracy across
 * 60–120 Hz display cadences. Automatically settles when both `|x - target| < 0.01`
 * and `|v| < 0.01` to eliminate idle wakeups and preserve battery.
 *
 * Supports:
 * - Mid-flight interruptibility (retains instantaneous `position` and `velocity`)
 * - Gesture velocity injection via [impulse] and [setTarget]
 * - `reducedMotion` immediate snap mode
 */
class SpringSolver(
    initialValue: Double = 0.0,
    initialConfig: SpringConfig = SpringConfig.Snappy,
) {
    var position: Double = initialValue
        private set

    var velocity: Double = 0.0
        private set

    var target: Double = initialValue
        private set

    var config: SpringConfig = initialConfig
        private set

    var isSettled: Boolean = true
        private set

    /**
     * Retargets the oscillator mid-flight.
     *
     * When [initialVelocity] is `null` and [reducedMotion] is `false`, the solver preserves
     * the current instantaneous [position] and [velocity] so shape morphs arc smoothly with zero snap.
     */
    fun setTarget(
        newTarget: Double,
        initialVelocity: Double? = null,
        config: SpringConfig = this.config,
        reducedMotion: Boolean = false,
    ) {
        this.config = config
        if (reducedMotion) {
            position = newTarget
            target = newTarget
            velocity = 0.0
            isSettled = true
            return
        }

        target = newTarget
        if (initialVelocity != null) {
            velocity = initialVelocity
        }
        isSettled = isWithinTolerance()
        if (isSettled) {
            position = target
            velocity = 0.0
        }
    }

    /**
     * Injects instantaneous delta velocity (e.g., from a touch-up fling gesture in Phase 4).
     */
    fun impulse(
        deltaVelocity: Double,
        reducedMotion: Boolean = false,
    ) {
        if (reducedMotion || deltaVelocity == 0.0) return
        velocity += deltaVelocity
        isSettled = isWithinTolerance()
    }

    /**
     * Immediately snaps position and target to [value] with zero velocity.
     */
    fun snapTo(value: Double) {
        position = value
        target = value
        velocity = 0.0
        isSettled = true
    }

    /**
     * Shifts instantaneous [position] by [delta] without changing [target], preserving visual
     * continuity when handing off from a live pointer drag back to spring dynamics.
     */
    fun offsetPosition(delta: Double) {
        if (delta == 0.0) return
        position += delta
        isSettled = isWithinTolerance()
    }

    /**
     * Advances the ODE by [dtSeconds] using clamped sub-stepped RK4.
     * @return `true` if the spring is still active and needs further frames; `false` once settled.
     */
    fun step(dtSeconds: Double): Boolean {
        if (isSettled) return false
        if (dtSeconds <= 0.0 || !dtSeconds.isFinite()) return true

        val clampedDt = dtSeconds.coerceIn(0.0, MAX_FRAME_DT)
        val subSteps = max(1, ceil(clampedDt / MAX_SUBSTEP_DT).toInt())
        val h = clampedDt / subSteps

        val k = config.stiffness
        val c = config.damping
        val invM = 1.0 / config.mass.toDouble()
        val eq = target

        var x = position
        var v = velocity

        for (i in 0 until subSteps) {
            // RK4 derivative evaluations: dx/dt = v, dv/dt = (-k*(x - eq) - c*v) / m
            val k1x = v
            val k1v = (-k * (x - eq) - c * v) * invM

            val x2 = x + 0.5 * h * k1x
            val v2 = v + 0.5 * h * k1v
            val k2x = v2
            val k2v = (-k * (x2 - eq) - c * v2) * invM

            val x3 = x + 0.5 * h * k2x
            val v3 = v + 0.5 * h * k2v
            val k3x = v3
            val k3v = (-k * (x3 - eq) - c * v3) * invM

            val x4 = x + h * k3x
            val v4 = v + h * k3v
            val k4x = v4
            val k4v = (-k * (x4 - eq) - c * v4) * invM

            x += (h / 6.0) * (k1x + 2.0 * k2x + 2.0 * k3x + k4x)
            v += (h / 6.0) * (k1v + 2.0 * k2v + 2.0 * k3v + k4v)
        }

        position = x
        velocity = v

        if (isWithinTolerance()) {
            position = target
            velocity = 0.0
            isSettled = true
            return false
        }
        return true
    }

    private fun isWithinTolerance(): Boolean =
        abs(position - target) < POSITION_TOLERANCE && abs(velocity) < VELOCITY_TOLERANCE

    companion object {
        const val POSITION_TOLERANCE: Double = 0.01
        const val VELOCITY_TOLERANCE: Double = 0.01

        /** Caps frame delta to prevent tab-switch / debugger-pause integration spikes. */
        const val MAX_FRAME_DT: Double = 0.05

        /** Fixed integration sub-step ceiling (240 Hz) for unconditional RK4 stability. */
        const val MAX_SUBSTEP_DT: Double = 1.0 / 240.0
    }
}
