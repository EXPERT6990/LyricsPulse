package com.lyricpulse.shared.data

import com.lyricpulse.shared.model.LyricFormat
import com.lyricpulse.shared.model.LyricSyncType
import com.lyricpulse.shared.model.LyricTrack
import com.lyricpulse.shared.parser.LrcParser
import com.lyricpulse.shared.parser.TtmlParser
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LrclibTrackDto(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null
)

@Serializable
data class BetterLyricsResponseDto(
    val ttml: String? = null,
    val lyrics: String? = null
)

@Serializable
data class BetterArtworkDto(
    @SerialName("url") val url: String? = null,
    @SerialName("artworkUrl") val artworkUrl: String? = null
)

interface TrackCacheStore {
    suspend fun getSavedTrack(key: String): LyricTrack?
    suspend fun saveTrack(track: LyricTrack)
    suspend fun updateOffset(key: String, offsetMs: Long)
    suspend fun listSavedTracks(): List<LyricTrack>
    suspend fun removeTrack(key: String)
}

class InMemoryTrackCacheStore : TrackCacheStore {
    private val cache = LinkedHashMap<String, LyricTrack>()

    override suspend fun getSavedTrack(key: String): LyricTrack? = cache[key]

    override suspend fun saveTrack(track: LyricTrack) {
        cache[track.id] = track.copy(savedLocally = true)
    }

    override suspend fun updateOffset(key: String, offsetMs: Long) {
        cache[key]?.let { existing ->
            cache[key] = existing.copy(offsetMs = offsetMs)
        }
    }

    override suspend fun listSavedTracks(): List<LyricTrack> = cache.values.toList()

    override suspend fun removeTrack(key: String) {
        cache.remove(key)
    }
}

class LyricsRepository(
    private val httpClient: HttpClient = defaultHttpClient(),
    private val cacheStore: TrackCacheStore = InMemoryTrackCacheStore()
) {

    suspend fun resolveLyrics(
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long = 0L,
        forceRefresh: Boolean = false,
        defaultOffsetMs: Long = 100L
    ): Result<LyricTrack> = runCatching {
        val cacheKey = buildTrackKey(title, artist)
        val cached = cacheStore.getSavedTrack(cacheKey)
        if (!forceRefresh && cached != null) {
            return@runCatching cached
        }
        val preservedOffset = cached?.offsetMs ?: defaultOffsetMs

        val artworkUrl = fetchArtworkUrl(title, artist)

        // 1. Prefer Better Lyrics (TTML word/syllable-level sync)
        val ttmlPayload = fetchBetterLyricsTtml(title, artist)
        if (!ttmlPayload.isNullOrBlank()) {
            val parsedTtml = TtmlParser.parse(ttmlPayload)
            if (parsedTtml.lines.isNotEmpty()) {
                return@runCatching LyricTrack(
                    id = cacheKey,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    syncType = parsedTtml.syncType,
                    rawFormat = LyricFormat.TTML,
                    rawContent = ttmlPayload,
                    lines = parsedTtml.lines,
                    offsetMs = preservedOffset,
                    artworkUrl = artworkUrl,
                    sourceProvider = "betterlyrics"
                )
            }
        }

        // 2. Fallback to LRCLIB exact match (/api/get) or search (/api/search)
        val lrcRecord = fetchLrclibExact(title, artist, album, durationMs)
            ?: searchLrclib(title, artist).firstOrNull()

        if (lrcRecord != null) {
            return@runCatching mapLrclibDtoToTrack(cacheKey, lrcRecord, artworkUrl, durationMs, preservedOffset)
        }

        error("No synchronized or plain lyrics found for \"$title\" by $artist.")
    }

    suspend fun searchTracks(query: String): Result<List<LyricTrack>> = runCatching {
        val response = httpClient.get("https://lrclib.net/api/search") {
            header(HttpHeaders.UserAgent, USER_AGENT)
            parameter("q", query.trim())
        }
        if (!response.status.isSuccess()) {
            error("LRCLIB search failed with HTTP ${response.status.value}")
        }
        val items: List<LrclibTrackDto> = response.body()
        items.map { dto ->
            mapLrclibDtoToTrack(
                cacheKey = buildTrackKey(dto.trackName, dto.artistName),
                dto = dto,
                artworkUrl = null,
                fallbackDurationMs = ((dto.duration ?: 0.0) * 1_000.0).toLong()
            )
        }
    }

    suspend fun saveForOffline(track: LyricTrack) {
        cacheStore.saveTrack(track)
    }

    suspend fun updateTrackOffset(trackId: String, offsetMs: Long) {
        cacheStore.updateOffset(trackId, offsetMs)
    }

    suspend fun getSavedLibrary(): List<LyricTrack> = cacheStore.listSavedTracks()

    fun parseImportedLyrics(
        title: String,
        artist: String,
        rawText: String,
        durationMs: Long = 0L
    ): LyricTrack {
        val cacheKey = buildTrackKey(title, artist)
        return if (rawText.contains("<tt", ignoreCase = true) || rawText.contains("<p ", ignoreCase = true)) {
            val parsed = TtmlParser.parse(rawText)
            LyricTrack(
                id = cacheKey,
                title = title,
                artist = artist,
                durationMs = durationMs,
                syncType = parsed.syncType,
                rawFormat = LyricFormat.TTML,
                rawContent = rawText,
                lines = parsed.lines,
                sourceProvider = "imported"
            )
        } else {
            val parsed = LrcParser.parse(rawText, durationMs)
            LyricTrack(
                id = cacheKey,
                title = parsed.title ?: title,
                artist = parsed.artist ?: artist,
                album = parsed.album,
                durationMs = durationMs,
                syncType = parsed.syncType,
                rawFormat = parsed.format,
                rawContent = rawText,
                lines = parsed.lines,
                offsetMs = parsed.offsetMs,
                sourceProvider = "imported"
            )
        }
    }

    private suspend fun fetchBetterLyricsTtml(title: String, artist: String): String? {
        return runCatching {
            val response = httpClient.get("https://lyrics-api.boidu.dev/getLyrics") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("s", title)
                parameter("a", artist)
            }
            if (!response.status.isSuccess()) return@runCatching null
            val bodyText = response.bodyAsText().trim()
            if (bodyText.startsWith("{")) {
                val decoded = jsonConfig.decodeFromString<BetterLyricsResponseDto>(bodyText)
                decoded.ttml ?: decoded.lyrics
            } else {
                bodyText
            }
        }.getOrNull()
    }

    private suspend fun fetchArtworkUrl(title: String, artist: String): String? {
        return runCatching {
            val response = httpClient.get("https://lyrics-api.boidu.dev/artwork") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("s", title)
                parameter("a", artist)
            }
            if (!response.status.isSuccess()) return@runCatching null
            val body = response.bodyAsText().trim()
            if (body.startsWith("{")) {
                val dto = jsonConfig.decodeFromString<BetterArtworkDto>(body)
                dto.artworkUrl ?: dto.url
            } else if (body.startsWith("http")) {
                body
            } else {
                null
            }
        }.getOrNull()
    }

    private suspend fun fetchLrclibExact(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long
    ): LrclibTrackDto? {
        return runCatching {
            val response = httpClient.get("https://lrclib.net/api/get") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("track_name", title)
                parameter("artist_name", artist)
                if (!album.isNullOrBlank()) parameter("album_name", album)
                if (durationMs > 0L) parameter("duration", (durationMs / 1_000L).toInt())
            }
            if (!response.status.isSuccess()) return@runCatching null
            response.body<LrclibTrackDto>()
        }.getOrNull()
    }

    private suspend fun searchLrclib(title: String, artist: String): List<LrclibTrackDto> {
        return runCatching {
            val response = httpClient.get("https://lrclib.net/api/search") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("track_name", title)
                parameter("artist_name", artist)
            }
            if (!response.status.isSuccess()) return@runCatching emptyList()
            response.body<List<LrclibTrackDto>>()
        }.getOrDefault(emptyList())
    }

    private fun mapLrclibDtoToTrack(
        cacheKey: String,
        dto: LrclibTrackDto,
        artworkUrl: String?,
        fallbackDurationMs: Long,
        defaultOffsetMs: Long = 100L
    ): LyricTrack {
        val duration = ((dto.duration ?: 0.0) * 1_000.0).toLong().takeIf { it > 0L } ?: fallbackDurationMs
        if (dto.instrumental) {
            return LyricTrack(
                id = cacheKey,
                title = dto.trackName,
                artist = dto.artistName,
                album = dto.albumName,
                durationMs = duration,
                syncType = LyricSyncType.INSTRUMENTAL,
                rawFormat = LyricFormat.PLAIN,
                offsetMs = defaultOffsetMs,
                artworkUrl = artworkUrl,
                sourceProvider = "lrclib"
            )
        }

        val synced = dto.syncedLyrics
        if (!synced.isNullOrBlank()) {
            val parsed = LrcParser.parse(synced, duration)
            return LyricTrack(
                id = cacheKey,
                title = dto.trackName,
                artist = dto.artistName,
                album = dto.albumName,
                durationMs = duration,
                syncType = parsed.syncType,
                rawFormat = parsed.format,
                rawContent = synced,
                lines = parsed.lines,
                offsetMs = if (parsed.offsetMs != 0L) parsed.offsetMs else defaultOffsetMs,
                artworkUrl = artworkUrl,
                sourceProvider = "lrclib"
            )
        }

        val plain = dto.plainLyrics.orEmpty()
        val parsedPlain = LrcParser.parse(plain, duration)
        return LyricTrack(
            id = cacheKey,
            title = dto.trackName,
            artist = dto.artistName,
            album = dto.albumName,
            durationMs = duration,
            syncType = LyricSyncType.PLAIN,
            rawFormat = LyricFormat.PLAIN,
            rawContent = plain,
            lines = parsedPlain.lines,
            artworkUrl = artworkUrl,
            sourceProvider = "lrclib"
        )
    }

    companion object {
        const val USER_AGENT = "LyricPulse/0.1.0 (https://github.com/lyricpulse)"

        private val jsonConfig = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        fun buildTrackKey(title: String, artist: String): String =
            "${artist.trim().lowercase()}::${title.trim().lowercase()}"

        fun defaultHttpClient(): HttpClient = HttpClient {
            install(ContentNegotiation) {
                json(jsonConfig)
            }
        }
    }
}
