package com.lyricpulse.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyricpulse.shared.model.BackgroundStyle
import com.lyricpulse.shared.model.EdgeColorMode
import com.lyricpulse.shared.model.EdgeVisualizerStyle
import com.lyricpulse.shared.model.FluidSimQuality
import com.lyricpulse.shared.model.FluidVisualPreset
import com.lyricpulse.shared.model.LyricFocusMode
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.LyricVisualStyle
import com.lyricpulse.shared.model.NcsVisualStyle
import com.lyricpulse.shared.model.StageDisplayMode
import com.lyricpulse.shared.model.StagePreferences
import com.lyricpulse.shared.model.TargetFps
import com.lyricpulse.shared.model.VisualizerReactivityMode
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.platform.DisplayWindowMode
import com.lyricpulse.shared.platform.PlatformCapabilitiesBridge
import com.lyricpulse.shared.ui.components.StageIcons
import com.lyricpulse.shared.ui.theme.VisualizerTheme
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import kotlin.math.roundToInt

private enum class SettingsTab(val label: String) {
    VISUALIZER("Visualizer"),
    LYRICS("Lyrics"),
    SCREEN_AOD("Screen & AOD"),
    LIBRARY("Library")
}

@Composable
fun StageSettingsOverlay(
    preferences: StagePreferences,
    theme: VisualizerTheme,
    currentTrack: LyricTrack?,
    savedLibrary: List<LyricTrack>,
    displayMode: DisplayWindowMode,
    borderOverlayEnabled: Boolean,
    customAodEnabled: Boolean,
    platformBridge: PlatformCapabilitiesBridge = PlatformCapabilitiesBridge(),
    onUpdatePreferences: (StagePreferences) -> Unit,
    onSearchAndLoad: (title: String, artist: String) -> Unit,
    onImportLyrics: (title: String, artist: String, rawText: String) -> Unit,
    onLoadDemoTrack: () -> Unit,
    onRefreshLyrics: () -> Unit,
    onRefreshNowPlaying: () -> Unit,
    onResetSettings: () -> Unit,
    onStartStageReposition: () -> Unit,
    onSelectSavedTrack: (LyricTrack) -> Unit,
    onSaveCurrentTrack: () -> Unit,
    onSetDisplayWindowMode: (DisplayWindowMode) -> Unit,
    onSetBorderOverlay: (Boolean) -> Unit,
    onSetCustomAod: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(SettingsTab.VISUALIZER) }
    var searchTitle by remember(currentTrack?.id) { mutableStateOf(currentTrack?.title.orEmpty()) }
    var searchArtist by remember(currentTrack?.id) { mutableStateOf(currentTrack?.artist.orEmpty()) }
    var customBgUri by remember(preferences.customBackgroundUri) { mutableStateOf(preferences.customBackgroundUri.orEmpty()) }
    var rawImportText by remember { mutableStateOf("") }

    val isNcsSelected = preferences.visualizerConfig.style == VisualizerStyle.NCS_RADIAL

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.64f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.CenterEnd
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight()
                .background(theme.surfaceColor.copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.12f))
                .clickable(enabled = false) {}
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Stage Settings",
                    color = theme.lyricActiveColor,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                    Icon(StageIcons.Close, contentDescription = "Close settings", tint = theme.lyricActiveColor)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Organized Tab Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SettingsTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) theme.primaryAccent else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) Color.Black else theme.lyricActiveColor.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Scrollable Tab Body
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when (activeTab) {
                    SettingsTab.VISUALIZER -> {
                        SectionHeader("Stage Visibility", theme)
                        SegmentedOptionRow(
                            options = listOf(
                                StageDisplayMode.VISUALIZER_AND_LYRICS to "Both",
                                StageDisplayMode.VISUALIZER_ONLY to "Visualizer",
                                StageDisplayMode.LYRICS_ONLY to "Lyrics"
                            ),
                            selected = preferences.displayMode,
                            theme = theme,
                            onSelect = { onUpdatePreferences(preferences.copy(displayMode = it)) }
                        )

                        SectionHeader("Visualizer Engine (Single Active)", theme)
                        SegmentedOptionRow(
                            options = listOf(
                                VisualizerStyle.BORDER_PULSE to "Fluid Edge",
                                VisualizerStyle.FLUID_SIMULATION to "Fluid Sim",
                                VisualizerStyle.NCS_RADIAL to "NCS Sphere",
                                VisualizerStyle.SPECTRUM_BARS to "Bars",
                                VisualizerStyle.DUAL_MIRROR_WAVE to "Wave"
                            ),
                            selected = preferences.visualizerConfig.style,
                            theme = theme,
                            onSelect = { chosenStyle ->
                                val nextFocus = if (
                                    chosenStyle != VisualizerStyle.NCS_RADIAL &&
                                    preferences.lyricFocusMode == LyricFocusMode.INSIDE_ROUND_VISUALIZER
                                ) {
                                    LyricFocusMode.SIMPMUSIC_DEPTH_BLUR
                                } else {
                                    preferences.lyricFocusMode
                                }
                                onUpdatePreferences(
                                    preferences.copy(
                                        lyricFocusMode = nextFocus,
                                        visualizerConfig = preferences.visualizerConfig.copy(style = chosenStyle)
                                    )
                                )
                            }
                        )

                        if (isNcsSelected) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .border(1.dp, theme.primaryAccent.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SectionHeader("NCS Sphere Options", theme)
                                Text("NCS Style", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        NcsVisualStyle.PARTICLE_MESH to "Particle Mesh",
                                        NcsVisualStyle.SINGLE_FLUID_RING to "Fluid Bloom Ring"
                                    ),
                                    selected = preferences.visualizerConfig.ncsStyle,
                                    theme = theme,
                                    onSelect = { ncsStyle ->
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(ncsStyle = ncsStyle)
                                            )
                                        )
                                    }
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("Inside Circle Lyrics", color = theme.lyricActiveColor, fontSize = 14.sp)
                                        Text(
                                            text = "Keep lyrics sharp inside the circle and blurred outside",
                                            color = theme.lyricInactiveColor,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = preferences.lyricFocusMode == LyricFocusMode.INSIDE_ROUND_VISUALIZER,
                                        onCheckedChange = { enabled ->
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    lyricFocusMode = if (enabled) {
                                                        LyricFocusMode.INSIDE_ROUND_VISUALIZER
                                                    } else {
                                                        LyricFocusMode.SIMPMUSIC_DEPTH_BLUR
                                                    }
                                                )
                                            )
                                        }
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = onStartStageReposition,
                                        colors = ButtonDefaults.buttonColors(containerColor = theme.primaryAccent),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Drag / Pinch on Stage", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Button(
                                        onClick = {
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        centerX = 0.5f,
                                                        centerY = 0.5f,
                                                        scale = 1.0f
                                                    )
                                                )
                                            )
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f))
                                    ) {
                                        Text("Recenter", color = theme.lyricActiveColor, fontSize = 12.sp)
                                    }
                                }

                                SliderControl(
                                    label = "Round Visualizer Size",
                                    valueText = "${(preferences.visualizerConfig.scale * 100).roundToInt()}%",
                                    value = preferences.visualizerConfig.scale,
                                    range = 0.45f..1.85f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(scale = it))
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Horizontal Position",
                                    valueText = "${(preferences.visualizerConfig.centerX * 100).roundToInt()}%",
                                    value = preferences.visualizerConfig.centerX,
                                    range = 0.15f..0.85f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(centerX = it))
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Vertical Position",
                                    valueText = "${(preferences.visualizerConfig.centerY * 100).roundToInt()}%",
                                    value = preferences.visualizerConfig.centerY,
                                    range = 0.15f..0.85f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(centerY = it))
                                        )
                                    }
                                )
                            }
                        }

                        if (preferences.visualizerConfig.style == VisualizerStyle.BORDER_PULSE) {
                            val ec = preferences.visualizerConfig.edgeConfig
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .border(1.dp, theme.primaryAccent.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SectionHeader("Fluid Edge Options", theme)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("Keep Showing Over Other Apps", color = theme.lyricActiveColor, fontSize = 14.sp)
                                        Text(
                                            text = "Shows right now in-app, and keeps displaying around screen borders when switching or closing LyricPulse",
                                            color = theme.lyricInactiveColor,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = borderOverlayEnabled,
                                        onCheckedChange = { enabled ->
                                            if (enabled && !platformBridge.hasOverlayPermission() && platformBridge.onRequestOverlayPermission != null) {
                                                platformBridge.onRequestOverlayPermission.invoke()
                                            } else {
                                                onSetBorderOverlay(enabled)
                                            }
                                        }
                                    )
                                }

                                Text("Edge Effect Style", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        EdgeVisualizerStyle.FLUID_CURTAIN to "Fluid Bloom",
                                        EdgeVisualizerStyle.PIXEL_DISTORTION to "Pixel Warp",
                                        EdgeVisualizerStyle.PLASMA_SPIKES to "Plasma Spikes"
                                    ),
                                    selected = ec.style,
                                    theme = theme,
                                    onSelect = { edgeStyle ->
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(style = edgeStyle)
                                                )
                                            )
                                        )
                                    }
                                )

                                Text("Edge Color Mode", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        EdgeColorMode.RAINBOW_FLOW to "Rainbow",
                                        EdgeColorMode.RGB_CYCLE to "RGB Cycle",
                                        EdgeColorMode.THEME to "Theme",
                                        EdgeColorMode.CUSTOM_RGB to "Custom RGB"
                                    ),
                                    selected = ec.colorMode,
                                    theme = theme,
                                    onSelect = { colorMode ->
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(colorMode = colorMode)
                                                )
                                            )
                                        )
                                    }
                                )

                                if (ec.colorMode == EdgeColorMode.RAINBOW_FLOW || ec.colorMode == EdgeColorMode.RGB_CYCLE) {
                                    SliderControl(
                                        label = "RGB / Rainbow Flow Speed",
                                        valueText = "${(ec.colorSpeed * 100).roundToInt()}%",
                                        value = ec.colorSpeed,
                                        range = 0.0f..3.0f,
                                        theme = theme,
                                        onValueChange = { speed ->
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        edgeConfig = ec.copy(colorSpeed = speed)
                                                    )
                                                )
                                            )
                                        }
                                    )
                                }

                                if (ec.colorMode == EdgeColorMode.CUSTOM_RGB) {
                                    val presetSwatches = listOf(
                                        0xFF00E5FFL,
                                        0xFFFF2A6DL,
                                        0xFF00FF87L,
                                        0xFFFFD500L,
                                        0xFF7C4DFFL,
                                        0xFFFF4D4DL,
                                        0xFFFFFFFFL
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        presetSwatches.forEach { argb ->
                                            val isSwatchSelected = ec.customColorArgb == argb
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(argb.toInt()))
                                                    .border(
                                                        width = if (isSwatchSelected) 2.5.dp else 1.dp,
                                                        color = if (isSwatchSelected) Color.White else Color.White.copy(alpha = 0.35f),
                                                        shape = CircleShape
                                                    )
                                                    .clickable {
                                                        onUpdatePreferences(
                                                            preferences.copy(
                                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                                    edgeConfig = ec.copy(customColorArgb = argb)
                                                                )
                                                            )
                                                        )
                                                    }
                                            )
                                        }
                                    }

                                    val rInt = ((ec.customColorArgb shr 16) and 0xFF).toInt()
                                    val gInt = ((ec.customColorArgb shr 8) and 0xFF).toInt()
                                    val bInt = (ec.customColorArgb and 0xFF).toInt()
                                    fun buildArgb(r: Int, g: Int, b: Int): Long =
                                        (0xFFL shl 24) or ((r.coerceIn(0, 255).toLong()) shl 16) or ((g.coerceIn(0, 255).toLong()) shl 8) or b.coerceIn(0, 255).toLong()

                                    SliderControl(
                                        label = "Red Channel",
                                        valueText = "$rInt",
                                        value = rInt.toFloat(),
                                        range = 0f..255f,
                                        theme = theme,
                                        onValueChange = {
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        edgeConfig = ec.copy(customColorArgb = buildArgb(it.roundToInt(), gInt, bInt))
                                                    )
                                                )
                                            )
                                        }
                                    )
                                    SliderControl(
                                        label = "Green Channel",
                                        valueText = "$gInt",
                                        value = gInt.toFloat(),
                                        range = 0f..255f,
                                        theme = theme,
                                        onValueChange = {
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        edgeConfig = ec.copy(customColorArgb = buildArgb(rInt, it.roundToInt(), bInt))
                                                    )
                                                )
                                            )
                                        }
                                    )
                                    SliderControl(
                                        label = "Blue Channel",
                                        valueText = "$bInt",
                                        value = bInt.toFloat(),
                                        range = 0f..255f,
                                        theme = theme,
                                        onValueChange = {
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        edgeConfig = ec.copy(customColorArgb = buildArgb(rInt, gInt, it.roundToInt()))
                                                    )
                                                )
                                            )
                                        }
                                    )
                                }

                                SliderControl(
                                    label = "Edge Audio Reactivity",
                                    valueText = "${(ec.reactivityGain * 100).roundToInt()}%",
                                    value = ec.reactivityGain,
                                    range = 0.5f..3.0f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(reactivityGain = it)
                                                )
                                            )
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Border Thickness & Reach",
                                    valueText = "${(ec.borderThickness * 100).roundToInt()}%",
                                    value = ec.borderThickness,
                                    range = 0.45f..2.5f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(borderThickness = it)
                                                )
                                            )
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Center Pixel Distortion",
                                    valueText = "${(ec.centerDistortionStrength * 100).roundToInt()}%",
                                    value = ec.centerDistortionStrength,
                                    range = 0.0f..2.0f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(centerDistortionStrength = it)
                                                )
                                            )
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Pixel Distortion Size",
                                    valueText = "${(ec.pixelSize * 100).roundToInt()}%",
                                    value = ec.pixelSize,
                                    range = 0.0f..1.0f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    edgeConfig = ec.copy(pixelSize = it)
                                                )
                                            )
                                        )
                                    }
                                )
                            }
                        }

                        if (preferences.visualizerConfig.style == VisualizerStyle.FLUID_SIMULATION) {
                            val fc = preferences.visualizerConfig.fluidConfig
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .border(1.dp, theme.primaryAccent.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SectionHeader("Fluid Simulation Options", theme)
                                Text("Fluid Style Preset", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        FluidVisualPreset.VORTEX_PLUMES to "Vortex Plumes",
                                        FluidVisualPreset.GLOWING_TENDRILS to "Tendrils",
                                        FluidVisualPreset.PLASMA_SWIRL to "Plasma Swirl",
                                        FluidVisualPreset.PRISM_BOKEH to "Prism Bokeh"
                                    ),
                                    selected = fc.preset,
                                    theme = theme,
                                    onSelect = { preset ->
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    fluidConfig = fc.copy(preset = preset)
                                                )
                                            )
                                        )
                                    }
                                )

                                Text("Simulation Grid Quality (CPU/GPU Load)", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = FluidSimQuality.entries.map { it to it.label },
                                    selected = fc.quality,
                                    theme = theme,
                                    onSelect = { quality ->
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    fluidConfig = fc.copy(quality = quality)
                                                )
                                            )
                                        )
                                    }
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("Interactive Touch / Cursor Swirl", color = theme.lyricActiveColor, fontSize = 14.sp)
                                        Text(
                                            text = "Drag finger or mouse across the stage to swirl glowing fluid",
                                            color = theme.lyricInactiveColor,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = fc.interactiveTouch,
                                        onCheckedChange = { enabled ->
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        fluidConfig = fc.copy(interactiveTouch = enabled)
                                                    )
                                                )
                                            )
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("Chromatic Prism Bokeh Layer", color = theme.lyricActiveColor, fontSize = 14.sp)
                                        Text(
                                            text = "Adds audio-reactive rainbow square bokeh sparkles over any preset",
                                            color = theme.lyricInactiveColor,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = fc.prismBokehOverlay || fc.preset == FluidVisualPreset.PRISM_BOKEH,
                                        onCheckedChange = { enabled ->
                                            onUpdatePreferences(
                                                preferences.copy(
                                                    visualizerConfig = preferences.visualizerConfig.copy(
                                                        fluidConfig = fc.copy(prismBokehOverlay = enabled)
                                                    )
                                                )
                                            )
                                        }
                                    )
                                }

                                SliderControl(
                                    label = "Vortex Curl (Vorticity)",
                                    valueText = "${(fc.vorticity * 100).roundToInt()}%",
                                    value = fc.vorticity,
                                    range = 0.2f..2.5f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    fluidConfig = fc.copy(vorticity = it)
                                                )
                                            )
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Fluid Trail Persistence",
                                    valueText = "${(fc.dyeDecay * 100).roundToInt()}%",
                                    value = fc.dyeDecay,
                                    range = 0.90f..0.992f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    fluidConfig = fc.copy(dyeDecay = it)
                                                )
                                            )
                                        )
                                    }
                                )
                                SliderControl(
                                    label = "Fluid Bloom Glow",
                                    valueText = "${(fc.bloomIntensity * 100).roundToInt()}%",
                                    value = fc.bloomIntensity,
                                    range = 0.5f..1.85f,
                                    theme = theme,
                                    onValueChange = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                visualizerConfig = preferences.visualizerConfig.copy(
                                                    fluidConfig = fc.copy(bloomIntensity = it)
                                                )
                                            )
                                        )
                                    }
                                )
                            }
                        }

                        Text("Audio Reactivity Mode", color = theme.lyricInactiveColor, fontSize = 12.sp)
                        SegmentedOptionRow(
                            options = listOf(
                                VisualizerReactivityMode.ADAPTIVE_INTENSITY to "Adaptive (Beat)",
                                VisualizerReactivityMode.FREQUENCY to "Frequency",
                                VisualizerReactivityMode.HYBRID to "Audio Hybrid"
                            ),
                            selected = preferences.visualizerConfig.reactivityMode,
                            theme = theme,
                            onSelect = {
                                onUpdatePreferences(
                                    preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(reactivityMode = it))
                                )
                            }
                        )

                        Text("Color Theme", color = theme.lyricInactiveColor, fontSize = 12.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VisualizerThemes.all.forEach { t ->
                                val selected = t.id == preferences.visualizerConfig.themeId
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) t.primaryAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                                        .border(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) t.primaryAccent else Color.White.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            onUpdatePreferences(
                                                preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(themeId = t.id))
                                            )
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(t.displayName, color = theme.lyricActiveColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        Text("Resolution (FFT Bands)", color = theme.lyricInactiveColor, fontSize = 12.sp)
                        SegmentedOptionRow(
                            options = listOf(32 to "32", 64 to "64", 128 to "128", 256 to "256"),
                            selected = preferences.visualizerConfig.resolutionBands,
                            theme = theme,
                            onSelect = {
                                onUpdatePreferences(
                                    preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(resolutionBands = it))
                                )
                            }
                        )

                        SliderControl(
                            label = "Strength",
                            valueText = "${(preferences.visualizerConfig.strength * 100).roundToInt()}%",
                            value = preferences.visualizerConfig.strength,
                            range = 0.3f..2.5f,
                            theme = theme,
                            onValueChange = {
                                onUpdatePreferences(
                                    preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(strength = it))
                                )
                            }
                        )

                        SliderControl(
                            label = "Bass Reactivity",
                            valueText = "${(preferences.visualizerConfig.bassReactivity * 100).roundToInt()}%",
                            value = preferences.visualizerConfig.bassReactivity,
                            range = 0.5f..2.2f,
                            theme = theme,
                            onValueChange = {
                                onUpdatePreferences(
                                    preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(bassReactivity = it))
                                )
                            }
                        )

                        SliderControl(
                            label = "Smoothing",
                            valueText = "${(preferences.visualizerConfig.smoothing * 100).roundToInt()}%",
                            value = preferences.visualizerConfig.smoothing,
                            range = 0.1f..0.92f,
                            theme = theme,
                            onValueChange = {
                                onUpdatePreferences(
                                    preferences.copy(visualizerConfig = preferences.visualizerConfig.copy(smoothing = it))
                                )
                            }
                        )
                    }

                    SettingsTab.LYRICS -> {
                        SectionHeader("Lyric Effect & Blur Mode", theme)
                        SegmentedOptionRow(
                            options = listOf(
                                LyricVisualStyle.LIQUID_CRYSTAL to "Liquid Crystal",
                                LyricVisualStyle.GRAVITY_TOSS to "Gravity Toss",
                                LyricVisualStyle.DYNAMIC_RAISING to "Raising",
                                LyricVisualStyle.CLASSIC_HIGHLIGHT to "Classic",
                                LyricVisualStyle.POPPING_UP to "Pop-Up"
                            ),
                            selected = preferences.lyricStyle,
                            theme = theme,
                            onSelect = { onUpdatePreferences(preferences.copy(lyricStyle = it)) }
                        )

                        Text("Lyric Blur / Mask", color = theme.lyricInactiveColor, fontSize = 12.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val blurOptions = listOf(
                                Triple(LyricFocusMode.SIMPMUSIC_DEPTH_BLUR, "SimpMusic Blur", true),
                                Triple(LyricFocusMode.INSIDE_ROUND_VISUALIZER, "Inside Round", isNcsSelected),
                                Triple(LyricFocusMode.STANDARD, "Sharp All", true)
                            )
                            blurOptions.forEach { (mode, label, enabled) ->
                                val isSelected = mode == preferences.lyricFocusMode && enabled
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .alpha(if (enabled) 1f else 0.40f)
                                        .background(if (isSelected) theme.primaryAccent else Color.White.copy(alpha = 0.07f))
                                        .clickable(enabled = enabled) {
                                            onUpdatePreferences(preferences.copy(lyricFocusMode = mode))
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color.Black else theme.lyricActiveColor,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                        if (!isNcsSelected) {
                            Text(
                                text = "Select NCS Sphere in the Visualizer tab to enable Inside Round lyrics.",
                                color = theme.lyricInactiveColor,
                                fontSize = 11.sp
                            )
                        }

                        SectionHeader("Background Layer", theme)
                        SegmentedOptionRow(
                            options = listOf(
                                BackgroundStyle.SONG_ARTWORK_BLUR to "Song Art",
                                BackgroundStyle.FLUID_SIMULATION to "Fluid Shader",
                                BackgroundStyle.CUSTOM_IMAGE_OR_GIF to "GIF / Image",
                                BackgroundStyle.THEME_GRADIENT to "Shader",
                                BackgroundStyle.OLED_PURE_BLACK to "OLED Black"
                            ),
                            selected = preferences.backgroundStyle,
                            theme = theme,
                            onSelect = { onUpdatePreferences(preferences.copy(backgroundStyle = it)) }
                        )

                        if (preferences.backgroundStyle == BackgroundStyle.CUSTOM_IMAGE_OR_GIF) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = customBgUri,
                                    onValueChange = { customBgUri = it },
                                    label = { Text("Image or GIF URL / URI") },
                                    singleLine = true,
                                    colors = settingsFieldColors(theme),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        onUpdatePreferences(
                                            preferences.copy(
                                                customBackgroundUri = customBgUri.trim().ifEmpty { null },
                                                customBackgroundIsGif = customBgUri.lowercase().endsWith(".gif")
                                            )
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = theme.primaryAccent)
                                ) {
                                    Text("Apply", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        SectionHeader("Frame Rate (FPS)", theme)
                        SegmentedOptionRow(
                            options = TargetFps.entries.map { it to "${it.fps} FPS" },
                            selected = preferences.targetFps,
                            theme = theme,
                            onSelect = { onUpdatePreferences(preferences.copy(targetFps = it)) }
                        )
                    }

                    SettingsTab.SCREEN_AOD -> {
                        SectionHeader("Screen & Window Mode", theme)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Keep Screen On", color = theme.lyricActiveColor, fontSize = 14.sp)
                            Switch(
                                checked = preferences.keepScreenOn,
                                onCheckedChange = { onUpdatePreferences(preferences.copy(keepScreenOn = it)) }
                            )
                        }
                        SegmentedOptionRow(
                            options = listOf(
                                DisplayWindowMode.BORDERLESS_FULLSCREEN to "Fullscreen",
                                DisplayWindowMode.WINDOWED to "Windowed",
                                DisplayWindowMode.ALWAYS_ON_DISPLAY to "AOD Preview"
                            ),
                            selected = displayMode,
                            theme = theme,
                            onSelect = onSetDisplayWindowMode
                        )

                        SectionHeader("Background Overlay & AOD", theme)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Border Overlay (Other Apps)", color = theme.lyricActiveColor, fontSize = 14.sp)
                                Text(
                                    text = "Draws fluid border around screen when LyricPulse is closed/minimized",
                                    color = theme.lyricInactiveColor,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = borderOverlayEnabled,
                                onCheckedChange = { enabled ->
                                    if (enabled && !platformBridge.hasOverlayPermission() && platformBridge.onRequestOverlayPermission != null) {
                                        platformBridge.onRequestOverlayPermission.invoke()
                                    } else {
                                        onSetBorderOverlay(enabled)
                                    }
                                }
                            )
                        }

                        if (platformBridge.onToggleCustomAod != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Launch AOD on Screen Off", color = theme.lyricActiveColor, fontSize = 14.sp)
                                Switch(
                                    checked = customAodEnabled,
                                    onCheckedChange = onSetCustomAod
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Customize AOD Explicitly", color = theme.lyricActiveColor, fontSize = 14.sp)
                                Text(
                                    text = if (preferences.aodCustomSettings.useCustomSettings)
                                        "AOD uses dedicated overrides below"
                                    else
                                        "AOD inherits your active stage settings on OLED black",
                                    color = theme.lyricInactiveColor,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = preferences.aodCustomSettings.useCustomSettings,
                                onCheckedChange = { custom ->
                                    onUpdatePreferences(
                                        preferences.copy(
                                            aodCustomSettings = preferences.aodCustomSettings.copy(useCustomSettings = custom)
                                        )
                                    )
                                }
                            )
                        }

                        if (preferences.aodCustomSettings.useCustomSettings) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.04f))
                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("AOD Display Mode", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        StageDisplayMode.VISUALIZER_AND_LYRICS to "Both",
                                        StageDisplayMode.VISUALIZER_ONLY to "Visualizer",
                                        StageDisplayMode.LYRICS_ONLY to "Lyrics"
                                    ),
                                    selected = preferences.aodCustomSettings.displayMode,
                                    theme = theme,
                                    onSelect = {
                                        onUpdatePreferences(
                                            preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(displayMode = it))
                                        )
                                    }
                                )
                                Text("AOD FPS", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = TargetFps.entries.map { it to "${it.fps}" },
                                    selected = preferences.aodCustomSettings.targetFps,
                                    theme = theme,
                                    onSelect = {
                                        onUpdatePreferences(
                                            preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(targetFps = it))
                                        )
                                    }
                                )
                                Text("AOD Visualizer Style", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        VisualizerStyle.BORDER_PULSE to "Fluid Edge",
                                        VisualizerStyle.FLUID_SIMULATION to "Fluid Sim",
                                        VisualizerStyle.NCS_RADIAL to "NCS Sphere",
                                        VisualizerStyle.SPECTRUM_BARS to "Bars"
                                    ),
                                    selected = preferences.aodCustomSettings.visualizerStyle,
                                    theme = theme,
                                    onSelect = {
                                        onUpdatePreferences(
                                            preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(visualizerStyle = it))
                                        )
                                    }
                                )
                                    if (preferences.aodCustomSettings.visualizerStyle == VisualizerStyle.NCS_RADIAL) {
                                    Text("AOD NCS Style", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                    SegmentedOptionRow(
                                        options = listOf(
                                            NcsVisualStyle.PARTICLE_MESH to "Particle Mesh",
                                            NcsVisualStyle.SINGLE_FLUID_RING to "Fluid Bloom Ring"
                                        ),
                                        selected = preferences.aodCustomSettings.ncsStyle,
                                        theme = theme,
                                        onSelect = {
                                            onUpdatePreferences(
                                                preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(ncsStyle = it))
                                            )
                                        }
                                    )
                                }
                                Text("AOD Lyric Style", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        LyricVisualStyle.LIQUID_CRYSTAL to "Liquid Crystal",
                                        LyricVisualStyle.GRAVITY_TOSS to "Gravity Toss",
                                        LyricVisualStyle.DYNAMIC_RAISING to "Raising",
                                        LyricVisualStyle.CLASSIC_HIGHLIGHT to "Classic",
                                        LyricVisualStyle.POPPING_UP to "Pop-Up"
                                    ),
                                    selected = preferences.aodCustomSettings.lyricStyle,
                                    theme = theme,
                                    onSelect = {
                                        onUpdatePreferences(
                                            preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(lyricStyle = it))
                                        )
                                    }
                                )
                                Text("AOD Lyric Blur / Mask", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                SegmentedOptionRow(
                                    options = listOf(
                                        LyricFocusMode.SIMPMUSIC_DEPTH_BLUR to "SimpMusic Blur",
                                        LyricFocusMode.STANDARD to "Sharp All"
                                    ),
                                    selected = preferences.aodCustomSettings.lyricFocusMode,
                                    theme = theme,
                                    onSelect = {
                                        onUpdatePreferences(
                                            preferences.copy(aodCustomSettings = preferences.aodCustomSettings.copy(lyricFocusMode = it))
                                        )
                                    }
                                )
                            }
                        }

                        if (platformBridge.onRequestNotificationAccess != null || platformBridge.onRequestAudioCapture != null) {
                            SectionHeader("Device Integrations", theme)
                            if (platformBridge.onRequestNotificationAccess != null) {
                                val hasAccess = platformBridge.hasNotificationAccess()
                                Button(
                                    onClick = platformBridge.onRequestNotificationAccess,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (hasAccess) Color.White.copy(alpha = 0.12f) else theme.primaryAccent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (hasAccess) "Now Playing Listener Active" else "Enable Now Playing Access",
                                        color = if (hasAccess) theme.lyricActiveColor else Color.Black,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (platformBridge.onRequestAudioCapture != null) {
                                val captureOn = platformBridge.isAudioCaptureActive()
                                Button(
                                    onClick = platformBridge.onRequestAudioCapture,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (captureOn) Color.White.copy(alpha = 0.12f) else theme.primaryAccent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (captureOn) "Internal Audio Capture Active" else "Start Internal Audio Capture",
                                        color = if (captureOn) theme.lyricActiveColor else Color.Black,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = onResetSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F1D1D).copy(alpha = 0.72f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Reset Settings to Defaults (0ms)", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    SettingsTab.LIBRARY -> {
                        SectionHeader("Now Playing & Sync", theme)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onRefreshNowPlaying,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Refresh Now Playing", color = theme.lyricActiveColor, fontSize = 12.sp)
                            }
                            Button(
                                onClick = onRefreshLyrics,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Refresh Lyrics", color = theme.lyricActiveColor, fontSize = 12.sp)
                            }
                        }

                        SectionHeader("Track Lookup & Import", theme)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = searchTitle,
                                onValueChange = { searchTitle = it },
                                label = { Text("Song Title") },
                                singleLine = true,
                                colors = settingsFieldColors(theme),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = searchArtist,
                                onValueChange = { searchArtist = it },
                                label = { Text("Artist") },
                                singleLine = true,
                                colors = settingsFieldColors(theme),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSearchAndLoad(searchTitle, searchArtist) },
                                colors = ButtonDefaults.buttonColors(containerColor = theme.primaryAccent),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Fetch Lyrics", color = Color.Black, fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = onLoadDemoTrack,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Load Demo", color = theme.lyricActiveColor)
                            }
                        }

                        if (currentTrack != null) {
                            Button(
                                onClick = onSaveCurrentTrack,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (currentTrack.savedLocally) "Saved Offline" else "Save Track & Offset Offline",
                                    color = theme.lyricActiveColor
                                )
                            }
                        }

                        OutlinedTextField(
                            value = rawImportText,
                            onValueChange = { rawImportText = it },
                            label = { Text("Paste LRC / Enhanced LRC / TTML") },
                            minLines = 3,
                            maxLines = 5,
                            colors = settingsFieldColors(theme),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (rawImportText.isNotBlank()) {
                            Button(
                                onClick = {
                                    onImportLyrics(
                                        searchTitle.ifBlank { "Imported Track" },
                                        searchArtist.ifBlank { "Unknown Artist" },
                                        rawImportText
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = theme.primaryAccent),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Parse & Load Lyrics", color = Color.Black, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        if (savedLibrary.isNotEmpty()) {
                            SectionHeader("Saved Offline (${savedLibrary.size})", theme)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                savedLibrary.forEach { saved ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color.White.copy(alpha = 0.05f))
                                            .clickable { onSelectSavedTrack(saved) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(saved.title, color = theme.lyricActiveColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                            Text("${saved.artist} · ${saved.offsetMs}ms", color = theme.lyricInactiveColor, fontSize = 12.sp)
                                        }
                                        Text("Load", color = theme.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, theme: VisualizerTheme) {
    Text(
        text = title,
        color = theme.lyricActiveColor,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun <T> SegmentedOptionRow(
    options: List<Pair<T, String>>,
    selected: T,
    theme: VisualizerTheme,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) theme.primaryAccent else Color.White.copy(alpha = 0.07f)
                    )
                    .clickable { onSelect(value) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = label,
                    color = if (isSelected) Color.Black else theme.lyricActiveColor,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun SliderControl(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    theme: VisualizerTheme,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = theme.lyricInactiveColor, fontSize = 12.sp)
            Text(valueText, color = theme.lyricActiveColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = theme.primaryAccent,
                activeTrackColor = theme.primaryAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
    }
}

@Composable
private fun settingsFieldColors(theme: VisualizerTheme) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = theme.lyricActiveColor,
    unfocusedTextColor = theme.lyricActiveColor,
    focusedBorderColor = theme.primaryAccent,
    unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
    focusedLabelColor = theme.primaryAccent,
    unfocusedLabelColor = theme.lyricInactiveColor
)
