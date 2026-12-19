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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.lyricpulse.shared.model.EdgeVisualizerStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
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
    isAodMode: Boolean = false
) {
    val cache = remember { VisualizerRenderCache() }

    Canvas(modifier = modifier.fillMaxSize()) {
        when (config.style) {
            VisualizerStyle.BORDER_PULSE -> drawFluidEdgeBloom(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec,
                cache = cache
            )
            VisualizerStyle.CHROMATIC_PRISM_BOKEH -> drawChromaticPrismBokeh(
                spectrum = spectrum,
                config = config,
                theme = theme,
                timeSec = timeSec,
                isAodMode = isAodMode
            )
        }
    }
}

private fun DrawScope.drawChromaticPrismBokeh(
    spectrum: ProcessedSpectrum,
    config: VisualizerConfig,
    theme: VisualizerTheme,
    timeSec: Float,
    isAodMode: Boolean
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    val pc = config.prismBokehConfig
    val bands = spectrum.bands
    val bandCount = bands.size.coerceAtLeast(16)
    val minDim = min(w, h)
    val glowScale = config.glowIntensity.coerceIn(0.35f, 1.8f)
    val strengthScale = config.strength.coerceIn(0.3f, 2.5f)
    val bassBoost = config.bassReactivity.coerceIn(0.5f, 2.2f)
    val splitScale = pc.chromaticSplit.coerceIn(0.2f, 2.2f)
    val driftSpeed = pc.driftSpeed.coerceIn(0.2f, 2.5f)

    val drive = when (config.reactivityMode) {
        VisualizerReactivityMode.ADAPTIVE_INTENSITY ->
            (spectrum.beatPulse * 0.55f * bassBoost + spectrum.overallIntensity * 0.45f + spectrum.trebleEnergy * 0.25f)
        VisualizerReactivityMode.FREQUENCY ->
            (spectrum.bassEnergy * 0.42f + spectrum.midEnergy * 0.40f + spectrum.trebleEnergy * 0.45f)
        VisualizerReactivityMode.HYBRID ->
            (spectrum.overallIntensity * 0.42f + spectrum.beatPulse * 0.40f * bassBoost + spectrum.trebleEnergy * 0.32f)
    }
    val energy = (drive * strengthScale).coerceIn(0.08f, 1.85f)
    val aodAttenuation = if (isAodMode) 0.62f else 1.0f

    // Subtle spectral prism ambient glow anchored near center
    val center = Offset(w * 0.5f, h * 0.5f)
    val palette = theme.accentGradientColors
    val haloRadius = minDim * (0.42f + energy * 0.14f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                palette.first().copy(alpha = (0.10f + energy * 0.09f) * glowScale * aodAttenuation),
                palette[palette.size / 2].copy(alpha = (0.05f + energy * 0.05f) * glowScale * aodAttenuation),
                Color.Transparent
            ),
            center = center,
            radius = haloRadius
        ),
        center = center,
        radius = haloRadius,
        blendMode = BlendMode.Plus
    )

    val targetCount = pc.cellCount.coerceIn(10, 48)
    val effectiveCount = if (isAodMode) (targetCount * 2 / 3).coerceAtLeast(8) else targetCount
    val speedTime = timeSec * driftSpeed

    for (i in 0 until effectiveCount) {
        val norm = i.toFloat() / effectiveCount.toFloat()
        val bIdx = (norm * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
        val bMag = bands[bIdx]

        val orbit = speedTime * (0.28f + (i % 5) * 0.09f) + i * 1.43f
        val rx = 0.5f + (0.38f + (i % 3) * 0.04f) * cos(orbit + sin(orbit * 0.58f + i * 0.2f))
        val ry = 0.5f + (0.40f + (i % 4) * 0.03f) * sin(orbit * 0.82f - cos(orbit * 0.44f + i * 0.15f))
        val cx = rx * w
        val cy = ry * h

        val cellScale = 1f + bMag * 0.55f * strengthScale + spectrum.beatPulse * 0.22f
        val cellSize = minDim * (0.020f + (i % 4) * 0.009f) * cellScale
        val halfSize = cellSize * 0.5f
        val corner = CornerRadius(cellSize * 0.26f, cellSize * 0.26f)

        val hue = ((speedTime * 42f + i * (360f / effectiveCount) * 1.7f) % 360f + 360f) % 360f
        val mainColor = Color.hsv(hue, 0.90f, 1f)
        val alpha = ((0.18f + bMag * 0.44f + energy * 0.14f) * glowScale.coerceAtMost(1.3f) * aodAttenuation)
            .coerceIn(0.08f, 0.78f)

        val chromaticDisp = (1.8f + energy * 2.4f) * density * splitScale
        val strokeBase = (1.5f + (i % 3) * 0.45f) * density

        // Soft inner translucent bokeh bloom
        drawRoundRect(
            color = mainColor.copy(alpha = alpha * 0.16f),
            topLeft = Offset(cx - halfSize, cy - halfSize),
            size = Size(cellSize, cellSize),
            cornerRadius = corner,
            blendMode = BlendMode.Plus
        )

        // Magenta / warm left dispersion ghost
        drawRoundRect(
            color = Color(0xFFFF2E7A).copy(alpha = alpha * 0.48f),
            topLeft = Offset(cx - halfSize - chromaticDisp, cy - halfSize - chromaticDisp * 0.25f),
            size = Size(cellSize, cellSize),
            cornerRadius = corner,
            style = Stroke(width = strokeBase * 0.85f),
            blendMode = BlendMode.Plus
        )

        // Cyan / cool right dispersion ghost
        drawRoundRect(
            color = Color(0xFF00E5FF).copy(alpha = alpha * 0.48f),
            topLeft = Offset(cx - halfSize + chromaticDisp, cy - halfSize + chromaticDisp * 0.25f),
            size = Size(cellSize, cellSize),
            cornerRadius = corner,
            style = Stroke(width = strokeBase * 0.85f),
            blendMode = BlendMode.Plus
        )

        // Crisp primary spectral rim
        drawRoundRect(
            color = mainColor.copy(alpha = alpha),
            topLeft = Offset(cx - halfSize, cy - halfSize),
            size = Size(cellSize, cellSize),
            cornerRadius = corner,
            style = Stroke(width = strokeBase * 1.15f),
            blendMode = BlendMode.Plus
        )
    }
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
        val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
        val bandFactor = if (isAdaptive) {
            (0.36f + 0.64f * spectrum.overallIntensity + mag * 0.58f)
        } else {
            (0.18f + mag * 1.20f)
        }

        val waveShape = when (ec.style) {
            EdgeVisualizerStyle.FLUID_CURTAIN -> {
                val osc = if (useCos) {
                    0.5f + 0.5f * cos(t * 9.5f + timeSec * 2.8f + phaseShift)
                } else {
                    0.5f + 0.5f * sin(t * 9.5f + timeSec * 3.1f + phaseShift)
                }
                val secondary = 0.5f + 0.5f * sin(t * 17f - timeSec * 2.0f + phaseShift * 1.7f)
                osc * 0.65f + secondary * 0.35f
            }
            EdgeVisualizerStyle.PLASMA_SPIKES -> {
                val spike = abs(sin(t * 22f + timeSec * 5.2f + phaseShift)).pow(1.4f)
                val surge = 0.5f + 0.5f * cos(t * 11f - timeSec * 3.4f + phaseShift)
                spike * 0.70f + surge * 0.30f
            }
        }
        val taper = sin(t * PI.toFloat()).pow(0.28f)
        return (baseThickness + taper * waveShape * bandFactor * waveReach).coerceAtMost(minDim * 0.32f)
    }

    val steps = 44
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
}
