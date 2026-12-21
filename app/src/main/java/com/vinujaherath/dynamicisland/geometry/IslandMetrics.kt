package com.vinujaherath.dynamicisland.geometry

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/**
 * Spatial origin and exact reference geometry constants for the Dynamic Island.
 *
 * Coordinate System Convention:
 * - Origin `(0, 0)` is anchored at the **top-center** of the physical TrueDepth/camera housing.
 * - `+X` points right (trailing in LTR), `-X` points left (leading in LTR), and `+Y` points downward.
 * - In unscaled logical reference units (`dp` / `pt`), the camera dead-zone spans
 *   `x ∈ [-63.0, +63.0]` and `y ∈ [0.0, 37.0]`, centered at `(0.0, 18.5)`.
 * - All presentation state presets scale cleanly and uniformly around `(0, 0)` via
 *   [IslandConfiguration.scale].
 */
object IslandMetrics {

    // -------------------------------------------------------------------------
    // Physical Camera / Sensor Housing & Resting Pill (Idle)
    // -------------------------------------------------------------------------

    const val IDLE_WIDTH_DP: Float = 126f
    const val IDLE_HEIGHT_DP: Float = 37f
    const val IDLE_RADIUS_DP: Float = 18.5f

    const val CAMERA_DEAD_ZONE_WIDTH_DP: Float = 126f
    const val CAMERA_DEAD_ZONE_HEIGHT_DP: Float = 37f

    // -------------------------------------------------------------------------
    // Compact (1 Activity): 52 leading + 126 camera + 52 trailing = 230 x 37
    // Zero horizontal padding against the central camera band.
    // -------------------------------------------------------------------------

    const val COMPACT_WING_WIDTH_DP: Float = 52f
    const val COMPACT_WIDTH_DP: Float = 230f
    const val COMPACT_HEIGHT_DP: Float = 37f
    const val COMPACT_RADIUS_DP: Float = 18.5f

    // -------------------------------------------------------------------------
    // Minimal / Split (2+ Activities)
    // Attached primary pill (126-178 x 37) + trailing detached orb (37-45 x 37)
    // separated by an 8-10 dp gap.
    // -------------------------------------------------------------------------

    const val MINIMAL_PRIMARY_MIN_WIDTH_DP: Float = 126f
    const val MINIMAL_PRIMARY_MAX_WIDTH_DP: Float = 178f
    const val MINIMAL_PRIMARY_WIDTH_DP: Float = 178f
    const val MINIMAL_PRIMARY_HEIGHT_DP: Float = 37f
    const val MINIMAL_PRIMARY_RADIUS_DP: Float = 18.5f

    const val MINIMAL_ORB_MIN_WIDTH_DP: Float = 37f
    const val MINIMAL_ORB_MAX_WIDTH_DP: Float = 45f
    const val MINIMAL_ORB_DEFAULT_WIDTH_DP: Float = 37f
    const val MINIMAL_ORB_HEIGHT_DP: Float = 37f
    const val MINIMAL_ORB_RADIUS_DP: Float = 18.5f

    const val MINIMAL_ORB_MIN_GAP_DP: Float = 8f
    const val MINIMAL_ORB_MAX_GAP_DP: Float = 10f
    const val MINIMAL_ORB_DEFAULT_GAP_DP: Float = 9f

    const val MANUAL_ORB_GAP_MIN_DP: Float = 0f
    const val MANUAL_ORB_GAP_MAX_DP: Float = 24f

    /** Gap position when the orb is fully retracted inside the pill's trailing cap. */
    const val ORB_TUCKED_GAP_DP: Float = -37f

    // -------------------------------------------------------------------------
    // Expanded Card: 371 wide x dynamic height 84..160, outerRadius: 44
    // -------------------------------------------------------------------------

    const val EXPANDED_WIDTH_DP: Float = 371f
    const val EXPANDED_MIN_HEIGHT_DP: Float = 84f
    const val EXPANDED_MAX_HEIGHT_DP: Float = 160f
    const val EXPANDED_DEFAULT_HEIGHT_DP: Float = 160f
    const val EXPANDED_OUTER_RADIUS_DP: Float = 44f
    const val EXPANDED_DEFAULT_MARGIN_DP: Float = 20f

    // -------------------------------------------------------------------------
    // Transient Alerts: Wide Banner (~260 x 44) & Square Confirmation (~180 x 180)
    // -------------------------------------------------------------------------

    const val ALERT_BANNER_WIDTH_DP: Float = 260f
    const val ALERT_BANNER_HEIGHT_DP: Float = 44f
    const val ALERT_BANNER_RADIUS_DP: Float = 22f

    const val ALERT_SQUARE_SIZE_DP: Float = 180f
    const val ALERT_SQUARE_OUTER_RADIUS_DP: Float = 44f

    // -------------------------------------------------------------------------
    // Visual & Metaball Constants
    // -------------------------------------------------------------------------

    const val HULL_COLOR_ARGB: Long = 0xFF000000L
    const val DARK_KEYLINE_ALPHA: Float = 0.12f
    const val DARK_KEYLINE_WIDTH_PX: Float = 1f

    /**
     * Cubic polynomial smooth-minimum radius `k` in unscaled dp.
     * For two convex boundaries with gap `g`, cubic `smin` merges when `g < k / 3`.
     * With `k = 24.0 dp`, the liquid meniscus pinches off cleanly at `g_pinch = 8.0 dp`.
     */
    const val SMOOTH_MIN_K_DP: Float = 24f
    const val PINCH_OFF_GAP_DP: Float = SMOOTH_MIN_K_DP / 3f

    /** Minimum ergonomic touch target height for Phase 4 hit-testing. */
    const val MIN_TOUCH_TARGET_HEIGHT_DP: Float = 44f

    /** Configured concurrent visible slots (Standard = 2: primary pill + 1 trailing orb). */
    const val DEFAULT_MAX_CONCURRENT_SLOTS: Int = 2

    /**
     * Computes concentric inner corner radius for Phase 3 internal content cards,
     * thumbnails, and buttons: `max(0f, outerRadius - margin)`.
     */
    fun concentricRadius(outerRadius: Float, margin: Float): Float = max(0f, outerRadius - margin)

    /** [Dp] overload of [concentricRadius]. */
    fun concentricRadius(outerRadius: Dp, margin: Dp): Dp =
        (outerRadius - margin).coerceAtLeast(0.dp)

    /**
     * Computes a responsive uniform scale factor so the 371 dp Expanded card
     * fits narrow viewports cleanly while keeping 1.0x reference fidelity on >= 395 dp widths.
     */
    fun computeResponsiveScale(viewportWidthDp: Float, horizontalMarginDp: Float = 12f): Float {
        if (viewportWidthDp <= 0f) return 1f
        val available = viewportWidthDp - 2f * horizontalMarginDp
        return min(1f, (available / EXPANDED_WIDTH_DP).coerceAtLeast(0.5f))
    }

    /**
     * Resolves unscaled or uniformly scaled target geometry for a given [IslandPresentationState].
     * Guarantees that the physical camera dead-zone `[-63, +63] * scale` always remains covered
     * by the primary hull.
     */
    fun resolveTargetSpec(
        state: IslandPresentationState,
        config: IslandConfiguration = IslandConfiguration(),
    ): TargetHullSpec {
        val s = config.scale.coerceAtLeast(0.25f)
        return when (state) {
            IslandPresentationState.Idle -> TargetHullSpec(
                pillCenterX = 0f,
                pillWidth = IDLE_WIDTH_DP * s,
                pillHeight = IDLE_HEIGHT_DP * s,
                pillRadius = IDLE_RADIUS_DP * s,
                orbVisible = false,
                orbGap = ORB_TUCKED_GAP_DP * s,
                orbWidth = MINIMAL_ORB_DEFAULT_WIDTH_DP * s,
                orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
            )

            IslandPresentationState.Compact -> TargetHullSpec(
                pillCenterX = 0f,
                pillWidth = COMPACT_WIDTH_DP * s,
                pillHeight = COMPACT_HEIGHT_DP * s,
                pillRadius = COMPACT_RADIUS_DP * s,
                orbVisible = false,
                orbGap = ORB_TUCKED_GAP_DP * s,
                orbWidth = MINIMAL_ORB_DEFAULT_WIDTH_DP * s,
                orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
            )

            is IslandPresentationState.MinimalSplit -> {
                val primaryW = state.primaryWidthDp.coerceIn(
                    MINIMAL_PRIMARY_MIN_WIDTH_DP,
                    MINIMAL_PRIMARY_MAX_WIDTH_DP,
                )
                val orbW = state.orbWidthDp.coerceIn(
                    MINIMAL_ORB_MIN_WIDTH_DP,
                    MINIMAL_ORB_MAX_WIDTH_DP,
                )
                val orbGap = state.orbGapDp.coerceIn(
                    MANUAL_ORB_GAP_MIN_DP,
                    MANUAL_ORB_GAP_MAX_DP,
                )
                // Anchor trailing edge of primary pill at +63 dp (right edge of camera housing)
                // so the leading wing extends symmetrically leftward without uncovering the camera.
                val cameraHalfW = CAMERA_DEAD_ZONE_WIDTH_DP * 0.5f
                val pillRight = cameraHalfW
                val pillCenterX = pillRight - primaryW * 0.5f

                TargetHullSpec(
                    pillCenterX = pillCenterX * s,
                    pillWidth = primaryW * s,
                    pillHeight = MINIMAL_PRIMARY_HEIGHT_DP * s,
                    pillRadius = MINIMAL_PRIMARY_RADIUS_DP * s,
                    orbVisible = true,
                    orbGap = orbGap * s,
                    orbWidth = orbW * s,
                    orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
                )
            }

            is IslandPresentationState.Expanded -> {
                val clampedHeight = state.heightDp.coerceIn(
                    EXPANDED_MIN_HEIGHT_DP,
                    EXPANDED_MAX_HEIGHT_DP,
                )
                TargetHullSpec(
                    pillCenterX = 0f,
                    pillWidth = EXPANDED_WIDTH_DP * s,
                    pillHeight = clampedHeight * s,
                    pillRadius = EXPANDED_OUTER_RADIUS_DP * s,
                    orbVisible = false,
                    orbGap = ORB_TUCKED_GAP_DP * s,
                    orbWidth = MINIMAL_ORB_DEFAULT_WIDTH_DP * s,
                    orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
                )
            }

            is IslandPresentationState.Alert -> when (state.variant) {
                AlertVariant.WideBanner -> TargetHullSpec(
                    pillCenterX = 0f,
                    pillWidth = ALERT_BANNER_WIDTH_DP * s,
                    pillHeight = ALERT_BANNER_HEIGHT_DP * s,
                    pillRadius = ALERT_BANNER_RADIUS_DP * s,
                    orbVisible = false,
                    orbGap = ORB_TUCKED_GAP_DP * s,
                    orbWidth = MINIMAL_ORB_DEFAULT_WIDTH_DP * s,
                    orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
                )

                AlertVariant.SquareCard -> TargetHullSpec(
                    pillCenterX = 0f,
                    pillWidth = ALERT_SQUARE_SIZE_DP * s,
                    pillHeight = ALERT_SQUARE_SIZE_DP * s,
                    pillRadius = ALERT_SQUARE_OUTER_RADIUS_DP * s,
                    orbVisible = false,
                    orbGap = ORB_TUCKED_GAP_DP * s,
                    orbWidth = MINIMAL_ORB_DEFAULT_WIDTH_DP * s,
                    orbHeight = MINIMAL_ORB_HEIGHT_DP * s,
                )
            }
        }
    }
}

enum class AlertVariant {
    WideBanner,
    SquareCard,
}

sealed interface IslandPresentationState {
    data object Idle : IslandPresentationState
    data object Compact : IslandPresentationState

    data class MinimalSplit(
        val primaryWidthDp: Float = IslandMetrics.MINIMAL_PRIMARY_WIDTH_DP,
        val orbWidthDp: Float = IslandMetrics.MINIMAL_ORB_DEFAULT_WIDTH_DP,
        val orbGapDp: Float = IslandMetrics.MINIMAL_ORB_DEFAULT_GAP_DP,
    ) : IslandPresentationState

    data class Expanded(
        val heightDp: Float = IslandMetrics.EXPANDED_DEFAULT_HEIGHT_DP,
    ) : IslandPresentationState

    data class Alert(
        val variant: AlertVariant = AlertVariant.WideBanner,
    ) : IslandPresentationState
}

@Immutable
data class IslandConfiguration(
    val maxConcurrentSlots: Int = IslandMetrics.DEFAULT_MAX_CONCURRENT_SLOTS,
    val scale: Float = 1f,
    val showDarkModeKeyline: Boolean = true,
    val smoothMinRadiusDp: Float = IslandMetrics.SMOOTH_MIN_K_DP,
)

@Immutable
data class RectDp(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width * 0.5f
    val centerY: Float get() = top + height * 0.5f

    companion object {
        fun fromCenterTop(
            centerX: Float,
            top: Float,
            width: Float,
            height: Float,
        ): RectDp = RectDp(
            left = centerX - width * 0.5f,
            top = top,
            width = width,
            height = height,
        )
    }
}

@Immutable
data class TargetHullSpec(
    val pillCenterX: Float,
    val pillWidth: Float,
    val pillHeight: Float,
    val pillRadius: Float,
    val orbVisible: Boolean,
    val orbGap: Float,
    val orbWidth: Float,
    val orbHeight: Float,
)

/**
 * Unblurred bounds and semantic sub-regions for the main Dynamic Island slot,
 * consumed by Layer 2 content composables in Phase 3.
 */
@Immutable
data class MainSlotGeometry(
    val bounds: RectDp,
    val cornerRadiusDp: Float,
    val cameraDeadZone: RectDp,
    val leadingWing: RectDp,
    val trailingWing: RectDp,
    val scale: Float,
)

/**
 * Unblurred bounds for a detached orb slot.
 * Using a `List<OrbGeometry>` keeps the Layer 2 and renderer contract compatible
 * with both 2-slot (Standard) and future 3-slot (iPhone 18 Pro) layouts.
 */
@Immutable
data class OrbGeometry(
    val index: Int,
    val bounds: RectDp,
    val cornerRadiusDp: Float,
    val gapDp: Float,
    val isSevered: Boolean,
    val visibility: Float,
)

/**
 * Synchronized per-frame geometry snapshot driving both Layer 1 (AGSL metaball hull)
 * and Layer 2 (unblurred foreground content containers).
 */
@Immutable
data class IslandHullFrame(
    val mainSlot: MainSlotGeometry,
    val detachedOrbs: List<OrbGeometry>,
    val smoothMinKDp: Float,
    val hullAlpha: Float,
    val contentCrossFade: Float = 1f,
    val isSettled: Boolean,
    val peakVelocityDpPerSec: Float,
    val scale: Float,
)
