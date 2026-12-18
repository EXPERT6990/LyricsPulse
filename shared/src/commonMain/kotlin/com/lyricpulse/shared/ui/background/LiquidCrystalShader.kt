package com.lyricpulse.shared.ui.background

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

interface LiquidCrystalBrushController {
    fun buildBrush(
        size: Size,
        timeSec: Float,
        bassEnergy: Float,
        baseColor: Color,
        primaryColor: Color,
        secondaryColor: Color
    ): Brush
}

@Composable
expect fun rememberLiquidCrystalController(): LiquidCrystalBrushController

internal val LIQUID_CRYSTAL_SHADER_SOURCE = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iBass;
    uniform half4 iBase;
    uniform half4 iPrimary;
    uniform half4 iSecondary;

    half4 main(float2 fragCoord) {
        vec2 uv = fragCoord / max(iResolution, vec2(1.0));
        float t = iTime * 0.45;
        float wave1 = sin(uv.x * 3.1 + t + cos(uv.y * 2.4 - t * 0.7));
        float wave2 = cos(uv.y * 3.7 - t * 0.8 + sin(uv.x * 2.1 + t * 0.5));
        float flow = clamp(0.5 + 0.28 * wave1 + 0.22 * wave2, 0.0, 1.0);
        float shimmer = smoothstep(0.55, 0.98, flow) * (0.28 + iBass * 0.42);

        half3 mixed = mix(iBase.rgb, iSecondary.rgb, half(flow * 0.42));
        mixed = mix(mixed, iPrimary.rgb, half(shimmer));
        return half4(mixed, 1.0);
    }
""".trimIndent()
