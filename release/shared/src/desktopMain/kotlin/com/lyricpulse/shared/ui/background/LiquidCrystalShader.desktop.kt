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
        val builder = RuntimeShaderBuilder(effect)
        val baseArr = FloatArray(4)
        val primaryArr = FloatArray(4)
        val secondaryArr = FloatArray(4)

        object : LiquidCrystalBrushController {
            override fun buildBrush(
                size: Size,
                timeSec: Float,
                bassEnergy: Float,
                baseColor: Color,
                primaryColor: Color,
                secondaryColor: Color
            ): Brush {
                baseArr[0] = baseColor.red; baseArr[1] = baseColor.green; baseArr[2] = baseColor.blue; baseArr[3] = baseColor.alpha
                primaryArr[0] = primaryColor.red; primaryArr[1] = primaryColor.green; primaryArr[2] = primaryColor.blue; primaryArr[3] = primaryColor.alpha
                secondaryArr[0] = secondaryColor.red; secondaryArr[1] = secondaryColor.green; secondaryArr[2] = secondaryColor.blue; secondaryArr[3] = secondaryColor.alpha

                builder.uniform("iResolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                builder.uniform("iTime", timeSec)
                builder.uniform("iBass", bassEnergy.coerceIn(0f, 1f))
                builder.uniform("iBase", baseArr)
                builder.uniform("iPrimary", primaryArr)
                builder.uniform("iSecondary", secondaryArr)
                return ShaderBrush(builder.makeShader())
            }
        }
    }
}
