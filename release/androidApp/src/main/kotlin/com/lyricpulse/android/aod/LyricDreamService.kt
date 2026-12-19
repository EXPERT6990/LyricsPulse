package com.lyricpulse.android.aod

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.service.dreams.DreamService
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import com.lyricpulse.android.audio.AndroidAudioHub
import com.lyricpulse.android.data.AndroidPersistence
import com.lyricpulse.android.media.AndroidNowPlayingHub
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.sync.SyncClockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LyricDreamService : DreamService() {

    private val dreamScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var renderJob: Job? = null
    private var lastResolvedKey: String? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false

        AndroidNowPlayingHub.attachContext(this)
        AndroidNowPlayingHub.startListening()

        val view = DreamStageView(this)
        setContentView(view)

        val repo = LyricsRepository(cacheStore = AndroidPersistence.createTrackStore(applicationContext))
        val clock = SyncClockEngine()

        renderJob = dreamScope.launch {
            var tick = 0
            while (isActive) {
                val pb = AndroidNowPlayingHub.playbackState.value
                clock.updatePlayback(pb)

                if (pb.hasActiveTrack) {
                    val key = LyricsRepository.buildTrackKey(pb.title, pb.artist)
                    if (key != lastResolvedKey) {
                        lastResolvedKey = key
                        repo.resolveLyrics(pb.title, pb.artist, pb.album, pb.durationMs)
                            .onSuccess { track -> clock.updateTrack(track) }
                    }
                }

                val snap = clock.emitCurrentSnapshot()
                val beat = AndroidAudioHub.spectrumFlow.value.beatPulse
                val shiftX = ((tick / 900) % 5 - 2) * 4f
                val shiftY = (((tick / 1800) % 5) - 2) * 4f
                view.updateState(
                    title = pb.title.ifBlank { "LyricPulse AOD" },
                    artist = pb.artist,
                    activeLine = snap.activeLine?.text.orEmpty(),
                    beatPulse = beat,
                    shiftX = shiftX,
                    shiftY = shiftY
                )
                tick++
                delay(33L)
            }
        }
    }

    override fun onDetachedFromWindow() {
        renderJob?.cancel()
        dreamScope.cancel()
        super.onDetachedFromWindow()
    }

    private class DreamStageView(context: Context) : View(context) {
        private val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 248, 250, 252)
            textSize = resources.displayMetrics.scaledDensity * 24f
        }
        private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 148, 163, 184)
            textSize = resources.displayMetrics.scaledDensity * 14f
            textAlign = Paint.Align.CENTER
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.displayMetrics.density * 2.5f
            color = Color.argb(140, 56, 189, 248)
        }

        private var titleText = "LyricPulse AOD"
        private var artistText = ""
        private var lyricText = ""
        private var beat = 0f
        private var ox = 0f
        private var oy = 0f

        fun updateState(
            title: String,
            artist: String,
            activeLine: String,
            beatPulse: Float,
            shiftX: Float,
            shiftY: Float
        ) {
            titleText = title
            artistText = artist
            lyricText = activeLine
            beat = beatPulse
            ox = shiftX
            oy = shiftY
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.BLACK)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w / 2f + ox
            val cy = h / 2f + oy

            val radius = (minOf(w, h) * 0.24f) * (1f + beat * 0.14f)
            canvas.drawCircle(cx, cy, radius, haloPaint)

            val displayLyric = lyricText.ifBlank { titleText }
            val maxTextWidth = (w * 0.8f).toInt().coerceAtLeast(100)
            val layout = StaticLayout.Builder
                .obtain(displayLyric, 0, displayLyric.length, linePaint, maxTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()

            canvas.save()
            canvas.translate(cx - maxTextWidth / 2f, cy - layout.height / 2f)
            layout.draw(canvas)
            canvas.restore()

            val sub = if (artistText.isNotBlank()) "$titleText · $artistText" else "Screen Saver AOD"
            canvas.drawText(sub, cx, cy + layout.height / 2f + resources.displayMetrics.density * 36f, metaPaint)
        }
    }
}
