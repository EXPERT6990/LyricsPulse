package com.lyricpulse.windows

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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Windows System Media Transport Controls (SMTC) live Now Playing & transport control provider.
 * Uses a single persistent WinRT-enabled PowerShell 5.1 host process to avoid per-poll spawn overhead.
 */
class WindowsSmtcNowPlayingProvider : NowPlayingProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val listening = AtomicBoolean(false)

    @Volatile
    private var workerProcess: Process? = null

    @Volatile
    private var commandWriter: BufferedWriter? = null
    private var supervisorJob: Job? = null

    override fun startListening() {
        if (!listening.compareAndSet(false, true)) return
        supervisorJob = scope.launch {
            while (isActive && listening.get()) {
                runWorkerSession()
                if (listening.get()) {
                    delay(1_500L)
                }
            }
        }
    }

    override fun stopListening() {
        listening.set(false)
        supervisorJob?.cancel()
        supervisorJob = null
        sendCommand("QUIT")
        runCatching { commandWriter?.close() }
        commandWriter = null
        runCatching { workerProcess?.destroyForcibly() }
        workerProcess = null
    }

    override fun togglePlayPause() {
        sendCommand("TOGGLE")
    }

    override fun seekTo(positionMs: Long) {
        sendCommand("SEEK:${positionMs.coerceAtLeast(0L)}")
    }

    override fun refreshSession() {
        sendCommand("REFRESH")
    }

    private fun sendCommand(command: String) {
        val writer = commandWriter ?: return
        scope.launch {
            runCatching {
                synchronized(writer) {
                    writer.write(command)
                    writer.newLine()
                    writer.flush()
                }
            }
        }
    }

    private suspend fun runWorkerSession() {
        val script = buildSmtcScript()
        val process = runCatching {
            ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-Command",
                "-"
            )
                .redirectErrorStream(false)
                .start()
        }.getOrNull() ?: return

        workerProcess = process
        val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
        synchronized(writer) {
            writer.write(script)
            writer.newLine()
            writer.flush()
        }
        commandWriter = writer

        val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
        runCatching {
            while (listening.get()) {
                val line = reader.readLine() ?: break
                if (line.startsWith("{") && line.endsWith("}")) {
                    parsePlaybackJson(line)?.let { state ->
                        _playbackState.value = state
                    }
                }
            }
        }

        commandWriter = null
        runCatching { process.destroyForcibly() }
        if (workerProcess === process) {
            workerProcess = null
        }
    }

    private fun parsePlaybackJson(line: String): PlaybackState? {
        return runCatching {
            val obj = json.parseToJsonElement(line).jsonObject
            val title = obj["title"]?.jsonPrimitive?.content.orEmpty().trim()
            val artist = obj["artist"]?.jsonPrimitive?.content.orEmpty().trim()
            val album = obj["album"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            val durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0L) ?: 0L
            val positionMs = obj["positionMs"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0L) ?: 0L
            val isPlaying = obj["playing"]?.jsonPrimitive?.booleanOrNull ?: false
            val source = obj["source"]?.jsonPrimitive?.content.orEmpty().ifBlank { "windows_smtc" }

            PlaybackState(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                positionMs = positionMs,
                isPlaying = isPlaying,
                updatedAtMonotonicMs = SyncClockEngine.currentMonotonicMs(),
                sourceApp = source
            )
        }.getOrNull()
    }

    private fun buildSmtcScript(): String = """
§ErrorActionPreference = 'SilentlyContinue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
Add-Type -AssemblyName System.Runtime.WindowsRuntime

§asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    §_.Name -eq 'AsTask' -and §_.GetParameters().Count -eq 1 -and §_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
})[0]

function Await(§WinRtTask, §ResultType) {
    §netTask = §asTaskGeneric.MakeGenericMethod(§ResultType).Invoke(§null, @(§WinRtTask))
    §netTask.Wait(-1) | Out-Null
    return §netTask.Result
}

[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime] | Out-Null
[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus, Windows.Media.Control, ContentType = WindowsRuntime] | Out-Null

§manager = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])

function Pick-ActiveSession(§mgr) {
    §sessions = §mgr.GetSessions()
    if (§null -eq §sessions -or §sessions.Count -eq 0) {
        return §mgr.GetCurrentSession()
    }
    foreach (§s in §sessions) {
        §pb = §s.GetPlaybackInfo()
        if (§pb -ne §null -and §pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing) {
            return §s
        }
    }
    return §mgr.GetCurrentSession()
}

function Emit-State(§mgr) {
    §session = Pick-ActiveSession §mgr
    if (§null -eq §session) {
        Write-Output '{"title":"","artist":"","album":"","durationMs":0,"positionMs":0,"playing":false,"source":"windows_smtc"}'
        return
    }
    §props = Await (§session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
    §pb = §session.GetPlaybackInfo()
    §tl = §session.GetTimelineProperties()
    §playing = (§pb -ne §null -and §pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing)
    §rawPosMs = 0L
    if (§tl -ne §null) {
        §rawPosMs = [long]§tl.Position.TotalMilliseconds
        if (§playing -and §tl.LastUpdatedTime.Year -gt 2000) {
            §elapsed = ([DateTimeOffset]::UtcNow - §tl.LastUpdatedTime).TotalMilliseconds
            if (§elapsed -gt 0 -and §elapsed -lt 3600000) {
                §rawPosMs = §rawPosMs + [long]§elapsed
            }
        }
    }
    §durMs = if (§tl -ne §null) { [long]§tl.EndTime.TotalMilliseconds } else { 0L }
    if (§durMs -gt 0 -and §rawPosMs -gt §durMs) { §rawPosMs = §durMs }
    if (§rawPosMs -lt 0) { §rawPosMs = 0L }
    §payload = [ordered]@{
        title = if (§props -ne §null -and §props.Title) { [string]§props.Title } else { "" }
        artist = if (§props -ne §null -and §props.Artist) { [string]§props.Artist } else { "" }
        album = if (§props -ne §null -and §props.AlbumTitle) { [string]§props.AlbumTitle } else { "" }
        durationMs = §durMs
        positionMs = §rawPosMs
        playing = [bool]§playing
        source = [string]§session.SourceAppUserModelId
    }
    Write-Output (§payload | ConvertTo-Json -Compress)
}

§stdinTask = [Console]::In.ReadLineAsync()
§lastSignature = ""
Emit-State §manager

while (§true) {
    if (§stdinTask.IsCompleted) {
        §cmd = §stdinTask.Result
        if (§null -eq §cmd -or §cmd -eq "QUIT") { break }
        §session = Pick-ActiveSession §manager
        if (§cmd -eq "TOGGLE" -and §session -ne §null) {
            §session.TryTogglePlayPauseAsync() | Out-Null
            Start-Sleep -Milliseconds 90
            Emit-State §manager
        } elseif (§cmd.StartsWith("SEEK:") -and §session -ne §null) {
            §ms = 0L
            if ([long]::TryParse(§cmd.Substring(5), [ref]§ms)) {
                §ticks = [long](§ms * 10000L)
                §session.TryChangePlaybackPositionAsync(§ticks) | Out-Null
                Start-Sleep -Milliseconds 60
                Emit-State §manager
            }
        } elseif (§cmd -eq "REFRESH") {
            Emit-State §manager
        }
        §stdinTask = [Console]::In.ReadLineAsync()
    }

    §session = Pick-ActiveSession §manager
    if (§session -ne §null) {
        §lastSignature = "active"
        §pb = §session.GetPlaybackInfo()
        §isPlaying = (§pb -ne §null -and §pb.PlaybackStatus -eq [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]::Playing)
        Emit-State §manager
        Start-Sleep -Milliseconds §(if (§isPlaying) { 350 } else { 1100 })
    } else {
        if (§lastSignature -ne "empty") {
            §lastSignature = "empty"
            Emit-State §manager
        }
        Start-Sleep -Milliseconds 1100
    }
}
""".trimIndent().replace("§", "$")
}
