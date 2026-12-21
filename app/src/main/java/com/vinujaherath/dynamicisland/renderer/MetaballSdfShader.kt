package com.vinujaherath.dynamicisland.renderer

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * AGSL GPU Fragment Shader evaluating continuous-curvature superellipse SDFs paired with
 * Inigo Quilez's strictly local Cubic Polynomial Smooth Minimum (`smin`).
 *
 * Key engineering notes:
 * - Android AGSL `RuntimeShader` does not support screen-space derivatives (`fwidth`/`dFdx`).
 *   Instead, exact analytical SDF gradients `∇d = (gx, gy)` are propagated through both the
 *   superellipse box and `sminCubicGrad`, and distance is normalized by `max(|∇d|, 0.12)` so
 *   pinched liquid necks maintain the same crisp 1 px anti-aliased edge as outer capsule rims.
 * - Outputs premultiplied RGBA so `#000000` fill + `rgba(255,255,255,0.12)` Dark Mode hairline
 *   keyline composite cleanly with zero edge fringing.
 */
internal const val METABALL_HULL_AGSL: String = """
    uniform float2 uPillCenter;
    uniform float2 uPillHalf;
    uniform float uPillRadius;
    uniform float2 uOrbCenter;
    uniform float2 uOrbHalf;
    uniform float uOrbRadius;
    uniform float uOrbActive;
    uniform float uOrbAlpha;
    uniform float uSmoothMinK;
    uniform float uHullAlpha;
    uniform float uKeylineAlpha;
    uniform float uStrokePx;

    float3 sdSquircleBoxGrad(float2 p, float2 b, float r) {
        float minB = min(b.x, b.y);
        float rClamped = clamp(r, 0.0, minB);
        float2 s = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);

        if (rClamped <= 0.01) {
            float2 q = abs(p) - b;
            if (q.x > 0.0 && q.y > 0.0) {
                float len = length(q);
                return float3(len, s * (q / len));
            } else if (q.x > q.y) {
                return float3(q.x, s.x, 0.0);
            } else {
                return float3(q.y, 0.0, s.y);
            }
        }

        float ratio = minB / rClamped;
        float blend = clamp((ratio - 1.0) / 0.528665, 0.0, 1.0);
        float n = 2.0 + 0.5 * blend;
        float rEff = min(rClamped * (1.0 + 0.2039 * blend), minB);

        float2 q = abs(p) - (b - float2(rEff));
        if (q.x > 0.0001 && q.y > 0.0001) {
            float m = max(q.x, q.y);
            float2 u = q / m;
            float sum = pow(u.x, n) + pow(u.y, n);
            float lp = m * pow(sum, 1.0 / n);
            float d = lp - rEff;
            float expM1 = n - 1.0;
            float gx = pow(max(q.x / lp, 0.000001), expM1) * s.x;
            float gy = pow(max(q.y / lp, 0.000001), expM1) * s.y;
            return float3(d, gx, gy);
        } else if (q.x > q.y) {
            return float3(q.x - rEff, s.x, 0.0);
        } else {
            return float3(q.y - rEff, 0.0, s.y);
        }
    }

    float3 sminCubicGrad(float3 a, float3 b, float k) {
        if (k <= 0.0001) {
            return (a.x <= b.x) ? a : b;
        }
        float h = max(k - abs(a.x - b.x), 0.0) / k;
        float d = min(a.x, b.x) - (1.0 / 6.0) * k * h * h * h;
        float w = 0.5 * h * h;
        float2 g = (a.x <= b.x)
            ? mix(a.yz, b.yz, w)
            : mix(b.yz, a.yz, w);
        return float3(d, g);
    }

    half4 shadeContour(float3 sdf, float alphaScale) {
        float gradLen = max(length(sdf.yz), 0.12);
        float dPx = sdf.x / gradLen;
        float edgeCov = 1.0 - smoothstep(-0.55, 0.55, dPx);
        float outAlpha = edgeCov * alphaScale;
        if (outAlpha <= 0.0005) {
            return half4(0.0);
        }
        float innerRim = smoothstep(-uStrokePx - 0.75, -uStrokePx + 0.25, dPx);
        float keyline = uKeylineAlpha * innerRim;
        return half4(half3(keyline * outAlpha), half(outAlpha));
    }

    half4 main(float2 fragCoord) {
        float3 pill = sdSquircleBoxGrad(fragCoord - uPillCenter, uPillHalf, uPillRadius);

        if (uOrbActive > 0.5) {
            float3 orb = sdSquircleBoxGrad(fragCoord - uOrbCenter, uOrbHalf, uOrbRadius);
            if (uSmoothMinK > 0.01) {
                float3 merged = sminCubicGrad(pill, orb, uSmoothMinK);
                return shadeContour(merged, uHullAlpha);
            } else if (uOrbAlpha < 0.999) {
                // Reduced Motion cross-fade: composite crisp un-merged pill over fading orb
                half4 orbCol = shadeContour(orb, uHullAlpha * uOrbAlpha);
                half4 pillCol = shadeContour(pill, uHullAlpha);
                return pillCol + orbCol * (1.0 - pillCol.a);
            } else {
                float3 sharpUnion = (pill.x <= orb.x) ? pill : orb;
                return shadeContour(sharpUnion, uHullAlpha);
            }
        }

        return shadeContour(pill, uHullAlpha);
    }
"""

/**
 * Reusable GPU shader holder avoiding per-frame shader compilation and Paint allocations.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class AgslMetaballRenderer {
    private val shader = RuntimeShader(METABALL_HULL_AGSL)
    val paint: Paint = Paint().apply {
        isAntiAlias = false
        shader = this@AgslMetaballRenderer.shader
    }

    fun updateUniforms(
        pillCenterX: Float,
        pillCenterY: Float,
        pillHalfW: Float,
        pillHalfH: Float,
        pillRadius: Float,
        orbActive: Boolean,
        orbCenterX: Float,
        orbCenterY: Float,
        orbHalfW: Float,
        orbHalfH: Float,
        orbRadius: Float,
        orbAlpha: Float,
        smoothMinKPx: Float,
        hullAlpha: Float,
        keylineAlpha: Float,
        strokePx: Float,
    ) {
        shader.setFloatUniform("uPillCenter", pillCenterX, pillCenterY)
        shader.setFloatUniform("uPillHalf", pillHalfW, pillHalfH)
        shader.setFloatUniform("uPillRadius", pillRadius)
        shader.setFloatUniform("uOrbCenter", orbCenterX, orbCenterY)
        shader.setFloatUniform("uOrbHalf", orbHalfW, orbHalfH)
        shader.setFloatUniform("uOrbRadius", orbRadius)
        shader.setFloatUniform("uOrbActive", if (orbActive) 1f else 0f)
        shader.setFloatUniform("uOrbAlpha", orbAlpha)
        shader.setFloatUniform("uSmoothMinK", smoothMinKPx)
        shader.setFloatUniform("uHullAlpha", hullAlpha)
        shader.setFloatUniform("uKeylineAlpha", keylineAlpha)
        shader.setFloatUniform("uStrokePx", strokePx)
        paint.shader = shader
    }
}
