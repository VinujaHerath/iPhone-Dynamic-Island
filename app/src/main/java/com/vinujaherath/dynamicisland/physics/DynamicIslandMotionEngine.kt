package com.vinujaherath.dynamicisland.physics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import com.vinujaherath.dynamicisland.geometry.IslandConfiguration
import com.vinujaherath.dynamicisland.geometry.IslandHullFrame
import com.vinujaherath.dynamicisland.geometry.IslandMetrics
import com.vinujaherath.dynamicisland.geometry.IslandPresentationState
import com.vinujaherath.dynamicisland.geometry.MainSlotGeometry
import com.vinujaherath.dynamicisland.geometry.OrbGeometry
import com.vinujaherath.dynamicisland.geometry.RectDp
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.max

/**
 * Optional directional velocity injection payload used by Phase 4 gesture recognizers
 * when handing pointer fling momentum directly into the Dynamic Island springs.
 */
data class VelocityInjection(
    val centerXVelocity: Float = 0f,
    val widthVelocity: Float = 0f,
    val heightVelocity: Float = 0f,
    val offsetXVelocity: Float = 0f,
    val offsetYVelocity: Float = 0f,
    val orbGapVelocity: Float = 0f,
)

/**
 * Multi-channel physics coordinator driving all Dynamic Island dimensions synchronously
 * in unscaled reference units (`dp`) and publishing immutable [IslandHullFrame] snapshots
 * for Layer 1 (AGSL metaball hull) and Layer 2 (unblurred content slots).
 *
 * Frame loop lifecycle:
 * - Sleeps at 0% CPU / zero frame callbacks when all springs and cross-fades settle.
 * - Wakes immediately on [transitionTo], [setManualOrbGap], or [impulse] and ticks via
 *   Compose's vsync-aligned `withFrameNanos`.
 */
class DynamicIslandMotionEngine(
    initialState: IslandPresentationState = IslandPresentationState.Idle,
    initialPreset: SpringPreset = SpringPreset.Snappy,
    initialConfiguration: IslandConfiguration = IslandConfiguration(),
) {
    private var configuration: IslandConfiguration = initialConfiguration
    private var currentPreset: SpringPreset = initialPreset
    private var isManualOrbScrub: Boolean = false
    private var lastReducedMotion: Boolean = false

    // Reference-unit (unscaled) target specification
    private val initialSpec = IslandMetrics.resolveTargetSpec(
        state = initialState,
        config = initialConfiguration.copy(scale = 1f),
    )

    private val pillCenterX = SpringSolver(initialSpec.pillCenterX.toDouble(), initialPreset.config)
    private val pillWidth = SpringSolver(initialSpec.pillWidth.toDouble(), initialPreset.config)
    private val pillHeight = SpringSolver(initialSpec.pillHeight.toDouble(), initialPreset.config)
    private val pillRadius = SpringSolver(initialSpec.pillRadius.toDouble(), initialPreset.config)
    private val orbGap = SpringSolver(initialSpec.orbGap.toDouble(), initialPreset.config)
    private val orbWidth = SpringSolver(initialSpec.orbWidth.toDouble(), initialPreset.config)
    private val orbHeight = SpringSolver(initialSpec.orbHeight.toDouble(), initialPreset.config)
    private val pillOffsetX = SpringSolver(0.0, initialPreset.config)
    private val pillOffsetY = SpringSolver(0.0, initialPreset.config)

    // Non-elastic linear cross-fade state used ONLY under Reduced Motion
    private var orbVisibility: Float = if (initialSpec.orbVisible) 1f else 0f
    private var orbVisibilityTarget: Float = orbVisibility
    private var crossFadeProgress: Float = 1f
    private var manualOrbVisible: Boolean = initialSpec.orbVisible

    // Phase 4 live pointer interaction offsets (press swell / rubber-band vertical drag)
    private var liveDeltaWidth: Float = 0f
    private var liveDeltaHeight: Float = 0f
    private var liveOffsetX: Float = 0f
    private var liveOffsetY: Float = 0f

    private val wakeSignal = Channel<Unit>(capacity = Channel.CONFLATED)

    private val _frameState = mutableStateOf(buildFrame(isLoopActive = false))
    val frameState: State<IslandHullFrame> get() = _frameState

    /**
     * Updates display scale or keyline configuration without restarting settled animations.
     */
    fun updateConfiguration(newConfig: IslandConfiguration) {
        if (configuration == newConfig) return
        configuration = newConfig
        _frameState.value = buildFrame(isLoopActive = hasActiveMotion())
    }

    /**
     * Mid-flight interruptible transition to [state].
     * Preserves instantaneous positions and velocities across all spring channels unless
     * [velocityInjection] overrides specific channels or [reducedMotion] snaps immediately.
     */
    fun transitionTo(
        state: IslandPresentationState,
        preset: SpringPreset = currentPreset,
        reducedMotion: Boolean = false,
        velocityInjection: VelocityInjection? = null,
    ) {
        currentPreset = preset
        isManualOrbScrub = false
        lastReducedMotion = reducedMotion

        val refTarget = IslandMetrics.resolveTargetSpec(
            state = state,
            config = configuration.copy(scale = 1f),
        )
        val springCfg = preset.config

        pillCenterX.setTarget(
            newTarget = refTarget.pillCenterX.toDouble(),
            initialVelocity = velocityInjection?.centerXVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        pillWidth.setTarget(
            newTarget = refTarget.pillWidth.toDouble(),
            initialVelocity = velocityInjection?.widthVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        pillHeight.setTarget(
            newTarget = refTarget.pillHeight.toDouble(),
            initialVelocity = velocityInjection?.heightVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        pillRadius.setTarget(
            newTarget = refTarget.pillRadius.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        orbGap.setTarget(
            newTarget = refTarget.orbGap.toDouble(),
            initialVelocity = velocityInjection?.orbGapVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        orbWidth.setTarget(
            newTarget = refTarget.orbWidth.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        orbHeight.setTarget(
            newTarget = refTarget.orbHeight.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        pillOffsetX.setTarget(
            newTarget = 0.0,
            initialVelocity = velocityInjection?.offsetXVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )
        pillOffsetY.setTarget(
            newTarget = 0.0,
            initialVelocity = velocityInjection?.offsetYVelocity?.toDouble(),
            config = springCfg,
            reducedMotion = reducedMotion,
        )

        if (reducedMotion) {
            manualOrbVisible = refTarget.orbVisible
            orbVisibilityTarget = if (refTarget.orbVisible) 1f else 0f
            crossFadeProgress = 0f
        } else {
            manualOrbVisible = false
            orbVisibility = 1f
            orbVisibilityTarget = 1f
            crossFadeProgress = 1f
        }

        publishOrWake()
    }

    /**
     * Phase 1 manual inspection hook: scrubs the detached orb smoothly across `[0, 24] dp`
     * so the cubic `smin` hourglass meniscus pinch-off around `8.0 dp` can be examined at any rate.
     */
    fun setManualOrbGap(
        gapDp: Float,
        preset: SpringPreset = currentPreset,
        reducedMotion: Boolean = false,
    ) {
        currentPreset = preset
        isManualOrbScrub = true
        lastReducedMotion = reducedMotion
        manualOrbVisible = true

        val clampedGap = gapDp.coerceIn(
            IslandMetrics.MANUAL_ORB_GAP_MIN_DP,
            IslandMetrics.MANUAL_ORB_GAP_MAX_DP,
        )
        val splitTarget = IslandMetrics.resolveTargetSpec(
            state = IslandPresentationState.MinimalSplit(orbGapDp = clampedGap),
            config = configuration.copy(scale = 1f),
        )
        val springCfg = preset.config

        pillCenterX.setTarget(splitTarget.pillCenterX.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        pillWidth.setTarget(splitTarget.pillWidth.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        pillHeight.setTarget(splitTarget.pillHeight.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        pillRadius.setTarget(splitTarget.pillRadius.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        orbWidth.setTarget(splitTarget.orbWidth.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        orbHeight.setTarget(splitTarget.orbHeight.toDouble(), config = springCfg, reducedMotion = reducedMotion)
        pillOffsetX.setTarget(0.0, config = springCfg, reducedMotion = reducedMotion)
        pillOffsetY.setTarget(0.0, config = springCfg, reducedMotion = reducedMotion)

        // Snap gap directly to slider value for responsive sub-pixel scrubbing
        orbGap.snapTo(clampedGap.toDouble())
        orbVisibility = 1f
        orbVisibilityTarget = 1f
        crossFadeProgress = 1f

        publishOrWake()
    }

    /**
     * Phase 4 gesture release API: injects instantaneous directional velocity impulses
     * directly into active springs without altering their target equilibrium.
     */
    fun impulse(
        widthVelocity: Float = 0f,
        heightVelocity: Float = 0f,
        offsetXVelocity: Float = 0f,
        offsetYVelocity: Float = 0f,
        orbGapVelocity: Float = 0f,
        reducedMotion: Boolean = lastReducedMotion,
    ) {
        if (reducedMotion) return
        pillWidth.impulse(widthVelocity.toDouble(), reducedMotion = false)
        pillHeight.impulse(heightVelocity.toDouble(), reducedMotion = false)
        pillOffsetX.impulse(offsetXVelocity.toDouble(), reducedMotion = false)
        pillOffsetY.impulse(offsetYVelocity.toDouble(), reducedMotion = false)
        orbGap.impulse(orbGapVelocity.toDouble(), reducedMotion = false)
        publishOrWake()
    }

    /**
     * Applies live finger-tracked offsets (pre-expansion press swell or Expanded vertical drag)
     * in unscaled reference dp without disturbing underlying spring targets.
     */
    fun setLiveInteractionOffset(
        deltaWidthDp: Float = 0f,
        deltaHeightDp: Float = 0f,
        offsetXDp: Float = 0f,
        offsetYDp: Float = 0f,
        reducedMotion: Boolean = lastReducedMotion,
    ) {
        if (reducedMotion) {
            if (liveDeltaWidth != 0f || liveDeltaHeight != 0f || liveOffsetX != 0f || liveOffsetY != 0f) {
                liveDeltaWidth = 0f
                liveDeltaHeight = 0f
                liveOffsetX = 0f
                liveOffsetY = 0f
                publishOrWake()
            }
            return
        }
        liveDeltaWidth = deltaWidthDp
        liveDeltaHeight = deltaHeightDp
        liveOffsetX = offsetXDp
        liveOffsetY = offsetYDp
        publishOrWake()
    }

    /**
     * Hands live pointer offsets directly into the spring ODE positions for zero-snap continuity
     * on release, optionally injecting instantaneous fling velocity into the active springs.
     */
    fun releaseLiveInteraction(
        widthVelocity: Float = 0f,
        heightVelocity: Float = 0f,
        offsetXVelocity: Float = 0f,
        offsetYVelocity: Float = 0f,
        reducedMotion: Boolean = lastReducedMotion,
    ) {
        val dw = liveDeltaWidth
        val dh = liveDeltaHeight
        val dx = liveOffsetX
        val dy = liveOffsetY
        liveDeltaWidth = 0f
        liveDeltaHeight = 0f
        liveOffsetX = 0f
        liveOffsetY = 0f

        if (!reducedMotion) {
            if (dw != 0f) pillWidth.offsetPosition(dw.toDouble())
            if (dh != 0f) pillHeight.offsetPosition(dh.toDouble())
            if (dx != 0f) pillOffsetX.offsetPosition(dx.toDouble())
            if (dy != 0f) pillOffsetY.offsetPosition(dy.toDouble())
            if (widthVelocity != 0f) pillWidth.impulse(widthVelocity.toDouble(), reducedMotion = false)
            if (heightVelocity != 0f) pillHeight.impulse(heightVelocity.toDouble(), reducedMotion = false)
            if (offsetXVelocity != 0f) pillOffsetX.impulse(offsetXVelocity.toDouble(), reducedMotion = false)
            if (offsetYVelocity != 0f) pillOffsetY.impulse(offsetYVelocity.toDouble(), reducedMotion = false)
        }
        publishOrWake()
    }

    /**
     * Injects asymmetric directional momentum simulating minimizing an app into the Dynamic Island
     * from the Left (`-1`), Center (`0`), or Right (`+1`) screen edge.
     */
    fun applyDirectionalMinimizeMomentum(
        directionSign: Float,
        reducedMotion: Boolean = lastReducedMotion,
    ) {
        if (reducedMotion) return
        // Minimizing from left bends trajectory rightward (+X bulge); from right bends leftward (-X bulge)
        val bendX = -directionSign * 260f
        val widthPop = if (directionSign == 0f) 260f else 340f
        val heightPop = if (directionSign == 0f) -150f else -95f
        val verticalKick = if (directionSign == 0f) -140f else -70f
        impulse(
            widthVelocity = widthPop,
            heightVelocity = heightPop,
            offsetXVelocity = bendX,
            offsetYVelocity = verticalKick,
            reducedMotion = false,
        )
    }

    /**
     * Advances all spring channels and non-elastic cross-fades by [dtSeconds] (pure deterministic step).
     * Exposed as `internal` for unit testing and driven in production by [runFrameLoop].
     */
    internal fun stepFrame(dtSeconds: Double): Boolean {
        var active = false
        active = pillCenterX.step(dtSeconds) || active
        active = pillWidth.step(dtSeconds) || active
        active = pillHeight.step(dtSeconds) || active
        active = pillRadius.step(dtSeconds) || active
        active = orbGap.step(dtSeconds) || active
        active = orbWidth.step(dtSeconds) || active
        active = orbHeight.step(dtSeconds) || active
        active = pillOffsetX.step(dtSeconds) || active
        active = pillOffsetY.step(dtSeconds) || active

        val dtF = dtSeconds.coerceIn(0.0, SpringSolver.MAX_FRAME_DT).toFloat()
        if (abs(orbVisibility - orbVisibilityTarget) > 0.001f) {
            val delta = dtF / REDUCED_MOTION_FADE_SEC
            orbVisibility = if (orbVisibility < orbVisibilityTarget) {
                (orbVisibility + delta).coerceAtMost(orbVisibilityTarget)
            } else {
                (orbVisibility - delta).coerceAtLeast(orbVisibilityTarget)
            }
            active = true
        } else {
            orbVisibility = orbVisibilityTarget
        }

        if (crossFadeProgress < 1f) {
            crossFadeProgress = (crossFadeProgress + dtF / REDUCED_MOTION_FADE_SEC).coerceAtMost(1f)
            active = true
        }

        _frameState.value = buildFrame(isLoopActive = active)
        return active
    }

    /**
     * Suspends cleanly until motion begins, then steps springs on every display vsync frame
     * until all channels settle within `0.01` position & velocity tolerance.
     */
    suspend fun runFrameLoop() {
        while (true) {
            if (!hasActiveMotion()) {
                wakeSignal.receive()
            }
            var lastNanos = withFrameNanos { it }
            while (hasActiveMotion()) {
                val frameNanos = withFrameNanos { it }
                val dtSeconds = (frameNanos - lastNanos) / 1_000_000_000.0
                lastNanos = frameNanos
                val stillActive = stepFrame(dtSeconds)
                if (!stillActive) break
            }
        }
    }

    private fun publishOrWake() {
        val active = hasActiveMotion()
        _frameState.value = buildFrame(isLoopActive = active)
        if (active) {
            wakeSignal.trySend(Unit)
        }
    }

    private fun hasActiveMotion(): Boolean {
        val springsActive = !pillCenterX.isSettled ||
            !pillWidth.isSettled ||
            !pillHeight.isSettled ||
            !pillRadius.isSettled ||
            !orbGap.isSettled ||
            !orbWidth.isSettled ||
            !orbHeight.isSettled ||
            !pillOffsetX.isSettled ||
            !pillOffsetY.isSettled
        val fadeActive = abs(orbVisibility - orbVisibilityTarget) > 0.001f || crossFadeProgress < 1f
        return springsActive || fadeActive
    }

    private fun buildFrame(isLoopActive: Boolean): IslandHullFrame {
        val s = configuration.scale.coerceAtLeast(0.25f)

        val cx = pillCenterX.position.toFloat() + pillOffsetX.position.toFloat() + liveOffsetX
        val cyTop = pillOffsetY.position.toFloat() + liveOffsetY
        val w = (pillWidth.position.toFloat() + liveDeltaWidth).coerceAtLeast(IslandMetrics.IDLE_WIDTH_DP * 0.85f)
        val h = (pillHeight.position.toFloat() + liveDeltaHeight).coerceAtLeast(IslandMetrics.IDLE_HEIGHT_DP * 0.78f)
        val r = pillRadius.position.toFloat().coerceIn(0f, minOf(w, h) * 0.5f)

        val mainBounds = RectDp.fromCenterTop(
            centerX = cx * s,
            top = cyTop * s,
            width = w * s,
            height = h * s,
        )

        val cameraW = IslandMetrics.CAMERA_DEAD_ZONE_WIDTH_DP * s
        val cameraH = IslandMetrics.CAMERA_DEAD_ZONE_HEIGHT_DP * s
        val cameraDeadZone = RectDp(
            left = -cameraW * 0.5f,
            top = cyTop * s,
            width = cameraW,
            height = cameraH,
        )

        val leadingWidth = (cameraDeadZone.left - mainBounds.left).coerceAtLeast(0f)
        val leadingWing = RectDp(
            left = mainBounds.left,
            top = mainBounds.top,
            width = leadingWidth,
            height = mainBounds.height,
        )

        val trailingWidth = (mainBounds.right - cameraDeadZone.right).coerceAtLeast(0f)
        val trailingWing = RectDp(
            left = cameraDeadZone.right,
            top = mainBounds.top,
            width = trailingWidth,
            height = mainBounds.height,
        )

        val rawGap = orbGap.position.toFloat()
        val rawOrbW = orbWidth.position.toFloat().coerceAtLeast(1f)
        val rawOrbH = orbHeight.position.toFloat().coerceAtLeast(1f)

        // Smooth mercury budding/retraction curve when springing between split & non-split states.
        // Across [0, 24] dp, scaleFactor == 1.0 and smoothMin == full k (24 dp) for exact 8.0 dp pinch-off.
        val orbScaleFactor = if (lastReducedMotion && !isManualOrbScrub) {
            1f
        } else {
            0.35f + 0.65f * smoothstep(-36f, -14f, rawGap)
        }
        val effectiveOrbW = rawOrbW * orbScaleFactor
        val effectiveOrbH = rawOrbH * orbScaleFactor
        val orbVisible = if (lastReducedMotion && !isManualOrbScrub) {
            manualOrbVisible || orbVisibility > 0.001f
        } else {
            rawGap > -36.5f
        }

        val effectiveSmoothMin = if (lastReducedMotion && !isManualOrbScrub) {
            0f
        } else {
            configuration.smoothMinRadiusDp * smoothstep(-34f, -6f, rawGap)
        }

        val orbs = if (orbVisible && configuration.maxConcurrentSlots >= 2) {
            val pillRightUnscaled = cx + w * 0.5f
            val orbCenterXUnscaled = pillRightUnscaled + rawGap + rawOrbW * 0.5f
            val orbCenterYUnscaled = cyTop + IslandMetrics.IDLE_HEIGHT_DP * 0.5f
            val orbBounds = RectDp(
                left = (orbCenterXUnscaled - effectiveOrbW * 0.5f) * s,
                top = (orbCenterYUnscaled - effectiveOrbH * 0.5f) * s,
                width = effectiveOrbW * s,
                height = effectiveOrbH * s,
            )
            val pinchThresholdUnscaled = effectiveSmoothMin / 3f
            val isSevered = effectiveSmoothMin <= 0.01f || rawGap >= pinchThresholdUnscaled
            listOf(
                OrbGeometry(
                    index = 0,
                    bounds = orbBounds,
                    cornerRadiusDp = minOf(orbBounds.width, orbBounds.height) * 0.5f,
                    gapDp = rawGap * s,
                    isSevered = isSevered,
                    visibility = if (lastReducedMotion && !isManualOrbScrub) {
                        orbVisibility
                    } else {
                        smoothstep(-36.5f, -24f, rawGap)
                    },
                ),
            )
        } else {
            emptyList()
        }

        val peakVel = maxOf(
            abs(pillCenterX.velocity),
            abs(pillWidth.velocity),
            abs(pillHeight.velocity),
            abs(pillRadius.velocity),
            abs(orbGap.velocity),
            abs(pillOffsetX.velocity),
            abs(pillOffsetY.velocity),
        ).toFloat()

        return IslandHullFrame(
            mainSlot = MainSlotGeometry(
                bounds = mainBounds,
                cornerRadiusDp = r * s,
                cameraDeadZone = cameraDeadZone,
                leadingWing = leadingWing,
                trailingWing = trailingWing,
                scale = s,
            ),
            detachedOrbs = orbs,
            smoothMinKDp = effectiveSmoothMin * s,
            hullAlpha = 1f,
            contentCrossFade = crossFadeProgress,
            isSettled = !isLoopActive,
            peakVelocityDpPerSec = peakVel,
            scale = s,
        )
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 == edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        private const val REDUCED_MOTION_FADE_SEC: Float = 0.16f
    }
}

/**
 * Attaches the [DynamicIslandMotionEngine] vsync loop to Compose composition.
 */
@Composable
fun BindMotionEngine(engine: DynamicIslandMotionEngine) {
    LaunchedEffect(engine) {
        engine.runFrameLoop()
    }
}
