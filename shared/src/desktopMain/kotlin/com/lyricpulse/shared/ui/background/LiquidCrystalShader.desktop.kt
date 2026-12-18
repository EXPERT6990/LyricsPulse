package com.lyricpulse.shared.ui.background

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

@Composable
actual fun rememberLiquidCrystalController(): LiquidCrystalBrushController {
    return remember {
        val effect = RuntimeEffect.makeForShader(LIQUID_CRYSTAL_SHADER_SOURCE)
        object : LiquidCrystalBrushController {
            override fun buildBrush(
                size: Size,
                timeSec: Float,
                bassEnergy: Float,
                baseColor: Color,
                primaryColor: Color,
                secondaryColor: Color
            ): Brush {
                val shader = RuntimeShaderBuilder(effect).apply {
                    uniform("iResolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                    uniform("iTime", timeSec)
                    uniform("iBass", bassEnergy.coerceIn(0f, 1f))
                    uniform("iBase", floatArrayOf(baseColor.red, baseColor.green, baseColor.blue, baseColor.alpha))
                    uniform("iPrimary", floatArrayOf(primaryColor.red, primaryColor.green, primaryColor.blue, primaryColor.alpha))
                    uniform("iSecondary", floatArrayOf(secondaryColor.red, secondaryColor.green, secondaryColor.blue, secondaryColor.alpha))
                }.makeShader()
                return ShaderBrush(shader)
            }
        }
    }
}
