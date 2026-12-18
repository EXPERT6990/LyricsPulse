package com.lyricpulse.shared.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun VisualizerCanvas(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        when (config.style) {
            VisualizerStyle.NCS_RADIAL -> drawNcsParticleSphere(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec
            )
            VisualizerStyle.SPECTRUM_BARS -> drawSpectrumBars(
                spectrum = spectrum,
                config = config,
                theme = theme
            )
            VisualizerStyle.DUAL_MIRROR_WAVE -> drawDualMirrorWave(
                spectrum = spectrum,
                config = config,
                theme = theme
            )
            VisualizerStyle.BORDER_PULSE -> drawFluidEdgeBloom(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec
            )
        }
    }
}

private fun DrawScope.drawNcsParticleSphere(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float
) {
    val center = Offset(
        x = size.width * config.centerX.coerceIn(0.1f, 0.9f),
        y = size.height * config.centerY.coerceIn(0.1f, 0.9f)
    )
    val minDim = min(size.width, size.height)
    val scale = config.scale.coerceIn(0.45f, 1.9f)
    val bassExpansion = 1f + (spectrum.beatPulse * 0.12f)
    val baseRadius = minDim * 0.24f * scale * bassExpansion
    val glowAlpha = (0.22f + spectrum.beatPulse * 0.36f) * config.glowIntensity.coerceIn(0.2f, 1.5f)
    val palette = theme.accentGradientColors

    // Soft outer bloom halo
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                palette.first().copy(alpha = (glowAlpha * 0.36f).coerceIn(0f, 0.45f)),
                palette[palette.size / 2].copy(alpha = (glowAlpha * 0.20f).coerceIn(0f, 0.28f)),
                Color.Transparent
            ),
            center = center,
            radius = baseRadius * 1.9f
        ),
        center = center,
        radius = baseRadius * 1.9f
    )

    val bands = spectrum.bands
    val bandCount = bands.size.coerceAtLeast(16)
    val ringPoints = 96

    // Outer continuous deformed waveform ring (bloom passes + crisp rim)
    val outerPath = Path()
    for (i in 0..ringPoints) {
        val t = i.toFloat() / ringPoints.toFloat()
        val angle = t * 2f * PI.toFloat() - (PI.toFloat() / 2f)
        val mirrorT = if (t <= 0.5f) t * 2f else (1f - t) * 2f
        val bandIdx = (mirrorT * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
        val mag = bands[bandIdx]
        val waveRip = sin(angle * 4f + timeSec * 2.1f) * 0.03f * (0.3f + spectrum.midEnergy)
        val r = baseRadius * (1f + mag * 0.16f + waveRip)
        val x = center.x + cos(angle) * r
        val y = center.y + sin(angle) * r
        if (i == 0) outerPath.moveTo(x, y) else outerPath.lineTo(x, y)
    }
    outerPath.close()

    val sweepBrush = Brush.sweepGradient(colors = palette, center = center)
    // Outer soft bloom
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.22f * config.glowIntensity.coerceIn(0.2f, 1.4f),
        style = Stroke(width = 14f * density, join = StrokeJoin.Round)
    )
    // Mid bloom
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.45f * config.glowIntensity.coerceIn(0.2f, 1.4f),
        style = Stroke(width = 6f * density, join = StrokeJoin.Round)
    )
    // Crisp NCS luminous rim
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.96f,
        style = Stroke(width = 2.4f * density, join = StrokeJoin.Round)
    )

    // Concentric 3D dotted particle-mesh curves inside the sphere (matching NCS reference)
    val layers = 14
    val dotsPerLayer = 68
    for (layer in 1..layers) {
        val depthRatio = layer.toFloat() / layers.toFloat() // 0..1 inward
        val layerRadius = baseRadius * (0.95f - depthRatio * 0.68f)
        val layerAlpha = ((1f - depthRatio * 0.68f) * (0.32f + spectrum.bassEnergy * 0.52f))
            .coerceIn(0.08f, 0.92f)
        val phaseShift = timeSec * (0.55f + depthRatio * 0.35f) + layer * 0.28f

        for (d in 0 until dotsPerLayer) {
            val t = d.toFloat() / dotsPerLayer.toFloat()
            val angle = t * 2f * PI.toFloat() + phaseShift * 0.18f
            val mirrorT = if (t <= 0.5f) t * 2f else (1f - t) * 2f
            val bIdx = (mirrorT * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
            val mag = bands[bIdx]

            // 3D spherical bulge & ripple inward
            val harmonic = sin(angle * 3f - phaseShift) * (0.14f + mag * 0.24f) +
                cos(angle * 5f + phaseShift * 0.7f) * (0.07f + spectrum.trebleEnergy * 0.14f)
            val dotRadius = (layerRadius * (1f - harmonic * depthRatio)).coerceAtMost(baseRadius * 0.96f)

            val px = center.x + cos(angle) * dotRadius
            val py = center.y + sin(angle) * dotRadius
            val colorIdx = ((t * (palette.size - 1)).toInt()).coerceIn(0, palette.lastIndex)
            val dotSize = (1.1f + (1f - depthRatio) * 1.15f + mag * 0.8f) * density

            drawCircle(
                color = palette[colorIdx].copy(alpha = layerAlpha),
                radius = dotSize,
                center = Offset(px, py)
            )
        }
    }
}

private fun DrawScope.drawSpectrumBars(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme
) {
    val bands = spectrum.bands
    val peaks = spectrum.peaks
    val count = bands.size.coerceAtLeast(16)
    val horizontalPad = size.width * 0.06f
    val usableWidth = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
    val step = usableWidth / count
    val barWidth = (step * 0.66f).coerceAtLeast(2f)
    val baselineY = size.height * 0.88f
    val maxHeight = size.height * 0.56f
    val palette = theme.accentGradientColors

    for (i in 0 until count) {
        val x = horizontalPad + i * step + (step - barWidth) / 2f
        val barH = (bands[i] * maxHeight).coerceAtLeast(4f)
        val topY = baselineY - barH
        val cIdx = ((i.toFloat() / count) * (palette.size - 1)).toInt().coerceIn(0, palette.lastIndex)
        val accent = palette[cIdx]

        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(theme.glowColor, accent, theme.secondaryAccent.copy(alpha = 0.65f)),
                startY = topY,
                endY = baselineY
            ),
            topLeft = Offset(x, topY),
            size = Size(barWidth, barH),
            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        )

        val peakY = (baselineY - peaks[i] * maxHeight).coerceAtMost(topY - 3f)
        drawRoundRect(
            color = theme.lyricActiveColor.copy(alpha = 0.85f * config.glowIntensity.coerceIn(0.3f, 1f)),
            topLeft = Offset(x, peakY),
            size = Size(barWidth, 2.5f * density),
            cornerRadius = CornerRadius(2f, 2f)
        )
    }
}

private fun DrawScope.drawDualMirrorWave(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme
) {
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val midY = size.height / 2f
    val maxAmp = size.height * 0.32f
    val stepX = size.width / (count - 1).coerceAtLeast(1)

    val topPath = Path().apply {
        moveTo(0f, midY)
        for (i in 0 until count) {
            val x = i * stepX
            val y = midY - bands[i] * maxAmp
            if (i == 0) lineTo(x, y) else {
                val prevX = (i - 1) * stepX
                val prevY = midY - bands[i - 1] * maxAmp
                val ctrlX = (prevX + x) / 2f
                cubicTo(ctrlX, prevY, ctrlX, y, x, y)
            }
        }
        lineTo(size.width, midY)
        close()
    }

    val bottomPath = Path().apply {
        moveTo(0f, midY)
        for (i in 0 until count) {
            val x = i * stepX
            val y = midY + bands[i] * maxAmp
            if (i == 0) lineTo(x, y) else {
                val prevX = (i - 1) * stepX
                val prevY = midY + bands[i - 1] * maxAmp
                val ctrlX = (prevX + x) / 2f
                cubicTo(ctrlX, prevY, ctrlX, y, x, y)
            }
        }
        lineTo(size.width, midY)
        close()
    }

    val fillBrush = Brush.horizontalGradient(colors = theme.accentGradientColors)
    drawPath(topPath, brush = fillBrush, alpha = 0.45f * config.glowIntensity.coerceIn(0.3f, 1.2f))
    drawPath(bottomPath, brush = fillBrush, alpha = 0.45f * config.glowIntensity.coerceIn(0.3f, 1.2f))
    drawLine(
        color = theme.lyricActiveColor.copy(alpha = 0.55f),
        start = Offset(0f, midY),
        end = Offset(size.width, midY),
        strokeWidth = 1.5f * density
    )
}

private fun DrawScope.drawFluidEdgeBloom(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float
) {
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val glowScale = config.glowIntensity.coerceIn(0.35f, 1.6f)
    val maxWaveReach = min(size.width, size.height) * (0.045f + spectrum.beatPulse * 0.055f) * glowScale
    val sweepBrush = Brush.sweepGradient(
        colors = theme.accentGradientColors,
        center = Offset(size.width / 2f, size.height / 2f)
    )

    val steps = 48
    val fluidBorder = Path().apply {
        // Top edge (left -> right)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
            val ripple = (0.5f + 0.5f * sin(t * 10f + timeSec * 2.8f)) * mag
            val x = t * size.width
            val y = ripple * maxWaveReach
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        // Right edge (top -> bottom)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
            val ripple = (0.5f + 0.5f * cos(t * 10f - timeSec * 2.5f)) * mag
            val x = size.width - ripple * maxWaveReach
            val y = t * size.height
            lineTo(x, y)
        }
        // Bottom edge (right -> left)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
            val ripple = (0.5f + 0.5f * sin(t * 10f + timeSec * 3.1f)) * mag
            val x = (1f - t) * size.width
            val y = size.height - ripple * maxWaveReach
            lineTo(x, y)
        }
        // Left edge (bottom -> top)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
            val ripple = (0.5f + 0.5f * cos(t * 10f + timeSec * 2.2f)) * mag
            val x = ripple * maxWaveReach
            val y = (1f - t) * size.height
            lineTo(x, y)
        }
        close()
    }

    // Layered outer bloom -> mid bloom -> sharp fluid crest
    drawPath(
        path = fluidBorder,
        brush = sweepBrush,
        alpha = (0.16f + spectrum.beatPulse * 0.22f).coerceIn(0f, 0.55f),
        style = Stroke(width = 28f * density * glowScale, join = StrokeJoin.Round)
    )
    drawPath(
        path = fluidBorder,
        brush = sweepBrush,
        alpha = (0.32f + spectrum.beatPulse * 0.28f).coerceIn(0f, 0.75f),
        style = Stroke(width = 12f * density * glowScale, join = StrokeJoin.Round)
    )
    drawPath(
        path = fluidBorder,
        brush = sweepBrush,
        alpha = 0.88f,
        style = Stroke(width = 3f * density, join = StrokeJoin.Round)
    )
}
