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
        overlayView?.updateTheme(activeConfig.themeId)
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
            // Keep under Android 12+ max obscuring opacity so touches pass through to other apps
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
            updateTheme(activeConfig.themeId)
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
                        val amp = if (playing) 0.72f else 0.22f
                        val synthBands = FloatArray(bandCount) { idx ->
                            val norm = idx.toFloat() / bandCount
                            val w1 = abs(sin((phaseSec * 3.8f) + norm * PI.toFloat() * 3f))
                            val w2 = abs(sin((phaseSec * 7.1f) - norm * PI.toFloat() * 5f))
                            ((0.55f * w1 + 0.45f * w2) * amp + if (playing) 0.16f else 0.06f).coerceIn(0f, 1f)
                        }
                        val pulse = if (playing) (0.38f + 0.44f * abs(sin(phaseSec * 2.6f))) else 0.14f
                        SpectrumFrame(
                            bands = synthBands,
                            bassEnergy = pulse,
                            midEnergy = pulse * 0.7f,
                            trebleEnergy = pulse * 0.5f,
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
                        glowScale = cfg.glowIntensity.coerceIn(0.35f, 1.6f),
                        isAdaptive = cfg.reactivityMode == VisualizerReactivityMode.ADAPTIVE_INTENSITY,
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
     * Pure hardware-accelerated 4-edge filled fluid border visualizer.
     * Avoids LAYER_TYPE_SOFTWARE, BlurMaskFilter, and EvenOdd path inversion so it renders
     * reliably at 60-120 FPS on all Android 12-15 OEM skins.
     */
    private class FluidBorderVisualizerView(context: Context) : View(context) {
        private val edgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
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
        private var currentThemeId: String = ""
        private var lastBloomDepth: Float = -1f

        private var bands: FloatArray = FloatArray(32)
        private var overallIntensity: Float = 0.2f
        private var beatPulse: Float = 0.2f
        private var bassEnergy: Float = 0.2f
        private var midEnergy: Float = 0.2f
        private var glowScale: Float = 0.9f
        private var isAdaptive: Boolean = true
        private var timeSec: Float = 0f

        fun updateTheme(themeId: String) {
            if (themeId == currentThemeId && width > 0) return
            currentThemeId = themeId
            val theme = VisualizerThemes.byId(themeId)
            val argbList = theme.accentGradientColors.map { it.toArgb() }
            paletteInts = if (argbList.size >= 2) argbList.toIntArray() else defaultRainbowInts()
            bloomPrimaryColor = paletteInts.first()
            bloomMidColor = paletteInts[paletteInts.size / 2]
            lastBloomDepth = -1f
            rebuildSweepGradient(width.toFloat(), height.toFloat())
            invalidate()
        }

        fun updateFrame(
            bands: FloatArray,
            overallIntensity: Float,
            beatPulse: Float,
            bassEnergy: Float,
            midEnergy: Float,
            glowScale: Float,
            isAdaptive: Boolean,
            timeSec: Float
        ) {
            this.bands = bands
            this.overallIntensity = overallIntensity
            this.beatPulse = beatPulse
            this.bassEnergy = bassEnergy
            this.midEnergy = midEnergy
            this.glowScale = glowScale
            this.isAdaptive = isAdaptive
            this.timeSec = timeSec
            invalidate()
        }

        private fun rebuildSweepGradient(w: Float, h: Float) {
            if (w <= 0f || h <= 0f) return
            val sweep = SweepGradient(w / 2f, h / 2f, paletteInts, null)
            edgeFillPaint.shader = sweep
            bloomGlowPaint.shader = sweep
        }

        private fun rebuildBloomShaders(w: Float, h: Float, depth: Float) {
            if (w <= 0f || h <= 0f || depth <= 1f) return
            val c1 = withAlpha(bloomPrimaryColor, 145)
            val c2 = withAlpha(bloomMidColor, 55)
            val c0 = Color.TRANSPARENT
            topBloomPaint.shader = LinearGradient(0f, 0f, 0f, depth, intArrayOf(c1, c2, c0), null, Shader.TileMode.CLAMP)
            bottomBloomPaint.shader = LinearGradient(0f, h - depth, 0f, h, intArrayOf(c0, c2, c1), null, Shader.TileMode.CLAMP)
            leftBloomPaint.shader = LinearGradient(0f, 0f, depth, 0f, intArrayOf(c1, c2, c0), null, Shader.TileMode.CLAMP)
            rightBloomPaint.shader = LinearGradient(w - depth, 0f, w, 0f, intArrayOf(c0, c2, c1), null, Shader.TileMode.CLAMP)
            lastBloomDepth = depth
        }

        private fun edgeOffsetAt(t: Float, phaseShift: Float, useCos: Boolean, baseThickness: Float, waveReach: Float): Float {
            val count = bands.size.coerceAtLeast(1)
            val mag = bands[(t * (count - 1)).toInt().coerceIn(0, count - 1)]
            val bandFactor = if (isAdaptive) {
                (0.42f + 0.58f * overallIntensity + mag * 0.38f)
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

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            lastBloomDepth = -1f
            rebuildSweepGradient(w.toFloat(), h.toFloat())
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val d = resources.displayMetrics.density
            val intensityDrive = if (isAdaptive) {
                (overallIntensity * 0.65f + beatPulse * 0.55f).coerceIn(0f, 1.25f)
            } else {
                (bassEnergy * 0.45f + midEnergy * 0.35f).coerceIn(0f, 1.1f)
            }

            val minDim = min(w, h)
            val baseThickness = (6.5f * d) + (intensityDrive * 9f * d)
            val waveReach = minDim * (0.028f + intensityDrive * 0.056f) * glowScale
            val bloomDepth = (baseThickness + waveReach * 1.15f + 18f * d * glowScale)
                .coerceAtMost(minDim * 0.24f)

            if (abs(bloomDepth - lastBloomDepth) > 4f) {
                rebuildBloomShaders(w, h, bloomDepth)
            }

            for (i in 0..steps) {
                val t = i.toFloat() / steps
                topWave[i] = edgeOffsetAt(t, 0f, false, baseThickness, waveReach)
                rightWave[i] = edgeOffsetAt(t, 1.4f, true, baseThickness, waveReach)
                bottomWave[i] = edgeOffsetAt(t, 2.8f, false, baseThickness, waveReach)
                leftWave[i] = edgeOffsetAt(t, 4.1f, true, baseThickness, waveReach)
            }

            // 1. Inward-fading linear gradient bloom on all 4 edges
            val bloomAlpha = (115 + intensityDrive * 90).toInt().coerceIn(95, 220)
            topBloomPaint.alpha = bloomAlpha
            bottomBloomPaint.alpha = bloomAlpha
            leftBloomPaint.alpha = bloomAlpha
            rightBloomPaint.alpha = bloomAlpha
            canvas.drawRect(0f, 0f, w, bloomDepth, topBloomPaint)
            canvas.drawRect(0f, h - bloomDepth, w, h, bottomBloomPaint)
            canvas.drawRect(0f, 0f, bloomDepth, h, leftBloomPaint)
            canvas.drawRect(w - bloomDepth, 0f, w, h, rightBloomPaint)

            // 2. Four explicit filled edge polygons anchored flush to y=0, x=w, y=h, x=0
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

            edgeFillPaint.alpha = (185 + intensityDrive * 55).toInt().coerceIn(165, 240)
            canvas.drawPath(topPoly, edgeFillPaint)
            canvas.drawPath(rightPoly, edgeFillPaint)
            canvas.drawPath(bottomPoly, edgeFillPaint)
            canvas.drawPath(leftPoly, edgeFillPaint)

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
            bloomGlowPaint.alpha = (105 + intensityDrive * 75).toInt().coerceIn(85, 190)
            canvas.drawPath(crestPath, bloomGlowPaint)

            coreCrestPaint.color = Color.argb((135 + intensityDrive * 75).toInt().coerceIn(115, 220), 255, 255, 255)
            coreCrestPaint.strokeWidth = 2.0f * d
            canvas.drawPath(crestPath, coreCrestPaint)
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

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
            adaptiveMode: Boolean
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
                }
            )
            targetFrameDelayMs = (1000L / targetFps.coerceIn(30, 120)).coerceIn(8L, 33L)
            mainHandler.post {
                activeInstance?.applyActiveTheme()
            }
        }
    }
}
