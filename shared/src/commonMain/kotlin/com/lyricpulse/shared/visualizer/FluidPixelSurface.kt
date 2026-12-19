package com.lyricpulse.shared.visualizer

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Hardware-accelerated, zero-per-frame-allocation pixel surface for uploading low-res
 * Navier-Stokes fluid grids and upscaling them smoothly on the GPU via bilinear filtering.
 */
interface FluidPixelSurface {
    val width: Int
    val height: Int

    fun ensureSize(width: Int, height: Int)
    fun uploadArgb(argb: IntArray)
    fun drawUpscaled(
        drawScope: DrawScope,
        dstWidth: Int,
        dstHeight: Int,
        alpha: Float = 1f,
        blendMode: BlendMode = BlendMode.Plus
    )
}

@Composable
expect fun rememberFluidPixelSurface(initialWidth: Int, initialHeight: Int): FluidPixelSurface
