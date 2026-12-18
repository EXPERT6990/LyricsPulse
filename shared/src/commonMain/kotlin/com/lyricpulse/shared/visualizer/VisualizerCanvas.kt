package com.lyricpulse.shared.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.lyricpulse.shared.model.NcsVisualStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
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
            VisualizerStyle.NCS_RADIAL -> when (config.ncsStyle) {
                NcsVisualStyle.PARTICLE_MESH -> drawNcsParticleSphere(
                    spectrum = spectrum,
                    config = config,
                    theme = theme,
                    timeSec = timeSec
                )
                NcsVisualStyle.SINGLE_FLUID_RING -> drawNcsFluidBloomRing(
                    spectrum = spectrum,
                    config = config,
                    theme = theme,
                    timeSec = timeSec
                )
            }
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

private data class NcsReactivityParams(
    val intensityGrowth: Float,
    val bandDeformScale: Float,
    val dotDeformScale: Float
)

private fun computeNcsReactivity(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig
): NcsReactivityParams {
    val bassBoost = config.bassReactivity.coerceIn(0.5f, 2.2f)
    return when (config.reactivityMode) {
        VisualizerReactivityMode.ADAPTIVE_INTENSITY -> NcsReactivityParams(
            intensityGrowth = (1f + ((spectrum.overallIntensity * 0.24f + spectrum.beatPulse * 0.30f) * bassBoost * 0.85f))
                .coerceIn(0.96f, 1.52f),
            bandDeformScale = 0.09f,
            dotDeformScale = 0.12f
        )
        VisualizerReactivityMode.FREQUENCY -> NcsReactivityParams(
            intensityGrowth = 1f + (spectrum.beatPulse * 0.07f),
            bandDeformScale = 0.25f,
            dotDeformScale = 0.28f
        )
        VisualizerReactivityMode.HYBRID -> NcsReactivityParams(
            intensityGrowth = (1f + ((spectrum.overallIntensity * 0.16f + spectrum.beatPulse * 0.20f) * bassBoost * 0.72f))
                .coerceIn(0.96f, 1.38f),
            bandDeformScale = 0.17f,
            dotDeformScale = 0.21f
        )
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
    val reactivity = computeNcsReactivity(spectrum, config)

    val baseRadius = minDim * 0.24f * scale * reactivity.intensityGrowth
    val glowAlpha = (0.22f + spectrum.overallIntensity * 0.24f + spectrum.beatPulse * 0.26f) *
        config.glowIntensity.coerceIn(0.2f, 1.5f)
    val palette = theme.accentGradientColors

    // Soft outer bloom halo
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                palette.first().copy(alpha = (glowAlpha * 0.36f).coerceIn(0f, 0.48f)),
                palette[palette.size / 2].copy(alpha = (glowAlpha * 0.20f).coerceIn(0f, 0.30f)),
                Color.Transparent
            ),
            center = center,
            radius = baseRadius * 1.92f
        ),
        center = center,
        radius = baseRadius * 1.92f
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
        val adaptiveRipple = sin(angle * 3f + timeSec * 2.1f) * 0.032f * (0.35f + spectrum.overallIntensity)
        val r = baseRadius * (1f + mag * reactivity.bandDeformScale + adaptiveRipple)
        val x = center.x + cos(angle) * r
        val y = center.y + sin(angle) * r
        if (i == 0) outerPath.moveTo(x, y) else outerPath.lineTo(x, y)
    }
    outerPath.close()

    val sweepBrush = Brush.sweepGradient(colors = palette, center = center)
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.24f * config.glowIntensity.coerceIn(0.2f, 1.4f),
        style = Stroke(width = 14f * density, join = StrokeJoin.Round)
    )
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.46f * config.glowIntensity.coerceIn(0.2f, 1.4f),
        style = Stroke(width = 6f * density, join = StrokeJoin.Round)
    )
    drawPath(
        path = outerPath,
        brush = sweepBrush,
        alpha = 0.96f,
        style = Stroke(width = 2.4f * density, join = StrokeJoin.Round)
    )

    // Concentric 3D dotted particle-mesh curves inside the sphere
    val layers = 14
    val dotsPerLayer = 68
    for (layer in 1..layers) {
        val depthRatio = layer.toFloat() / layers.toFloat()
        val layerRadius = baseRadius * (0.95f - depthRatio * 0.68f)
        val energyLift = if (config.reactivityMode == VisualizerReactivityMode.ADAPTIVE_INTENSITY) {
            spectrum.overallIntensity * 0.54f
        } else {
            spectrum.bassEnergy * 0.52f
        }
        val layerAlpha = ((1f - depthRatio * 0.68f) * (0.32f + energyLift)).coerceIn(0.08f, 0.92f)
        val phaseShift = timeSec * (0.55f + depthRatio * 0.35f) + layer * 0.28f

        for (d in 0 until dotsPerLayer) {
            val t = d.toFloat() / dotsPerLayer.toFloat()
            val angle = t * 2f * PI.toFloat() + phaseShift * 0.18f
            val mirrorT = if (t <= 0.5f) t * 2f else (1f - t) * 2f
            val bIdx = (mirrorT * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
            val mag = bands[bIdx]

            val adaptiveHarmonic = sin(angle * 3f - phaseShift) * (0.12f + mag * reactivity.dotDeformScale + spectrum.overallIntensity * 0.08f) +
                cos(angle * 5f + phaseShift * 0.7f) * (0.06f + spectrum.trebleEnergy * 0.12f)
            val dotRadius = (layerRadius * (1f - adaptiveHarmonic * depthRatio)).coerceAtMost(baseRadius * 0.96f)

            val px = center.x + cos(angle) * dotRadius
            val py = center.y + sin(angle) * dotRadius
            val colorIdx = ((t * (palette.size - 1)).toInt()).coerceIn(0, palette.lastIndex)
            val dotSize = (1.1f + (1f - depthRatio) * 1.15f + (mag * 0.65f + spectrum.overallIntensity * 0.45f)) * density

            drawCircle(
                color = palette[colorIdx].copy(alpha = layerAlpha),
                radius = dotSize,
                center = Offset(px, py)
            )
        }
    }
}

/**
 * Single fluid-ring NCS visualizer inspired by swirling luminous fluid dye/plasma ribbons.
 * Keeps the interior clean & unobstructed so inside-circle lyrics stay sharp and legible.
 */
private fun DrawScope.drawNcsFluidBloomRing(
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
    val reactivity = computeNcsReactivity(spectrum, config)
    val baseRadius = minDim * 0.24f * scale * reactivity.intensityGrowth
    val glowScale = config.glowIntensity.coerceIn(0.25f, 1.6f)
    val energyDrive = (spectrum.overallIntensity * 0.60f + spectrum.beatPulse * 0.50f).coerceIn(0.08f, 1.3f)
    val palette = theme.accentGradientColors
    val reversedPalette = palette.reversed()

    // Subtle dark scrim inside the ring so lyrics inside the circle pop cleanly against busy artwork
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFF04060B).copy(alpha = 0.28f),
                Color(0xFF04060B).copy(alpha = 0.14f),
                Color.Transparent
            ),
            center = center,
            radius = baseRadius * 0.92f
        ),
        center = center,
        radius = baseRadius * 0.92f
    )

    // Wide atmospheric perimeter bloom (ring aura outside the lyric core)
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to Color.Transparent,
            0.55f to Color.Transparent,
            0.72f to palette.first().copy(alpha = (0.18f + energyDrive * 0.22f).coerceIn(0f, 0.42f)),
            0.86f to palette[palette.size / 2].copy(alpha = (0.12f + energyDrive * 0.16f).coerceIn(0f, 0.30f)),
            1.0f to Color.Transparent,
            center = center,
            radius = baseRadius * 1.48f
        ),
        center = center,
        radius = baseRadius * 1.48f
    )

    val bands = spectrum.bands
    val bandCount = bands.size.coerceAtLeast(16)
    val ringPoints = 108

    fun buildCurlRingPath(
        radiusMul: Float,
        phaseOffset: Float,
        curlSpeed: Float,
        turbulence: Float
    ): Path {
        val path = Path()
        for (i in 0..ringPoints) {
            val t = i.toFloat() / ringPoints.toFloat()
            val angle = t * 2f * PI.toFloat() - (PI.toFloat() / 2f)
            val mirrorT = if (t <= 0.5f) t * 2f else (1f - t) * 2f
            val bIdx = (mirrorT * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
            val mag = bands[bIdx]

            val curl1 = sin(angle * 3f + timeSec * curlSpeed + phaseOffset)
            val curl2 = cos(angle * 5f - timeSec * (curlSpeed * 1.25f) + phaseOffset * 0.7f)
            val curl3 = sin(angle * 8f + timeSec * (curlSpeed * 1.7f) - phaseOffset)
            val swirl = (curl1 * 0.52f + curl2 * 0.32f + curl3 * 0.16f) * turbulence * (0.45f + energyDrive)

            // Push deformation outward from 0.96R so it never collapses onto the lyrics
            val radialDisp = (mag * reactivity.bandDeformScale * 0.85f) + swirl
            val r = baseRadius * (radiusMul + radialDisp.coerceAtLeast(-0.04f))
            val x = center.x + cos(angle) * r
            val y = center.y + sin(angle) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    val primaryBrush = Brush.sweepGradient(colors = palette, center = center)
    val secondaryBrush = Brush.sweepGradient(colors = reversedPalette, center = center)

    val fluidStreamOuter = buildCurlRingPath(radiusMul = 1.04f, phaseOffset = 0.0f, curlSpeed = 1.85f, turbulence = 0.085f)
    val fluidStreamMid = buildCurlRingPath(radiusMul = 1.00f, phaseOffset = 2.1f, curlSpeed = -2.25f, turbulence = 0.068f)
    val fluidCoreRim = buildCurlRingPath(radiusMul = 0.97f, phaseOffset = 4.2f, curlSpeed = 2.65f, turbulence = 0.036f)

    // Layer 1: Wide outer fluid dye bloom
    drawPath(
        path = fluidStreamOuter,
        brush = primaryBrush,
        alpha = (0.20f + energyDrive * 0.18f).coerceIn(0.14f, 0.45f),
        style = Stroke(width = 24f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    // Layer 2: Swirling counter-rotating secondary plasma ribbon
    drawPath(
        path = fluidStreamMid,
        brush = secondaryBrush,
        alpha = (0.36f + energyDrive * 0.24f).coerceIn(0.24f, 0.72f),
        style = Stroke(width = 11f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    // Layer 3: High-luminance primary fluid stream
    drawPath(
        path = fluidStreamOuter,
        brush = primaryBrush,
        alpha = (0.48f + energyDrive * 0.28f).coerceIn(0.32f, 0.85f),
        style = Stroke(width = 5.5f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    // Layer 4: Orbiting glowing fluid tendrils / comets hugging the outer circle border
    val wispCount = 5
    for (w in 0 until wispCount) {
        val baseAngle = (w.toFloat() / wispCount) * 2f * PI.toFloat() + timeSec * (0.65f + (w % 2) * 0.35f)
        val arcSpan = 0.65f + 0.35f * energyDrive
        val wispPath = Path()
        val segments = 14
        val wispColor = palette[w % palette.size]
        var headOffset = center

        for (s in 0..segments) {
            val frac = s.toFloat() / segments.toFloat()
            val a = baseAngle - (1f - frac) * arcSpan
            val eddy = sin(frac * PI.toFloat() * 2f + timeSec * 3f + w) * 0.045f * (0.5f + energyDrive)
            val r = baseRadius * (1.03f + frac * 0.05f + eddy)
            val px = center.x + cos(a) * r
            val py = center.y + sin(a) * r
            if (s == 0) wispPath.moveTo(px, py) else wispPath.lineTo(px, py)
            if (s == segments) headOffset = Offset(px, py)
        }

        drawPath(
            path = wispPath,
            color = wispColor.copy(alpha = (0.34f + energyDrive * 0.32f).coerceIn(0.2f, 0.75f)),
            style = Stroke(width = 6.5f * density * glowScale, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Plus
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = (0.70f + energyDrive * 0.25f).coerceIn(0.4f, 0.95f)),
                    wispColor.copy(alpha = 0.45f),
                    Color.Transparent
                ),
                center = headOffset,
                radius = 10f * density * glowScale
            ),
            center = headOffset,
            radius = 10f * density * glowScale,
            blendMode = BlendMode.Plus
        )
    }

    // Layer 5: Crisp white-hot liquid rim framing the lyrics cleanly
    drawPath(
        path = fluidCoreRim,
        brush = Brush.sweepGradient(
            colors = palette.map { color ->
                Color(
                    red = (color.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                    green = (color.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                    blue = (color.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                    alpha = 0.95f
                )
            },
            center = center
        ),
        alpha = 0.92f,
        style = Stroke(width = 2.2f * density, join = StrokeJoin.Round)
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
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val glowScale = config.glowIntensity.coerceIn(0.35f, 1.6f)
    val isAdaptive = config.reactivityMode == VisualizerReactivityMode.ADAPTIVE_INTENSITY

    val intensityDrive = when (config.reactivityMode) {
        VisualizerReactivityMode.ADAPTIVE_INTENSITY -> (spectrum.overallIntensity * 0.65f + spectrum.beatPulse * 0.55f).coerceIn(0f, 1.25f)
        VisualizerReactivityMode.FREQUENCY -> (spectrum.bassEnergy * 0.45f + spectrum.midEnergy * 0.35f).coerceIn(0f, 1.1f)
        VisualizerReactivityMode.HYBRID -> (spectrum.overallIntensity * 0.48f + spectrum.beatPulse * 0.45f).coerceIn(0f, 1.2f)
    }

    val minDim = min(w, h)
    val baseThickness = (6.5f * density) + (intensityDrive * 9f * density)
    val waveReach = minDim * (0.028f + intensityDrive * 0.056f) * glowScale
    val bloomDepth = (baseThickness + waveReach * 1.15f + 18f * density * glowScale)
        .coerceAtMost(minDim * 0.24f)

    val palette = theme.accentGradientColors
    val sweepBrush = Brush.sweepGradient(
        colors = palette,
        center = Offset(w / 2f, h / 2f)
    )

    fun edgeOffsetAt(t: Float, phaseShift: Float, useCos: Boolean): Float {
        val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
        val bandFactor = if (isAdaptive) {
            (0.42f + 0.58f * spectrum.overallIntensity + mag * 0.38f)
        } else {
            (0.22f + mag * 0.95f)
        }
        val osc = if (useCos) {
            0.5f + 0.5f * cos(t * 9.5f + timeSec * 2.5f + phaseShift)
        } else {
            0.5f + 0.5f * sin(t * 9.5f + timeSec * 2.9f + phaseShift)
        }
        val secondary = 0.5f + 0.5f * sin(t * 17f - timeSec * 1.8f + phaseShift * 1.7f)
        val wave = osc * 0.68f + secondary * 0.32f
        val taper = sin(t * PI.toFloat()).pow(0.35f)
        return baseThickness + taper * wave * bandFactor * waveReach
    }

    val steps = 40
    val topWave = FloatArray(steps + 1) { i -> edgeOffsetAt(i.toFloat() / steps, 0f, false) }
    val rightWave = FloatArray(steps + 1) { i -> edgeOffsetAt(i.toFloat() / steps, 1.4f, true) }
    val bottomWave = FloatArray(steps + 1) { i -> edgeOffsetAt(i.toFloat() / steps, 2.8f, false) }
    val leftWave = FloatArray(steps + 1) { i -> edgeOffsetAt(i.toFloat() / steps, 4.1f, true) }

    // 1. Soft inward-fading bloom curtains anchored flush on all 4 physical borders
    val bloomAlpha = (0.30f + intensityDrive * 0.24f).coerceIn(0.24f, 0.58f)
    val bloomColor = palette.first()
    val bloomMid = palette[palette.size / 2]

    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(bloomColor.copy(alpha = bloomAlpha), bloomMid.copy(alpha = bloomAlpha * 0.32f), Color.Transparent),
            startY = 0f,
            endY = bloomDepth
        ),
        topLeft = Offset.Zero,
        size = Size(w, bloomDepth)
    )
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, bloomMid.copy(alpha = bloomAlpha * 0.32f), bloomColor.copy(alpha = bloomAlpha)),
            startY = h - bloomDepth,
            endY = h
        ),
        topLeft = Offset(0f, h - bloomDepth),
        size = Size(w, bloomDepth)
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(bloomMid.copy(alpha = bloomAlpha), bloomColor.copy(alpha = bloomAlpha * 0.32f), Color.Transparent),
            startX = 0f,
            endX = bloomDepth
        ),
        topLeft = Offset.Zero,
        size = Size(bloomDepth, h)
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, bloomColor.copy(alpha = bloomAlpha * 0.32f), bloomMid.copy(alpha = bloomAlpha)),
            startX = w - bloomDepth,
            endX = w
        ),
        topLeft = Offset(w - bloomDepth, 0f),
        size = Size(bloomDepth, h)
    )

    // 2. Four explicit filled fluid polygons anchored flush along y=0, x=w, y=h, x=0 (zero gap, no EvenOdd inversion)
    val topPoly = Path().apply {
        moveTo(0f, 0f)
        lineTo(w, 0f)
        for (i in steps downTo 0) {
            lineTo((i.toFloat() / steps) * w, topWave[i])
        }
        close()
    }
    val rightPoly = Path().apply {
        moveTo(w, 0f)
        lineTo(w, h)
        for (i in steps downTo 0) {
            lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
        }
        close()
    }
    val bottomPoly = Path().apply {
        moveTo(w, h)
        lineTo(0f, h)
        for (i in 0..steps) {
            lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
        }
        close()
    }
    val leftPoly = Path().apply {
        moveTo(0f, h)
        lineTo(0f, 0f)
        for (i in 0..steps) {
            lineTo(leftWave[i], (i.toFloat() / steps) * h)
        }
        close()
    }

    val fillAlpha = (0.72f + intensityDrive * 0.22f).coerceIn(0.65f, 0.94f)
    drawPath(topPoly, brush = sweepBrush, alpha = fillAlpha)
    drawPath(rightPoly, brush = sweepBrush, alpha = fillAlpha)
    drawPath(bottomPoly, brush = sweepBrush, alpha = fillAlpha)
    drawPath(leftPoly, brush = sweepBrush, alpha = fillAlpha)

    // 3. Continuous inner fluid crest strokes with luminous bloom
    val crestPath = Path().apply {
        for (i in 0..steps) {
            val x = (i.toFloat() / steps) * w
            val y = topWave[i]
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        for (i in 0..steps) {
            lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
        }
        for (i in steps downTo 0) {
            lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
        }
        for (i in steps downTo 0) {
            lineTo(leftWave[i], (i.toFloat() / steps) * h)
        }
        close()
    }

    drawPath(
        path = crestPath,
        brush = sweepBrush,
        alpha = (0.38f + intensityDrive * 0.26f).coerceIn(0.28f, 0.72f),
        style = Stroke(width = 10f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )
    drawPath(
        path = crestPath,
        color = Color.White.copy(alpha = (0.52f + intensityDrive * 0.28f).coerceIn(0.45f, 0.85f)),
        style = Stroke(width = 2.0f * density, join = StrokeJoin.Round)
    )
}
