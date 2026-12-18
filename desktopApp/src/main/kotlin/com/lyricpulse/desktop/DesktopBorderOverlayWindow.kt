package com.lyricpulse.desktop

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
import kotlin.math.sin

/**
 * Click-through always-on-top desktop screen-border fluid visualizer overlay.
 * Renders the 4 flush edge-anchored inward-bloom polygons when the main window is minimized/inactive.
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
        adaptiveMode: Boolean
    ) {
        config = config.copy(
            style = VisualizerStyle.BORDER_PULSE,
            themeId = themeId,
            strength = strength,
            bassReactivity = bassReactivity,
            smoothing = smoothing,
            glowIntensity = glowIntensity,
            resolutionBands = resolutionBands.coerceIn(16, 256),
            reactivityMode = if (adaptiveMode) VisualizerReactivityMode.ADAPTIVE_INTENSITY else VisualizerReactivityMode.FREQUENCY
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
        if (show) {
            startIfNeeded()
        } else {
            stop()
        }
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
                val theme = VisualizerThemes.byId(config.themeId)
                val palette = theme.accentGradientColors.map { c ->
                    Color(c.red, c.green, c.blue)
                }.ifEmpty {
                    listOf(Color(theme.primaryAccent.red, theme.primaryAccent.green, theme.primaryAccent.blue))
                }

                val timeSec = (System.nanoTime() - startNanos) / 1_000_000_000f
                val bandCount = spectrum.bands.size.coerceAtLeast(16)
                val isAdaptive = config.reactivityMode != VisualizerReactivityMode.FREQUENCY
                val baseThickness = 14f + (spectrum.overallIntensity * 24f + spectrum.bassEnergy * 18f) *
                    (if (isAdaptive) 1.22f else 0.85f) * config.strength.coerceIn(0.4f, 2.2f)
                val maxExcursion = (minOf(w, h) * 0.10f).coerceAtLeast(24f)
                val segments = 64

                drawEdge(
                    g2 = g2,
                    w = w,
                    h = h,
                    edge = 0,
                    segments = segments,
                    spectrum = spectrum,
                    bandCount = bandCount,
                    baseThickness = baseThickness,
                    maxExcursion = maxExcursion,
                    timeSec = timeSec,
                    palette = palette
                )
                drawEdge(g2, w, h, 1, segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, palette)
                drawEdge(g2, w, h, 2, segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, palette)
                drawEdge(g2, w, h, 3, segments, spectrum, bandCount, baseThickness, maxExcursion, timeSec, palette)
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
            edge: Int, // 0=top, 1=bottom, 2=left, 3=right
            segments: Int,
            spectrum: ProcessedSpectrum,
            bandCount: Int,
            baseThickness: Float,
            maxExcursion: Float,
            timeSec: Float,
            palette: List<Color>
        ) {
            val fillPath = GeneralPath()
            val crestPath = GeneralPath()
            var maxDepth = baseThickness

            when (edge) {
                0 -> {
                    fillPath.moveTo(0f, 0f)
                    for (i in 0..segments) {
                        val t = i.toFloat() / segments
                        val d = depthAt(t, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 0.0f)
                        if (d > maxDepth) maxDepth = d
                        val x = t * w
                        fillPath.lineTo(x, d)
                        if (i == 0) crestPath.moveTo(x, d) else crestPath.lineTo(x, d)
                    }
                    fillPath.lineTo(w, 0f)
                    fillPath.closePath()
                    val c = palette[0]
                    g2.paint = LinearGradientPaint(
                        0f, 0f, 0f, maxDepth.coerceAtLeast(1f),
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 215), Color(c.red, c.green, c.blue, 110), Color(c.red, c.green, c.blue, 0))
                    )
                }
                1 -> {
                    fillPath.moveTo(0f, h)
                    for (i in 0..segments) {
                        val t = i.toFloat() / segments
                        val d = depthAt(t, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 1.4f)
                        if (d > maxDepth) maxDepth = d
                        val x = t * w
                        val y = h - d
                        fillPath.lineTo(x, y)
                        if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
                    }
                    fillPath.lineTo(w, h)
                    fillPath.closePath()
                    val c = palette[1 % palette.size]
                    g2.paint = LinearGradientPaint(
                        0f, h, 0f, (h - maxDepth).coerceAtMost(h - 1f),
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 215), Color(c.red, c.green, c.blue, 110), Color(c.red, c.green, c.blue, 0))
                    )
                }
                2 -> {
                    fillPath.moveTo(0f, 0f)
                    for (i in 0..segments) {
                        val t = i.toFloat() / segments
                        val d = depthAt(t, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 2.7f)
                        if (d > maxDepth) maxDepth = d
                        val y = t * h
                        fillPath.lineTo(d, y)
                        if (i == 0) crestPath.moveTo(d, y) else crestPath.lineTo(d, y)
                    }
                    fillPath.lineTo(0f, h)
                    fillPath.closePath()
                    val c = palette[2 % palette.size]
                    g2.paint = LinearGradientPaint(
                        0f, 0f, maxDepth.coerceAtLeast(1f), 0f,
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 215), Color(c.red, c.green, c.blue, 110), Color(c.red, c.green, c.blue, 0))
                    )
                }
                else -> {
                    fillPath.moveTo(w, 0f)
                    for (i in 0..segments) {
                        val t = i.toFloat() / segments
                        val d = depthAt(t, spectrum, bandCount, baseThickness, maxExcursion, timeSec, 4.1f)
                        if (d > maxDepth) maxDepth = d
                        val y = t * h
                        val x = w - d
                        fillPath.lineTo(x, y)
                        if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
                    }
                    fillPath.lineTo(w, h)
                    fillPath.closePath()
                    val c = palette[3 % palette.size]
                    g2.paint = LinearGradientPaint(
                        w, 0f, (w - maxDepth).coerceAtMost(w - 1f), 0f,
                        floatArrayOf(0f, 0.55f, 1f),
                        arrayOf(Color(c.red, c.green, c.blue, 215), Color(c.red, c.green, c.blue, 110), Color(c.red, c.green, c.blue, 0))
                    )
                }
            }

            g2.fill(fillPath)
            val crestColor = palette[edge % palette.size]
            g2.color = Color(crestColor.red, crestColor.green, crestColor.blue, 195)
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
            val bandIdx = (t * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
            val energy = spectrum.bands[bandIdx]
            val fluidRipple = 0.5f + 0.5f * sin(t * PI * 4.0 + timeSec * 3.1 + phase).toFloat()
            val adaptiveBoost = if (config.reactivityMode == VisualizerReactivityMode.ADAPTIVE_INTENSITY) {
                spectrum.overallIntensity * 0.55f + energy * 0.45f
            } else {
                energy * 0.80f + spectrum.bassEnergy * 0.25f
            }
            return (baseThickness + maxExcursion * adaptiveBoost * (0.45f + 0.55f * fluidRipple))
                .coerceIn(4f, maxExcursion * 1.45f)
        }
    }
}
