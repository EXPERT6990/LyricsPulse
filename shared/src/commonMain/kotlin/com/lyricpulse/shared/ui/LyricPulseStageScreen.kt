package com.lyricpulse.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.StageDisplayMode
import com.lyricpulse.shared.model.StagePreferences
import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.DisplayWindowMode
import com.lyricpulse.shared.platform.NowPlayingProvider
import com.lyricpulse.shared.platform.PlatformCapabilitiesBridge
import com.lyricpulse.shared.platform.PlatformDisplayController
import com.lyricpulse.shared.platform.PlaybackState
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.sync.SyncClockEngine
import com.lyricpulse.shared.ui.background.StageBackgroundLayer
import com.lyricpulse.shared.ui.components.StageIcons
import com.lyricpulse.shared.ui.lyrics.LyricStageView
import com.lyricpulse.shared.ui.settings.StageSettingsOverlay
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import com.lyricpulse.shared.visualizer.VisualizerCanvas
import com.lyricpulse.shared.visualizer.VisualizerDspProcessor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun LyricPulseStageScreen(
    lyricsRepository: LyricsRepository = remember { LyricsRepository() },
    nowPlayingProvider: NowPlayingProvider? = null,
    audioSpectrumProvider: AudioSpectrumCaptureProvider? = null,
    displayController: PlatformDisplayController? = null,
    platformBridge: PlatformCapabilitiesBridge = PlatformCapabilitiesBridge(),
    forceAodMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val clockEngine = remember { SyncClockEngine() }
    val dspProcessor = remember { VisualizerDspProcessor() }

    var preferences by remember { mutableStateOf(StagePreferences()) }
    var currentTrack by remember { mutableStateOf<LyricTrack?>(null) }
    var savedLibrary by remember { mutableStateOf<List<LyricTrack>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var controlsVisible by remember { mutableStateOf(true) }
    var settingsOpen by remember { mutableStateOf(false) }
    var lastInteractionPulse by remember { mutableLongStateOf(1L) }
    var borderOverlayEnabled by remember { mutableStateOf(false) }

    // Manual/demo playback state when no external OS player is active
    var localPlayback by remember { mutableStateOf(PlaybackState()) }
    val externalPlayback by (nowPlayingProvider?.playbackState ?: remember { MutableStateFlow(PlaybackState()) }).collectAsState()
    val activePlayback = if (externalPlayback.hasActiveTrack) externalPlayback else localPlayback

    val displayMode by (displayController?.currentMode ?: remember { MutableStateFlow(DisplayWindowMode.BORDERLESS_FULLSCREEN) }).collectAsState()
    var localDisplayMode by remember { mutableStateOf(DisplayWindowMode.BORDERLESS_FULLSCREEN) }
    val effectiveDisplayMode = when {
        forceAodMode -> DisplayWindowMode.ALWAYS_ON_DISPLAY
        displayController != null -> displayMode
        else -> localDisplayMode
    }
    val isAodMode = effectiveDisplayMode == DisplayWindowMode.ALWAYS_ON_DISPLAY

    val externalSpectrum by (audioSpectrumProvider?.spectrumFlow ?: remember { MutableStateFlow(SpectrumFrame()) }).collectAsState()
    val syncSnapshot by clockEngine.snapshot.collectAsState()

    val theme = VisualizerThemes.byId(preferences.visualizerConfig.themeId)

    LaunchedEffect(Unit) {
        savedLibrary = lyricsRepository.getSavedLibrary()
    }

    LaunchedEffect(preferences.visualizerConfig.resolutionBands) {
        audioSpectrumProvider?.startCapture(preferences.visualizerConfig.resolutionBands)
    }

    // Keep-screen-on propagation
    LaunchedEffect(preferences.keepScreenOn) {
        displayController?.setKeepScreenOn(preferences.keepScreenOn)
    }

    // Start sync clock loop tuned to 45 / 60 / 90 / 120 FPS
    LaunchedEffect(preferences.targetFps) {
        clockEngine.setTargetFps(preferences.targetFps)
        clockEngine.startLoop(scope)
    }

    LaunchedEffect(activePlayback) {
        clockEngine.updatePlayback(activePlayback)
    }

    // Auto-resolve lyrics when external Now Playing track changes
    LaunchedEffect(externalPlayback.title, externalPlayback.artist) {
        if (externalPlayback.hasActiveTrack) {
            lyricsRepository.resolveLyrics(
                title = externalPlayback.title,
                artist = externalPlayback.artist,
                album = externalPlayback.album,
                durationMs = externalPlayback.durationMs
            ).onSuccess { resolved ->
                currentTrack = resolved
                clockEngine.updateTrack(resolved)
                statusMessage = null
            }.onFailure { err ->
                statusMessage = err.message
            }
        }
    }

    // Auto-hide tap-to-reveal controls after inactivity
    LaunchedEffect(lastInteractionPulse, settingsOpen, preferences.controlsAutoHideMs) {
        if (!settingsOpen && controlsVisible) {
            delay(preferences.controlsAutoHideMs)
            controlsVisible = false
        }
    }

    // Subtle pixel-shift burn-in guard during AOD mode
    var aodShiftX by remember { mutableStateOf(0) }
    var aodShiftY by remember { mutableStateOf(0) }
    LaunchedEffect(isAodMode) {
        if (isAodMode) {
            var step = 0
            while (true) {
                aodShiftX = ((step % 5) - 2) * 3
                aodShiftY = (((step / 2) % 5) - 2) * 3
                step++
                delay(60_000L)
            }
        } else {
            aodShiftX = 0
            aodShiftY = 0
        }
    }

    // Combine real audio capture (when active) with timeline cadence fallback
    val rawSpectrum = if (externalSpectrum.captureMode != com.lyricpulse.shared.platform.AudioCaptureMode.CADENCE_FALLBACK) {
        externalSpectrum
    } else {
        clockEngine.synthesizeCadenceSpectrum(
            snapshot = syncSnapshot,
            bandCount = preferences.visualizerConfig.resolutionBands,
            isPlaying = activePlayback.isPlaying
        )
    }
    val processedSpectrum = dspProcessor.process(rawSpectrum, preferences.visualizerConfig)
    val timeSec = syncSnapshot.effectivePositionMs / 1000f

    fun revealControls() {
        controlsVisible = true
        lastInteractionPulse++
    }

    fun loadDemoSession() {
        val demoLrc = """
            [ti:Midnight Horizon]
            [ar:LyricPulse Demo]
            [00:00.00] <00:00.00>Feel <00:00.55>the <00:01.00>pulse <00:01.65>across <00:02.30>the <00:02.80>glass
            [00:03.60] <00:03.60>Neon <00:04.25>shadows <00:05.00>fade <00:05.75>at <00:06.25>last
            [00:07.20] <00:07.20>Every <00:07.90>word <00:08.55>begins <00:09.25>to <00:09.85>rise
            [00:10.80] <00:10.80>Carried <00:11.55>through <00:12.20>the <00:12.80>open <00:13.45>skies
            [00:14.60] <00:14.60>Hold <00:15.20>the <00:15.70>rhythm <00:16.50>close <00:17.20>tonight
            [00:18.20] <00:18.20>Crystal <00:19.00>waves <00:19.70>in <00:20.20>amber <00:20.90>light
        """.trimIndent()
        val demoTrack = lyricsRepository.parseImportedLyrics(
            title = "Midnight Horizon",
            artist = "LyricPulse Demo",
            rawText = demoLrc,
            durationMs = 24_000L
        )
        currentTrack = demoTrack
        clockEngine.updateTrack(demoTrack)
        localPlayback = PlaybackState(
            title = demoTrack.title,
            artist = demoTrack.artist,
            durationMs = 24_000L,
            positionMs = 0L,
            isPlaying = true,
            updatedAtMonotonicMs = SyncClockEngine.defaultMonotonicMsProvider().invoke(),
            sourceApp = "demo"
        )
        statusMessage = null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { revealControls() }
            )
    ) {
        // 1. Background layer (Liquid Crystal shader / Artwork blur / Custom GIF / OLED black)
        StageBackgroundLayer(
            preferences = preferences,
            theme = theme,
            artworkUrl = currentTrack?.artworkUrl,
            timeSec = timeSec,
            bassEnergy = processedSpectrum.bassEnergy,
            isAodMode = isAodMode
        )

        // 2. Stage content (with AOD pixel-shift offset)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(aodShiftX, aodShiftY) }
        ) {
            if (preferences.displayMode != StageDisplayMode.LYRICS_ONLY) {
                VisualizerCanvas(
                    spectrum = processedSpectrum,
                    config = preferences.visualizerConfig,
                    theme = theme,
                    timeSec = timeSec
                )
            }

            if (preferences.displayMode != StageDisplayMode.VISUALIZER_ONLY) {
                LyricStageView(
                    track = currentTrack,
                    snapshot = syncSnapshot,
                    lyricStyle = preferences.lyricStyle,
                    theme = theme,
                    bassEnergy = processedSpectrum.bassEnergy,
                    isAodMode = isAodMode,
                    onSelectLine = { line ->
                        revealControls()
                        if (!externalPlayback.hasActiveTrack) {
                            localPlayback = localPlayback.copy(
                                positionMs = line.startTimeMs,
                                updatedAtMonotonicMs = SyncClockEngine.defaultMonotonicMsProvider().invoke()
                            )
                        }
                    }
                )
            }
        }

        // 3. Tap-to-reveal auto-hiding Settings trigger & bottom transport/nudge dock
        AnimatedVisibility(
            visible = controlsVisible && !settingsOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                // Top-left track metadata (clean unboxed text) + Top-right auto-hiding Settings icon
                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        if (currentTrack != null) {
                            Text(
                                text = currentTrack!!.title,
                                color = theme.lyricActiveColor,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = "${currentTrack!!.artist} · ${preferences.targetFps.fps} FPS · ${syncSnapshot.offsetMs}ms",
                                color = theme.lyricInactiveColor,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        } else if (statusMessage != null) {
                            Text(
                                text = statusMessage!!,
                                color = theme.primaryAccent,
                                fontSize = 12.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            settingsOpen = true
                            controlsVisible = true
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(theme.surfaceColor.copy(alpha = 0.72f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    ) {
                        Icon(
                            imageVector = StageIcons.Settings,
                            contentDescription = "Open stage settings",
                            tint = theme.lyricActiveColor
                        )
                    }
                }

                // Bottom quick nudge + play/pause floating control dock
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .clip(RoundedCornerShape(20.dp))
                        .background(theme.surfaceColor.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NudgeButton("-100ms", theme) {
                        revealControls()
                        val updated = clockEngine.nudgeOffset(-100L)
                        currentTrack?.let { tr ->
                            currentTrack = tr.copy(offsetMs = updated)
                            scope.launch { lyricsRepository.updateTrackOffset(tr.id, updated) }
                        }
                    }

                    IconButton(
                        onClick = {
                            revealControls()
                            if (currentTrack == null) {
                                loadDemoSession()
                            } else if (!externalPlayback.hasActiveTrack) {
                                val nowMs = SyncClockEngine.defaultMonotonicMsProvider().invoke()
                                localPlayback = if (localPlayback.isPlaying) {
                                    localPlayback.copy(
                                        positionMs = syncSnapshot.effectivePositionMs - syncSnapshot.offsetMs,
                                        isPlaying = false,
                                        updatedAtMonotonicMs = nowMs
                                    )
                                } else {
                                    localPlayback.copy(
                                        isPlaying = true,
                                        updatedAtMonotonicMs = nowMs
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(theme.primaryAccent)
                    ) {
                        Icon(
                            imageVector = if (activePlayback.isPlaying) StageIcons.Pause else StageIcons.Play,
                            contentDescription = if (activePlayback.isPlaying) "Pause" else "Play",
                            tint = Color.Black
                        )
                    }

                    NudgeButton("+100ms", theme) {
                        revealControls()
                        val updated = clockEngine.nudgeOffset(100L)
                        currentTrack?.let { tr ->
                            currentTrack = tr.copy(offsetMs = updated)
                            scope.launch { lyricsRepository.updateTrackOffset(tr.id, updated) }
                        }
                    }
                }
            }
        }

        // 4. Full Settings & Library Drawer Overlay
        if (settingsOpen) {
            StageSettingsOverlay(
                preferences = preferences,
                theme = theme,
                currentTrack = currentTrack,
                savedLibrary = savedLibrary,
                displayMode = effectiveDisplayMode,
                borderOverlayEnabled = borderOverlayEnabled,
                platformBridge = platformBridge,
                onUpdatePreferences = { preferences = it },
                onSearchAndLoad = { title, artist ->
                    scope.launch {
                        lyricsRepository.resolveLyrics(title = title, artist = artist)
                            .onSuccess { resolved ->
                                currentTrack = resolved
                                clockEngine.updateTrack(resolved)
                                localPlayback = PlaybackState(
                                    title = resolved.title,
                                    artist = resolved.artist,
                                    durationMs = resolved.durationMs,
                                    positionMs = 0L,
                                    isPlaying = true,
                                    updatedAtMonotonicMs = SyncClockEngine.defaultMonotonicMsProvider().invoke(),
                                    sourceApp = "search"
                                )
                                statusMessage = null
                                settingsOpen = false
                            }
                            .onFailure { statusMessage = it.message }
                    }
                },
                onImportLyrics = { title, artist, raw ->
                    val parsed = lyricsRepository.parseImportedLyrics(title, artist, raw)
                    currentTrack = parsed
                    clockEngine.updateTrack(parsed)
                    localPlayback = PlaybackState(
                        title = parsed.title,
                        artist = parsed.artist,
                        durationMs = parsed.durationMs,
                        positionMs = 0L,
                        isPlaying = true,
                        updatedAtMonotonicMs = SyncClockEngine.defaultMonotonicMsProvider().invoke(),
                        sourceApp = "imported"
                    )
                    settingsOpen = false
                },
                onLoadDemoTrack = {
                    loadDemoSession()
                    settingsOpen = false
                },
                onSelectSavedTrack = { saved ->
                    currentTrack = saved
                    clockEngine.updateTrack(saved)
                    localPlayback = PlaybackState(
                        title = saved.title,
                        artist = saved.artist,
                        durationMs = saved.durationMs,
                        positionMs = 0L,
                        isPlaying = true,
                        updatedAtMonotonicMs = SyncClockEngine.defaultMonotonicMsProvider().invoke(),
                        sourceApp = "library"
                    )
                    settingsOpen = false
                },
                onSaveCurrentTrack = {
                    currentTrack?.let { track ->
                        scope.launch {
                            lyricsRepository.saveForOffline(track)
                            currentTrack = track.copy(savedLocally = true)
                            savedLibrary = lyricsRepository.getSavedLibrary()
                        }
                    }
                },
                onSetDisplayWindowMode = { mode ->
                    localDisplayMode = mode
                    displayController?.setDisplayMode(mode)
                },
                onSetBorderOverlay = { enabled ->
                    borderOverlayEnabled = enabled
                    displayController?.setBorderOverlayEnabled(enabled)
                },
                onClose = {
                    settingsOpen = false
                    revealControls()
                }
            )
        }
    }
}

@Composable
private fun NudgeButton(
    label: String,
    theme: com.lyricpulse.shared.ui.theme.VisualizerTheme,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = theme.lyricActiveColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
