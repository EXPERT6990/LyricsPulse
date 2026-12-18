package com.lyricpulse.shared.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class RadialParticle(
    val angleRad: Float,
    val radiusFactor: Float,
    val speed: Float,
    val sizeDp: Float
)

@Composable
fun VisualizerCanvas(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    modifier: Modifier = Modifier
) {
    val particles = remember {
        List(38) { idx ->
            val seed = (idx * 73 + 19) % 100
            RadialParticle(
                angleRad = ((idx.toFloat() / 38f) * 2f * PI.toFloat()),
                radiusFactor = 0.25f + (seed / 100f) * 0.7f,
                speed = 0.12f + (seed % 9) * 0.03f,
                sizeDp = 1.4f + (seed % 4) * 0.65f
            )
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        when (config.style) {
            VisualizerStyle.NCS_RADIAL -> drawNcsRadial(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec,
                particles = particles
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
            VisualizerStyle.BORDER_PULSE -> drawBorderPulse(
                spectrum = spectrum,
                config = config,
                theme = theme
            )
        }
    }
}

private fun DrawScope.drawNcsRadial(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    particles: List<RadialParticle>
) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val minDim = min(size.width, size.height)
    val bassExpansion = 1f + (spectrum.beatPulse * 0.16f)
    val baseRadius = minDim * 0.20f * bassExpansion
    val maxBarLength = minDim * 0.21f
    val glowAlpha = (0.18f + spectrum.beatPulse * 0.35f) * config.glowIntensity.coerceIn(0.2f, 1.4f)

    // Ambient bass halo behind the NCS circle
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                theme.glowColor.copy(alpha = glowAlpha.coerceIn(0f, 0.55f)),
                theme.primaryAccent.copy(alpha = (glowAlpha * 0.45f).coerceIn(0f, 0.3f)),
                Color.Transparent
            ),
            center = center,
            radius = baseRadius * 2.35f
        ),
        center = center,
        radius = baseRadius * 2.35f
    )

    // Orbiting NCS dust particles pushed outward by beatPulse
    particles.forEach { p ->
        val animatedRadius = baseRadius + (p.radiusFactor * maxBarLength * 1.45f) + (spectrum.beatPulse * 24f)
        val angle = p.angleRad + timeSec * p.speed
        val px = center.x + cos(angle) * animatedRadius
        val py = center.y + sin(angle) * animatedRadius
        drawCircle(
            color = theme.glowColor.copy(alpha = (0.22f + spectrum.trebleEnergy * 0.45f).coerceIn(0f, 0.8f)),
            radius = p.sizeDp * density,
            center = Offset(px, py)
        )
    }

    // Symmetrical radial spectrum spokes
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val strokeWidth = ((2f * PI.toFloat() * baseRadius) / (count * 1.85f)).coerceIn(2f, 10f)

    for (i in 0 until count) {
        // Mirror around vertical axis like classic NCS circle
        val mirrorIdx = if (i < count / 2) i * 2 else ((count - 1 - i) * 2).coerceAtLeast(0)
        val magnitude = bands[mirrorIdx.coerceIn(0, bands.lastIndex)]
        val angle = (i.toFloat() / count.toFloat()) * 2f * PI.toFloat() - (PI.toFloat() / 2f)

        val innerLen = magnitude * maxBarLength * 0.28f
        val outerLen = magnitude * maxBarLength

        val cosA = cos(angle)
        val sinA = sin(angle)

        val start = Offset(
            x = center.x + cosA * (baseRadius - innerLen),
            y = center.y + sinA * (baseRadius - innerLen)
        )
        val end = Offset(
            x = center.x + cosA * (baseRadius + outerLen),
            y = center.y + sinA * (baseRadius + outerLen)
        )

        val barColor = if (magnitude > 0.65f) theme.glowColor else theme.primaryAccent
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(theme.secondaryAccent, barColor),
                start = start,
                end = end
            ),
            start = start,
            end = end,
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }

    // Crisp NCS inner ring + outer pulse ring
    drawCircle(
        color = theme.primaryAccent.copy(alpha = 0.85f),
        radius = baseRadius,
        center = center,
        style = Stroke(width = 2.5f * density)
    )
    drawCircle(
        color = theme.glowColor.copy(alpha = (0.35f + spectrum.beatPulse * 0.45f).coerceIn(0f, 0.9f)),
        radius = baseRadius * 0.88f,
        center = center,
        style = Stroke(width = 1.25f * density)
    )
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

    for (i in 0 until count) {
        val x = horizontalPad + i * step + (step - barWidth) / 2f
        val barH = (bands[i] * maxHeight).coerceAtLeast(4f)
        val topY = baselineY - barH

        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(theme.glowColor, theme.primaryAccent, theme.secondaryAccent.copy(alpha = 0.65f)),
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

    val fillBrush = Brush.verticalGradient(
        colors = listOf(
            theme.glowColor.copy(alpha = 0.55f * config.glowIntensity.coerceIn(0.3f, 1.2f)),
            theme.primaryAccent.copy(alpha = 0.28f),
            theme.glowColor.copy(alpha = 0.55f * config.glowIntensity.coerceIn(0.3f, 1.2f))
        )
    )
    drawPath(topPath, brush = fillBrush)
    drawPath(bottomPath, brush = fillBrush)
    drawLine(
        color = theme.lyricActiveColor.copy(alpha = 0.55f),
        start = Offset(0f, midY),
        end = Offset(size.width, midY),
        strokeWidth = 1.5f * density
    )
}

private fun DrawScope.drawBorderPulse(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme
) {
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val glowThickness = (10f + spectrum.beatPulse * 24f) * density * config.glowIntensity.coerceIn(0.4f, 1.5f)
    val strokeAlpha = (0.35f + spectrum.beatPulse * 0.55f).coerceIn(0.15f, 0.95f)

    // Outer glowing edge frame
    drawRect(
        brush = Brush.sweepGradient(
            colors = listOf(
                theme.primaryAccent.copy(alpha = strokeAlpha),
                theme.glowColor.copy(alpha = strokeAlpha),
                theme.secondaryAccent.copy(alpha = strokeAlpha),
                theme.primaryAccent.copy(alpha = strokeAlpha)
            ),
            center = Offset(size.width / 2f, size.height / 2f)
        ),
        style = Stroke(width = glowThickness)
    )

    // Edge equalizer ticks along left and right borders
    val sideBars = (count / 2).coerceAtLeast(8)
    val stepY = size.height / sideBars
    val maxReach = size.width * 0.055f
    for (i in 0 until sideBars) {
        val mag = bands[i.coerceIn(0, bands.lastIndex)]
        val reach = (6f + mag * maxReach)
        val y = i * stepY + stepY / 2f
        drawLine(
            color = theme.glowColor.copy(alpha = 0.8f),
            start = Offset(0f, y),
            end = Offset(reach, y),
            strokeWidth = (stepY * 0.45f).coerceIn(2f, 8f),
            cap = StrokeCap.Round
        )
        drawLine(
            color = theme.glowColor.copy(alpha = 0.8f),
            start = Offset(size.width, y),
            end = Offset(size.width - reach, y),
            strokeWidth = (stepY * 0.45f).coerceIn(2f, 8f),
            cap = StrokeCap.Round
        )
    }
}
