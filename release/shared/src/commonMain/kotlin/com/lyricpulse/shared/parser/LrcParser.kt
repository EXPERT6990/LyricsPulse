package com.lyricpulse.shared.parser

import com.lyricpulse.shared.model.LyricFormat
import com.lyricpulse.shared.model.LyricLine
import com.lyricpulse.shared.model.LyricSyncType
import com.lyricpulse.shared.model.LyricWord

object LrcParser {

    private val lineTimestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimestampRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val metadataTagRegex = Regex("""^\[(ti|ar|al|au|by|offset|length):(.*)]$""", RegexOption.IGNORE_CASE)

    data class ParsedLrcDocument(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val offsetMs: Long = 0L,
        val format: LyricFormat,
        val syncType: LyricSyncType,
        val lines: List<LyricLine>
    )

    fun parse(rawText: String, fallbackDurationMs: Long = 0L): ParsedLrcDocument {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var offsetMs = 0L
        var hasExplicitWordTags = false

        val rawEntries = mutableListOf<Pair<Long, String>>()

        rawText.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach

            val metaMatch = metadataTagRegex.matchEntire(trimmed)
            if (metaMatch != null && !lineTimestampRegex.containsMatchIn(trimmed)) {
                val key = metaMatch.groupValues[1].lowercase()
                val value = metaMatch.groupValues[2].trim()
                when (key) {
                    "ti" -> title = value.ifEmpty { null }
                    "ar" -> artist = value.ifEmpty { null }
                    "al" -> album = value.ifEmpty { null }
                    "offset" -> offsetMs = value.toLongOrNull() ?: 0L
                }
                return@forEach
            }

            val timestamps = lineTimestampRegex.findAll(trimmed).toList()
            if (timestamps.isNotEmpty()) {
                val contentAfterTags = trimmed.replace(lineTimestampRegex, "").trim()
                if (wordTimestampRegex.containsMatchIn(contentAfterTags)) {
                    hasExplicitWordTags = true
                }
                timestamps.forEach { match ->
                    val startMs = parseTimestampMs(
                        minutes = match.groupValues[1].toLongOrNull() ?: 0L,
                        seconds = match.groupValues[2].toLongOrNull() ?: 0L,
                        fraction = match.groupValues[3]
                    )
                    rawEntries += startMs to contentAfterTags
                }
            }
        }

        if (rawEntries.isEmpty()) {
            val plainLines = rawText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapIndexed { idx, line ->
                    LyricLine(
                        id = "plain_$idx",
                        startTimeMs = 0L,
                        endTimeMs = fallbackDurationMs,
                        text = line
                    )
                }
                .toList()
            return ParsedLrcDocument(
                title = title,
                artist = artist,
                album = album,
                offsetMs = offsetMs,
                format = LyricFormat.PLAIN,
                syncType = LyricSyncType.PLAIN,
                lines = plainLines
            )
        }

        val sorted = rawEntries.sortedBy { it.first }
        val builtLines = sorted.mapIndexed { index, (startMs, rawContent) ->
            val nextStartMs = sorted.getOrNull(index + 1)?.first
                ?: if (fallbackDurationMs > startMs) fallbackDurationMs else startMs + 4_000L
            val endMs = nextStartMs.coerceAtLeast(startMs + 250L)

            val (cleanText, words) = if (wordTimestampRegex.containsMatchIn(rawContent)) {
                parseEnhancedWords(rawContent, startMs, endMs)
            } else {
                val clean = rawContent.trim()
                clean to interpolateWords(clean, startMs, endMs)
            }

            LyricLine(
                id = "lrc_${index}_$startMs",
                startTimeMs = startMs,
                endTimeMs = endMs,
                text = cleanText,
                words = words
            )
        }.filter { it.text.isNotEmpty() }

        val format = if (hasExplicitWordTags) LyricFormat.ENHANCED_LRC else LyricFormat.LRC
        val syncType = if (hasExplicitWordTags) LyricSyncType.WORD else LyricSyncType.LINE

        return ParsedLrcDocument(
            title = title,
            artist = artist,
            album = album,
            offsetMs = offsetMs,
            format = format,
            syncType = syncType,
            lines = builtLines
        )
    }

    private fun parseEnhancedWords(
        content: String,
        lineStartMs: Long,
        lineEndMs: Long
    ): Pair<String, List<LyricWord>> {
        val matches = wordTimestampRegex.findAll(content).toList()
        if (matches.isEmpty()) {
            val clean = content.trim()
            return clean to interpolateWords(clean, lineStartMs, lineEndMs)
        }

        val words = mutableListOf<LyricWord>()
        val cleanBuilder = StringBuilder()

        matches.forEachIndexed { idx, match ->
            val wordStart = parseTimestampMs(
                minutes = match.groupValues[1].toLongOrNull() ?: 0L,
                seconds = match.groupValues[2].toLongOrNull() ?: 0L,
                fraction = match.groupValues[3]
            )
            val textStart = match.range.last + 1
            val textEnd = matches.getOrNull(idx + 1)?.range?.first ?: content.length
            val segment = content.substring(textStart, textEnd).trim()

            if (segment.isNotEmpty()) {
                val nextTime = matches.getOrNull(idx + 1)?.let { next ->
                    parseTimestampMs(
                        minutes = next.groupValues[1].toLongOrNull() ?: 0L,
                        seconds = next.groupValues[2].toLongOrNull() ?: 0L,
                        fraction = next.groupValues[3]
                    )
                } ?: lineEndMs

                if (cleanBuilder.isNotEmpty()) cleanBuilder.append(' ')
                cleanBuilder.append(segment)

                words += LyricWord(
                    text = segment,
                    startTimeMs = wordStart,
                    endTimeMs = nextTime.coerceAtLeast(wordStart + 80L),
                    isInterpolated = false
                )
            }
        }

        return cleanBuilder.toString() to words
    }

    fun interpolateWords(
        lineText: String,
        lineStartMs: Long,
        lineEndMs: Long
    ): List<LyricWord> {
        val tokens = lineText.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1)
        val totalDuration = (lineEndMs - lineStartMs).coerceAtLeast(tokens.size * 60L)

        var cursorMs = lineStartMs
        return tokens.mapIndexed { idx, token ->
            val weight = token.length.toDouble() / totalChars.toDouble()
            val durationMs = if (idx == tokens.lastIndex) {
                (lineStartMs + totalDuration) - cursorMs
            } else {
                (totalDuration * weight).toLong().coerceAtLeast(60L)
            }
            val wordEnd = (cursorMs + durationMs).coerceAtMost(lineStartMs + totalDuration)
            val word = LyricWord(
                text = token,
                startTimeMs = cursorMs,
                endTimeMs = wordEnd.coerceAtLeast(cursorMs + 40L),
                isInterpolated = true
            )
            cursorMs = word.endTimeMs
            word
        }
    }

    internal fun parseTimestampMs(minutes: Long, seconds: Long, fraction: String): Long {
        val millis = when (fraction.length) {
            0 -> 0L
            1 -> (fraction.toLongOrNull() ?: 0L) * 100L
            2 -> (fraction.toLongOrNull() ?: 0L) * 10L
            else -> fraction.take(3).toLongOrNull() ?: 0L
        }
        return (minutes * 60_000L) + (seconds * 1_000L) + millis
    }
}
