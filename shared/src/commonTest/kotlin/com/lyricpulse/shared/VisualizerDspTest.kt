package com.lyricpulse.shared

import com.lyricpulse.shared.model.VisualizerConfig
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.visualizer.VisualizerDspProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisualizerDspTest {

    @Test
    fun resamplesBandsToConfiguredResolutionAndAppliesSmoothing() {
        val dsp = VisualizerDspProcessor()
        val input = SpectrumFrame(
            bands = FloatArray(32) { idx -> if (idx < 8) 0.9f else 0.3f },
            beatPulse = 0.8f,
            captureMode = AudioCaptureMode.INTERNAL_PLAYBACK
        )

        val config128 = VisualizerConfig(
            style = VisualizerStyle.NCS_RADIAL,
            reactivityMode = VisualizerReactivityMode.ADAPTIVE_INTENSITY,
            resolutionBands = 128,
            strength = 1.1f,
            bassReactivity = 1.3f,
            smoothing = 0.6f
        )

        val processed = dsp.process(input, config128)
        assertEquals(128, processed.bands.size)
        assertEquals(128, processed.peaks.size)
        assertTrue(processed.bassEnergy > processed.trebleEnergy)
        assertTrue(processed.overallIntensity > 0.1f)
        assertEquals(AudioCaptureMode.INTERNAL_PLAYBACK, processed.captureMode)
    }
}
