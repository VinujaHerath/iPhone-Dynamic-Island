package com.vinujaherath.dynamicisland.physics

import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Second-order damped harmonic oscillator parameters using Apple's WWDC23
 * perceptual parameterization: Perceptual Duration `T` (seconds) and Bounce `b ∈ [-1, 1]`.
 *
 * Normalized mass defaults to `m = 1.0`. Exact conversion formulas:
 * - `k = (4 * π² * m) / T²`
 * - `ζ = (b >= 0) ? (1 - b) : (1 / (1 + b))`
 * - `c = 2 * ζ * sqrt(m * k)`
 */
data class SpringConfig(
    val duration: Float,
    val bounce: Float,
    val mass: Float = 1.0f,
) {
    init {
        require(duration > 0f) { "Spring duration must be > 0s, got $duration" }
        require(mass > 0f) { "Spring mass must be > 0, got $mass" }
    }

    /** Clamped bounce inside `(-1, 1)` to prevent singular `1 / (1 + b)` damping ratio. */
    val clampedBounce: Double
        get() = bounce.toDouble().coerceIn(-0.99, 0.99)

    /** Spring stiffness `k = (4 * π² * m) / T²`. */
    val stiffness: Double
        get() {
            val t = duration.toDouble()
            return (4.0 * PI * PI * mass.toDouble()) / (t * t)
        }

    /** Damping ratio `ζ = (b >= 0) ? (1 - b) : (1 / (1 + b))`. */
    val dampingRatio: Double
        get() {
            val b = clampedBounce
            return if (b >= 0.0) 1.0 - b else 1.0 / (1.0 + b)
        }

    /** Damping coefficient `c = 2 * ζ * sqrt(m * k)`. */
    val damping: Double
        get() = 2.0 * dampingRatio * sqrt(mass.toDouble() * stiffness)

    companion object {
        /** Critically damped (`ζ = 1.0`), zero overshoot — calm background transitions. */
        val Smooth = SpringConfig(duration = 0.50f, bounce = 0.00f)

        /** Brisk underdamped (`ζ = 0.85`), subtle `~0.63%` peak overshoot. */
        val Snappy = SpringConfig(duration = 0.50f, bounce = 0.15f)

        /** Elastic pop-in/split feel (`ζ = 0.72`). */
        val Bouncy = SpringConfig(duration = 0.45f, bounce = 0.28f)
    }
}

enum class SpringPreset(
    val label: String,
    val config: SpringConfig,
) {
    Smooth("Smooth", SpringConfig.Smooth),
    Snappy("Snappy", SpringConfig.Snappy),
    Bouncy("Bouncy", SpringConfig.Bouncy),
}
