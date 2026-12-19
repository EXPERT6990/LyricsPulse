package com.lyricpulse.shared.platform

import com.lyricpulse.shared.model.EdgeVisualizerConfig
import kotlinx.coroutines.flow.StateFlow

enum class AudioCaptureMode {
    INTERNAL_PLAYBACK,
    GLOBAL_VISUALIZER,
    CADENCE_FALLBACK
}

enum class DisplayWindowMode {
    WINDOWED,
    BORDERLESS_FULLSCREEN,
    ALWAYS_ON_DISPLAY
}

data class PlaybackState(
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val updatedAtMonotonicMs: Long = 0L,
    val sourceApp: String = "unknown"
) {
    val hasActiveTrack: Boolean
        get() = title.isNotBlank()
}

data class SpectrumFrame(
    val bands: FloatArray = FloatArray(64),
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val trebleEnergy: Float = 0f,
    val beatPulse: Float = 0f,
    val captureMode: AudioCaptureMode = AudioCaptureMode.CADENCE_FALLBACK
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectrumFrame) return false
        return bands.contentEquals(other.bands) &&
            bassEnergy == other.bassEnergy &&
            midEnergy == other.midEnergy &&
            trebleEnergy == other.trebleEnergy &&
            beatPulse == other.beatPulse &&
            captureMode == other.captureMode
    }

    override fun hashCode(): Int {
        var result = bands.contentHashCode()
        result = 31 * result + bassEnergy.hashCode()
        result = 31 * result + midEnergy.hashCode()
        result = 31 * result + trebleEnergy.hashCode()
        result = 31 * result + beatPulse.hashCode()
        result = 31 * result + captureMode.hashCode()
        return result
    }
}

interface NowPlayingProvider {
    val playbackState: StateFlow<PlaybackState>
    fun startListening()
    fun stopListening()
    fun togglePlayPause() {}
    fun seekTo(positionMs: Long) {}
    fun refreshSession() {}
}

interface AudioSpectrumCaptureProvider {
    val spectrumFlow: StateFlow<SpectrumFrame>
    fun startCapture(bandCount: Int)
    fun stopCapture()
}

interface PlatformDisplayController {
    val currentMode: StateFlow<DisplayWindowMode>
    fun setKeepScreenOn(enabled: Boolean)
    fun setDisplayMode(mode: DisplayWindowMode)
    fun setBorderOverlayEnabled(enabled: Boolean)
    fun updateOverlayPreferences(
        themeId: String,
        strength: Float,
        bassReactivity: Float,
        smoothing: Float,
        glowIntensity: Float,
        resolutionBands: Int,
        targetFps: Int,
        adaptiveMode: Boolean,
        edgeConfig: EdgeVisualizerConfig = EdgeVisualizerConfig()
    ) {}
}

data class PlatformCapabilitiesBridge(
    val hasNotificationAccess: () -> Boolean = { true },
    val hasOverlayPermission: () -> Boolean = { true },
    val isAudioCaptureActive: () -> Boolean = { false },
    val isCustomAodEnabled: () -> Boolean = { false },
    val onRequestNotificationAccess: (() -> Unit)? = null,
    val onRequestAudioCapture: (() -> Unit)? = null,
    val onRequestOverlayPermission: (() -> Unit)? = null,
    val onToggleCustomAod: ((Boolean) -> Unit)? = null
)
