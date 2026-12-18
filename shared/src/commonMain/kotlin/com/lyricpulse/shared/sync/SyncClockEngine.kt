package com.lyricpulse.shared.sync

import com.lyricpulse.shared.model.LyricLine
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.LyricWord
import com.lyricpulse.shared.model.TargetFps
import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.PlaybackState
import com.lyricpulse.shared.platform.SpectrumFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.TimeSource

data class WordSyncProgress(
    val word: LyricWord,
    val progress: Float,
    val isActive: Boolean,
    val isPassed: Boolean
)

data class SyncSnapshot(
    val effectivePositionMs: Long = 0L,
    val offsetMs: Long = 100L,
    val activeLineIndex: Int = -1,
    val activeLine: LyricLine? = null,
    val wordProgresses: List<WordSyncProgress> = emptyList(),
    val lineProgress: Float = 0f,
    val targetFps: TargetFps = TargetFps.FPS_60
)

class SyncClockEngine(
    private val clockSource: () -> Long = defaultMonotonicMsProvider()
) {

    private val _snapshot = MutableStateFlow(SyncSnapshot())
    val snapshot: StateFlow<SyncSnapshot> = _snapshot.asStateFlow()

    private var currentPlayback: PlaybackState = PlaybackState()
    private var currentTrack: LyricTrack? = null
    private var currentOffsetMs: Long = 100L
    private var currentTargetFps: TargetFps = TargetFps.FPS_60
    private var tickerJob: Job? = null

    fun setTargetFps(targetFps: TargetFps) {
        currentTargetFps = targetFps
        emitCurrentSnapshot()
    }

    fun updatePlayback(playbackState: PlaybackState) {
        currentPlayback = playbackState
        emitCurrentSnapshot()
    }

    fun updateTrack(track: LyricTrack?) {
        currentTrack = track
        if (track != null) {
            currentOffsetMs = track.offsetMs
        }
        emitCurrentSnapshot()
    }

    fun nudgeOffset(deltaMs: Long): Long {
        currentOffsetMs += deltaMs
        emitCurrentSnapshot()
        return currentOffsetMs
    }

    fun setOffset(offsetMs: Long) {
        currentOffsetMs = offsetMs
        emitCurrentSnapshot()
    }

    fun startLoop(scope: CoroutineScope) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                emitCurrentSnapshot()
                delay(currentTargetFps.frameIntervalMs)
            }
        }
    }

    fun stopLoop() {
        tickerJob?.cancel()
        tickerJob = null
    }

    fun computeEffectivePositionMs(nowMonotonicMs: Long = clockSource()): Long {
        val elapsed = if (currentPlayback.isPlaying && currentPlayback.updatedAtMonotonicMs > 0L) {
            (nowMonotonicMs - currentPlayback.updatedAtMonotonicMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val rawPos = (currentPlayback.positionMs + elapsed + currentOffsetMs).coerceAtLeast(0L)
        val duration = currentPlayback.durationMs.takeIf { it > 0L } ?: currentTrack?.durationMs ?: 0L
        return if (duration > 0L) rawPos.coerceAtMost(duration) else rawPos
    }

    fun emitCurrentSnapshot(nowMonotonicMs: Long = clockSource()): SyncSnapshot {
        val effectivePos = computeEffectivePositionMs(nowMonotonicMs)
        val lines = currentTrack?.lines.orEmpty()
        val activeIdx = findActiveLineIndex(lines, effectivePos)
        val activeLine = lines.getOrNull(activeIdx)

        val lineProgress = if (activeLine != null) {
            val span = (activeLine.endTimeMs - activeLine.startTimeMs).coerceAtLeast(1L)
            ((effectivePos - activeLine.startTimeMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val wordProgresses = activeLine?.words?.map { word ->
            val span = (word.endTimeMs - word.startTimeMs).coerceAtLeast(1L)
            val raw = (effectivePos - word.startTimeMs).toFloat() / span.toFloat()
            WordSyncProgress(
                word = word,
                progress = raw.coerceIn(0f, 1f),
                isActive = effectivePos in word.startTimeMs..word.endTimeMs,
                isPassed = effectivePos > word.endTimeMs
            )
        }.orEmpty()

        val snap = SyncSnapshot(
            effectivePositionMs = effectivePos,
            offsetMs = currentOffsetMs,
            activeLineIndex = activeIdx,
            activeLine = activeLine,
            wordProgresses = wordProgresses,
            lineProgress = lineProgress,
            targetFps = currentTargetFps
        )
        _snapshot.value = snap
        return snap
    }

    /**
     * Generates a smooth lyric-cadence spectrum when OS audio capture is blocked (e.g. DRM streams).
     */
    fun synthesizeCadenceSpectrum(
        snapshot: SyncSnapshot,
        bandCount: Int = 64,
        isPlaying: Boolean
    ): SpectrumFrame {
        if (!isPlaying) {
            return SpectrumFrame(
                bands = FloatArray(bandCount),
                captureMode = AudioCaptureMode.CADENCE_FALLBACK
            )
        }
        val tSec = snapshot.effectivePositionMs / 1000.0
        val vocalActivity = if (snapshot.activeLine != null) 0.82f else 0.25f
        val bands = FloatArray(bandCount) { idx ->
            val norm = idx.toFloat() / bandCount.coerceAtLeast(1)
            val wave1 = abs(sin((tSec * 4.2) + norm * PI * 3.0)).toFloat()
            val wave2 = abs(sin((tSec * 8.7) - norm * PI * 5.0)).toFloat()
            ((0.55f * wave1 + 0.45f * wave2) * vocalActivity).coerceIn(0.05f, 1.0f)
        }
        val bass = bands.take((bandCount / 6).coerceAtLeast(1)).average().toFloat()
        val mid = bands.drop(bandCount / 6).take((bandCount / 3).coerceAtLeast(1)).average().toFloat()
        val treble = bands.takeLast((bandCount / 4).coerceAtLeast(1)).average().toFloat()
        return SpectrumFrame(
            bands = bands,
            bassEnergy = bass,
            midEnergy = mid,
            trebleEnergy = treble,
            beatPulse = (bass * 1.15f).coerceIn(0f, 1f),
            captureMode = AudioCaptureMode.CADENCE_FALLBACK
        )
    }

    private fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var candidate = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            val line = lines[mid]
            if (line.startTimeMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return candidate
    }

    companion object {
        private val processStartMark = TimeSource.Monotonic.markNow()

        fun currentMonotonicMs(): Long = processStartMark.elapsedNow().inWholeMilliseconds

        fun defaultMonotonicMsProvider(): () -> Long = ::currentMonotonicMs
    }
}
