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
enum class LyricFocusMode {
    SIMPMUSIC_DEPTH_BLUR,
    INSIDE_ROUND_VISUALIZER,
    STANDARD
}

@Serializable
enum class VisualizerStyle {
    NCS_RADIAL,
    SPECTRUM_BARS,
    DUAL_MIRROR_WAVE,
    BORDER_PULSE
}

@Serializable
enum class NcsVisualStyle {
    PARTICLE_MESH,
    SINGLE_FLUID_RING
}

@Serializable
enum class VisualizerReactivityMode {
    ADAPTIVE_INTENSITY,
    FREQUENCY,
    HYBRID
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
    val ncsStyle: NcsVisualStyle = NcsVisualStyle.PARTICLE_MESH,
    val reactivityMode: VisualizerReactivityMode = VisualizerReactivityMode.ADAPTIVE_INTENSITY,
    val resolutionBands: Int = 64,
    val strength: Float = 1.0f,
    val bassReactivity: Float = 1.25f,
    val smoothing: Float = 0.72f,
    val themeId: String = "ncs_electric_cyan",
    val glowIntensity: Float = 0.90f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val scale: Float = 1.0f
) {
    init {
        require(resolutionBands in 16..512) { "Resolution bands must be between 16 and 512." }
    }
}

@Serializable
data class AodCustomSettings(
    val useCustomSettings: Boolean = false,
    val displayMode: StageDisplayMode = StageDisplayMode.VISUALIZER_AND_LYRICS,
    val visualizerStyle: VisualizerStyle = VisualizerStyle.NCS_RADIAL,
    val ncsStyle: NcsVisualStyle = NcsVisualStyle.PARTICLE_MESH,
    val lyricStyle: LyricVisualStyle = LyricVisualStyle.CLASSIC_HIGHLIGHT,
    val lyricFocusMode: LyricFocusMode = LyricFocusMode.SIMPMUSIC_DEPTH_BLUR,
    val themeId: String = "oled_monochrome",
    val targetFps: TargetFps = TargetFps.FPS_45,
    val dimAlpha: Float = 0.86f
)

@Serializable
data class StagePreferences(
    val displayMode: StageDisplayMode = StageDisplayMode.VISUALIZER_AND_LYRICS,
    val targetFps: TargetFps = TargetFps.FPS_60,
    val lyricStyle: LyricVisualStyle = LyricVisualStyle.LIQUID_CRYSTAL,
    val lyricFocusMode: LyricFocusMode = LyricFocusMode.SIMPMUSIC_DEPTH_BLUR,
    val backgroundStyle: BackgroundStyle = BackgroundStyle.SONG_ARTWORK_BLUR,
    val customBackgroundUri: String? = null,
    val customBackgroundIsGif: Boolean = false,
    val controlsAutoHideMs: Long = 3_000L,
    val keepScreenOn: Boolean = true,
    val defaultLyricOffsetMs: Long = 0L,
    val visualizerConfig: VisualizerConfig = VisualizerConfig(),
    val aodCustomSettings: AodCustomSettings = AodCustomSettings()
) {
    fun resolveForStage(isAodMode: Boolean): StagePreferences {
        val base = if (!isAodMode || !aodCustomSettings.useCustomSettings) {
            this
        } else {
            copy(
                displayMode = aodCustomSettings.displayMode,
                targetFps = aodCustomSettings.targetFps,
                lyricStyle = aodCustomSettings.lyricStyle,
                lyricFocusMode = aodCustomSettings.lyricFocusMode,
                backgroundStyle = BackgroundStyle.OLED_PURE_BLACK,
                visualizerConfig = visualizerConfig.copy(
                    style = aodCustomSettings.visualizerStyle,
                    ncsStyle = aodCustomSettings.ncsStyle,
                    themeId = aodCustomSettings.themeId
                )
            )
        }
        val effectiveFocus = if (
            base.lyricFocusMode == LyricFocusMode.INSIDE_ROUND_VISUALIZER &&
            base.visualizerConfig.style != VisualizerStyle.NCS_RADIAL
        ) {
            LyricFocusMode.SIMPMUSIC_DEPTH_BLUR
        } else {
            base.lyricFocusMode
        }
        return if (effectiveFocus != base.lyricFocusMode) base.copy(lyricFocusMode = effectiveFocus) else base
    }
}
