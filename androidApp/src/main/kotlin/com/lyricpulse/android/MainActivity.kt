package com.lyricpulse.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lyricpulse.android.aod.AodMonitorService
import com.lyricpulse.android.audio.AndroidAudioHub
import com.lyricpulse.android.audio.AudioPlaybackCaptureService
import com.lyricpulse.android.data.AndroidPersistence
import com.lyricpulse.android.media.AndroidNowPlayingHub
import com.lyricpulse.android.overlay.BorderOverlayService
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.platform.DisplayWindowMode
import com.lyricpulse.shared.platform.PlatformCapabilitiesBridge
import com.lyricpulse.shared.platform.PlatformDisplayController
import com.lyricpulse.shared.ui.LyricPulseStageScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {

    private val displayModeFlow = MutableStateFlow(DisplayWindowMode.BORDERLESS_FULLSCREEN)
    private var isActivityResumed: Boolean = false

    private val displayController = object : PlatformDisplayController {
        override val currentMode: StateFlow<DisplayWindowMode> = displayModeFlow.asStateFlow()

        override fun setKeepScreenOn(enabled: Boolean) {
            runOnUiThread {
                if (enabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        override fun setDisplayMode(mode: DisplayWindowMode) {
            displayModeFlow.value = mode
            runOnUiThread {
                applySystemBarMode(mode)
            }
        }

        override fun setBorderOverlayEnabled(enabled: Boolean) {
            if (enabled) {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    openOverlayPermissionSettings()
                    return
                }
                BorderOverlayService.setHostAppInForeground(isActivityResumed)
                val startIntent = Intent(this@MainActivity, BorderOverlayService::class.java).apply {
                    action = BorderOverlayService.ACTION_START
                }
                ContextCompat.startForegroundService(this@MainActivity, startIntent)
            } else {
                BorderOverlayService.setHostAppInForeground(false)
                val stopIntent = Intent(this@MainActivity, BorderOverlayService::class.java).apply {
                    action = BorderOverlayService.ACTION_STOP
                }
                startService(stopIntent)
            }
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
            BorderOverlayService.updateConfig(
                themeId = themeId,
                strength = strength,
                bassReactivity = bassReactivity,
                smoothing = smoothing,
                glowIntensity = glowIntensity,
                resolutionBands = resolutionBands,
                targetFps = targetFps,
                adaptiveMode = adaptiveMode,
                edgeConfig = edgeConfig
            )
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, AudioPlaybackCaptureService::class.java).apply {
                action = AudioPlaybackCaptureService.ACTION_START
                putExtra(AudioPlaybackCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioPlaybackCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        } else {
            AndroidAudioHub.startGlobalVisualizerFallback()
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grantedMap ->
        if (grantedMap[Manifest.permission.RECORD_AUDIO] == true) {
            AndroidAudioHub.startGlobalVisualizerFallback()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applySystemBarMode(DisplayWindowMode.BORDERLESS_FULLSCREEN)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        AndroidNowPlayingHub.attachContext(this)
        AndroidNowPlayingHub.startListening()
        AndroidAudioHub.attachContext(this)
        requestInitialPermissionsIfNeeded()

        val preferencesStore = AndroidPersistence.createPreferencesStore(applicationContext)
        val initialPersisted = preferencesStore.loadStateSync()

        if (initialPersisted.borderOverlayEnabled && Settings.canDrawOverlays(this)) {
            displayController.setBorderOverlayEnabled(true)
        }
        if (initialPersisted.customAodEnabled && !AodMonitorService.isEnabled) {
            val aodIntent = Intent(this, AodMonitorService::class.java).apply {
                action = AodMonitorService.ACTION_START
            }
            ContextCompat.startForegroundService(this, aodIntent)
        }

        setContent {
            val repository = remember {
                LyricsRepository(cacheStore = AndroidPersistence.createTrackStore(applicationContext))
            }
            val prefStore = remember { preferencesStore }
            val bridge = remember {
                PlatformCapabilitiesBridge(
                    hasNotificationAccess = {
                        AndroidNowPlayingHub.hasNotificationListenerAccess(this@MainActivity)
                    },
                    hasOverlayPermission = {
                        Settings.canDrawOverlays(this@MainActivity)
                    },
                    isAudioCaptureActive = {
                        AndroidAudioHub.isMediaProjectionActive
                    },
                    isCustomAodEnabled = {
                        AodMonitorService.isEnabled || prefStore.loadStateSync().customAodEnabled
                    },
                    onRequestNotificationAccess = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onRequestAudioCapture = {
                        launchMediaProjectionPrompt()
                    },
                    onRequestOverlayPermission = {
                        openOverlayPermissionSettings()
                    },
                    onToggleCustomAod = { enabled ->
                        if (enabled) {
                            val intent = Intent(this@MainActivity, AodMonitorService::class.java).apply {
                                action = AodMonitorService.ACTION_START
                            }
                            ContextCompat.startForegroundService(this@MainActivity, intent)
                        } else {
                            val intent = Intent(this@MainActivity, AodMonitorService::class.java).apply {
                                action = AodMonitorService.ACTION_STOP
                            }
                            startService(intent)
                        }
                    }
                )
            }

            LyricPulseStageScreen(
                lyricsRepository = repository,
                preferencesStore = prefStore,
                nowPlayingProvider = AndroidNowPlayingHub,
                audioSpectrumProvider = AndroidAudioHub,
                displayController = displayController,
                platformBridge = bridge
            )
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        AndroidNowPlayingHub.startListening()
        applySystemBarMode(displayModeFlow.value)
        BorderOverlayService.setHostAppInForeground(true)
    }

    override fun onPause() {
        isActivityResumed = false
        BorderOverlayService.setHostAppInForeground(false)
        super.onPause()
    }

    override fun onDestroy() {
        isActivityResumed = false
        BorderOverlayService.setHostAppInForeground(false)
        super.onDestroy()
    }

    private fun applySystemBarMode(mode: DisplayWindowMode) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        when (mode) {
            DisplayWindowMode.WINDOWED -> {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
            DisplayWindowMode.BORDERLESS_FULLSCREEN,
            DisplayWindowMode.ALWAYS_ON_DISPLAY -> {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    private fun launchMediaProjectionPrompt() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun requestInitialPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) {
            permissionsLauncher.launch(needed.toTypedArray())
        } else {
            AndroidAudioHub.startGlobalVisualizerFallback()
        }
    }
}
