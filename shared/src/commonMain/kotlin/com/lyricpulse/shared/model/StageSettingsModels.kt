package com.lyricpulse.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class TargetFps(val fps: Int) {
    FPS_45(45),
    FPS_60(60),
    FPS_90(90),
    FPS_120(120);

    val frameIntervalMs: Long
        get() = (1000.0 / fps).toLong().coerceAtLeast(1L)
}

@Serializable
enum class StageDisplayMode {
    VISUALIZER_AND_LYRICS,
    VISUALIZER_ONLY,
    LYRICS_ONLY
}

@Serializable
enum class LyricVisualStyle {
    LIQUID_CRYSTAL,
    DYNAMIC_RAISING,
    CLASSIC_HIGHLIGHT,
    POPPING_UP
}

@Serializable
enum class VisualizerStyle {
    NCS_RADIAL,
    SPECTRUM_BARS,
    DUAL_MIRROR_WAVE,
    BORDER_PULSE
}

@Serializable
enum class BackgroundStyle {
    SONG_ARTWORK_BLUR,
    CUSTOM_IMAGE_OR_GIF,
    OLED_PURE_BLACK,
    THEME_GRADIENT
}

@Serializable
data class VisualizerConfig(
    val style: VisualizerStyle = VisualizerStyle.NCS_RADIAL,
    val resolutionBands: Int = 64,
    val strength: Float = 1.0f,
    val bassReactivity: Float = 1.25f,
    val smoothing: Float = 0.72f,
    val themeId: String = "ncs_electric_cyan",
    val glowIntensity: Float = 0.85f
) {
    init {
        require(resolutionBands in 16..512) { "Resolution bands must be between 16 and 512." }
    }
}

@Serializable
data class StagePreferences(
    val displayMode: StageDisplayMode = StageDisplayMode.VISUALIZER_AND_LYRICS,
    val targetFps: TargetFps = TargetFps.FPS_60,
    val lyricStyle: LyricVisualStyle = LyricVisualStyle.LIQUID_CRYSTAL,
    val backgroundStyle: BackgroundStyle = BackgroundStyle.SONG_ARTWORK_BLUR,
    val customBackgroundUri: String? = null,
    val customBackgroundIsGif: Boolean = false,
    val controlsAutoHideMs: Long = 3_000L,
    val keepScreenOn: Boolean = true,
    val visualizerConfig: VisualizerConfig = VisualizerConfig()
)
