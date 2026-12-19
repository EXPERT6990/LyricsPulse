package com.lyricpulse.android.audio

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.visualizer.Radix2Fft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AudioPlaybackCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null
    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        mediaProjection = projection
        AndroidAudioHub.releaseVisualizer()
        AndroidAudioHub.isMediaProjectionActive = true
        startAudioRecordLoop(projection)

        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startAudioRecordLoop(projection: MediaProjection) {
        captureJob?.cancel()
        captureJob = serviceScope.launch {
            val sampleRate = 44_100
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val record = runCatching {
                AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setAudioPlaybackCaptureConfig(config)
                    .build()
            }.getOrNull()

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                AndroidAudioHub.isMediaProjectionActive = false
                AndroidAudioHub.startGlobalVisualizerFallback()
                stopSelf()
                return@launch
            }

            audioRecord = record
            val pcmBuffer = ShortArray(1024)
            var silentFrames = 0

            runCatching { record.startRecording() }
            while (isActive) {
                val read = record.read(pcmBuffer, 0, pcmBuffer.size)
                if (read > 0) {
                    var peak = 0
                    for (i in 0 until read) {
                        val absSample = kotlin.math.abs(pcmBuffer[i].toInt())
                        if (absSample > peak) peak = absSample
                    }
                    if (peak < 12) {
                        silentFrames++
                        if (silentFrames > 45) {
                            // DRM or paused audio: hand off cleanly to cadence fallback
                            AndroidAudioHub.publishCadenceFallback()
                        }
                    } else {
                        silentFrames = 0
                        val frame = Radix2Fft.pcmToSpectrumFrame(
                            samples = pcmBuffer,
                            sampleCount = read,
                            bandCount = AndroidAudioHub.requestedBandCount,
                            sampleRate = sampleRate,
                            captureMode = AudioCaptureMode.INTERNAL_PLAYBACK
                        )
                        AndroidAudioHub.publishFrame(frame)
                    }
                }
            }
        }
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Audio Capture Visualizer",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LyricPulse")
            .setContentText("Capturing internal playback audio for visualizer")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    override fun onDestroy() {
        captureJob?.cancel()
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        AndroidAudioHub.isMediaProjectionActive = false
        AndroidAudioHub.startGlobalVisualizerFallback()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.lyricpulse.android.ACTION_START_CAPTURE"
        const val ACTION_STOP = "com.lyricpulse.android.ACTION_STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "lyricpulse_capture"
        private const val NOTIFICATION_ID = 3001
    }
}
