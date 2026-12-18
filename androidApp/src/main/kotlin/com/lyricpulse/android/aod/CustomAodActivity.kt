package com.lyricpulse.android.aod

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lyricpulse.android.audio.AndroidAudioHub
import com.lyricpulse.android.data.AndroidPersistence
import com.lyricpulse.android.media.AndroidNowPlayingHub
import com.lyricpulse.android.overlay.BorderOverlayService
import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.ui.LyricPulseStageScreen

class CustomAodActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        AndroidNowPlayingHub.attachContext(this)
        AndroidNowPlayingHub.startListening()
        AndroidAudioHub.attachContext(this)

        setContent {
            val repository = remember {
                LyricsRepository(cacheStore = AndroidPersistence.createTrackStore(applicationContext))
            }
            val preferencesStore = remember {
                AndroidPersistence.createPreferencesStore(applicationContext)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { finish() }
                        )
                    }
            ) {
                LyricPulseStageScreen(
                    lyricsRepository = repository,
                    preferencesStore = preferencesStore,
                    nowPlayingProvider = AndroidNowPlayingHub,
                    audioSpectrumProvider = AndroidAudioHub,
                    forceAodMode = true
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (BorderOverlayService.isRunning) {
            startService(
                Intent(this, BorderOverlayService::class.java).apply {
                    action = BorderOverlayService.ACTION_APP_FOREGROUND
                }
            )
        }
    }

    override fun onPause() {
        if (BorderOverlayService.isRunning) {
            startService(
                Intent(this, BorderOverlayService::class.java).apply {
                    action = BorderOverlayService.ACTION_APP_BACKGROUND
                }
            )
        }
        super.onPause()
    }
}
