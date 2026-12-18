package com.lyricpulse.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class LyricSyncType {
    WORD,
    LINE,
    PLAIN,
    INSTRUMENTAL
}

@Serializable
enum class LyricFormat {
    TTML,
    ENHANCED_LRC,
    LRC,
    PLAIN
}

@Serializable
data class LyricWord(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val isBackground: Boolean = false,
    val isInterpolated: Boolean = false
)

@Serializable
data class LyricLine(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val translation: String? = null,
    val agent: String? = null,
    val isBackground: Boolean = false,
    val songPart: String? = null
)

@Serializable
data class LyricTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val syncType: LyricSyncType,
    val rawFormat: LyricFormat,
    val rawContent: String = "",
    val lines: List<LyricLine> = emptyList(),
    val offsetMs: Long = 100L,
    val artworkUrl: String? = null,
    val sourceProvider: String = "local",
    val savedLocally: Boolean = false
)
