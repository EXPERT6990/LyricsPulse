package com.lyricpulse.shared.ui.background

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import kotlin.math.cos
import kotlin.math.sin

@Composable
actual fun rememberFluidBackgroundController(): FluidBackgroundBrushController {
    return remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createAgslFluidController()
        } else {
            createFallbackFluidController()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createAgslFluidController(): FluidBackgroundBrushController {
    val shader = RuntimeShader(FLUID_SWIRL_SHADER_SOURCE)
    return object : FluidBackgroundBrushController {
        override fun buildBrush(
            size: Size,
            timeSec: Float,
            bassEnergy: Float,
            overallIntensity: Float,
            baseColor: Color,
            primaryColor: Color,
            secondaryColor: Color,
            glowColor: Color
        ): Brush {
            shader.setFloatUniform(
                "iResolution",
                size.width.coerceAtLeast(1f),
                size.height.coerceAtLeast(1f)
            )
            shader.setFloatUniform("iTime", timeSec)
            shader.setFloatUniform("iBass", bassEnergy.coerceIn(0f, 1.5f))
            shader.setFloatUniform("iIntensity", overallIntensity.coerceIn(0f, 1.5f))
            shader.setFloatUniform("iBase", baseColor.red, baseColor.green, baseColor.blue, baseColor.alpha)
            shader.setFloatUniform("iPrimary", primaryColor.red, primaryColor.green, primaryColor.blue, primaryColor.alpha)
            shader.setFloatUniform("iSecondary", secondaryColor.red, secondaryColor.green, secondaryColor.blue, secondaryColor.alpha)
            shader.setFloatUniform("iGlow", glowColor.red, glowColor.green, glowColor.blue, glowColor.alpha)
            return ShaderBrush(shader)
        }
    }
}

private fun createFallbackFluidController(): FluidBackgroundBrushController =
    object : FluidBackgroundBrushController {
        override fun buildBrush(
            size: Size,
            timeSec: Float,
            bassEnergy: Float,
            overallIntensity: Float,
            baseColor: Color,
            primaryColor: Color,
            secondaryColor: Color,
            glowColor: Color
        ): Brush {
            val driftX = (0.5f + 0.30f * sin(timeSec * 0.55f)) * size.width
            val driftY = (0.5f + 0.30f * cos(timeSec * 0.42f)) * size.height
            val glowAlpha = (0.32f + (bassEnergy + overallIntensity) * 0.24f).coerceIn(0.22f, 0.78f)
            return Brush.radialGradient(
                colors = listOf(
                    glowColor.copy(alpha = glowAlpha),
                    primaryColor.copy(alpha = glowAlpha * 0.75f),
                    secondaryColor.copy(alpha = 0.28f),
                    baseColor
                ),
                center = Offset(driftX, driftY),
                radius = (size.maxDimension * 0.85f).coerceAtLeast(120f)
            )
        }
    }
