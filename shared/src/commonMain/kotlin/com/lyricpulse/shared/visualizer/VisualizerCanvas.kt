package com.lyricpulse.shared.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.lyricpulse.shared.model.EdgeVisualizerStyle
import com.lyricpulse.shared.model.FluidSimQuality
import com.lyricpulse.shared.model.FluidVisualPreset
import com.lyricpulse.shared.model.NcsVisualStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pooled reusable Path and FloatArray buffers to avoid per-frame allocations at 60-120 FPS.
 */
private class VisualizerRenderCache {
    val pathA = Path()
    val pathB = Path()
    val pathC = Path()
    val pathD = Path()
    val pathE = Path()

    private var waveCap = 0
    var topWave = FloatArray(45)
    var rightWave = FloatArray(45)
    var bottomWave = FloatArray(45)
    var leftWave = FloatArray(45)

    var lastFluidStepTimeSec: Float = -1f
    var lastInteractionTick: Long = -1L

    fun ensureWaveCapacity(size: Int) {
        if (waveCap >= size) return
        waveCap = size
        topWave = FloatArray(size)
        rightWave = FloatArray(size)
        bottomWave = FloatArray(size)
        leftWave = FloatArray(size)
    }
}

@Composable
fun VisualizerCanvas(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    modifier: Modifier = Modifier,
    fluidSolver: FluidSimulationSolver? = null,
    isPlaying: Boolean = true,
    isAodMode: Boolean = false,
    interactionTick: Long = 0L
) {
    val cache = remember { VisualizerRenderCache() }
    val activeSolver = fluidSolver ?: remember { FluidSimulationSolver() }
    val effectiveFluidQuality = if (isAodMode) FluidSimQuality.ECO else config.fluidConfig.quality
    val fluidSurface = rememberFluidPixelSurface(
        initialWidth = effectiveFluidQuality.gridWidth,
        initialHeight = effectiveFluidQuality.gridHeight
    )

    if (config.style == VisualizerStyle.FLUID_SIMULATION) {
        activeSolver.resizeIfNeeded(effectiveFluidQuality.gridWidth, effectiveFluidQuality.gridHeight)
        fluidSurface.ensureSize(activeSolver.width, activeSolver.height)

        val prevT = cache.lastFluidStepTimeSec
        val dt = if (prevT < 0f) 0.016f else (timeSec - prevT)
        val interacted = interactionTick != cache.lastInteractionTick
        if (prevT < 0f || abs(dt) > 0.0005f || interacted) {
            cache.lastFluidStepTimeSec = timeSec
            cache.lastInteractionTick = interactionTick
            val stepDt = if (dt in 0.002f..0.08f) dt else 0.016f
            activeSolver.step(
                dtSec = stepDt,
                timeSec = timeSec,
                spectrum = spectrum,
                config = config.fluidConfig,
                palette = theme.accentGradientColors,
                strength = config.strength,
                bassReactivity = config.bassReactivity,
                isPlaying = isPlaying || interacted,
                isAodMode = isAodMode
            )
            fluidSurface.uploadArgb(activeSolver.pixels)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        when (config.style) {
            VisualizerStyle.NCS_RADIAL -> when (config.ncsStyle) {
                NcsVisualStyle.PARTICLE_MESH -> drawNcsParticleSphere(
                    spectrum = spectrum,
                    config = config,
                    theme = theme,
                    timeSec = timeSec,
                    cache = cache
                )
                NcsVisualStyle.SINGLE_FLUID_RING -> drawNcsFluidBloomRing(
                    spectrum = spectrum,
                    config = config,
                    theme = theme,
                    timeSec = timeSec,
                    cache = cache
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
                theme = theme,
                cache = cache
            )
            VisualizerStyle.BORDER_PULSE -> drawFluidEdgeBloom(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec,
                cache = cache
            )
            VisualizerStyle.FLUID_SIMULATION -> drawFluidSimulationVisualizer(
                fluidSurface = fluidSurface,
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec,
                isAodMode = isAodMode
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

private fun DrawScope.drawFluidSimulationVisualizer(
    fluidSurface: FluidPixelSurface,
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    isAodMode: Boolean
) {
    val w = size.width.toInt()
    val h = size.height.toInt()
    if (w <= 0 || h <= 0) return

    val fc = config.fluidConfig
    val glowAlpha = (0.76f + spectrum.overallIntensity * 0.22f).coerceIn(0.55f, 1f)
    fluidSurface.drawUpscaled(
        drawScope = this,
        dstWidth = w,
        dstHeight = h,
        alpha = glowAlpha,
        blendMode = BlendMode.Plus
    )

    // Subtle emitter flare accents for Glowing Tendrils preset
    if (fc.preset == FluidVisualPreset.GLOWING_TENDRILS && !isAodMode) {
        val palette = theme.accentGradientColors
        val count = 5
        val energy = (spectrum.overallIntensity * 0.65f + spectrum.beatPulse * 0.55f).coerceIn(0.1f, 1.5f)
        val phaseBase = timeSec * (0.65f + energy * 0.45f)
        val minDim = min(size.width, size.height)
        for (i in 0 until count) {
            val p = phaseBase * (0.8f + i * 0.14f) + i * (2f * PI.toFloat() / count)
            val cx = (0.5f + 0.34f * cos(p * 1.1f + sin(p * 0.5f))) * size.width
            val cy = (0.5f + 0.34f * sin(p * 0.9f - cos(p * 0.6f))) * size.height
            val rad = minDim * (0.032f + spectrum.bands[(i * spectrum.bands.size / count).coerceIn(0, spectrum.bands.lastIndex)] * 0.042f)
            val col = palette[i % palette.size]
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        col.copy(alpha = 0.55f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = rad
                ),
                center = Offset(cx, cy),
                radius = rad,
                blendMode = BlendMode.Plus
            )
        }
    }

    // Chromatic rounded-square prism bokeh overlay
    if ((fc.preset == FluidVisualPreset.PRISM_BOKEH || fc.prismBokehOverlay) && !isAodMode) {
        val bokehCount = 24
        val minDim = min(size.width, size.height)
        val energy = (spectrum.midEnergy * 0.55f + spectrum.trebleEnergy * 0.65f + spectrum.beatPulse * 0.40f)
            .coerceIn(0.12f, 1.6f)
        val bands = spectrum.bands
        for (i in 0 until bokehCount) {
            val norm = i.toFloat() / bokehCount
            val bMag = bands[(norm * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
            if (bMag < 0.10f && energy < 0.25f) continue

            val orbit = timeSec * (0.35f + (i % 4) * 0.14f) + i * 1.37f
            val rx = 0.5f + 0.40f * cos(orbit + sin(orbit * 0.6f))
            val ry = 0.5f + 0.42f * sin(orbit * 0.85f - cos(orbit * 0.45f))
            val x = rx * size.width
            val y = ry * size.height
            val cellSize = minDim * (0.018f + (i % 3) * 0.008f + bMag * 0.018f)
            val hue = ((timeSec * 48f + i * 27f) % 360f + 360f) % 360f
            val col = Color.hsv(hue, 0.92f, 1f)
            val alpha = (0.18f + bMag * 0.48f + energy * 0.16f).coerceIn(0.08f, 0.72f)
            val corner = CornerRadius(cellSize * 0.26f, cellSize * 0.26f)
            val shift = 2.2f * density

            drawRoundRect(
                color = Color(0xFFFF3366).copy(alpha = alpha * 0.45f),
                topLeft = Offset(x - cellSize * 0.5f - shift, y - cellSize * 0.5f),
                size = Size(cellSize, cellSize),
                cornerRadius = corner,
                style = Stroke(width = 1.6f * density),
                blendMode = BlendMode.Plus
            )
            drawRoundRect(
                color = col.copy(alpha = alpha),
                topLeft = Offset(x - cellSize * 0.5f + shift * 0.5f, y - cellSize * 0.5f),
                size = Size(cellSize, cellSize),
                cornerRadius = corner,
                style = Stroke(width = 2.0f * density),
                blendMode = BlendMode.Plus
            )
        }
    }
}

private fun DrawScope.drawNcsParticleSphere(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    cache: VisualizerRenderCache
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

    val outerPath = cache.pathA.apply { rewind() }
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

private fun DrawScope.drawNcsFluidBloomRing(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    cache: VisualizerRenderCache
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

    fun fillCurlRingPath(
        path: Path,
        radiusMul: Float,
        phaseOffset: Float,
        curlSpeed: Float,
        turbulence: Float
    ): Path {
        path.rewind()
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

    val fluidStreamOuter = fillCurlRingPath(cache.pathA, radiusMul = 1.04f, phaseOffset = 0.0f, curlSpeed = 1.85f, turbulence = 0.085f)
    val fluidStreamMid = fillCurlRingPath(cache.pathB, radiusMul = 1.00f, phaseOffset = 2.1f, curlSpeed = -2.25f, turbulence = 0.068f)
    val fluidCoreRim = fillCurlRingPath(cache.pathC, radiusMul = 0.97f, phaseOffset = 4.2f, curlSpeed = 2.65f, turbulence = 0.036f)

    drawPath(
        path = fluidStreamOuter,
        brush = primaryBrush,
        alpha = (0.20f + energyDrive * 0.18f).coerceIn(0.14f, 0.45f),
        style = Stroke(width = 24f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    drawPath(
        path = fluidStreamMid,
        brush = secondaryBrush,
        alpha = (0.36f + energyDrive * 0.24f).coerceIn(0.24f, 0.72f),
        style = Stroke(width = 11f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    drawPath(
        path = fluidStreamOuter,
        brush = primaryBrush,
        alpha = (0.48f + energyDrive * 0.28f).coerceIn(0.32f, 0.85f),
        style = Stroke(width = 5.5f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )

    val wispCount = 5
    val wispPath = cache.pathD
    for (w in 0 until wispCount) {
        val baseAngle = (w.toFloat() / wispCount) * 2f * PI.toFloat() + timeSec * (0.65f + (w % 2) * 0.35f)
        val arcSpan = 0.65f + 0.35f * energyDrive
        wispPath.rewind()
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
    theme: VisualizerTheme,
    cache: VisualizerRenderCache
) {
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val midY = size.height / 2f
    val maxAmp = size.height * 0.32f
    val stepX = size.width / (count - 1).coerceAtLeast(1)

    val topPath = cache.pathA.apply {
        rewind()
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

    val bottomPath = cache.pathB.apply {
        rewind()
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
    timeSec: Float,
    cache: VisualizerRenderCache
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    val ec = config.edgeConfig
    val bands = spectrum.bands
    val count = bands.size.coerceAtLeast(16)
    val glowScale = config.glowIntensity.coerceIn(0.35f, 1.8f)
    val thicknessScale = ec.borderThickness.coerceIn(0.45f, 2.5f)
    val reactivityGain = ec.reactivityGain.coerceIn(0.45f, 3.0f)
    val centerDistortion = ec.centerDistortionStrength.coerceIn(0f, 2.0f)
    val pixelGranularity = ec.pixelSize.coerceIn(0f, 1.0f)
    val isAdaptive = config.reactivityMode == VisualizerReactivityMode.ADAPTIVE_INTENSITY

    val rawDrive = when (config.reactivityMode) {
        VisualizerReactivityMode.ADAPTIVE_INTENSITY ->
            (spectrum.beatPulse.pow(0.70f) * 0.62f + spectrum.overallIntensity * 0.48f + spectrum.bassEnergy * 0.28f)
        VisualizerReactivityMode.FREQUENCY ->
            (spectrum.bassEnergy * 0.52f + spectrum.midEnergy * 0.42f + spectrum.trebleEnergy * 0.25f)
        VisualizerReactivityMode.HYBRID ->
            (spectrum.overallIntensity * 0.50f + spectrum.beatPulse.pow(0.75f) * 0.52f + spectrum.midEnergy * 0.24f)
    }
    val intensityDrive = (rawDrive * reactivityGain * config.strength.coerceIn(0.4f, 2.2f)).coerceIn(0.02f, 2.2f)

    val minDim = min(w, h)
    val center = Offset(w / 2f, h / 2f)
    val baseThickness = ((5.5f * density) + (intensityDrive * 10f * density)) * thicknessScale
    val waveReach = minDim * (0.026f + intensityDrive * 0.058f) * thicknessScale * glowScale.coerceAtMost(1.35f)
    val bloomDepth = (baseThickness + waveReach * 1.25f + 20f * density * glowScale)
        .coerceAtMost(minDim * 0.30f)

    val palette = VisualizerThemes.resolveEdgePalette(
        theme = theme,
        colorMode = ec.colorMode,
        customColorArgb = ec.customColorArgb,
        timeSec = timeSec,
        colorSpeed = ec.colorSpeed
    )
    val sweepBrush = Brush.sweepGradient(
        colors = palette,
        center = center
    )

    fun edgeOffsetAt(t: Float, phaseShift: Float, useCos: Boolean): Float {
        val quantT = if (ec.style == EdgeVisualizerStyle.PIXEL_DISTORTION) {
            val cols = (36 - (pixelGranularity * 20f).toInt()).coerceIn(14, 36)
            ((t * cols).toInt().toFloat() / cols).coerceIn(0f, 1f)
        } else {
            t
        }
        val mag = bands[(quantT * (count - 1)).toInt().coerceIn(0, count - 1)]
        val bandFactor = if (isAdaptive) {
            (0.36f + 0.64f * spectrum.overallIntensity + mag * 0.58f)
        } else {
            (0.18f + mag * 1.20f)
        }

        val waveShape = when (ec.style) {
            EdgeVisualizerStyle.FLUID_CURTAIN -> {
                val osc = if (useCos) {
                    0.5f + 0.5f * cos(quantT * 9.5f + timeSec * 2.8f + phaseShift)
                } else {
                    0.5f + 0.5f * sin(quantT * 9.5f + timeSec * 3.1f + phaseShift)
                }
                val secondary = 0.5f + 0.5f * sin(quantT * 17f - timeSec * 2.0f + phaseShift * 1.7f)
                osc * 0.65f + secondary * 0.35f
            }
            EdgeVisualizerStyle.PIXEL_DISTORTION -> {
                val pulseOsc = 0.55f + 0.45f * sin(quantT * 14f + timeSec * 4.2f + phaseShift)
                (0.45f + mag * 0.75f) * pulseOsc
            }
            EdgeVisualizerStyle.PLASMA_SPIKES -> {
                val spike = abs(sin(quantT * 22f + timeSec * 5.2f + phaseShift)).pow(1.4f)
                val surge = 0.5f + 0.5f * cos(quantT * 11f - timeSec * 3.4f + phaseShift)
                spike * 0.70f + surge * 0.30f
            }
        }
        val taper = sin(t * PI.toFloat()).pow(0.28f)
        return (baseThickness + taper * waveShape * bandFactor * waveReach).coerceAtMost(minDim * 0.32f)
    }

    val steps = if (ec.style == EdgeVisualizerStyle.PIXEL_DISTORTION) 36 else 44
    cache.ensureWaveCapacity(steps + 1)
    val topWave = cache.topWave
    val rightWave = cache.rightWave
    val bottomWave = cache.bottomWave
    val leftWave = cache.leftWave
    for (i in 0..steps) {
        val t = i.toFloat() / steps
        topWave[i] = edgeOffsetAt(t, 0f, false)
        rightWave[i] = edgeOffsetAt(t, 1.4f, true)
        bottomWave[i] = edgeOffsetAt(t, 2.8f, false)
        leftWave[i] = edgeOffsetAt(t, 4.1f, true)
    }

    val bloomAlpha = (0.28f + intensityDrive * 0.24f).coerceIn(0.22f, 0.64f)
    val bloomColor = palette.first()
    val bloomMid = palette[palette.size / 2]

    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(bloomColor.copy(alpha = bloomAlpha), bloomMid.copy(alpha = bloomAlpha * 0.35f), Color.Transparent),
            startY = 0f,
            endY = bloomDepth
        ),
        topLeft = Offset.Zero,
        size = Size(w, bloomDepth)
    )
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, bloomMid.copy(alpha = bloomAlpha * 0.35f), bloomColor.copy(alpha = bloomAlpha)),
            startY = h - bloomDepth,
            endY = h
        ),
        topLeft = Offset(0f, h - bloomDepth),
        size = Size(w, bloomDepth)
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(bloomMid.copy(alpha = bloomAlpha), bloomColor.copy(alpha = bloomAlpha * 0.35f), Color.Transparent),
            startX = 0f,
            endX = bloomDepth
        ),
        topLeft = Offset.Zero,
        size = Size(bloomDepth, h)
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, bloomColor.copy(alpha = bloomAlpha * 0.35f), bloomMid.copy(alpha = bloomAlpha)),
            startX = w - bloomDepth,
            endX = w
        ),
        topLeft = Offset(w - bloomDepth, 0f),
        size = Size(bloomDepth, h)
    )

    val fillAlpha = (0.72f + intensityDrive * 0.16f).coerceIn(0.65f, 0.94f)
    if (ec.style == EdgeVisualizerStyle.PIXEL_DISTORTION) {
        val segW = w / steps
        val segH = h / steps
        val gap = (1.5f + pixelGranularity * 2.5f) * density
        for (i in 0 until steps) {
            val t = i.toFloat() / steps
            val c = palette[(t * (palette.size - 1)).toInt().coerceIn(0, palette.lastIndex)]
            val cellColor = c.copy(alpha = fillAlpha)
            drawRect(cellColor, topLeft = Offset(i * segW + gap * 0.5f, 0f), size = Size((segW - gap).coerceAtLeast(2f), topWave[i]))
            drawRect(cellColor, topLeft = Offset(i * segW + gap * 0.5f, h - bottomWave[i]), size = Size((segW - gap).coerceAtLeast(2f), bottomWave[i]))
            drawRect(cellColor, topLeft = Offset(0f, i * segH + gap * 0.5f), size = Size(leftWave[i], (segH - gap).coerceAtLeast(2f)))
            drawRect(cellColor, topLeft = Offset(w - rightWave[i], i * segH + gap * 0.5f), size = Size(rightWave[i], (segH - gap).coerceAtLeast(2f)))
        }
    } else {
        val topPoly = cache.pathA.apply {
            rewind()
            moveTo(0f, 0f)
            lineTo(w, 0f)
            for (i in steps downTo 0) lineTo((i.toFloat() / steps) * w, topWave[i])
            close()
        }
        val rightPoly = cache.pathB.apply {
            rewind()
            moveTo(w, 0f)
            lineTo(w, h)
            for (i in steps downTo 0) lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
            close()
        }
        val bottomPoly = cache.pathC.apply {
            rewind()
            moveTo(w, h)
            lineTo(0f, h)
            for (i in 0..steps) lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
            close()
        }
        val leftPoly = cache.pathD.apply {
            rewind()
            moveTo(0f, h)
            lineTo(0f, 0f)
            for (i in 0..steps) lineTo(leftWave[i], (i.toFloat() / steps) * h)
            close()
        }
        drawPath(topPoly, brush = sweepBrush, alpha = fillAlpha)
        drawPath(rightPoly, brush = sweepBrush, alpha = fillAlpha)
        drawPath(bottomPoly, brush = sweepBrush, alpha = fillAlpha)
        drawPath(leftPoly, brush = sweepBrush, alpha = fillAlpha)
    }

    val crestPath = cache.pathE.apply {
        rewind()
        for (i in 0..steps) {
            val x = (i.toFloat() / steps) * w
            val y = topWave[i]
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        for (i in 0..steps) lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
        for (i in steps downTo 0) lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
        for (i in steps downTo 0) lineTo(leftWave[i], (i.toFloat() / steps) * h)
        close()
    }
    drawPath(
        path = crestPath,
        brush = sweepBrush,
        alpha = (0.36f + intensityDrive * 0.24f).coerceIn(0.28f, 0.78f),
        style = Stroke(width = 10f * density * glowScale, join = StrokeJoin.Round),
        blendMode = BlendMode.Plus
    )
    drawPath(
        path = crestPath,
        color = Color.White.copy(alpha = (0.48f + intensityDrive * 0.28f).coerceIn(0.42f, 0.88f)),
        style = Stroke(width = 2.0f * density, join = StrokeJoin.Round)
    )

    if (centerDistortion > 0.02f) {
        val blockBaseSize = (3.0f + pixelGranularity * 6.5f) * density
        val maxPullDist = minDim * (0.045f + intensityDrive * 0.095f) * centerDistortion
        val stride = 2

        fun drawInwardPixelDistortion(edgePoint: Offset, bandIdx: Int, seed: Float) {
            val mag = bands[bandIdx]
            val localEnergy = (mag * 0.68f + intensityDrive * 0.42f).coerceIn(0f, 1.8f)
            if (localEnergy < 0.14f) return

            val toCenter = center - edgePoint
            val dist = hypot(toCenter.x, toCenter.y).coerceAtLeast(1f)
            val ux = toCenter.x / dist
            val uy = toCenter.y / dist

            val color = palette[(bandIdx * palette.size / count).coerceIn(0, palette.lastIndex)]
            val streakLen = (maxPullDist * localEnergy).coerceAtMost(dist * 0.42f)

            val rgbShift = (2.5f + centerDistortion * 4.5f) * density
            val shards = 3
            for (s in 1..shards) {
                val frac = s.toFloat() / shards.toFloat()
                val jitter = (0.65f + 0.35f * sin(timeSec * 6.5f + seed + s * 1.9f))
                val travel = streakLen * frac * jitter
                val px = edgePoint.x + ux * travel
                val py = edgePoint.y + uy * travel
                val sz = (blockBaseSize * (1.15f - frac * 0.48f)).coerceAtLeast(2f)
                val alpha = ((1f - frac * 0.58f) * (0.28f + localEnergy * 0.38f)).coerceIn(0.08f, 0.78f)

                if (s <= 2 && centerDistortion > 0.35f) {
                    drawRect(
                        color = Color(0xFFFF2A6D).copy(alpha = alpha * 0.55f),
                        topLeft = Offset(px - rgbShift * ux - sz * 0.5f, py - rgbShift * uy - sz * 0.5f),
                        size = Size(sz, sz),
                        blendMode = BlendMode.Plus
                    )
                    drawRect(
                        color = Color(0xFF00F0FF).copy(alpha = alpha * 0.55f),
                        topLeft = Offset(px + rgbShift * ux - sz * 0.5f, py + rgbShift * uy - sz * 0.5f),
                        size = Size(sz, sz),
                        blendMode = BlendMode.Plus
                    )
                }

                drawRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(px - sz * 0.5f, py - sz * 0.5f),
                    size = Size(sz, sz),
                    blendMode = BlendMode.Plus
                )
            }
        }

        for (i in 0..steps step stride) {
            val t = i.toFloat() / steps
            val bIdx = (t * (count - 1)).toInt().coerceIn(0, count - 1)
            drawInwardPixelDistortion(Offset(t * w, topWave[i]), bIdx, i * 0.7f)
            drawInwardPixelDistortion(Offset(w - rightWave[i], t * h), (count - 1 - bIdx), i * 1.1f + 2f)
            drawInwardPixelDistortion(Offset(t * w, h - bottomWave[i]), bIdx, i * 1.5f + 4f)
            drawInwardPixelDistortion(Offset(leftWave[i], t * h), (count - 1 - bIdx), i * 1.9f + 6f)
        }
    }
}
