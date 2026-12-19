package com.lyricpulse.shared.visualizer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

@Composable
actual fun rememberFluidPixelSurface(initialWidth: Int, initialHeight: Int): FluidPixelSurface {
    return remember { DesktopFluidPixelSurface(initialWidth, initialHeight) }
}

private class DesktopFluidPixelSurface(
    initialWidth: Int,
    initialHeight: Int
) : FluidPixelSurface {
    override var width: Int = initialWidth.coerceAtLeast(8)
        private set
    override var height: Int = initialHeight.coerceAtLeast(8)
        private set

    private var imageInfo: ImageInfo = ImageInfo.makeN32Premul(width, height)
    private var bgraBytes: ByteArray = ByteArray(width * height * 4)
    private var cachedImage: ImageBitmap? = null

    override fun ensureSize(width: Int, height: Int) {
        val w = width.coerceAtLeast(8)
        val h = height.coerceAtLeast(8)
        if (w == this.width && h == this.height) return
        this.width = w
        this.height = h
        imageInfo = ImageInfo.makeN32Premul(w, h)
        bgraBytes = ByteArray(w * h * 4)
        cachedImage = null
    }

    override fun uploadArgb(argb: IntArray) {
        val count = width * height
        if (argb.size < count) return
        for (i in 0 until count) {
            val c = argb[i]
            val a = (c ushr 24) and 0xFF
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF

            val base = i shl 2
            if (a == 0) {
                bgraBytes[base] = 0
                bgraBytes[base + 1] = 0
                bgraBytes[base + 2] = 0
                bgraBytes[base + 3] = 0
            } else if (a == 255) {
                bgraBytes[base] = b.toByte()
                bgraBytes[base + 1] = g.toByte()
                bgraBytes[base + 2] = r.toByte()
                bgraBytes[base + 3] = 255.toByte()
            } else {
                // Skia N32Premul expects premultiplied little-endian BGRA
                bgraBytes[base] = ((b * a + 127) / 255).toByte()
                bgraBytes[base + 1] = ((g * a + 127) / 255).toByte()
                bgraBytes[base + 2] = ((r * a + 127) / 255).toByte()
                bgraBytes[base + 3] = a.toByte()
            }
        }
        cachedImage = Image.makeRaster(imageInfo, bgraBytes, width * 4).toComposeImageBitmap()
    }

    override fun drawUpscaled(
        drawScope: DrawScope,
        dstWidth: Int,
        dstHeight: Int,
        alpha: Float,
        blendMode: BlendMode
    ) {
        val img = cachedImage ?: return
        if (dstWidth <= 0 || dstHeight <= 0) return
        drawScope.drawImage(
            image = img,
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
