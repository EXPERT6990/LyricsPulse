package com.lyricpulse.android.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.lyricpulse.shared.platform.NowPlayingProvider
import com.lyricpulse.shared.platform.PlaybackState
import com.lyricpulse.shared.sync.SyncClockEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AndroidNowPlayingHub : NowPlayingProvider {
    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private var appContext: Context? = null
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            activeController?.let { publishFromController(it) }
        }

        override fun onPlaybackStateChanged(state: AndroidPlaybackState?) {
            activeController?.let { publishFromController(it) }
        }
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        attachToBestController(controllers.orEmpty())
    }

    fun attachContext(context: Context) {
        appContext = context.applicationContext
    }

    fun hasNotificationListenerAccess(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    override fun startListening() {
        val ctx = appContext ?: return
        if (!hasNotificationListenerAccess(ctx)) return

        val manager = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        mediaSessionManager = manager
        val component = ComponentName(ctx, NowPlayingNotificationListenerService::class.java)

        runCatching {
            manager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
            val current = manager.getActiveSessions(component)
            attachToBestController(current)
        }
    }

    override fun stopListening() {
        runCatching {
            activeController?.unregisterCallback(controllerCallback)
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        activeController = null
    }

    override fun togglePlayPause() {
        val controller = activeController ?: run {
            refreshSession()
            activeController
        } ?: return

        val currentState = controller.playbackState?.state
        runCatching {
            if (currentState == AndroidPlaybackState.STATE_PLAYING ||
                currentState == AndroidPlaybackState.STATE_BUFFERING
            ) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
        }
    }

    override fun seekTo(positionMs: Long) {
        val controller = activeController ?: return
        runCatching {
            controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    override fun refreshSession() {
        val ctx = appContext ?: return
        if (!hasNotificationListenerAccess(ctx)) return
        val manager = mediaSessionManager
            ?: (ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
            ?: return
        mediaSessionManager = manager
        val component = ComponentName(ctx, NowPlayingNotificationListenerService::class.java)
        runCatching {
            val current = manager.getActiveSessions(component)
            attachToBestController(current)
        }
    }

    internal fun attachToBestController(controllers: List<MediaController>) {
        if (controllers.isEmpty()) {
            activeController?.unregisterCallback(controllerCallback)
            activeController = null
            _playbackState.value = PlaybackState()
            return
        }

        val preferred = controllers.firstOrNull {
            it.playbackState?.state == AndroidPlaybackState.STATE_PLAYING
        } ?: controllers.first()

        if (activeController?.sessionToken != preferred.sessionToken) {
            activeController?.unregisterCallback(controllerCallback)
            activeController = preferred
            preferred.registerCallback(controllerCallback)
        }
        publishFromController(preferred)
    }

    private fun publishFromController(controller: MediaController) {
        val meta = controller.metadata
        val pb = controller.playbackState

        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().trim()
        val artist = (
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ).orEmpty().trim()
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim()
        val durationMs = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)

        val isPlaying = pb?.state == AndroidPlaybackState.STATE_PLAYING
        val basePosition = (pb?.position ?: 0L).coerceAtLeast(0L)
        val elapsedSinceUpdate = if (isPlaying && pb != null && pb.lastPositionUpdateTime > 0L) {
            (SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime).coerceAtLeast(0L)
        } else {
            0L
        }

        _playbackState.value = PlaybackState(
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            positionMs = basePosition + elapsedSinceUpdate,
            isPlaying = isPlaying,
            updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
            sourceApp = controller.packageName
        )
    }
}

class NowPlayingNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        AndroidNowPlayingHub.attachContext(this)
        AndroidNowPlayingHub.startListening()
    }

    override fun onListenerDisconnected() {
        AndroidNowPlayingHub.stopListening()
        super.onListenerDisconnected()
    }
}
