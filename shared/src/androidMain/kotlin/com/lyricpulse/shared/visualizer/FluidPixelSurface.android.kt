package com.lyricpulse.shared.visualizer

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

@Composable
actual fun rememberFluidPixelSurface(initialWidth: Int, initialHeight: Int): FluidPixelSurface {
    return remember { AndroidFluidPixelSurface(initialWidth, initialHeight) }
}

private class AndroidFluidPixelSurface(
    initialWidth: Int,
    initialHeight: Int
) : FluidPixelSurface {
    override var width: Int = initialWidth.coerceAtLeast(8)
        private set
    override var height: Int = initialHeight.coerceAtLeast(8)
        private set

    private var bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private var imageBitmap: ImageBitmap = bitmap.asImageBitmap()

    override fun ensureSize(width: Int, height: Int) {
        val w = width.coerceAtLeast(8)
        val h = height.coerceAtLeast(8)
        if (w == this.width && h == this.height) return
        this.width = w
        this.height = h
        bitmap.recycle()
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        imageBitmap = bitmap.asImageBitmap()
    }

    override fun uploadArgb(argb: IntArray) {
        if (argb.size < width * height) return
        bitmap.setPixels(argb, 0, width, 0, 0, width, height)
    }

    override fun drawUpscaled(
        drawScope: DrawScope,
        dstWidth: Int,
        dstHeight: Int,
        alpha: Float,
        blendMode: BlendMode
    ) {
        if (dstWidth <= 0 || dstHeight <= 0) return
        drawScope.drawImage(
            image = imageBitmap,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(width, height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(dstWidth, dstHeight),
            alpha = alpha,
            blendMode = blendMode,
            filterQuality = FilterQuality.High
        )
    }
}
