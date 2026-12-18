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
actual fun rememberLiquidCrystalController(): LiquidCrystalBrushController {
    return remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createAgslController()
        } else {
            createFallbackGradientController()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createAgslController(): LiquidCrystalBrushController {
    val shader = RuntimeShader(LIQUID_CRYSTAL_SHADER_SOURCE)
    return object : LiquidCrystalBrushController {
        override fun buildBrush(
            size: Size,
            timeSec: Float,
            bassEnergy: Float,
            baseColor: Color,
            primaryColor: Color,
            secondaryColor: Color
        ): Brush {
            shader.setFloatUniform(
                "iResolution",
                size.width.coerceAtLeast(1f),
                size.height.coerceAtLeast(1f)
            )
            shader.setFloatUniform("iTime", timeSec)
            shader.setFloatUniform("iBass", bassEnergy.coerceIn(0f, 1f))
            shader.setFloatUniform("iBase", baseColor.red, baseColor.green, baseColor.blue, baseColor.alpha)
            shader.setFloatUniform("iPrimary", primaryColor.red, primaryColor.green, primaryColor.blue, primaryColor.alpha)
            shader.setFloatUniform("iSecondary", secondaryColor.red, secondaryColor.green, secondaryColor.blue, secondaryColor.alpha)
            return ShaderBrush(shader)
        }
    }
}

private fun createFallbackGradientController(): LiquidCrystalBrushController =
    object : LiquidCrystalBrushController {
        override fun buildBrush(
            size: Size,
            timeSec: Float,
            bassEnergy: Float,
            baseColor: Color,
            primaryColor: Color,
            secondaryColor: Color
        ): Brush {
            val driftX = (0.5f + 0.35f * sin(timeSec * 0.6f)) * size.width
            val driftY = (0.5f + 0.35f * cos(timeSec * 0.45f)) * size.height
            return Brush.radialGradient(
                colors = listOf(
                    primaryColor.copy(alpha = (0.28f + bassEnergy * 0.32f).coerceIn(0.15f, 0.7f)),
                    secondaryColor.copy(alpha = 0.24f),
                    baseColor
                ),
                center = Offset(driftX, driftY),
                radius = (size.maxDimension * 0.9f).coerceAtLeast(100f)
            )
        }
    }
