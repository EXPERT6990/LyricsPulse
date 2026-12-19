package com.lyricpulse.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lyricpulse.linux.LinuxPlatformAdapter
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.platform.DisplayWindowMode
import com.lyricpulse.shared.platform.PlatformCapabilitiesBridge
import com.lyricpulse.shared.ui.LyricPulseStageScreen
import com.lyricpulse.windows.WindowsPlatformAdapter
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

fun main() {
    val adapter: DesktopPlatformAdapter = when (DesktopOs.detect()) {
        DesktopOs.WINDOWS -> WindowsPlatformAdapter()
        DesktopOs.LINUX -> LinuxPlatformAdapter()
        DesktopOs.OTHER -> LinuxPlatformAdapter()
    }

    val preferencesStore = DesktopPersistence.createPreferencesStore()
    val trackStore = DesktopPersistence.createTrackStore()
    val initialState = preferencesStore.loadStateSync()

    val displayController = DesktopDisplayController(
        adapter = adapter,
        initialIdleAodEnabled = initialState.customAodEnabled
    ).apply {
        setKeepScreenOn(initialState.preferences.keepScreenOn)
        setBorderOverlayEnabled(initialState.borderOverlayEnabled)
        startIdleMonitor()
    }

    adapter.nowPlayingProvider.startListening()
    adapter.audioCaptureProvider.startCapture(initialState.preferences.visualizerConfig.resolutionBands)

    Runtime.getRuntime().addShutdownHook(
        Thread {
            displayController.dispose()
            adapter.dispose()
        }
    )

    application {
        val displayMode by displayController.currentMode.collectAsState()
        val idleAodEnabled by displayController.idleAodEnabled.collectAsState()
        val isFullscreenOrAod = displayMode != DisplayWindowMode.WINDOWED

        val windowState = rememberWindowState(
            placement = if (isFullscreenOrAod) WindowPlacement.Fullscreen else WindowPlacement.Floating,
            position = WindowPosition.PlatformDefault,
            width = 1280.dp,
            height = 800.dp
        )

        LaunchedEffect(displayMode) {
            val targetPlacement = if (displayMode == DisplayWindowMode.WINDOWED) {
                WindowPlacement.Floating
            } else {
                WindowPlacement.Fullscreen
            }
            if (windowState.placement != targetPlacement) {
                windowState.placement = targetPlacement
            }
        }

        val repository = remember { LyricsRepository(cacheStore = trackStore) }
        val bridge = remember(adapter, displayController) {
            PlatformCapabilitiesBridge(
                hasNotificationAccess = { true },
                hasOverlayPermission = { true },
                isAudioCaptureActive = { adapter.isInternalLoopbackActive() },
                isCustomAodEnabled = { idleAodEnabled },
                onRequestAudioCapture = {
                    adapter.restartInternalAudioCapture(
                        preferencesStore.loadStateSync().preferences.visualizerConfig.resolutionBands
                    )
                },
                onToggleCustomAod = { enabled ->
                    displayController.setIdleAodEnabled(enabled)
                }
            )
        }

        Window(
            onCloseRequest = {
                displayController.dispose()
                adapter.dispose()
                exitApplication()
            },
            state = windowState,
            title = "LyricPulse",
            alwaysOnTop = displayMode == DisplayWindowMode.ALWAYS_ON_DISPLAY,
            onPreviewKeyEvent = { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    displayController.notifyUserActivity()
                    when (keyEvent.key) {
                        Key.F11 -> {
                            val next = if (displayMode == DisplayWindowMode.WINDOWED) {
                                DisplayWindowMode.BORDERLESS_FULLSCREEN
                            } else {
                                DisplayWindowMode.WINDOWED
                            }
                            displayController.setDisplayMode(next)
                            true
                        }
                        Key.Escape -> {
                            if (displayMode != DisplayWindowMode.WINDOWED) {
                                displayController.setDisplayMode(DisplayWindowMode.WINDOWED)
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
        ) {
            DisposableEffect(window) {
                val listener = object : WindowAdapter() {
                    override fun windowActivated(e: WindowEvent?) {
                        displayController.setHostWindowActive(true)
                    }

                    override fun windowDeactivated(e: WindowEvent?) {
                        displayController.setHostWindowActive(false)
                    }

                    override fun windowIconified(e: WindowEvent?) {
                        displayController.setHostWindowActive(false)
                    }

                    override fun windowDeiconified(e: WindowEvent?) {
                        displayController.setHostWindowActive(true)
                    }
                }
                window.addWindowListener(listener)
                window.addWindowStateListener(listener)
                onDispose {
                    window.removeWindowListener(listener)
                    window.removeWindowStateListener(listener)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Move || event.type == PointerEventType.Press) {
                                    displayController.notifyUserActivity()
                                }
                            }
                        }
                    }
            ) {
                LyricPulseStageScreen(
                    lyricsRepository = repository,
                    preferencesStore = preferencesStore,
                    nowPlayingProvider = adapter.nowPlayingProvider,
                    audioSpectrumProvider = adapter.audioCaptureProvider,
                    displayController = displayController,
                    platformBridge = bridge,
                    forceAodMode = displayMode == DisplayWindowMode.ALWAYS_ON_DISPLAY
                )
            }
        }
    }
}
