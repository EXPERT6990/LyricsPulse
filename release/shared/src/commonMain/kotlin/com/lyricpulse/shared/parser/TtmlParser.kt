package com.lyricpulse.shared.parser

import com.lyricpulse.shared.model.LyricLine
import com.lyricpulse.shared.model.LyricSyncType
import com.lyricpulse.shared.model.LyricWord

object TtmlParser {

    private val paragraphRegex = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val spanRegex = Regex("""<span\b([^>]*)>(.*?)</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val attrRegex = Regex("""([\w:-]+)\s*=\s*["']([^"']*)["']""")
    private val xmlTagRegex = Regex("""<[^>]+>""")

    data class ParsedTtmlDocument(
        val syncType: LyricSyncType,
        val lines: List<LyricLine>
    )

    fun parse(rawTtml: String): ParsedTtmlDocument {
        val lines = mutableListOf<LyricLine>()
        var hasWordLevelSpans = false

        paragraphRegex.findAll(rawTtml).forEachIndexed { index, pMatch ->
            val attrs = parseAttributes(pMatch.groupValues[1])
            val body = pMatch.groupValues[2]

            val beginMs = parseTimeExpression(attrs["begin"]) ?: return@forEachIndexed
            val endMs = parseTimeExpression(attrs["end"])
                ?: parseTimeExpression(attrs["dur"])?.let { beginMs + it }
                ?: (beginMs + 3_500L)

            val agent = attrs["ttm:agent"] ?: attrs["agent"]
            val role = attrs["ttm:role"] ?: attrs["role"]
            val songPart = attrs["itunes:songPart"] ?: attrs["songPart"]
            val isBgLine = role.equals("x-bg", ignoreCase = true)

            val spanMatches = spanRegex.findAll(body).toList()
            val timedWords = mutableListOf<LyricWord>()

            spanMatches.forEach { sMatch ->
                val sAttrs = parseAttributes(sMatch.groupValues[1])
                val sRole = sAttrs["ttm:role"] ?: sAttrs["role"]
                if (sRole.equals("x-translation", ignoreCase = true)) {
                    return@forEach
                }
                val wordBegin = parseTimeExpression(sAttrs["begin"])
                val wordEnd = parseTimeExpression(sAttrs["end"])
                    ?: parseTimeExpression(sAttrs["dur"])?.let { (wordBegin ?: beginMs) + it }
                val rawWord = decodeXmlEntities(sMatch.groupValues[2].replace(xmlTagRegex, "")).trim()
                if (rawWord.isNotEmpty() && wordBegin != null) {
                    hasWordLevelSpans = true
                    timedWords += LyricWord(
                        text = rawWord,
                        startTimeMs = wordBegin,
                        endTimeMs = (wordEnd ?: (wordBegin + 250L)).coerceAtLeast(wordBegin + 40L),
                        isBackground = isBgLine || sRole.equals("x-bg", ignoreCase = true),
                        isInterpolated = false
                    )
                }
            }

            val cleanText = if (timedWords.isNotEmpty()) {
                timedWords.joinToString(" ") { it.text }
            } else {
                decodeXmlEntities(body.replace(xmlTagRegex, " "))
                    .replace(Regex("""\s+"""), " ")
                    .trim()
            }

            if (cleanText.isNotEmpty()) {
                val finalWords = if (timedWords.isNotEmpty()) {
                    timedWords
                } else {
                    LrcParser.interpolateWords(cleanText, beginMs, endMs)
                }
                lines += LyricLine(
                    id = "ttml_${index}_$beginMs",
                    startTimeMs = beginMs,
                    endTimeMs = endMs.coerceAtLeast(beginMs + 150L),
                    text = cleanText,
                    words = finalWords,
                    agent = agent,
                    isBackground = isBgLine,
                    songPart = songPart
                )
            }
        }

        val sorted = lines.sortedBy { it.startTimeMs }
        val syncType = when {
            sorted.isEmpty() -> LyricSyncType.PLAIN
            hasWordLevelSpans -> LyricSyncType.WORD
            else -> LyricSyncType.LINE
        }
        return ParsedTtmlDocument(syncType = syncType, lines = sorted)
    }

    internal fun parseTimeExpression(expr: String?): Long? {
        val raw = expr?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.endsWith("ms", ignoreCase = true)) {
            return raw.dropLast(2).toDoubleOrNull()?.toLong()
        }
        if (raw.endsWith("s", ignoreCase = true)) {
            return raw.dropLast(1).toDoubleOrNull()?.let { (it * 1_000.0).toLong() }
        }
        val parts = raw.split(':')
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { (it * 1_000.0).toLong() }
            2 -> {
                val min = parts[0].toLongOrNull() ?: return null
                val sec = parts[1].toDoubleOrNull() ?: return null
                (min * 60_000L) + (sec * 1_000.0).toLong()
            }
            3 -> {
                val hr = parts[0].toLongOrNull() ?: return null
                val min = parts[1].toLongOrNull() ?: return null
                val sec = parts[2].toDoubleOrNull() ?: return null
                (hr * 3_600_000L) + (min * 60_000L) + (sec * 1_000.0).toLong()
            }
            else -> null
        }
    }

    private fun parseAttributes(rawAttrs: String): Map<String, String> =
        attrRegex.findAll(rawAttrs).associate { it.groupValues[1] to it.groupValues[2] }

    private fun decodeXmlEntities(text: String): String =
        text.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
}
