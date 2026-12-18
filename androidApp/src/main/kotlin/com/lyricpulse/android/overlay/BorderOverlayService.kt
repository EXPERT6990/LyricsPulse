package com.lyricpulse.android.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import kotlin.math.sin

class BorderOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: BorderVisualizerView? = null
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
            .setContentTitle("LyricPulse Border Overlay")
            .setContentText("Rendering edge visualizer over other apps")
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

        val view = BorderVisualizerView(this)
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
                    view.updateSpectrum(synth, (0.35f + 0.45f * abs(sin(phase * 1.4f))).toFloat())
                } else {
                    view.updateSpectrum(frame.bands, frame.beatPulse)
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

    private class BorderVisualizerView(context: Context) : View(context) {
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(215, 56, 189, 248)
        }
        private var bands: FloatArray = FloatArray(32)
        private var beatPulse: Float = 0f
        private var gradient: SweepGradient? = null

        fun updateSpectrum(newBands: FloatArray, pulse: Float) {
            bands = newBands
            beatPulse = pulse
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                gradient = SweepGradient(
                    w / 2f,
                    h / 2f,
                    intArrayOf(
                        Color.argb(220, 56, 189, 248),
                        Color.argb(220, 37, 99, 235),
                        Color.argb(220, 125, 211, 252),
                        Color.argb(220, 56, 189, 248)
                    ),
                    null
                )
                borderPaint.shader = gradient
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val stroke = resources.displayMetrics.density * (4f + beatPulse * 10f)
            borderPaint.strokeWidth = stroke
            borderPaint.alpha = (90 + (beatPulse * 155)).toInt().coerceIn(60, 245)
            val inset = stroke / 2f
            canvas.drawRoundRect(
                inset,
                inset,
                w - inset,
                h - inset,
                resources.displayMetrics.density * 24f,
                resources.displayMetrics.density * 24f,
                borderPaint
            )

            // Side frequency ticks along left and right edges
            if (bands.isNotEmpty()) {
                val sideTicks = 24
                val stepY = h / sideTicks
                barPaint.strokeWidth = (stepY * 0.42f).coerceIn(3f, 12f)
                val maxReach = w * 0.048f
                for (i in 0 until sideTicks) {
                    val bIdx = (i * bands.size / sideTicks).coerceIn(0, bands.lastIndex)
                    val reach = (6f + bands[bIdx] * maxReach)
                    val y = i * stepY + stepY / 2f
                    canvas.drawLine(0f, y, reach, y, barPaint)
                    canvas.drawLine(w, y, w - reach, y, barPaint)
                }
            }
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
