package com.lyricpulse.android.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import com.lyricpulse.android.audio.AndroidAudioHub
import com.lyricpulse.android.data.AndroidPersistence
import com.lyricpulse.android.media.AndroidNowPlayingHub
import com.lyricpulse.shared.model.EdgeColorMode
import com.lyricpulse.shared.model.EdgeVisualizerConfig
import com.lyricpulse.shared.model.EdgeVisualizerStyle
import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import com.lyricpulse.shared.visualizer.VisualizerDspProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

class BorderOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: FluidBorderVisualizerView? = null
    private var renderJob: Job? = null
    private val dspProcessor = VisualizerDspProcessor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        AndroidAudioHub.attachContext(applicationContext)
        AndroidNowPlayingHub.attachContext(applicationContext)
        AndroidNowPlayingHub.startListening()
        loadConfigFromDisk()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent == null) {
            val saved = runCatching {
                AndroidPersistence.createPreferencesStore(applicationContext).loadStateSync()
            }.getOrNull()
            if (saved?.borderOverlayEnabled == false) {
                isRunning = false
                stopSelf()
                return START_NOT_STICKY
            }
            hostAppInForeground = false
        }

        loadConfigFromDisk()

        val startedForeground = runCatching {
            startForegroundNotification()
        }.onFailure { err ->
            Log.e(TAG, "Failed to start foreground notification for overlay", err)
        }.isSuccess
        if (!startedForeground) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        AndroidAudioHub.startCapture(activeConfig.resolutionBands)
        attachOverlayIfNeeded()
        syncOverlayVisibility()
        isRunning = true
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        hostAppInForeground = false
        syncOverlayVisibility()
        super.onTaskRemoved(rootIntent)
    }

    internal fun syncOverlayVisibility() {
        val view = overlayView ?: return
        val shouldHide = hostAppInForeground
        val targetVis = if (shouldHide) View.GONE else View.VISIBLE
        if (view.visibility != targetVis) {
            view.visibility = targetVis
            if (!shouldHide) view.invalidate()
        }
    }

    internal fun applyActiveTheme() {
        overlayView?.updateThemeAndEdgeConfig(activeConfig.themeId, activeConfig.edgeConfig)
    }

    private fun loadConfigFromDisk() {
        runCatching {
            val saved = AndroidPersistence.createPreferencesStore(applicationContext).loadStateSync()
            val vc = saved.preferences.visualizerConfig
            activeConfig = vc.copy(style = VisualizerStyle.BORDER_PULSE)
            targetFrameDelayMs = saved.preferences.targetFps.frameIntervalMs.coerceIn(8L, 33L)
        }
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Screen Border Visualizer",
                NotificationManager.IMPORTANCE_LOW
            )
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LyricPulse Fluid Border")
            .setContentText("Showing fluid edge visualizer over other apps")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildLayoutParams(includeNoLimits: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (includeNoLimits) {
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alpha = 0.78f
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun attachOverlayIfNeeded() {
        if (overlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val view = FluidBorderVisualizerView(this).apply {
            updateThemeAndEdgeConfig(activeConfig.themeId, activeConfig.edgeConfig)
            visibility = if (hostAppInForeground) View.GONE else View.VISIBLE
        }

        val attached = runCatching {
            wm.addView(view, buildLayoutParams(includeNoLimits = false))
            overlayView = view
        }.recoverCatching { firstErr ->
            Log.w(TAG, "Primary overlay addView failed, retrying with minimal flags", firstErr)
            wm.addView(view, buildLayoutParams(includeNoLimits = false).apply {
                flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            })
            overlayView = view
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach overlay view", err)
            isRunning = false
            stopSelf()
        }.isSuccess

        if (!attached) return

        renderJob?.cancel()
        renderJob = serviceScope.launch {
            var phaseSec = 0f
            var lastTickNs = System.nanoTime()
            while (isActive) {
                val nowNs = System.nanoTime()
                val dtSec = ((nowNs - lastTickNs) / 1_000_000_000f).coerceIn(0.008f, 0.08f)
                lastTickNs = nowNs
                phaseSec += dtSec

                if (!hostAppInForeground) {
                    val cfg = activeConfig
                    val rawFrame = AndroidAudioHub.spectrumFlow.value
                    val playing = AndroidNowPlayingHub.playbackState.value.isPlaying

                    val effectiveFrame = if (rawFrame.captureMode == AudioCaptureMode.CADENCE_FALLBACK) {
                        val bandCount = cfg.resolutionBands.coerceIn(16, 64)
                        val amp = if (playing) 0.78f else 0.20f
                        val synthBands = FloatArray(bandCount) { idx ->
                            val norm = idx.toFloat() / bandCount
                            val w1 = abs(sin((phaseSec * 3.8f) + norm * PI.toFloat() * 3f))
                            val w2 = abs(sin((phaseSec * 7.1f) - norm * PI.toFloat() * 5f))
                            ((0.55f * w1 + 0.45f * w2) * amp + if (playing) 0.18f else 0.06f).coerceIn(0f, 1f)
                        }
                        val pulse = if (playing) (0.40f + 0.48f * abs(sin(phaseSec * 2.6f))) else 0.14f
                        SpectrumFrame(
                            bands = synthBands,
                            bassEnergy = pulse,
                            midEnergy = pulse * 0.75f,
                            trebleEnergy = pulse * 0.55f,
                            beatPulse = pulse,
                            captureMode = AudioCaptureMode.CADENCE_FALLBACK
                        )
                    } else {
                        rawFrame
                    }

                    val processed = dspProcessor.process(effectiveFrame, cfg)
                    view.updateFrame(
                        bands = processed.bands,
                        overallIntensity = processed.overallIntensity,
                        beatPulse = processed.beatPulse,
                        bassEnergy = processed.bassEnergy,
                        midEnergy = processed.midEnergy,
                        trebleEnergy = processed.trebleEnergy,
                        strength = cfg.strength,
                        glowScale = cfg.glowIntensity.coerceIn(0.35f, 1.8f),
                        isAdaptive = cfg.reactivityMode != VisualizerReactivityMode.FREQUENCY,
                        edgeCfg = cfg.edgeConfig,
                        timeSec = phaseSec
                    )
                }

                delay(targetFrameDelayMs)
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) activeInstance = null
        renderJob?.cancel()
        overlayView?.let { v ->
            runCatching { windowManager?.removeViewImmediate(v) }
        }
        overlayView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Pure hardware-accelerated 4-edge filled border visualizer with RGB/Rainbow palettes,
     * Fluid/Pixel/Plasma modes, and center-ward pixel distortion streaks.
     */
    private class FluidBorderVisualizerView(context: Context) : View(context) {
        private val edgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pixelBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pixelShardPaint = Paint().apply { style = Paint.Style.FILL }
        private val bloomGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private val coreCrestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private val topBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bottomBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val leftBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rightBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private val topPoly = Path()
        private val rightPoly = Path()
        private val bottomPoly = Path()
        private val leftPoly = Path()
        private val crestPath = Path()

        private var steps = 40
        private var topWave = FloatArray(steps + 1)
        private var rightWave = FloatArray(steps + 1)
        private var bottomWave = FloatArray(steps + 1)
        private var leftWave = FloatArray(steps + 1)

        private var paletteInts: IntArray = defaultRainbowInts()
        private var bloomPrimaryColor: Int = Color.rgb(56, 189, 248)
        private var bloomMidColor: Int = Color.rgb(37, 99, 235)
        private var currentThemeId: String = "ncs_electric_cyan"
        private var edgeConfig: EdgeVisualizerConfig = EdgeVisualizerConfig()
        private var lastBloomDepth: Float = -1f

        private var bands: FloatArray = FloatArray(32)
        private var overallIntensity: Float = 0.25f
        private var beatPulse: Float = 0.25f
        private var bassEnergy: Float = 0.25f
        private var midEnergy: Float = 0.22f
        private var trebleEnergy: Float = 0.18f
        private var strength: Float = 1.25f
        private var glowScale: Float = 0.95f
        private var isAdaptive: Boolean = true
        private var timeSec: Float = 0f

        fun updateThemeAndEdgeConfig(themeId: String, cfg: EdgeVisualizerConfig) {
            currentThemeId = themeId
            edgeConfig = cfg
            refreshPaletteAndShaders(width.toFloat(), height.toFloat(), forceBloom = true)
            invalidate()
        }

        fun updateFrame(
            bands: FloatArray,
            overallIntensity: Float,
            beatPulse: Float,
            bassEnergy: Float,
            midEnergy: Float,
            trebleEnergy: Float,
            strength: Float,
            glowScale: Float,
            isAdaptive: Boolean,
            edgeCfg: EdgeVisualizerConfig,
            timeSec: Float
        ) {
            this.bands = bands
            this.overallIntensity = overallIntensity
            this.beatPulse = beatPulse
            this.bassEnergy = bassEnergy
            this.midEnergy = midEnergy
            this.trebleEnergy = trebleEnergy
            this.strength = strength
            this.glowScale = glowScale
            this.isAdaptive = isAdaptive
            this.edgeConfig = edgeCfg
            this.timeSec = timeSec
            if (edgeCfg.colorMode == EdgeColorMode.RGB_CYCLE || edgeCfg.colorMode == EdgeColorMode.RAINBOW_FLOW) {
                refreshPaletteAndShaders(width.toFloat(), height.toFloat(), forceBloom = false)
            }
            invalidate()
        }

        private fun refreshPaletteAndShaders(w: Float, h: Float, forceBloom: Boolean) {
            val theme = VisualizerThemes.byId(currentThemeId)
            val resolved = VisualizerThemes.resolveEdgePalette(
                theme = theme,
                colorMode = edgeConfig.colorMode,
                customColorArgb = edgeConfig.customColorArgb,
                timeSec = timeSec,
                colorSpeed = edgeConfig.colorSpeed
            ).map { it.toArgb() }
            paletteInts = if (resolved.size >= 2) resolved.toIntArray() else defaultRainbowInts()
            bloomPrimaryColor = paletteInts.first()
            bloomMidColor = paletteInts[paletteInts.size / 2]
            if (forceBloom) lastBloomDepth = -1f
            if (w > 0f && h > 0f) {
                val sweep = SweepGradient(w / 2f, h / 2f, paletteInts, null)
                edgeFillPaint.shader = sweep
                bloomGlowPaint.shader = sweep
            }
        }

        private fun rebuildBloomShaders(w: Float, h: Float, depth: Float) {
            if (w <= 0f || h <= 0f || depth <= 1f) return
            val c1 = withAlpha(bloomPrimaryColor, 155)
            val c2 = withAlpha(bloomMidColor, 60)
            val c0 = Color.TRANSPARENT
            topBloomPaint.shader = LinearGradient(0f, 0f, 0f, depth, intArrayOf(c1, c2, c0), null, Shader.TileMode.CLAMP)
            bottomBloomPaint.shader = LinearGradient(0f, h - depth, 0f, h, intArrayOf(c0, c2, c1), null, Shader.TileMode.CLAMP)
            leftBloomPaint.shader = LinearGradient(0f, 0f, depth, 0f, intArrayOf(c1, c2, c0), null, Shader.TileMode.CLAMP)
            rightBloomPaint.shader = LinearGradient(w - depth, 0f, w, 0f, intArrayOf(c0, c2, c1), null, Shader.TileMode.CLAMP)
            lastBloomDepth = depth
        }

        private fun edgeOffsetAt(t: Float, phaseShift: Float, useCos: Boolean, baseThickness: Float, waveReach: Float, minDim: Float): Float {
            val count = bands.size.coerceAtLeast(1)
            val quantT = if (edgeConfig.style == EdgeVisualizerStyle.PIXEL_DISTORTION) {
                val cols = (36 - (edgeConfig.pixelSize * 20f).toInt()).coerceIn(14, 36)
                ((t * cols).toInt().toFloat() / cols).coerceIn(0f, 1f)
            } else {
                t
            }
            val mag = bands[(quantT * (count - 1)).toInt().coerceIn(0, count - 1)]
            val bandFactor = if (isAdaptive) {
                (0.36f + 0.64f * overallIntensity + mag * 0.58f)
            } else {
                (0.18f + mag * 1.20f)
            }
            val waveShape = when (edgeConfig.style) {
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

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            refreshPaletteAndShaders(w.toFloat(), h.toFloat(), forceBloom = true)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val d = resources.displayMetrics.density
            val thicknessScale = edgeConfig.borderThickness.coerceIn(0.45f, 2.5f)
            val reactivityGain = edgeConfig.reactivityGain.coerceIn(0.45f, 3.0f)
            val centerDistortion = edgeConfig.centerDistortionStrength.coerceIn(0f, 2.0f)
            val pixelGranularity = edgeConfig.pixelSize.coerceIn(0f, 1.0f)

            val rawDrive = if (isAdaptive) {
                (beatPulse.pow(0.70f) * 0.62f + overallIntensity * 0.48f + bassEnergy * 0.28f)
            } else {
                (bassEnergy * 0.52f + midEnergy * 0.42f + trebleEnergy * 0.25f)
            }
            val intensityDrive = (rawDrive * reactivityGain * strength.coerceIn(0.4f, 2.2f)).coerceIn(0.02f, 2.2f)

            val minDim = min(w, h)
            val baseThickness = ((5.5f * d) + (intensityDrive * 10f * d)) * thicknessScale
            val waveReach = minDim * (0.026f + intensityDrive * 0.058f) * thicknessScale * glowScale.coerceAtMost(1.35f)
            val bloomDepth = (baseThickness + waveReach * 1.25f + 20f * d * glowScale)
                .coerceAtMost(minDim * 0.30f)

            if (abs(bloomDepth - lastBloomDepth) > 4f || edgeConfig.colorMode != EdgeColorMode.THEME) {
                rebuildBloomShaders(w, h, bloomDepth)
            }

            for (i in 0..steps) {
                val t = i.toFloat() / steps
                topWave[i] = edgeOffsetAt(t, 0f, false, baseThickness, waveReach, minDim)
                rightWave[i] = edgeOffsetAt(t, 1.4f, true, baseThickness, waveReach, minDim)
                bottomWave[i] = edgeOffsetAt(t, 2.8f, false, baseThickness, waveReach, minDim)
                leftWave[i] = edgeOffsetAt(t, 4.1f, true, baseThickness, waveReach, minDim)
            }

            // 1. Inward-fading linear gradient bloom on all 4 edges
            val bloomAlpha = (105 + intensityDrive * 85).toInt().coerceIn(85, 225)
            topBloomPaint.alpha = bloomAlpha
            bottomBloomPaint.alpha = bloomAlpha
            leftBloomPaint.alpha = bloomAlpha
            rightBloomPaint.alpha = bloomAlpha
            canvas.drawRect(0f, 0f, w, bloomDepth, topBloomPaint)
            canvas.drawRect(0f, h - bloomDepth, w, h, bottomBloomPaint)
            canvas.drawRect(0f, 0f, bloomDepth, h, leftBloomPaint)
            canvas.drawRect(w - bloomDepth, 0f, w, h, rightBloomPaint)

            // 2. Four explicit filled borders flush to screen edges
            val fillAlpha = (182 + intensityDrive * 52).toInt().coerceIn(160, 240)
            if (edgeConfig.style == EdgeVisualizerStyle.PIXEL_DISTORTION) {
                val segW = w / steps
                val segH = h / steps
                val gap = (1.5f + pixelGranularity * 2.5f) * d
                for (i in 0 until steps) {
                    val c = paletteInts[(i * paletteInts.size / steps).coerceIn(0, paletteInts.lastIndex)]
                    pixelBarPaint.color = withAlpha(c, fillAlpha)
                    canvas.drawRect(i * segW + gap * 0.5f, 0f, (i + 1) * segW - gap * 0.5f, topWave[i], pixelBarPaint)
                    canvas.drawRect(i * segW + gap * 0.5f, h - bottomWave[i], (i + 1) * segW - gap * 0.5f, h, pixelBarPaint)
                    canvas.drawRect(0f, i * segH + gap * 0.5f, leftWave[i], (i + 1) * segH - gap * 0.5f, pixelBarPaint)
                    canvas.drawRect(w - rightWave[i], i * segH + gap * 0.5f, w, (i + 1) * segH - gap * 0.5f, pixelBarPaint)
                }
            } else {
                topPoly.rewind()
                topPoly.moveTo(0f, 0f)
                topPoly.lineTo(w, 0f)
                for (i in steps downTo 0) topPoly.lineTo((i.toFloat() / steps) * w, topWave[i])
                topPoly.close()

                rightPoly.rewind()
                rightPoly.moveTo(w, 0f)
                rightPoly.lineTo(w, h)
                for (i in steps downTo 0) rightPoly.lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
                rightPoly.close()

                bottomPoly.rewind()
                bottomPoly.moveTo(w, h)
                bottomPoly.lineTo(0f, h)
                for (i in 0..steps) bottomPoly.lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
                bottomPoly.close()

                leftPoly.rewind()
                leftPoly.moveTo(0f, h)
                leftPoly.lineTo(0f, 0f)
                for (i in 0..steps) leftPoly.lineTo(leftWave[i], (i.toFloat() / steps) * h)
                leftPoly.close()

                edgeFillPaint.alpha = fillAlpha
                canvas.drawPath(topPoly, edgeFillPaint)
                canvas.drawPath(rightPoly, edgeFillPaint)
                canvas.drawPath(bottomPoly, edgeFillPaint)
                canvas.drawPath(leftPoly, edgeFillPaint)
            }

            // 3. Inner wave crest glow + white rim highlight
            crestPath.rewind()
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = topWave[i]
                if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
            }
            for (i in 0..steps) crestPath.lineTo(w - rightWave[i], (i.toFloat() / steps) * h)
            for (i in steps downTo 0) crestPath.lineTo((i.toFloat() / steps) * w, h - bottomWave[i])
            for (i in steps downTo 0) crestPath.lineTo(leftWave[i], (i.toFloat() / steps) * h)
            crestPath.close()

            bloomGlowPaint.strokeWidth = 9f * d * glowScale
            bloomGlowPaint.alpha = (100 + intensityDrive * 75).toInt().coerceIn(85, 200)
            canvas.drawPath(crestPath, bloomGlowPaint)

            coreCrestPaint.color = Color.argb((130 + intensityDrive * 75).toInt().coerceIn(115, 225), 255, 255, 255)
            coreCrestPaint.strokeWidth = 2.0f * d
            canvas.drawPath(crestPath, coreCrestPaint)

            // 4. Pixel distortion jets & chromatic aberration shards pulled toward screen center
            if (centerDistortion > 0.02f && bands.isNotEmpty()) {
                val cx = w / 2f
                val cy = h / 2f
                val blockBaseSize = (3.0f + pixelGranularity * 6.5f) * d
                val maxPullDist = minDim * (0.045f + intensityDrive * 0.095f) * centerDistortion
                val rgbShift = (2.5f + centerDistortion * 4.5f) * d
                val bandCount = bands.size

                fun drawInwardPixelDistortion(ex: Float, ey: Float, bandIdx: Int, seed: Float) {
                    val mag = bands[bandIdx]
                    val localEnergy = (mag * 0.68f + intensityDrive * 0.42f).coerceIn(0f, 1.8f)
                    if (localEnergy < 0.14f) return

                    val dx = cx - ex
                    val dy = cy - ey
                    val dist = hypot(dx, dy).coerceAtLeast(1f)
                    val ux = dx / dist
                    val uy = dy / dist
                    val streakLen = (maxPullDist * localEnergy).coerceAtMost(dist * 0.42f)
                    val baseColor = paletteInts[(bandIdx * paletteInts.size / bandCount).coerceIn(0, paletteInts.lastIndex)]

                    for (s in 1..3) {
                        val frac = s / 3f
                        val jitter = 0.65f + 0.35f * sin(timeSec * 6.5f + seed + s * 1.9f)
                        val travel = streakLen * frac * jitter
                        val px = ex + ux * travel
                        val py = ey + uy * travel
                        val sz = (blockBaseSize * (1.15f - frac * 0.48f)).coerceAtLeast(2f)
                        val half = sz * 0.5f
                        val alphaInt = (((1f - frac * 0.58f) * (0.28f + localEnergy * 0.38f)).coerceIn(0.08f, 0.78f) * 255).toInt()

                        if (s <= 2 && centerDistortion > 0.35f) {
                            pixelShardPaint.color = Color.argb((alphaInt * 0.55f).toInt(), 255, 42, 109)
                            canvas.drawRect(px - rgbShift * ux - half, py - rgbShift * uy - half, px - rgbShift * ux + half, py - rgbShift * uy + half, pixelShardPaint)
                            pixelShardPaint.color = Color.argb((alphaInt * 0.55f).toInt(), 0, 240, 255)
                            canvas.drawRect(px + rgbShift * ux - half, py + rgbShift * uy - half, px + rgbShift * ux + half, py + rgbShift * uy + half, pixelShardPaint)
                        }

                        pixelShardPaint.color = withAlpha(baseColor, alphaInt)
                        canvas.drawRect(px - half, py - half, px + half, py + half, pixelShardPaint)
                    }
                }

                for (i in 0..steps step 2) {
                    val t = i.toFloat() / steps
                    val bIdx = (t * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
                    drawInwardPixelDistortion(t * w, topWave[i], bIdx, i * 0.7f)
                    drawInwardPixelDistortion(w - rightWave[i], t * h, (bandCount - 1 - bIdx), i * 1.1f + 2f)
                    drawInwardPixelDistortion(t * w, h - bottomWave[i], bIdx, i * 1.5f + 4f)
                    drawInwardPixelDistortion(leftWave[i], t * h, (bandCount - 1 - bIdx), i * 1.9f + 6f)
                }
            }
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        private fun defaultRainbowInts(): IntArray = intArrayOf(
            Color.rgb(66, 133, 244),
            Color.rgb(56, 189, 248),
            Color.rgb(52, 168, 83),
            Color.rgb(251, 188, 5),
            Color.rgb(234, 67, 53),
            Color.rgb(66, 133, 244)
        )
    }

    companion object {
        private const val TAG = "BorderOverlayService"
        const val ACTION_START = "com.lyricpulse.android.ACTION_START_BORDER"
        const val ACTION_STOP = "com.lyricpulse.android.ACTION_STOP_BORDER"
        private const val CHANNEL_ID = "lyricpulse_border_overlay"
        private const val NOTIFICATION_ID = 3002

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: BorderOverlayService? = null

        @Volatile
        private var activeConfig: VisualizerConfig = VisualizerConfig(style = VisualizerStyle.BORDER_PULSE)

        @Volatile
        private var targetFrameDelayMs: Long = 16L

        @Volatile
        private var hostAppInForeground: Boolean = false

        @Volatile
        var isRunning: Boolean = false
            private set

        fun setHostAppInForeground(inForeground: Boolean) {
            hostAppInForeground = inForeground
            mainHandler.post {
                activeInstance?.syncOverlayVisibility()
            }
        }

        fun updateConfig(
            themeId: String,
            strength: Float,
            bassReactivity: Float,
            smoothing: Float,
            glowIntensity: Float,
            resolutionBands: Int,
            targetFps: Int,
            adaptiveMode: Boolean,
            edgeConfig: EdgeVisualizerConfig = EdgeVisualizerConfig()
        ) {
            activeConfig = activeConfig.copy(
                style = VisualizerStyle.BORDER_PULSE,
                themeId = themeId,
                strength = strength,
                bassReactivity = bassReactivity,
                smoothing = smoothing,
                glowIntensity = glowIntensity,
                resolutionBands = resolutionBands.coerceIn(16, 256),
                reactivityMode = if (adaptiveMode) {
                    VisualizerReactivityMode.ADAPTIVE_INTENSITY
                } else {
                    VisualizerReactivityMode.FREQUENCY
                },
                edgeConfig = edgeConfig
            )
            targetFrameDelayMs = (1000L / targetFps.coerceIn(30, 120)).coerceIn(8L, 33L)
            mainHandler.post {
                activeInstance?.applyActiveTheme()
            }
        }
    }
}
