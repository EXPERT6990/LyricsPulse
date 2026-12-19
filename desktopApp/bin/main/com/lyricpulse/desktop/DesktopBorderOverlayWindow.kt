package com.lyricpulse.desktop

import com.lyricpulse.shared.model.EdgeVisualizerConfig
import com.lyricpulse.shared.model.EdgeVisualizerStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import com.lyricpulse.shared.visualizer.ProcessedSpectrum
import com.lyricpulse.shared.visualizer.VisualizerDspProcessor
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.LinearGradientPaint
import java.awt.RenderingHints
import java.awt.Window
import java.awt.geom.GeneralPath
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JPanel
import javax.swing.JWindow
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Click-through always-on-top desktop screen-border fluid visualizer overlay.
 * Supports RGB/Rainbow color modes, Fluid/Pixel/Plasma edge styles, and center-ward pixel distortion.
 */
class DesktopBorderOverlayWindow(
    private val audioCaptureProvider: AudioSpectrumCaptureProvider,
    private val os: DesktopOs
) {
    private val dspProcessor = VisualizerDspProcessor()
    private val running = AtomicBoolean(false)

    @Volatile
    private var window: JWindow? = null

    @Volatile
    private var panel: OverlayPanel? = null

    @Volatile
    private var timer: Timer? = null

    @Volatile
    private var config: VisualizerConfig = VisualizerConfig(style = VisualizerStyle.BORDER_PULSE)

    @Volatile
    private var targetFps: Int = 60

    fun updatePreferences(
        themeId: String,
        strength: Float,
        bassReactivity: Float,
        smoothing: Float,
        glowIntensity: Float,
        resolutionBands: Int,
        fps: Int,
        adaptiveMode: Boolean,
        edgeConfig: EdgeVisualizerConfig = EdgeVisualizerConfig()
    ) {
        config = config.copy(
            style = VisualizerStyle.BORDER_PULSE,
            themeId = themeId,
            strength = strength,
            bassReactivity = bassReactivity,
            smoothing = smoothing,
            glowIntensity = glowIntensity,
            resolutionBands = resolutionBands.coerceIn(16, 256),
            reactivityMode = if (adaptiveMode) VisualizerReactivityMode.ADAPTIVE_INTENSITY else VisualizerReactivityMode.FREQUENCY,
            edgeConfig = edgeConfig
        )
        val normalizedFps = fps.coerceIn(30, 120)
        if (normalizedFps != targetFps) {
            targetFps = normalizedFps
            SwingUtilities.invokeLater {
                timer?.delay = (1000 / targetFps).coerceAtLeast(8)
            }
        }
    }

    fun setVisible(show: Boolean) {
        if (show) startIfNeeded() else stop()
    }

    private fun startIfNeeded() {
        if (!running.compareAndSet(false, true)) return
        SwingUtilities.invokeLater {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val gd = ge.defaultScreenDevice
            if (!gd.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
                running.set(false)
                return@invokeLater
            }
            val bounds = gd.defaultConfiguration.bounds
            val overlayPanel = OverlayPanel()
            val overlayWindow = JWindow(gd.defaultConfiguration).apply {
                type = Window.Type.UTILITY
                isAlwaysOnTop = true
                focusableWindowState = false
                background = Color(0, 0, 0, 0)
                setBounds(bounds.x, bounds.y, bounds.width, bounds.height)
                contentPane = overlayPanel
                isVisible = true
            }
            if (os == DesktopOs.WINDOWS) {
                applyWindowsClickThrough(overlayWindow)
            }
            panel = overlayPanel
            window = overlayWindow

            val delayMs = (1000 / targetFps).coerceAtLeast(8)
            timer = Timer(delayMs) {
                overlayPanel.repaint()
            }.apply { start() }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        SwingUtilities.invokeLater {
            timer?.stop()
            timer = null
            window?.isVisible = false
            window?.dispose()
            window = null
            panel = null
        }
    }

    private fun applyWindowsClickThrough(w: Window) {
        runCatching {
            val ptr = Native.getWindowPointer(w)
            val hwnd = WinDef.HWND(ptr)
            val exStyle = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
            val wsExTransparent = 0x00000020
            val wsExLayered = 0x00080000
            User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, exStyle or wsExTransparent or wsExLayered)
        }
    }

    private inner class OverlayPanel : JPanel() {
        private val startNanos = System.nanoTime()

        init {
            isOpaque = false
        }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val g2 = g.create() as? Graphics2D ?: return
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return

                val frame = currentSpectrumOrIdle(System.nanoTime())
                val spectrum = dspProcessor.process(frame, config)
                val ec = config.edgeConfig
                val theme = VisualizerThemes.byId(config.themeId)
                val timeSec = (System.nanoTime() - startNanos) / 1_000_000_000f
                val palette = VisualizerThemes.resolveEdgePalette(
                    theme = theme,
                    colorMode = ec.colorMode,
                    customColorArgb = ec.customColorArgb,
                    timeSec = timeSec,
                    colorSpeed = ec.colorSpeed
                ).map { c -> Color(c.red, c.green, c.blue) }

                val bandCount = spectrum.bands.size.coerceAtLeast(16)
                val isAdaptive = config.reactivityMode != VisualizerReactivityMode.FREQUENCY
                val rawDrive = if (isAdaptive) {
                    (spectrum.beatPulse.pow(0.70f) * 0.62f + spectrum.overallIntensity * 0.48f + spectrum.bassEnergy * 0.28f)
                } else {
                    (spectrum.bassEnergy * 0.52f + spectrum.midEnergy * 0.42f + spectrum.trebleEnergy * 0.25f)
                }
                val intensityDrive = (rawDrive * ec.reactivityGain * config.strength.coerceIn(0.4f, 2.2f)).coerceIn(0.02f, 2.2f)
                val minDim = min(w, h)
                val baseThickness = (8f + intensityDrive * 18f) * ec.borderThickness.coerceIn(0.45f, 2.5f)
                val maxExcursion = (minDim * (0.04f + intensityDrive * 0.08f) * ec.borderThickness).coerceAtLeast(22f)
                val segments = if (ec.style == EdgeVisualizerStyle.PIXEL_DISTORTION) 36 else 56

                val topWave = FloatArray(segments + 1) { i -> depthAt(i.toFloat() / segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 0.0f) }
                val bottomWave = FloatArray(segments + 1) { i -> depthAt(i.toFloat() / segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 1.4f) }
                val leftWave = FloatArray(segments + 1) { i -> depthAt(i.toFloat() / segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 2.7f) }
                val rightWave = FloatArray(segments + 1) { i -> depthAt(i.toFloat() / segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 4.1f) }

                drawEdge(g2, w, h, 0, segments, topWave, palette)
                drawEdge(g2, w, h, 1, segments, bottomWave, palette)
                drawEdge(g2, w, h, 2, segments, leftWave, palette)
                drawEdge(g2, w, h, 3, segments, rightWave, palette)

                if (ec.centerDistortionStrength > 0.02f) {
                    val cx = w / 2f
                    val cy = h / 2f
                    val blockSz = 3.5f + ec.pixelSize * 6.5f
                    val maxPull = minDim * (0.045f + intensityDrive * 0.095f) * ec.centerDistortionStrength
                    val rgbShift = 2.5f + ec.centerDistortionStrength * 4.5f

                    fun emitJet(ex: Float, ey: Float, bIdx: Int, seed: Float) {
                        val mag = spectrum.bands[bIdx]
                        val localEnergy = (mag * 0.68f + intensityDrive * 0.42f).coerceIn(0f, 1.8f)
                        if (localEnergy < 0.14f) return
                        val dx = cx - ex
                        val dy = cy - ey
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        val ux = dx / dist
                        val uy = dy / dist
                        val streak = (maxPull * localEnergy).coerceAtMost(dist * 0.42f)
                        val col = palette[(bIdx * palette.size / bandCount).coerceIn(0, palette.lastIndex)]

                        for (s in 1..3) {
                            val frac = s / 3f
                            val jitter = 0.65f + 0.35f * sin(timeSec * 6.5f + seed + s * 1.9f)
                            val travel = streak * frac * jitter
                            val px = ex + ux * travel
                            val py = ey + uy * travel
                            val sz = (blockSz * (1.15f - frac * 0.48f)).coerceAtLeast(2f)
                            val a = (((1f - frac * 0.58f) * (0.28f + localEnergy * 0.38f)).coerceIn(0.08f, 0.78f) * 255).toInt()
                            if (s <= 2 && ec.centerDistortionStrength > 0.35f) {
                                g2.color = Color(255, 42, 109, (a * 0.55f).toInt())
                                g2.fillRect((px - rgbShift * ux - sz / 2f).toInt(), (py - rgbShift * uy - sz / 2f).toInt(), sz.toInt(), sz.toInt())
                                g2.color = Color(0, 240, 255, (a * 0.55f).toInt())
                                g2.fillRect((px + rgbShift * ux - sz / 2f).toInt(), (py + rgbShift * uy - sz / 2f).toInt(), sz.toInt(), sz.toInt())
                            }
                            g2.color = Color(col.red, col.green, col.blue, a)
                            g2.fillRect((px - sz / 2f).toInt(), (py - sz / 2f).toInt(), sz.toInt(), sz.toInt())
                        }
                    }

                    for (i in 0..segments step 2) {
                        val t = i.toFloat() / segments
                        val bIdx = (t * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
                        emitJet(t * w, topWave[i], bIdx, i * 0.7f)
                        emitJet(t * w, h - bottomWave[i], bIdx, i * 1.5f + 4f)
                        emitJet(leftWave[i], t * h, bandCount - 1 - bIdx, i * 1.9f + 6f)
                        emitJet(w - rightWave[i], t * h, bandCount - 1 - bIdx, i * 1.1f + 2f)
                    }
                }
            } finally {
                g2.dispose()
            }
        }

        private fun currentSpectrumOrIdle(nowNs: Long): SpectrumFrame {
            val external = audioCaptureProvider.spectrumFlow.value
            if (external.captureMode != AudioCaptureMode.CADENCE_FALLBACK &&
                external.bands.any { it > 0.01f }
            ) {
                return external
            }
            val t = (nowNs - startNanos) / 1_000_000_000.0
            val count = config.resolutionBands.coerceIn(16, 256)
            val bands = FloatArray(count) { i ->
                val norm = i.toFloat() / count
                (0.24f + 0.16f * sin(t * 2.4 + norm * PI * 3.0).toFloat()).coerceIn(0.05f, 0.8f)
            }
            return SpectrumFrame(
                bands = bands,
                bassEnergy = 0.28f,
                midEnergy = 0.24f,
                trebleEnergy = 0.18f,
                beatPulse = 0.25f,
                captureMode = AudioCaptureMode.CADENCE_FALLBACK
            )
        }

        private fun drawEdge(
            g2: Graphics2D,
            w: Float,
            h: Float,
            edge: Int,
            segments: Int,
            wave: FloatArray,
            palette: List<Color>
        ) {
            val maxDepth = wave.maxOrNull()?.coerceAtLeast(1f) ?: 12f
            val fillPath = GeneralPath()
            val crestPath = GeneralPath()

            when (edge) {
                0 -> {
                    fillPath.moveTo(0f, 0f)
                    for (i in 0..segments) {
                        val x = (i.toFloat() / segments) * w
                        val d = wave[i]
                        fillPath.lineTo(x, d)
                        if (i == 0) crestPath.moveTo(x, d) else crestPath.lineTo(x, d)
                    }
                    fillPath.lineTo(w, 0f)
                    fillPath.closePath()
                    val c = palette[0]
                    g2.paint = LinearGradientPaint(
                        0f, 0f, 0f, maxDepth,
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 220), Color(c.red, c.green, c.blue, 115), Color(c.red, c.green, c.blue, 0))
                    )
                }
                1 -> {
                    fillPath.moveTo(0f, h)
                    for (i in 0..segments) {
                        val x = (i.toFloat() / segments) * w
                        val y = h - wave[i]
                        fillPath.lineTo(x, y)
                        if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
                    }
                    fillPath.lineTo(w, h)
                    fillPath.closePath()
                    val c = palette[1 % palette.size]
                    g2.paint = LinearGradientPaint(
                        0f, h, 0f, (h - maxDepth).coerceAtMost(h - 1f),
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 220), Color(c.red, c.green, c.blue, 115), Color(c.red, c.green, c.blue, 0))
                    )
                }
                2 -> {
                    fillPath.moveTo(0f, 0f)
                    for (i in 0..segments) {
                        val y = (i.toFloat() / segments) * h
                        val d = wave[i]
                        fillPath.lineTo(d, y)
                        if (i == 0) crestPath.moveTo(d, y) else crestPath.lineTo(d, y)
                    }
                    fillPath.lineTo(0f, h)
                    fillPath.closePath()
                    val c = palette[2 % palette.size]
                    g2.paint = LinearGradientPaint(
                        0f, 0f, maxDepth, 0f,
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 220), Color(c.red, c.green, c.blue, 115), Color(c.red, c.green, c.blue, 0))
                    )
                }
                else -> {
                    fillPath.moveTo(w, 0f)
                    for (i in 0..segments) {
                        val y = (i.toFloat() / segments) * h
                        val x = w - wave[i]
                        fillPath.lineTo(x, y)
                        if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
                    }
                    fillPath.lineTo(w, h)
                    fillPath.closePath()
                    val c = palette[3 % palette.size]
                    g2.paint = LinearGradientPaint(
                        w, 0f, (w - maxDepth).coerceAtMost(w - 1f), 0f,
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 220), Color(c.red, c.green, c.blue, 115), Color(c.red, c.green, c.blue, 0))
                    )
                }
            }

            g2.fill(fillPath)
            val crestColor = palette[edge % palette.size]
            g2.color = Color(crestColor.red, crestColor.green, crestColor.blue, 200)
            g2.stroke = BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g2.draw(crestPath)
        }

        private fun depthAt(
            t: Float,
            spectrum: ProcessedSpectrum,
            bandCount: Int,
            baseThickness: Float,
            maxExcursion: Float,
            timeSec: Float,
            phase: Float
        ): Float {
            val ec = config.edgeConfig
            val bandIdx = (t * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
            val energy = spectrum.bands[bandIdx]
            val ripple = when (ec.style) {
                EdgeVisualizerStyle.PLASMA_SPIKES -> abs(sin(t * PI * 6.0 + timeSec * 5.0 + phase)).toFloat().pow(1.4f)
                EdgeVisualizerStyle.PIXEL_DISTORTION -> (0.5f + 0.5f * sin(t * PI * 4.5 + timeSec * 4.0 + phase).toFloat())
                EdgeVisualizerStyle.FLUID_CURTAIN -> 0.5f + 0.5f * sin(t * PI * 4.0 + timeSec * 3.1 + phase).toFloat()
            }
            val adaptiveBoost = if (config.reactivityMode != VisualizerReactivityMode.FREQUENCY) {
                (spectrum.overallIntensity * 0.58f + energy * 0.52f) * ec.reactivityGain
            } else {
                (energy * 0.85f + spectrum.bassEnergy * 0.30f) * ec.reactivityGain
            }
            return (baseThickness + maxExcursion * adaptiveBoost * (0.42f + 0.58f * ripple))
                .coerceIn(4f, maxExcursion * 1.65f)
        }
    }
}
