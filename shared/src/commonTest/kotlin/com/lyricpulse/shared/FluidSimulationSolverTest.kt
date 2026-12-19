package com.lyricpulse.shared

import androidx.compose.ui.graphics.Color
import com.lyricpulse.shared.model.FluidSimConfig
import com.lyricpulse.shared.model.FluidSimQuality
import com.lyricpulse.shared.model.FluidVisualPreset
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.visualizer.FluidSimulationSolver
import com.lyricpulse.shared.visualizer.ProcessedSpectrum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FluidSimulationSolverTest {

    @Test
    fun fluidSolverStepsAllPresetsAndEmitsLuminousPixels() {
        val solver = FluidSimulationSolver(
            initialWidth = FluidSimQuality.ECO.gridWidth,
            initialHeight = FluidSimQuality.ECO.gridHeight
        )
        val spectrum = ProcessedSpectrum(
            bands = FloatArray(32) { idx -> if (idx < 8) 0.88f else 0.45f },
            peaks = FloatArray(32) { 0.9f },
            bassEnergy = 0.82f,
            midEnergy = 0.56f,
            trebleEnergy = 0.42f,
            beatPulse = 0.78f,
            overallIntensity = 0.74f,
            captureMode = AudioCaptureMode.INTERNAL_PLAYBACK
        )
        val palette = listOf(Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFFEC4899))

        FluidVisualPreset.entries.forEach { preset ->
            val cfg = FluidSimConfig(preset = preset, quality = FluidSimQuality.ECO)
            solver.splat(0.5f, 0.5f, 4f, -3f, 0.8f, 0.5f, 0.9f)
            repeat(4) { stepIdx ->
                solver.step(
                    dtSec = 0.016f,
                    timeSec = stepIdx * 0.016f,
                    spectrum = spectrum,
                    config = cfg,
                    palette = palette,
                    strength = 1.25f,
                    bassReactivity = 1.4f,
                    isPlaying = true,
                    isAodMode = false
                )
            }
            val nonZeroPixels = solver.pixels.count { it != 0 }
            assertTrue(nonZeroPixels > 10, "Preset $preset should produce glowing fluid pixels")
        }

        solver.resizeIfNeeded(FluidSimQuality.BALANCED.gridWidth, FluidSimQuality.BALANCED.gridHeight)
        assertEquals(FluidSimQuality.BALANCED.gridWidth * FluidSimQuality.BALANCED.gridHeight, solver.pixels.size)
    }
}
