# iPhone Dynamic Island for Android

A production-grade replica of Apple’s Dynamic Island built natively for Android with **Kotlin**, **Jetpack Compose**, a real-time **2nd-order RK4 spring physics engine**, and a **GPU AGSL (`RuntimeShader`) Signed Distance Field (SDF) liquid metaball renderer**.

---

## Architecture Overview

The codebase is organized into four cleanly decoupled subsystems mirroring the architecture of iOS’s SystemAperture + ActivityKit pipeline:

```text
app/src/main/java/com/vinujaherath/dynamicisland/
├── geometry/        # Phase 1: Spatial origin (0, 0), HIG presets, UIKit 3-segment continuous corners
├── physics/         # Phase 1: WWDC23 (duration, bounce) RK4 spring ODE solver & 0 Hz-idle motion engine
├── renderer/        # Phase 1: Dual-layer AGSL cubic-smin SDF liquid hull + 1:1 unblurred slot container
├── engine/          # Phase 2: 4 KB payload guard, zero-polling clock, 4-tier priority queue & controller
├── views/           # Phase 3: 4-region sensor-hugging layout, OLED domain cards, Tier 1 alerts & privacy dots
├── gestures/        # Phase 4: >=44 dp hit envelopes, Haptic Touch, velocity-injected drags & conflict arbiter
├── simulator/       # Phase 4: Interactive host viewport, Notification Shade, pass-through canvas & 3-tab dock
├── debug/           # Phase 2/3 sample activities & Engine inspector controls
└── ui/theme/        # Material 3 Light & OLED-contrast Dark theme
```

---

## Engineering Highlights

### Phase 1 — Geometry, Spring Physics & Dual-Layer Liquid Metaball Hull
- **Exact Top-Center Reference Geometry (`IslandMetrics`):** Anchored at `(0, 0)` over the `126 × 37 dp` camera dead-zone with responsive uniform scaling across `Idle` (`126 × 37`), `Compact` (`230 × 37` = `52 + 126 + 52`), `MinimalSplit` (`178 × 37` + `37 × 37` trailing orb at `8–10 dp` gap), `Expanded` (`371 × 84–160`, `R = 44`), and `Alert` (`260 × 44` banner & `180 × 180` square).
- **Continuous Curvature (`ContinuousRoundedRect`):** Implements UIKit’s 3-segment continuous cubic Bézier corner profile ($\kappa = 0$ at straight-edge joins), smoothly blending to capsule endcaps, paired with `concentricRadius(outerRadius, margin) = max(0, outerRadius - margin)`.
- **Interruptible 2nd-Order Spring ODE (`SpringSolver`):** Parameterized by Apple’s WWDC23 perceptual duration ($T$) and bounce ($b \in [-1, 1]$) with `Smooth` (`0.50s, 0.00`), `Snappy` (`0.50s, 0.15`), and `Bouncy` (`0.45s, 0.28`). Integrated via sub-stepped RK4 (`<= 1/240s`), preserving instantaneous position and velocity on mid-flight target changes, supporting velocity injection, `reducedMotion` fallbacks, and automatic 0 Hz settling when $|x - x_0| < 0.01$ and $|v| < 0.01$.
- **Dual-Layer AGSL SDF Renderer (`MetaballSdfShader`, `MetaballHull`):**
  - **Layer 1 (Liquid Hull):** Android 13+ (API 33+) AGSL `RuntimeShader` evaluating superellipse SDFs combined with Inigo Quilez’s strictly local **Cubic Polynomial Smooth Minimum (`smin`)** ($k = 24\text{ dp}$, pinching cleanly at $g = k / 3 = 8.0\text{ dp}$). Propagates exact analytical gradients $|\nabla d|$ for razor-sharp 1 px anti-aliasing across pinched liquid necks, with pure `#000000` fill and an optional `1 px` `rgba(255,255,255,0.12)` Dark Mode hairline keyline (plus an analytical 2D contour fallback for API 26–32).
  - **Layer 2 (Crisp Content Slots):** Synchronized Compose `Layout` locked 1:1 to spring-animated bounds so foreground UI is never blurred.

### Phase 2 — Activity Data Architecture, Zero-Polling Clock & 4-Tier Arbitration
- **Strict Guards (`ActivityModels`):** Separates immutable `StaticAttributes` from mutable `ContentState`, enforcing a deterministic UTF-8 **4 KB (`4,096 B`) payload ceiling**, strictly monotonic update timestamps, per-app (`5`) and global (`12`) concurrency caps, 8-hour active TTL + 4-hour post-end linger, immediate `ActivityStyle.Transient` auto-termination, and explicit idempotent `ActivityIntentCommand` actions.
- **Zero-Polling Native Clock (`ZeroPollingClock`):** Epoch-anchored `TimerInterval` math (`MM:SS` / `H:MM:SS`, pause freezing, bounded progress) paired with a Compose host ticker sleeping directly to whole-second boundaries (`0 Hz` when idle or paused) and single-shot earliest-deadline wakeups for local `staleDate` staleness transitions.
- **4-Tier Priority Queue (`ActivityPriorityQueue`):**
  1. **Tier 1:** FIFO transient system hardware/security alerts (`Charging`, `LowBattery`, `AirPodsConnected`, `SilentMode`, `FaceId`) preempting and restoring underlying activities.
  2. **Tier 2:** Active `RealTimeSession`, `ActivityStyle.Transient`, and alerting Live Activity updates claiming expanded attention.
  3. **Tier 3:** Strictly transitive ranking across Category → `effectiveRelevanceScore` (with pluggable `< 60s` countdown urgency boosting) → intra-app FIFO + cross-app recency.
  4. **Tier 4:** Overflow / Lock Screen queue with automatic promotion, foreground app suppression, LIFO reversible dismissal stack, and privacy-dot anti-spoofing (`InsideBridge` when Idle only, `OutsideStatusBar` whenever content occupies the island).

### Phase 3 — Foreground UI Views, 4-Region Sensor-Hugging Layout & Privacy Indicators
- **4-Region Sensor-Hugging Engine (`ExpandedSensorHuggingLayout`):** Custom Compose `Layout` modeled on SwiftUI’s `DynamicIslandExpandedRegion` (`.leading`, `.trailing`, `.center`, `.bottom`) with `belowIfTooWide` collision avoidance against the `126 × 37 dp` camera band, dynamic per-domain heights (`Timer` `108 dp`, `Call` `116 dp`, `Delivery` `136 dp`, `Media` `156 dp`), and strict concentric inner corner radii.
- **OLED-Native Domain Views:** Complete `Compact`, `MinimalOrb`, and interactive `Expanded` views for **Media**, **Timer**, **Delivery** (with stale degradation), and **Phone Call**, plus all five Tier 1 `TransientAlertViews`, `SimulatedStatusBar` with dynamic hull recoil, and *Differentiate Without Color* (`6 × 6 dp` orange rounded square for mic).

### Phase 4 — Gesture Arbitration State Machine & Interactive Playground
- **Ergonomic Hit Envelopes & Independent Slot Targeting (`IslandGestureMath`):** Extends `37 dp` capsules and detached orbs to `>= 44 × 44 dp` with zero overlap so tapping/holding the detached orb targets `slot[1]` independently.
- **Multi-Modal Pointer Recognizer (`IslandGestureController`):** Supports configurable gesture polarity (`Apple Default` vs. `Tap to Expand`), Haptic Touch speed presets (`Fast 250 ms` / `Default 400 ms` / `Slow 600 ms`) with press swell & tactile feedback, inward/outward swipe dismissal, live vertical dragging on Expanded cards with soft rubber-banding and release velocity injection (`VelocityTracker` → RK4 springs), outside-tap & `BackHandler` collapse, top-bezel Notification Shade priority, idle bounce + status-bar Scroll-to-Top, directional minimize momentum (`↙ Left` / `↑ Center` / `↘ Right`), and Full-Screen Video/Game idle pass-through.
- **3-Tab Interactive Playground (`DynamicIslandPlaygroundScreen`):** Unified **Playground**, **Engine**, and **Physics Lab** dock backed by a scrollable host viewport.

---

## Requirements & Setup

- **Android SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26` (AGSL `RuntimeShader` active on Android 13+ / API 33+, analytical 2D SDF fallback on API 26–32)
- **JDK:** Java 17+ (tested on OpenJDK 21)
- **Gradle:** Wrapper included (`Gradle 8.8`, AGP `8.6.1`, Kotlin `2.1.21`, Jetpack Compose BOM `2025.05.01`)

### Build & Verify Locally

```bash
# Run all 47 JVM unit tests across all 4 phases
./gradlew testDebugUnitTest

# Run Android Lint checks
./gradlew lintDebug

# Build installable Debug APK (output: app/build/outputs/apk/debug/app-debug.apk)
./gradlew assembleDebug
```

### Installing on an Android Device

1. Open the repository in **Android Studio** and click **Run**, **or**
2. Download the pre-built `dynamic-island-debug-apk` artifact from the **Actions** tab on GitHub and install `app-debug.apk` on any Android 8.0+ (Android 13+ recommended for hardware AGSL shaders) device.

---

## License

Released under the [MIT License](LICENSE).
