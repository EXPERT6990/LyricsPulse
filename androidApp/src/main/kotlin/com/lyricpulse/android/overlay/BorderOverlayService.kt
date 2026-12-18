package com.lyricpulse.android.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.lyricpulse.android.audio.AndroidAudioHub
import com.lyricpulse.android.data.AndroidPersistence
import com.lyricpulse.android.media.AndroidNowPlayingHub
import com.lyricpulse.shared.platform.AudioCaptureMode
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        AndroidAudioHub.attachContext(applicationContext)
        AndroidNowPlayingHub.attachContext(applicationContext)
        AndroidNowPlayingHub.startListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        // If restarted by OS with null intent after task close, verify persisted preference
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

        startForegroundNotification()
        AndroidAudioHub.startCapture(32)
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
            .setContentText("Rendering fluid bloom visualizer over other apps")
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

    private fun attachOverlayIfNeeded() {
        if (overlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val view = FluidBorderVisualizerView(this).apply {
            visibility = if (hostAppInForeground) View.GONE else View.VISIBLE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        runCatching {
            wm.addView(view, params)
            overlayView = view
        }.onFailure {
            stopSelf()
            return
        }

        renderJob?.cancel()
        renderJob = serviceScope.launch {
            var phase = 0f
            while (isActive) {
                if (!hostAppInForeground) {
                    val frame = AndroidAudioHub.spectrumFlow.value
                    val playing = AndroidNowPlayingHub.playbackState.value.isPlaying
                    phase += 0.055f

                    if (frame.captureMode == AudioCaptureMode.CADENCE_FALLBACK) {
                        val amp = if (playing) 0.65f else 0.24f
                        val synth = FloatArray(32) { i ->
                            val w = abs(sin(phase + (i * PI / 10.0))).toFloat()
                            (if (playing) 0.22f else 0.12f) + w * amp
                        }
                        val pulse = if (playing) (0.35f + 0.45f * abs(sin(phase * 1.4f))).toFloat() else 0.18f
                        view.updateSpectrum(synth, pulse, phase)
                    } else {
                        view.updateSpectrum(frame.bands, frame.beatPulse, phase)
                    }
                }
                delay(16L)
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

    private class FluidBorderVisualizerView(context: Context) : View(context) {
        private val edgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val outerBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(24f, BlurMaskFilter.Blur.NORMAL)
        }
        private val midBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
        }
        private val coreWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }

        private val innerWavePath = Path()
        private val filledEdgePath = Path()
        private var bands: FloatArray = FloatArray(32)
        private var beatPulse: Float = 0f
        private var timePhase: Float = 0f

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        fun updateSpectrum(newBands: FloatArray, pulse: Float, phase: Float) {
            bands = newBands
            beatPulse = pulse
            timePhase = phase
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                val gradient = SweepGradient(
                    w / 2f,
                    h / 2f,
                    intArrayOf(
                        Color.argb(235, 66, 133, 244),
                        Color.argb(235, 56, 189, 248),
                        Color.argb(235, 52, 168, 83),
                        Color.argb(235, 251, 188, 5),
                        Color.argb(235, 234, 67, 53),
                        Color.argb(235, 66, 133, 244)
                    ),
                    null
                )
                edgeFillPaint.shader = gradient
                outerBloomPaint.shader = gradient
                midBloomPaint.shader = gradient
                coreWavePaint.shader = gradient
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f || bands.isEmpty()) return

            val d = resources.displayMetrics.density
            val baseEdge = (3.5f * d) + (beatPulse * 6.5f * d)
            val c = baseEdge.coerceIn(2f, min(w, h) * 0.12f)
            val maxReach = min(w, h) * (0.022f + beatPulse * 0.048f)
            val steps = 40

            innerWavePath.rewind()
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val cornerTaper = sin(t * PI.toFloat()).pow(0.45f)
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.45f + 0.55f * sin(t * 9f + timePhase * 1.4f)) * mag
                val x = c + t * (w - c * 2f)
                val y = c + cornerTaper * ripple * maxReach
                if (i == 0) innerWavePath.moveTo(x, y) else innerWavePath.lineTo(x, y)
            }
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val cornerTaper = sin(t * PI.toFloat()).pow(0.45f)
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.45f + 0.55f * cos(t * 9f - timePhase * 1.2f)) * mag
                innerWavePath.lineTo(w - c - cornerTaper * ripple * maxReach, c + t * (h - c * 2f))
            }
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val cornerTaper = sin(t * PI.toFloat()).pow(0.45f)
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.45f + 0.55f * sin(t * 9f + timePhase * 1.6f)) * mag
                innerWavePath.lineTo((w - c) - t * (w - c * 2f), h - c - cornerTaper * ripple * maxReach)
            }
            for (i in 1 until steps) {
                val t = i.toFloat() / steps
                val cornerTaper = sin(t * PI.toFloat()).pow(0.45f)
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.45f + 0.55f * cos(t * 9f + timePhase)) * mag
                innerWavePath.lineTo(c + cornerTaper * ripple * maxReach, (h - c) - t * (h - c * 2f))
            }
            innerWavePath.close()

            // Re-assert EVEN_ODD every draw after rewind so filled edge never inverts
            filledEdgePath.rewind()
            filledEdgePath.fillType = Path.FillType.EVEN_ODD
            filledEdgePath.addRect(0f, 0f, w, h, Path.Direction.CW)
            filledEdgePath.addPath(innerWavePath)

            outerBloomPaint.strokeWidth = d * (16f + beatPulse * 10f)
            outerBloomPaint.alpha = (75 + beatPulse * 95).toInt().coerceIn(60, 185)
            canvas.drawPath(innerWavePath, outerBloomPaint)

            edgeFillPaint.alpha = (170 + beatPulse * 65).toInt().coerceIn(150, 235)
            canvas.drawPath(filledEdgePath, edgeFillPaint)

            midBloomPaint.strokeWidth = d * (6f + beatPulse * 4f)
            midBloomPaint.alpha = (130 + beatPulse * 85).toInt().coerceIn(110, 225)
            canvas.drawPath(innerWavePath, midBloomPaint)

            coreWavePaint.strokeWidth = d * 2.2f
            coreWavePaint.alpha = 240
            canvas.drawPath(innerWavePath, coreWavePaint)
        }
    }

    companion object {
        const val ACTION_START = "com.lyricpulse.android.ACTION_START_BORDER"
        const val ACTION_STOP = "com.lyricpulse.android.ACTION_STOP_BORDER"
        private const val CHANNEL_ID = "lyricpulse_border_overlay"
        private const val NOTIFICATION_ID = 3002

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: BorderOverlayService? = null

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
    }
}
