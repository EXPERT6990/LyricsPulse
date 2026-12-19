package com.lyricpulse.shared.visualizer

import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.SpectrumFrame
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Radix2Fft {
    private const val FFT_SIZE = 1024
    private val hannWindow1024 = FloatArray(FFT_SIZE) { i ->
        0.5f * (1f - cos((2.0 * PI * i) / (FFT_SIZE - 1)).toFloat())
    }

    /**
     * Converts 16-bit mono PCM samples into log-spaced normalized spectrum bands.
     */
    fun pcmToSpectrumFrame(
        samples: ShortArray,
        sampleCount: Int,
        bandCount: Int,
        sampleRate: Int = 44100,
        captureMode: AudioCaptureMode = AudioCaptureMode.INTERNAL_PLAYBACK
    ): SpectrumFrame {
        val n = FFT_SIZE
        val count = sampleCount.coerceAtMost(n)
        if (count <= 0) {
            return SpectrumFrame(bands = FloatArray(bandCount), captureMode = captureMode)
        }

        val real = FloatArray(n)
        val imag = FloatArray(n)
        if (count == n) {
            for (i in 0 until n) {
                real[i] = (samples[i] / 32768f) * hannWindow1024[i]
            }
        } else {
            val denom = (count - 1).coerceAtLeast(1)
            for (i in 0 until count) {
                val window = 0.5f * (1f - cos((2.0 * PI * i) / denom).toFloat())
                real[i] = (samples[i] / 32768f) * window
            }
        }

        fftInPlace(real, imag)

        val nyquist = sampleRate / 2f
        val halfN = n / 2
        val minFreq = 35f
        val maxFreq = 16_000f.coerceAtMost(nyquist)
        val logMin = ln(minFreq)
        val logSpan = ln(maxFreq) - logMin
        val normScale = 1f / (n / 4f)
        val ln13 = ln(13f)

        val bands = FloatArray(bandCount) { b ->
            val fLow = kotlin.math.exp(logMin + logSpan * (b.toFloat() / bandCount))
            val fHigh = kotlin.math.exp(logMin + logSpan * ((b + 1).toFloat() / bandCount))
            val binStart = ((fLow / nyquist) * halfN).toInt().coerceIn(1, halfN - 1)
            val binEnd = ((fHigh / nyquist) * halfN).toInt().coerceIn(binStart, halfN - 1)

            var maxMag = 0f
            for (bin in binStart..binEnd) {
                val mag = hypot(real[bin], imag[bin]) * normScale
                if (mag > maxMag) maxMag = mag
            }
            // Gentle logarithmic compression so quiet & loud frequencies both visualize smoothly
            (ln(1f + maxMag * 12f) / ln13).pow(0.85f).coerceIn(0f, 1f)
        }

        return buildFrameFromBands(bands, captureMode)
    }

    /**
     * Converts Android Visualizer.getFft() byte array into normalized bands.
     */
    fun androidVisualizerFftToFrame(
        fftBytes: ByteArray,
        bandCount: Int
    ): SpectrumFrame {
        if (fftBytes.size < 4) {
            return SpectrumFrame(bands = FloatArray(bandCount), captureMode = AudioCaptureMode.GLOBAL_VISUALIZER)
        }
        val binCount = fftBytes.size / 2
        val magnitudes = FloatArray(binCount)
        magnitudes[0] = kotlin.math.abs(fftBytes[0].toInt()).toFloat() / 128f
        for (k in 1 until binCount) {
            val re = fftBytes[2 * k].toFloat()
            val im = fftBytes[2 * k + 1].toFloat()
            magnitudes[k] = (sqrt(re * re + im * im) / 128f).coerceIn(0f, 1.5f)
        }

        val ln10 = ln(10f)
        val bands = FloatArray(bandCount) { idx ->
            val t0 = (idx.toFloat() / bandCount).pow(1.6f)
            val t1 = ((idx + 1).toFloat() / bandCount).pow(1.6f)
            val b0 = (t0 * (binCount - 1)).toInt().coerceIn(1, binCount - 1)
            val b1 = (t1 * (binCount - 1)).toInt().coerceIn(b0, binCount - 1)
            var peak = 0f
            for (b in b0..b1) {
                if (magnitudes[b] > peak) peak = magnitudes[b]
            }
            (ln(1f + peak * 9f) / ln10).coerceIn(0f, 1f)
        }
        return buildFrameFromBands(bands, AudioCaptureMode.GLOBAL_VISUALIZER)
    }

    private fun buildFrameFromBands(bands: FloatArray, mode: AudioCaptureMode): SpectrumFrame {
        val len = bands.size.coerceAtLeast(1)
        val bassEnd = (len / 6).coerceAtLeast(1)
        val midEnd = (len / 2).coerceAtLeast(bassEnd + 1).coerceAtMost(len)
        var bassSum = 0f
        var midSum = 0f
        var trebleSum = 0f
        for (i in 0 until len) {
            val v = bands[i]
            when {
                i < bassEnd -> bassSum += v
                i < midEnd -> midSum += v
                else -> trebleSum += v
            }
        }
        val bass = bassSum / bassEnd.coerceAtLeast(1)
        val mid = midSum / (midEnd - bassEnd).coerceAtLeast(1)
        val trebleCount = (len - midEnd)
        val treble = if (trebleCount > 0) trebleSum / trebleCount else 0f
        return SpectrumFrame(
            bands = bands,
            bassEnergy = bass,
            midEnergy = mid,
            trebleEnergy = treble,
            beatPulse = (bass * 1.2f).coerceIn(0f, 1f),
            captureMode = mode
        )
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                val half = len / 2
                for (k in 0 until half) {
                    val uRe = real[i + k]
                    val uIm = imag[i + k]
                    val vRe = real[i + k + half] * wRe - imag[i + k + half] * wIm
                    val vIm = real[i + k + half] * wIm + imag[i + k + half] * wRe

                    real[i + k] = uRe + vRe
                    imag[i + k] = uIm + vIm
                    real[i + k + half] = uRe - vRe
                    imag[i + k + half] = uIm - vIm

                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
