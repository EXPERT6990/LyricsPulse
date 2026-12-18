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
import android.os.IBinder
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.lyricpulse.android.audio.AndroidAudioHub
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
import kotlin.math.sin

class BorderOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: FluidBorderVisualizerView? = null
    private var renderJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        attachOverlayIfNeeded()
        isRunning = true
        return START_STICKY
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

        val view = FluidBorderVisualizerView(this)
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
                val frame = AndroidAudioHub.spectrumFlow.value
                val playing = AndroidNowPlayingHub.playbackState.value.isPlaying
                phase += 0.055f

                if (frame.captureMode == AudioCaptureMode.CADENCE_FALLBACK && playing) {
                    val synth = FloatArray(32) { i ->
                        val w = abs(sin(phase + (i * PI / 10.0))).toFloat()
                        0.2f + w * 0.65f
                    }
                    view.updateSpectrum(synth, (0.35f + 0.45f * abs(sin(phase * 1.4f))).toFloat(), phase)
                } else {
                    view.updateSpectrum(frame.bands, frame.beatPulse, phase)
                }
                delay(16L)
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        renderJob?.cancel()
        overlayView?.let { v ->
            runCatching { windowManager?.removeViewImmediate(v) }
        }
        overlayView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private class FluidBorderVisualizerView(context: Context) : View(context) {
        private val outerBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(28f, BlurMaskFilter.Blur.NORMAL)
        }
        private val midBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
        }
        private val coreWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }

        private val fluidPath = Path()
        private var bands: FloatArray = FloatArray(32)
        private var beatPulse: Float = 0f
        private var timePhase: Float = 0f

        init {
            // Software layer ensures BlurMaskFilter bloom renders reliably on overlay surfaces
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
            val maxReach = min(w, h) * (0.032f + beatPulse * 0.048f)
            val steps = 40

            fluidPath.reset()
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.5f + 0.5f * sin(t * 9f + timePhase * 1.4f)) * mag
                val x = t * w
                val y = ripple * maxReach
                if (i == 0) fluidPath.moveTo(x, y) else fluidPath.lineTo(x, y)
            }
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.5f + 0.5f * cos(t * 9f - timePhase * 1.2f)) * mag
                fluidPath.lineTo(w - ripple * maxReach, t * h)
            }
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.5f + 0.5f * sin(t * 9f + timePhase * 1.6f)) * mag
                fluidPath.lineTo((1f - t) * w, h - ripple * maxReach)
            }
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val mag = bands[(t * (bands.size - 1)).toInt().coerceIn(0, bands.lastIndex)]
                val ripple = (0.5f + 0.5f * cos(t * 9f + timePhase)) * mag
                fluidPath.lineTo(ripple * maxReach, (1f - t) * h)
            }
            fluidPath.close()

            outerBloomPaint.strokeWidth = d * (16f + beatPulse * 14f)
            outerBloomPaint.alpha = (90 + beatPulse * 110).toInt().coerceIn(70, 210)
            canvas.drawPath(fluidPath, outerBloomPaint)

            midBloomPaint.strokeWidth = d * (7f + beatPulse * 6f)
            midBloomPaint.alpha = (140 + beatPulse * 90).toInt().coerceIn(110, 235)
            canvas.drawPath(fluidPath, midBloomPaint)

            coreWavePaint.strokeWidth = d * 2.5f
            coreWavePaint.alpha = 240
            canvas.drawPath(fluidPath, coreWavePaint)
        }
    }

    companion object {
        const val ACTION_START = "com.lyricpulse.android.ACTION_START_BORDER"
        const val ACTION_STOP = "com.lyricpulse.android.ACTION_STOP_BORDER"
        private const val CHANNEL_ID = "lyricpulse_border_overlay"
        private const val NOTIFICATION_ID = 3002

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
