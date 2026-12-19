package com.lyricpulse.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.data.PersistedStageState
import com.lyricpulse.shared.data.StagePreferencesStore
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.StageDisplayMode
import com.lyricpulse.shared.model.StagePreferences
import com.lyricpulse.shared.platform.AudioCaptureMode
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
import com.lyricpulse.shared.model.VisualizerStyle
import com.lyricpulse.shared.ui.theme.VisualizerThemes
import com.lyricpulse.shared.visualizer.FluidSimulationSolver
import com.lyricpulse.shared.visualizer.VisualizerCanvas
import com.lyricpulse.shared.visualizer.VisualizerDspProcessor
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Composable
fun LyricPulseStageScreen(
    lyricsRepository: LyricsRepository = remember { LyricsRepository() },
    preferencesStore: StagePreferencesStore? = null,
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
    val fluidSolver = remember { FluidSimulationSolver() }

    val initialPersistedState = remember(preferencesStore) {
        preferencesStore?.loadStateSync() ?: PersistedStageState()
    }
    var lastPersistedState by remember(preferencesStore) { mutableStateOf(initialPersistedState) }

    var preferences by remember(preferencesStore) { mutableStateOf(initialPersistedState.preferences) }
    var currentTrack by remember { mutableStateOf<LyricTrack?>(null) }
    var savedLibrary by remember { mutableStateOf<List<LyricTrack>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var controlsVisible by remember { mutableStateOf(true) }
    var settingsOpen by remember { mutableStateOf(false) }
    var repositioningVisualizer by remember { mutableStateOf(false) }
    var lastInteractionPulse by remember { mutableLongStateOf(1L) }
    var fluidInteractionTick by remember { mutableLongStateOf(0L) }
    var borderOverlayEnabled by remember(preferencesStore) { mutableStateOf(initialPersistedState.borderOverlayEnabled) }
    var customAodEnabled by remember(preferencesStore) {
        mutableStateOf(initialPersistedState.customAodEnabled || platformBridge.isCustomAodEnabled())
    }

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

    val effectivePreferences = preferences.resolveForStage(isAodMode)
    val externalSpectrum by (audioSpectrumProvider?.spectrumFlow ?: remember { MutableStateFlow(SpectrumFrame()) }).collectAsState()
    val syncSnapshot by clockEngine.snapshot.collectAsState()

    val theme = VisualizerThemes.byId(effectivePreferences.visualizerConfig.themeId)

    LaunchedEffect(Unit) {
        savedLibrary = lyricsRepository.getSavedLibrary()
    }

    LaunchedEffect(preferences, borderOverlayEnabled, customAodEnabled) {
        val vc = preferences.visualizerConfig
        displayController?.updateOverlayPreferences(
            themeId = vc.themeId,
            strength = vc.strength,
            bassReactivity = vc.bassReactivity,
            smoothing = vc.smoothing,
            glowIntensity = vc.glowIntensity,
            resolutionBands = vc.resolutionBands,
            targetFps = preferences.targetFps.fps,
            adaptiveMode = vc.reactivityMode == com.lyricpulse.shared.model.VisualizerReactivityMode.ADAPTIVE_INTENSITY,
            edgeConfig = vc.edgeConfig
        )
        val nextState = PersistedStageState(
            preferences = preferences,
            borderOverlayEnabled = borderOverlayEnabled,
            customAodEnabled = customAodEnabled
        )
        if (nextState != lastPersistedState) {
            lastPersistedState = nextState
            preferencesStore?.saveState(nextState)
        }
    }

    LaunchedEffect(effectivePreferences.visualizerConfig.resolutionBands) {
        audioSpectrumProvider?.startCapture(effectivePreferences.visualizerConfig.resolutionBands)
    }

    LaunchedEffect(preferences.keepScreenOn) {
        displayController?.setKeepScreenOn(preferences.keepScreenOn)
    }

    LaunchedEffect(effectivePreferences.targetFps) {
        clockEngine.setTargetFps(effectivePreferences.targetFps)
        clockEngine.startLoop(scope)
    }

    LaunchedEffect(activePlayback) {
        clockEngine.updatePlayback(activePlayback)
    }

    suspend fun fetchAndApplyLyrics(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        forceRefresh: Boolean
    ) {
        lyricsRepository.resolveLyrics(
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            forceRefresh = forceRefresh,
            defaultOffsetMs = preferences.defaultLyricOffsetMs
        ).onSuccess { resolved ->
            currentTrack = resolved
            clockEngine.updateTrack(resolved)
            statusMessage = null
        }.onFailure { err ->
            statusMessage = err.message
        }
    }

    val externalDurationBucket = if (externalPlayback.durationMs > 0L) {
        externalPlayback.durationMs / 4_000L
    } else {
        0L
    }
    LaunchedEffect(externalPlayback.title, externalPlayback.artist, externalDurationBucket) {
        if (externalPlayback.hasActiveTrack) {
            val existing = currentTrack
            val alreadyMatchedDuration = existing != null &&
                existing.title.equals(externalPlayback.title, ignoreCase = true) &&
                existing.artist.equals(externalPlayback.artist, ignoreCase = true) &&
                externalPlayback.durationMs > 0L &&
                existing.durationMs > 0L &&
                kotlin.math.abs(existing.durationMs - externalPlayback.durationMs) <= 6_000L

            if (!alreadyMatchedDuration) {
                fetchAndApplyLyrics(
                    title = externalPlayback.title,
                    artist = externalPlayback.artist,
                    album = externalPlayback.album,
                    durationMs = externalPlayback.durationMs,
                    forceRefresh = false
                )
            }
        }
    }

    LaunchedEffect(lastInteractionPulse, settingsOpen, repositioningVisualizer, preferences.controlsAutoHideMs) {
        if (!settingsOpen && !repositioningVisualizer && controlsVisible) {
            delay(preferences.controlsAutoHideMs)
            controlsVisible = false
        }
    }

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

    val rawSpectrum = if (externalSpectrum.captureMode != AudioCaptureMode.CADENCE_FALLBACK) {
        externalSpectrum
    } else {
        clockEngine.synthesizeCadenceSpectrum(
            snapshot = syncSnapshot,
            bandCount = effectivePreferences.visualizerConfig.resolutionBands,
            isPlaying = activePlayback.isPlaying
        )
    }
    val processedSpectrum = dspProcessor.process(rawSpectrum, effectivePreferences.visualizerConfig)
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
        ).copy(offsetMs = preferences.defaultLyricOffsetMs)
        currentTrack = demoTrack
        clockEngine.updateTrack(demoTrack)
        localPlayback = PlaybackState(
            title = demoTrack.title,
            artist = demoTrack.artist,
            durationMs = 24_000L,
            positionMs = 0L,
            isPlaying = true,
            updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
            sourceApp = "demo"
        )
        statusMessage = null
    }

    val fluidTouchEnabled = effectivePreferences.visualizerConfig.style == VisualizerStyle.FLUID_SIMULATION &&
        effectivePreferences.visualizerConfig.fluidConfig.interactiveTouch &&
        !settingsOpen

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                when {
                    repositioningVisualizer -> Modifier.pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val vc = preferences.visualizerConfig
                            preferences = preferences.copy(
                                visualizerConfig = vc.copy(
                                    centerX = (vc.centerX + pan.x / w).coerceIn(0.15f, 0.85f),
                                    centerY = (vc.centerY + pan.y / h).coerceIn(0.15f, 0.85f),
                                    scale = (vc.scale * zoom).coerceIn(0.45f, 1.85f)
                                )
                            )
                        }
                    }
                    fluidTouchEnabled -> Modifier.pointerInput(theme.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var prevPos = down.position
                            var totalTravel = 0f
                            val palette = theme.accentGradientColors
                            var strokeStep = 0
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (totalTravel < 18f) {
                                        revealControls()
                                    }
                                    break
                                }
                                val currPos = change.position
                                val dx = currPos.x - prevPos.x
                                val dy = currPos.y - prevPos.y
                                val dist = hypot(dx, dy)
                                totalTravel += dist
                                if (dist > 1.5f) {
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val col = palette[strokeStep % palette.size]
                                    strokeStep++
                                    fluidSolver.splat(
                                        normX = (currPos.x / w).coerceIn(0.02f, 0.98f),
                                        normY = (currPos.y / h).coerceIn(0.02f, 0.98f),
                                        velX = (dx / w) * 62f,
                                        velY = (dy / h) * 62f,
                                        r = col.red * 0.65f,
                                        g = col.green * 0.65f,
                                        b = col.blue * 0.65f,
                                        radiusCells = 2.9f
                                    )
                                    fluidInteractionTick++
                                }
                                prevPos = currPos
                            }
                        }
                    }
                    else -> Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { revealControls() }
                    )
                }
            )
    ) {
        // 1. Background layer
        StageBackgroundLayer(
            preferences = effectivePreferences,
            theme = theme,
            artworkUrl = currentTrack?.artworkUrl,
            timeSec = timeSec,
            bassEnergy = processedSpectrum.bassEnergy,
            overallIntensity = processedSpectrum.overallIntensity,
            isAodMode = isAodMode
        )

        // 2. Stage content
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(aodShiftX, aodShiftY) }
        ) {
            if (effectivePreferences.displayMode != StageDisplayMode.LYRICS_ONLY) {
                VisualizerCanvas(
                    spectrum = processedSpectrum,
                    config = effectivePreferences.visualizerConfig,
                    theme = theme,
                    timeSec = timeSec,
                    fluidSolver = fluidSolver,
                    isPlaying = activePlayback.isPlaying,
                    isAodMode = isAodMode,
                    interactionTick = fluidInteractionTick
                )
            }

            if (effectivePreferences.displayMode != StageDisplayMode.VISUALIZER_ONLY) {
                LyricStageView(
                    track = currentTrack,
                    snapshot = syncSnapshot,
                    lyricStyle = effectivePreferences.lyricStyle,
                    lyricFocusMode = effectivePreferences.lyricFocusMode,
                    visualizerConfig = effectivePreferences.visualizerConfig,
                    theme = theme,
                    bassEnergy = processedSpectrum.bassEnergy,
                    isAodMode = isAodMode,
                    onSelectLine = { line ->
                        revealControls()
                        if (externalPlayback.hasActiveTrack) {
                            nowPlayingProvider?.seekTo(line.startTimeMs)
                        } else {
                            localPlayback = localPlayback.copy(
                                positionMs = line.startTimeMs,
                                updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs()
                            )
                        }
                    }
                )
            }
        }

        // Interactive reposition banner when dragging/pinching the round visualizer
        if (repositioningVisualizer) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(theme.surfaceColor.copy(alpha = 0.88f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Drag to move · Pinch to resize",
                    color = theme.lyricActiveColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Button(
                    onClick = {
                        repositioningVisualizer = false
                        revealControls()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = theme.primaryAccent)
                ) {
                    Text("Done", color = Color.Black, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 3. Tap-to-reveal auto-hiding Settings trigger & bottom transport/nudge dock
        AnimatedVisibility(
            visible = controlsVisible && !settingsOpen && !repositioningVisualizer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp)) {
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
                            val offsetLabel = when {
                                syncSnapshot.offsetMs > 0L -> "+${syncSnapshot.offsetMs}ms"
                                else -> "${syncSnapshot.offsetMs}ms"
                            }
                            Text(
                                text = "${currentTrack!!.artist} · ${effectivePreferences.targetFps.fps} FPS · $offsetLabel",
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
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    ) {
                        Icon(
                            imageVector = StageIcons.Settings,
                            contentDescription = "Open stage settings",
                            tint = theme.lyricActiveColor
                        )
                    }
                }

                // Bottom quick nudge + working Play/Pause floating dock
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .clip(RoundedCornerShape(20.dp))
                        .background(theme.surfaceColor.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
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
                            if (externalPlayback.hasActiveTrack) {
                                nowPlayingProvider?.togglePlayPause()
                            } else if (currentTrack == null) {
                                loadDemoSession()
                            } else {
                                val nowMs = SyncClockEngine.currentMonotonicMs()
                                localPlayback = if (localPlayback.isPlaying) {
                                    localPlayback.copy(
                                        positionMs = (syncSnapshot.effectivePositionMs - syncSnapshot.offsetMs).coerceAtLeast(0L),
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
                customAodEnabled = customAodEnabled,
                platformBridge = platformBridge,
                onUpdatePreferences = { preferences = it },
                onSearchAndLoad = { title, artist ->
                    scope.launch {
                        fetchAndApplyLyrics(
                            title = title,
                            artist = artist,
                            album = null,
                            durationMs = 0L,
                            forceRefresh = true
                        )
                        currentTrack?.let { resolved ->
                            if (!externalPlayback.hasActiveTrack) {
                                localPlayback = PlaybackState(
                                    title = resolved.title,
                                    artist = resolved.artist,
                                    durationMs = resolved.durationMs,
                                    positionMs = 0L,
                                    isPlaying = true,
                                    updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
                                    sourceApp = "search"
                                )
                            }
                            settingsOpen = false
                        }
                    }
                },
                onImportLyrics = { title, artist, raw ->
                    val parsed = lyricsRepository.parseImportedLyrics(title, artist, raw)
                        .copy(offsetMs = preferences.defaultLyricOffsetMs)
                    currentTrack = parsed
                    clockEngine.updateTrack(parsed)
                    if (!externalPlayback.hasActiveTrack) {
                        localPlayback = PlaybackState(
                            title = parsed.title,
                            artist = parsed.artist,
                            durationMs = parsed.durationMs,
                            positionMs = 0L,
                            isPlaying = true,
                            updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
                            sourceApp = "imported"
                        )
                    }
                    settingsOpen = false
                },
                onLoadDemoTrack = {
                    loadDemoSession()
                    settingsOpen = false
                },
                onRefreshLyrics = {
                    val targetTitle = activePlayback.title.ifBlank { currentTrack?.title.orEmpty() }
                    val targetArtist = activePlayback.artist.ifBlank { currentTrack?.artist.orEmpty() }
                    if (targetTitle.isNotBlank()) {
                        scope.launch {
                            fetchAndApplyLyrics(
                                title = targetTitle,
                                artist = targetArtist,
                                album = activePlayback.album ?: currentTrack?.album,
                                durationMs = activePlayback.durationMs.takeIf { it > 0L } ?: (currentTrack?.durationMs ?: 0L),
                                forceRefresh = true
                            )
                        }
                    }
                },
                onRefreshNowPlaying = {
                    nowPlayingProvider?.refreshSession()
                },
                onResetSettings = {
                    preferences = StagePreferences()
                    borderOverlayEnabled = false
                    customAodEnabled = false
                    displayController?.setBorderOverlayEnabled(false)
                    platformBridge.onToggleCustomAod?.invoke(false)
                    clockEngine.setOffset(preferences.defaultLyricOffsetMs)
                    currentTrack = currentTrack?.copy(offsetMs = preferences.defaultLyricOffsetMs)
                    statusMessage = "Settings reset to defaults (0ms)"
                },
                onStartStageReposition = {
                    settingsOpen = false
                    repositioningVisualizer = true
                },
                onSelectSavedTrack = { saved ->
                    currentTrack = saved
                    clockEngine.updateTrack(saved)
                    if (!externalPlayback.hasActiveTrack) {
                        localPlayback = PlaybackState(
                            title = saved.title,
                            artist = saved.artist,
                            durationMs = saved.durationMs,
                            positionMs = 0L,
                            isPlaying = true,
                            updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
                            sourceApp = "library"
                        )
                    }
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
                onSetCustomAod = { enabled ->
                    customAodEnabled = enabled
                    platformBridge.onToggleCustomAod?.invoke(enabled)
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
