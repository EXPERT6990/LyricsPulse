package com.lyricpulse.linux

import com.lyricpulse.shared.platform.NowPlayingProvider
import com.lyricpulse.shared.platform.PlaybackState
import com.lyricpulse.shared.sync.SyncClockEngine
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Linux MPRIS2 D-Bus (org.mpris.MediaPlayer2.Player) Now Playing & transport provider.
 * Uses `gdbus` with fallback support for any active desktop media player (Spotify, VLC, Chrome, Firefox, Rhythmbox, etc.).
 */
class LinuxMprisNowPlayingProvider : NowPlayingProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val listening = AtomicBoolean(false)
    private var pollJob: Job? = null

    @Volatile
    private var activeBusName: String? = null

    @Volatile
    private var activeTrackId: String? = null

    override fun startListening() {
        if (!listening.compareAndSet(false, true)) return
        pollJob = scope.launch {
            while (isActive && listening.get()) {
                val state = pollActivePlayer()
                _playbackState.value = state
                delay(if (state.isPlaying) 350L else 1_100L)
            }
        }
    }

    override fun stopListening() {
        listening.set(false)
        pollJob?.cancel()
        pollJob = null
    }

    override fun togglePlayPause() {
        val bus = activeBusName ?: return
        scope.launch {
            runCommand(
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.mpris.MediaPlayer2.Player.PlayPause"
            )
            delay(80L)
            _playbackState.value = pollActivePlayer()
        }
    }

    override fun seekTo(positionMs: Long) {
        val bus = activeBusName ?: return
        val clampedUs = positionMs.coerceAtLeast(0L) * 1_000L
        scope.launch {
            val trackId = activeTrackId
            if (!trackId.isNullOrBlank()) {
                runCommand(
                    "gdbus", "call", "--session",
                    "--dest", bus,
                    "--object-path", "/org/mpris/MediaPlayer2",
                    "--method", "org.mpris.MediaPlayer2.Player.SetPosition",
                    trackId,
                    clampedUs.toString()
                )
            } else {
                val deltaUs = (positionMs - _playbackState.value.positionMs) * 1_000L
                runCommand(
                    "gdbus", "call", "--session",
                    "--dest", bus,
                    "--object-path", "/org/mpris/MediaPlayer2",
                    "--method", "org.mpris.MediaPlayer2.Player.Seek",
                    deltaUs.toString()
                )
            }
            delay(60L)
            _playbackState.value = pollActivePlayer()
        }
    }

    override fun refreshSession() {
        scope.launch {
            _playbackState.value = pollActivePlayer()
        }
    }

    private fun pollActivePlayer(): PlaybackState {
        val players = listMprisBusNames()
        if (players.isEmpty()) {
            activeBusName = null
            activeTrackId = null
            return PlaybackState(sourceApp = "linux_mpris2")
        }

        var fallbackCandidate: Pair<String, PlaybackState>? = null
        for (bus in players) {
            val parsed = queryPlayerState(bus) ?: continue
            if (parsed.first.isPlaying && parsed.first.hasActiveTrack) {
                activeBusName = bus
                activeTrackId = parsed.second
                return parsed.first
            }
            if (fallbackCandidate == null && parsed.first.hasActiveTrack) {
                fallbackCandidate = bus to parsed.first
                activeTrackId = parsed.second
            }
        }

        if (fallbackCandidate != null) {
            activeBusName = fallbackCandidate.first
            return fallbackCandidate.second
        }

        activeBusName = players.firstOrNull()
        activeTrackId = null
        return PlaybackState(sourceApp = "linux_mpris2")
    }

    private fun listMprisBusNames(): List<String> {
        val output = runCommand(
            "gdbus", "call", "--session",
            "--dest", "org.freedesktop.DBus",
            "--object-path", "/org/freedesktop/DBus",
            "--method", "org.freedesktop.DBus.ListNames"
        ) ?: return emptyList()
        return BUS_NAME_REGEX.findAll(output)
            .map { it.value }
            .distinct()
            .toList()
    }

    private fun queryPlayerState(busName: String): Pair<PlaybackState, String?>? {
        val statusOut = runCommand(
            "gdbus", "call", "--session",
            "--dest", busName,
            "--object-path", "/org/mpris/MediaPlayer2",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.mpris.MediaPlayer2.Player", "PlaybackStatus"
        ) ?: return null

        val isPlaying = statusOut.contains("Playing", ignoreCase = true)

        val metaOut = runCommand(
            "gdbus", "call", "--session",
            "--dest", busName,
            "--object-path", "/org/mpris/MediaPlayer2",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.mpris.MediaPlayer2.Player", "Metadata"
        ).orEmpty()

        val posOut = runCommand(
            "gdbus", "call", "--session",
            "--dest", busName,
            "--object-path", "/org/mpris/MediaPlayer2",
            "--method", "org.freedesktop.DBus.Properties.Get",
            "org.mpris.MediaPlayer2.Player", "Position"
        ).orEmpty()

        val title = extractStringField(metaOut, "xesam:title").orEmpty().trim()
        val artistList = extractStringArrayField(metaOut, "xesam:artist")
        val artist = if (artistList.isNotEmpty()) {
            artistList.joinToString(", ")
        } else {
            extractStringField(metaOut, "xesam:artist").orEmpty().trim()
        }
        val album = extractStringField(metaOut, "xesam:album")?.trim()?.takeIf { it.isNotEmpty() }
        val trackId = extractObjectPathField(metaOut, "mpris:trackid")
        val lengthUs = extractLongField(metaOut, "mpris:length") ?: 0L
        val posUs = extractSingleLong(posOut) ?: 0L

        val state = PlaybackState(
            title = title,
            artist = artist,
            album = album,
            durationMs = (lengthUs / 1_000L).coerceAtLeast(0L),
            positionMs = (posUs / 1_000L).coerceAtLeast(0L),
            isPlaying = isPlaying,
            updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
            sourceApp = busName.removePrefix("org.mpris.MediaPlayer2.")
        )
        return state to trackId
    }

    private fun extractStringField(gvariant: String, key: String): String? {
        val pattern = Regex("""['"]${Regex.escape(key)}['"]\s*:\s*<\s*(['"])((?:\\.|(?!\1).)*)\1\s*>""")
        val match = pattern.find(gvariant) ?: return null
        return unescapeGVariantString(match.groupValues[2])
    }

    private fun extractObjectPathField(gvariant: String, key: String): String? {
        val pattern = Regex("""['"]${Regex.escape(key)}['"]\s*:\s*<\s*(?:objectpath\s+)?(['"])((?:\\.|(?!\1).)*)\1\s*>""")
        val match = pattern.find(gvariant) ?: return null
        return unescapeGVariantString(match.groupValues[2])
    }

    private fun extractStringArrayField(gvariant: String, key: String): List<String> {
        val arrayPattern = Regex("""['"]${Regex.escape(key)}['"]\s*:\s*<\s*\[(.*?)\]\s*>""")
        val arrayContent = arrayPattern.find(gvariant)?.groupValues?.getOrNull(1) ?: return emptyList()
        val itemPattern = Regex("""(['"])((?:\\.|(?!\1).)*)\1""")
        return itemPattern.findAll(arrayContent)
            .map { unescapeGVariantString(it.groupValues[2]).trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    private fun extractLongField(gvariant: String, key: String): Long? {
        val pattern = Regex("""['"]${Regex.escape(key)}['"]\s*:\s*<\s*(?:u?int64\s+|int32\s+)?(-?\d+)\s*>""")
        return pattern.find(gvariant)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun extractSingleLong(gvariant: String): Long? {
        val pattern = Regex("""<\s*(?:u?int64\s+)?(-?\d+)\s*>""")
        return pattern.find(gvariant)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun unescapeGVariantString(raw: String): String =
        raw.replace("\\'", "'").replace("\\\"", "\"").replace("\\\\", "\\")

    private fun runCommand(vararg args: String): String? {
        return runCatching {
            val process = ProcessBuilder(*args)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(900L, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return@runCatching null
            }
            if (process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull()
    }

    companion object {
        private val BUS_NAME_REGEX = Regex("""org\.mpris\.MediaPlayer2\.[A-Za-z0-9_.\-]+""")
    }
}
