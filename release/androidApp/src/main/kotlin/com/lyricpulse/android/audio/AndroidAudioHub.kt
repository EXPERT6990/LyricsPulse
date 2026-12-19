package com.lyricpulse.android.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import androidx.core.content.ContextCompat
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.visualizer.Radix2Fft
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AndroidAudioHub : AudioSpectrumCaptureProvider {
    private val _spectrumFlow = MutableStateFlow(SpectrumFrame())
    override val spectrumFlow: StateFlow<SpectrumFrame> = _spectrumFlow.asStateFlow()

    @Volatile
    var requestedBandCount: Int = 64
        private set

    @Volatile
    var isMediaProjectionActive: Boolean = false
        internal set

    private var visualizer: Visualizer? = null
    private var appContext: Context? = null

    fun attachContext(context: Context) {
        appContext = context.applicationContext
    }

    internal fun publishFrame(frame: SpectrumFrame) {
        _spectrumFlow.value = frame
    }

    internal fun publishCadenceFallback(bandCount: Int = requestedBandCount) {
        _spectrumFlow.value = SpectrumFrame(
            bands = FloatArray(bandCount),
            captureMode = AudioCaptureMode.CADENCE_FALLBACK
        )
    }

    override fun startCapture(bandCount: Int) {
        requestedBandCount = bandCount.coerceIn(16, 256)
        if (!isMediaProjectionActive) {
            startGlobalVisualizerFallback()
        }
    }

    override fun stopCapture() {
        releaseVisualizer()
        if (!isMediaProjectionActive) {
            publishCadenceFallback()
        }
    }

    fun startGlobalVisualizerFallback() {
        val ctx = appContext ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        if (visualizer != null || isMediaProjectionActive) return

        runCatching {
            val v = Visualizer(0).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int
                        ) = Unit

                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (fft != null && !isMediaProjectionActive) {
                                val frame = Radix2Fft.androidVisualizerFftToFrame(fft, requestedBandCount)
                                val hasSignal = frame.bands.any { it > 0.01f }
                                if (hasSignal) {
                                    publishFrame(frame)
                                } else {
                                    publishCadenceFallback(requestedBandCount)
                                }
                            }
                        }
                    },
                    Visualizer.getMaxCaptureRate() / 2,
                    false,
                    true
                )
                enabled = true
            }
            visualizer = v
        }.onFailure {
            releaseVisualizer()
            publishCadenceFallback(requestedBandCount)
        }
    }

    fun releaseVisualizer() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
    }
}
