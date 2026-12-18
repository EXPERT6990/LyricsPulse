package com.lyricpulse.desktop

import com.lyricpulse.shared.platform.DisplayWindowMode
import com.lyricpulse.shared.platform.PlatformDisplayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates desktop window placement, Keep-Screen-On sleep inhibition,
 * Idle-Triggered OLED Always-On Display, and optional desktop border overlay.
 */
class DesktopDisplayController(
    private val adapter: DesktopPlatformAdapter,
    initialIdleAodEnabled: Boolean = true,
    private val idleAodThresholdMs: Long = 120_000L
) : PlatformDisplayController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _currentMode = MutableStateFlow(DisplayWindowMode.BORDERLESS_FULLSCREEN)
    override val currentMode: StateFlow<DisplayWindowMode> = _currentMode.asStateFlow()

    private val _idleAodEnabled = MutableStateFlow(initialIdleAodEnabled)
    val idleAodEnabled: StateFlow<Boolean> = _idleAodEnabled.asStateFlow()

    private val borderOverlay = DesktopBorderOverlayWindow(adapter.audioCaptureProvider, adapter.os)

    @Volatile
    private var keepScreenOn: Boolean = true

    @Volatile
    private var preAodMode: DisplayWindowMode = DisplayWindowMode.BORDERLESS_FULLSCREEN

    @Volatile
    private var enteredAodViaIdle: Boolean = false

    @Volatile
    private var borderOverlayRequested: Boolean = false

    @Volatile
    private var hostWindowActive: Boolean = true

    private var monitorJob: Job? = null

    fun startIdleMonitor() {
        if (monitorJob != null) return
        monitorJob = scope.launch {
            while (isActive) {
                if (_idleAodEnabled.value) {
                    val idleMs = adapter.idleAndSleepController.getUserIdleTimeMs()
                    if (idleMs >= idleAodThresholdMs && _currentMode.value != DisplayWindowMode.ALWAYS_ON_DISPLAY) {
                        preAodMode = _currentMode.value
                        enteredAodViaIdle = true
                        _currentMode.value = DisplayWindowMode.ALWAYS_ON_DISPLAY
                        refreshSleepInhibit()
                    } else if (enteredAodViaIdle && idleMs in 0L..1_500L && _currentMode.value == DisplayWindowMode.ALWAYS_ON_DISPLAY) {
                        enteredAodViaIdle = false
                        _currentMode.value = preAodMode
                        refreshSleepInhibit()
                    }
                }
                delay(2_000L)
            }
        }
    }

    fun notifyUserActivity() {
        if (enteredAodViaIdle && _currentMode.value == DisplayWindowMode.ALWAYS_ON_DISPLAY) {
            enteredAodViaIdle = false
            _currentMode.value = preAodMode
            refreshSleepInhibit()
        }
    }

    fun setIdleAodEnabled(enabled: Boolean) {
        _idleAodEnabled.value = enabled
        if (!enabled && enteredAodViaIdle && _currentMode.value == DisplayWindowMode.ALWAYS_ON_DISPLAY) {
            enteredAodViaIdle = false
            _currentMode.value = preAodMode
            refreshSleepInhibit()
        }
    }

    fun setHostWindowActive(active: Boolean) {
        hostWindowActive = active
        syncBorderOverlayVisibility()
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        keepScreenOn = enabled
        refreshSleepInhibit()
    }

    override fun setDisplayMode(mode: DisplayWindowMode) {
        enteredAodViaIdle = false
        if (mode != DisplayWindowMode.ALWAYS_ON_DISPLAY) {
            preAodMode = mode
        }
        _currentMode.value = mode
        refreshSleepInhibit()
    }

    override fun setBorderOverlayEnabled(enabled: Boolean) {
        borderOverlayRequested = enabled
        syncBorderOverlayVisibility()
    }

    override fun updateOverlayPreferences(
        themeId: String,
        strength: Float,
        bassReactivity: Float,
        smoothing: Float,
        glowIntensity: Float,
        resolutionBands: Int,
        targetFps: Int,
        adaptiveMode: Boolean,
        edgeConfig: com.lyricpulse.shared.model.EdgeVisualizerConfig
    ) {
        borderOverlay.updatePreferences(
            themeId = themeId,
            strength = strength,
            bassReactivity = bassReactivity,
            smoothing = smoothing,
            glowIntensity = glowIntensity,
            resolutionBands = resolutionBands,
            fps = targetFps,
            adaptiveMode = adaptiveMode,
            edgeConfig = edgeConfig
        )
    }

    private fun refreshSleepInhibit() {
        val shouldPrevent = keepScreenOn || _currentMode.value == DisplayWindowMode.ALWAYS_ON_DISPLAY
        adapter.idleAndSleepController.setPreventDisplaySleep(shouldPrevent)
    }

    private fun syncBorderOverlayVisibility() {
        val showExternalOverlay = borderOverlayRequested && !hostWindowActive
        borderOverlay.setVisible(showExternalOverlay)
    }

    fun dispose() {
        monitorJob?.cancel()
        monitorJob = null
        borderOverlay.stop()
        adapter.idleAndSleepController.setPreventDisplaySleep(false)
    }
}
