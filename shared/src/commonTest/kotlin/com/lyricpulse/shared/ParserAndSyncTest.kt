package com.lyricpulse.shared

import com.lyricpulse.shared.model.LyricFormat
import com.lyricpulse.shared.model.LyricSyncType
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.model.TargetFps
import com.lyricpulse.shared.parser.LrcParser
import com.lyricpulse.shared.parser.TtmlParser
import com.lyricpulse.shared.platform.PlaybackState
import com.lyricpulse.shared.sync.SyncClockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParserAndSyncTest {

    @Test
    fun parsesStandardLrcAndInterpolatesWords() {
        val raw = """
            [ti:Neon Skies]
            [ar:Pulse Artist]
            [offset:150]
            [00:10.50]Running through the night
            [00:14.00]Chasing golden lights
        """.trimIndent()

        val doc = LrcParser.parse(raw, fallbackDurationMs = 20_000L)
        assertEquals("Neon Skies", doc.title)
        assertEquals("Pulse Artist", doc.artist)
        assertEquals(150L, doc.offsetMs)
        assertEquals(LyricFormat.LRC, doc.format)
        assertEquals(LyricSyncType.LINE, doc.syncType)
        assertEquals(2, doc.lines.size)
        assertEquals(4, doc.lines[0].words.size)
        assertTrue(doc.lines[0].words.all { it.isInterpolated })
        assertEquals(10_500L, doc.lines[0].startTimeMs)
        assertEquals(14_000L, doc.lines[0].endTimeMs)
    }

    @Test
    fun parsesEnhancedLrcWordTags() {
        val raw = "[00:05.00] <00:05.00>Feel <00:05.45>the <00:05.90>bass"
        val doc = LrcParser.parse(raw, fallbackDurationMs = 10_000L)

        assertEquals(LyricFormat.ENHANCED_LRC, doc.format)
        assertEquals(LyricSyncType.WORD, doc.syncType)
        assertEquals("Feel the bass", doc.lines.single().text)
        assertEquals(3, doc.lines.single().words.size)
        assertFalse(doc.lines.single().words[0].isInterpolated)
        assertEquals(5_450L, doc.lines.single().words[1].startTimeMs)
    }

    @Test
    fun parsesBetterLyricsTtmlWithWordSpans() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body>
                <div>
                  <p begin="00:12.000" end="00:15.500" ttm:agent="v1">
                    <span begin="00:12.100" end="00:12.800">Hold</span>
                    <span begin="00:12.900" end="00:13.600">on</span>
                    <span begin="00:13.700" end="00:15.200">tight</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val doc = TtmlParser.parse(ttml)
        assertEquals(LyricSyncType.WORD, doc.syncType)
        assertEquals(1, doc.lines.size)
        assertEquals("Hold on tight", doc.lines[0].text)
        assertEquals(12_100L, doc.lines[0].words[0].startTimeMs)
        assertEquals(15_200L, doc.lines[0].words[2].endTimeMs)
    }

    @Test
    fun syncClockInterpolatesAndSupportsNudgingAndFpsOptions() {
        var fakeClockMs = 1_000L
        val engine = SyncClockEngine(clockSource = { fakeClockMs })

        val doc = LrcParser.parse(
            """
            [00:02.00]First line here
            [00:06.00]Second line here
            """.trimIndent(),
            fallbackDurationMs = 12_000L
        )
        engine.updateTrack(
            LyricTrack(
                id = "test",
                title = "Test",
                artist = "Artist",
                durationMs = 12_000L,
                syncType = doc.syncType,
                rawFormat = doc.format,
                lines = doc.lines
            )
        )
        engine.updatePlayback(
            PlaybackState(
                title = "Test",
                artist = "Artist",
                durationMs = 12_000L,
                positionMs = 1_500L,
                isPlaying = true,
                updatedAtMonotonicMs = 1_000L
            )
        )

        fakeClockMs = 2_000L // +1000ms elapsed + 100ms default offset -> 2600ms effective
        val snap1 = engine.emitCurrentSnapshot()
        assertEquals(2_600L, snap1.effectivePositionMs)
        assertEquals(0, snap1.activeLineIndex)

        engine.nudgeOffset(3_600L) // 2500 + 3600 = 6100ms -> line index 1
        val snap2 = engine.emitCurrentSnapshot()
        assertEquals(1, snap2.activeLineIndex)

        engine.setTargetFps(TargetFps.FPS_120)
        assertEquals(8L, engine.snapshot.value.targetFps.frameIntervalMs)
        assertEquals(22L, TargetFps.FPS_45.frameIntervalMs)
        assertEquals(16L, TargetFps.FPS_60.frameIntervalMs)
        assertEquals(11L, TargetFps.FPS_90.frameIntervalMs)
    }
}
