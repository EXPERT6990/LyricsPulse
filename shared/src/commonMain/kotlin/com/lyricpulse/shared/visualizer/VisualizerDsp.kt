package com.lyricpulse.shared.visualizer

import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.SpectrumFrame
import kotlin.math.pow
import kotlin.math.sqrt

data class ProcessedSpectrum(
    val bands: FloatArray = FloatArray(64),
    val peaks: FloatArray = FloatArray(64),
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val trebleEnergy: Float = 0f,
    val beatPulse: Float = 0f,
    val overallIntensity: Float = 0f,
    val captureMode: AudioCaptureMode = AudioCaptureMode.CADENCE_FALLBACK
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProcessedSpectrum) return false
        return bands.contentEquals(other.bands) &&
            peaks.contentEquals(other.peaks) &&
            bassEnergy == other.bassEnergy &&
            midEnergy == other.midEnergy &&
            trebleEnergy == other.trebleEnergy &&
            beatPulse == other.beatPulse &&
            overallIntensity == other.overallIntensity &&
            captureMode == other.captureMode
    }

    override fun hashCode(): Int {
        var result = bands.contentHashCode()
        result = 31 * result + peaks.contentHashCode()
        result = 31 * result + bassEnergy.hashCode()
        result = 31 * result + midEnergy.hashCode()
        result = 31 * result + trebleEnergy.hashCode()
        result = 31 * result + beatPulse.hashCode()
        result = 31 * result + overallIntensity.hashCode()
        result = 31 * result + captureMode.hashCode()
        return result
    }
}

class VisualizerDspProcessor {
    private var smoothedBands: FloatArray = FloatArray(64)
    private var peakCaps: FloatArray = FloatArray(64)
    private var resampleScratch: FloatArray = FloatArray(64)
    private var outBandsA: FloatArray = FloatArray(64)
    private var outBandsB: FloatArray = FloatArray(64)
    private var outPeaksA: FloatArray = FloatArray(64)
    private var outPeaksB: FloatArray = FloatArray(64)
    private var flipBuffer: Boolean = false
    private var smoothedBeat: Float = 0f
    private var smoothedIntensity: Float = 0f

    fun process(frame: SpectrumFrame, config: VisualizerConfig): ProcessedSpectrum {
        val targetCount = config.resolutionBands.coerceIn(16, 256)
        if (smoothedBands.size != targetCount) {
            smoothedBands = FloatArray(targetCount)
            peakCaps = FloatArray(targetCount)
            resampleScratch = FloatArray(targetCount)
            outBandsA = FloatArray(targetCount)
            outBandsB = FloatArray(targetCount)
            outPeaksA = FloatArray(targetCount)
            outPeaksB = FloatArray(targetCount)
        }

        val resampled = resampleBandsZeroAlloc(frame.bands, targetCount)
        val alpha = (1f - config.smoothing.coerceIn(0f, 0.94f)).coerceIn(0.06f, 1f)
        val strength = config.strength.coerceIn(0.2f, 3.0f)
        val bassBoost = config.bassReactivity.coerceIn(0.5f, 2.5f)

        val bassEnd = (targetCount / 6).coerceAtLeast(1)
        val midEnd = (bassEnd + (targetCount / 3).coerceAtLeast(1)).coerceAtMost(targetCount)
        val trebleStart = (targetCount - (targetCount / 4).coerceAtLeast(1)).coerceIn(0, targetCount - 1)

        var sumSquares = 0f
        var bassSum = 0f
        var midSum = 0f
        var trebleSum = 0f

        val outBands = if (flipBuffer) outBandsA else outBandsB
        val outPeaks = if (flipBuffer) outPeaksA else outPeaksB
        flipBuffer = !flipBuffer

        for (i in 0 until targetCount) {
            val normPos = i.toFloat() / targetCount.coerceAtLeast(1)
            val freqWeight = if (normPos < 0.25f) {
                bassBoost
            } else {
                0.85f + (normPos * 0.35f)
            }
            val boosted = (resampled[i].coerceAtLeast(0f).pow(0.85f) * strength * freqWeight)
                .coerceIn(0f, 1f)

            val prev = smoothedBands[i]
            val nextVal = if (boosted > prev) {
                prev + (boosted - prev) * (alpha * 1.45f).coerceAtMost(1f)
            } else {
                prev + (boosted - prev) * alpha
            }
            val clamped = nextVal.coerceIn(0f, 1f)
            smoothedBands[i] = clamped
            outBands[i] = clamped
            sumSquares += clamped * clamped

            val peak = if (clamped >= peakCaps[i]) {
                clamped
            } else {
                (peakCaps[i] - 0.014f).coerceAtLeast(clamped)
            }
            peakCaps[i] = peak
            outPeaks[i] = peak

            if (i < bassEnd) bassSum += clamped
            if (i in bassEnd until midEnd) midSum += clamped
            if (i >= trebleStart) trebleSum += clamped
        }

        val bassAvg = bassSum / bassEnd.coerceAtLeast(1)
        val midCount = (midEnd - bassEnd).coerceAtLeast(1)
        val midAvg = midSum / midCount
        val trebleCount = (targetCount - trebleStart).coerceAtLeast(1)
        val trebleAvg = trebleSum / trebleCount
        val rmsEnergy = sqrt(sumSquares / targetCount.coerceAtLeast(1))

        val rawBeat = ((bassAvg * bassBoost) + frame.beatPulse * 0.35f).coerceIn(0f, 1f)
        smoothedBeat += (rawBeat - smoothedBeat) * 0.36f

        val rawIntensity = (rmsEnergy * 0.50f + bassAvg * 0.35f + frame.beatPulse * 0.30f).coerceIn(0f, 1f)
        val intensityAlpha = if (rawIntensity > smoothedIntensity) 0.44f else 0.20f
        smoothedIntensity = (smoothedIntensity + (rawIntensity - smoothedIntensity) * intensityAlpha).coerceIn(0f, 1f)

        return ProcessedSpectrum(
            bands = outBands,
            peaks = outPeaks,
            bassEnergy = bassAvg,
            midEnergy = midAvg,
            trebleEnergy = trebleAvg,
            beatPulse = smoothedBeat.coerceIn(0f, 1f),
            overallIntensity = smoothedIntensity,
            captureMode = frame.captureMode
        )
    }

    private fun resampleBandsZeroAlloc(source: FloatArray, targetCount: Int): FloatArray {
        if (source.isEmpty()) {
            resampleScratch.fill(0f, 0, targetCount)
            return resampleScratch
        }
        if (source.size == targetCount) return source
        val lastIdx = source.lastIndex
        for (idx in 0 until targetCount) {
            val srcPos = (idx.toFloat() / targetCount) * source.size
            val lowIdx = srcPos.toInt().coerceIn(0, lastIdx)
            val highIdx = (lowIdx + 1).coerceIn(0, lastIdx)
            val frac = srcPos - lowIdx
            resampleScratch[idx] = source[lowIdx] * (1f - frac) + source[highIdx] * frac
        }
        return resampleScratch
    }

    internal fun resampleBands(source: FloatArray, targetCount: Int): FloatArray {
        if (source.isEmpty()) return FloatArray(targetCount)
        if (source.size == targetCount) return source
        return FloatArray(targetCount) { idx ->
            val srcPos = (idx.toFloat() / targetCount) * source.size
            val lowIdx = srcPos.toInt().coerceIn(0, source.lastIndex)
            val highIdx = (lowIdx + 1).coerceIn(0, source.lastIndex)
            val frac = srcPos - lowIdx
            source[lowIdx] * (1f - frac) + source[highIdx] * frac
        }
    }
}
