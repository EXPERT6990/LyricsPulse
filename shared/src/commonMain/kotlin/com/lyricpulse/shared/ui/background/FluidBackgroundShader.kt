package com.lyricpulse.shared.ui.background

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

interface FluidBackgroundBrushController {
    fun buildBrush(
        size: Size,
        timeSec: Float,
        bassEnergy: Float,
        overallIntensity: Float,
        baseColor: Color,
        primaryColor: Color,
        secondaryColor: Color,
        glowColor: Color
    ): Brush
}

@Composable
expect fun rememberFluidBackgroundController(): FluidBackgroundBrushController

/**
 * Compact 3-pass domain-warped curl-vortex shader compatible with both Android AGSL and Desktop SkSL.
 * Designed for minimal ALU cycles while producing billowing luminous ink folds & soft bloom.
 */
internal val FLUID_SWIRL_SHADER_SOURCE = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iBass;
    uniform float iIntensity;
    uniform half4 iBase;
    uniform half4 iPrimary;
    uniform half4 iSecondary;
    uniform half4 iGlow;

    half4 main(float2 fragCoord) {
        vec2 uv = (fragCoord - 0.5 * iResolution) / max(min(iResolution.x, iResolution.y), 1.0);
        float t = iTime * 0.34;
        float drive = clamp(iBass * 0.65 + iIntensity * 0.55, 0.0, 1.4);

        // Domain-warped fluid velocity folds (unrolled 3-step curl cascade)
        vec2 p = uv * 2.15;
        vec2 w1 = vec2(
            sin(p.y * 2.3 + t + drive * 0.8),
            cos(p.x * 2.1 - t * 0.85)
        );
        p += w1 * (0.42 + drive * 0.16);

        vec2 w2 = vec2(
            sin(p.y * 3.4 - t * 1.15 + w1.x),
            cos(p.x * 3.1 + t * 0.95 - w1.y)
        );
        p += w2 * (0.34 + drive * 0.14);

        float swirl = sin(p.x * 2.8 + cos(p.y * 2.6 - t * 1.1)) * 0.5 + 0.5;
        float ridge = 1.0 - abs(sin(p.x * 3.6 - p.y * 2.9 + t * 0.9));
        float plume = smoothstep(0.18, 0.92, swirl);
        float highlight = pow(clamp(ridge, 0.0, 1.0), 3.0) * (0.40 + drive * 0.52);

        half3 col = mix(iBase.rgb * half(0.45), iSecondary.rgb, half(plume * 0.68));
        col = mix(col, iPrimary.rgb, half(smoothstep(0.42, 0.96, swirl * 0.72 + ridge * 0.35)));
        col += iGlow.rgb * half(highlight * 0.78);

        // Gentle radial vignette so lyrics remain crisp
        float vignette = smoothstep(1.35, 0.18, length(uv));
        col *= half(0.42 + 0.68 * vignette);
        return half4(clamp(col, 0.0, 1.0), 1.0);
    }
""".trimIndent()
