package com.lyricpulse.linux

import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.visualizer.Radix2Fft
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
import java.io.BufferedInputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures Linux internal playback audio via PipeWire / PulseAudio monitor source (`parec` or `pw-record`)
 * with zero microphone usage. Automatically falls back to timeline cadence when silent or unavailable.
 */
class LinuxLoopbackAudioCapture : AudioSpectrumCaptureProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _spectrumFlow = MutableStateFlow(SpectrumFrame())
    override val spectrumFlow: StateFlow<SpectrumFrame> = _spectrumFlow.asStateFlow()

    @Volatile
    private var requestedBands: Int = 64

    @Volatile
    var isMonitorCaptureActive: Boolean = false
        private set

    private val capturing = AtomicBoolean(false)
    private var captureJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    override fun startCapture(bandCount: Int) {
        requestedBands = bandCount.coerceIn(16, 256)
        if (!capturing.compareAndSet(false, true)) return

        captureJob = scope.launch {
            while (isActive && capturing.get()) {
                runMonitorStream()
                isMonitorCaptureActive = false
                publishCadenceFallback()
                if (capturing.get()) {
                    delay(2_000L)
                }
            }
        }
    }

    override fun stopCapture() {
        capturing.set(false)
        isMonitorCaptureActive = false
        captureJob?.cancel()
        captureJob = null
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
        publishCadenceFallback()
    }

    private fun publishCadenceFallback() {
        _spectrumFlow.value = SpectrumFrame(
            bands = FloatArray(requestedBands),
            captureMode = AudioCaptureMode.CADENCE_FALLBACK
        )
    }

    private suspend fun runMonitorStream() {
        val process = startPulseOrPipeWireProcess() ?: return
        activeProcess = process
        val input = BufferedInputStream(process.inputStream, 8192)
        val buffer = ByteArray(2048) // 1024 16-bit LE mono samples
        val samples = ShortArray(1024)
        var silentFrames = 0

        runCatching {
            while (capturing.get()) {
                var offset = 0
                while (offset < buffer.size && capturing.get()) {
                    val read = input.read(buffer, offset, buffer.size - offset)
                    if (read <= 0) {
                        offset = -1
                        break
                    }
                    offset += read
                }
                if (offset < 0) break

                isMonitorCaptureActive = true
                var peakAbs = 0
                for (i in 0 until 1024) {
                    val lo = buffer[2 * i].toInt() and 0xFF
                    val hi = buffer[2 * i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort()
                    samples[i] = sample
                    val absVal = kotlin.math.abs(sample.toInt())
                    if (absVal > peakAbs) peakAbs = absVal
                }

                if (peakAbs < 8) {
                    silentFrames++
                    if (silentFrames > 25) {
                        publishCadenceFallback()
                    }
                } else {
                    silentFrames = 0
                    _spectrumFlow.value = Radix2Fft.pcmToSpectrumFrame(
                        samples = samples,
                        sampleCount = 1024,
                        bandCount = requestedBands,
                        sampleRate = 44_100,
                        captureMode = AudioCaptureMode.INTERNAL_PLAYBACK
                    )
                }
            }
        }

        isMonitorCaptureActive = false
        runCatching { process.destroyForcibly() }
        if (activeProcess === process) {
            activeProcess = null
        }
    }

    private fun startPulseOrPipeWireProcess(): Process? {
        if (commandExists("parec")) {
            val monitorSource = resolvePulseMonitorSource()
            val args = buildList {
                add("parec")
                add("--format=s16le")
                add("--rate=44100")
                add("--channels=1")
                add("--latency-msec=20")
                if (!monitorSource.isNullOrBlank()) {
                    add("-d")
                    add(monitorSource)
                }
            }
            val proc = runCatching { ProcessBuilder(args).start() }.getOrNull()
            if (proc != null) return proc
        }

        if (commandExists("pw-record")) {
            val proc = runCatching {
                ProcessBuilder(
                    "pw-record",
                    "--rate=44100",
                    "--channels=1",
                    "--format=s16",
                    "-P",
                    "{ stream.capture.sink=true }",
                    "-"
                ).start()
            }.getOrNull()
            if (proc != null) return proc
        }

        return null
    }

    private fun resolvePulseMonitorSource(): String? {
        val defaultSink = runQuickCommand("pactl", "get-default-sink")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.contains("No default sink", ignoreCase = true) }
        if (defaultSink != null) {
            return "$defaultSink.monitor"
        }
        val info = runQuickCommand("pactl", "info") ?: return null
        val sinkLine = info.lineSequence()
            .firstOrNull { it.startsWith("Default Sink:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return sinkLine?.let { "$it.monitor" }
    }

    private fun commandExists(cmd: String): Boolean {
        return runCatching {
            val p = ProcessBuilder("which", cmd).start()
            p.waitFor(500L, TimeUnit.MILLISECONDS) && p.exitValue() == 0
        }.getOrDefault(false)
    }

    private fun runQuickCommand(vararg args: String): String? {
        return runCatching {
            val p = ProcessBuilder(*args).redirectErrorStream(true).start()
            if (!p.waitFor(800L, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                return@runCatching null
            }
            if (p.exitValue() != 0) return@runCatching null
            p.inputStream.bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull()
    }
}
