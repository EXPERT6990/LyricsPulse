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
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.math.abs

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

@Serializable
data class SimpMusicLyricDto(
    val id: String? = null,
    val videoId: String? = null,
    val songTitle: String? = null,
    val title: String? = null,
    val artistName: String? = null,
    val artist: String? = null,
    val albumName: String? = null,
    val durationSeconds: Double? = null,
    val duration: Double? = null,
    val syncedLyrics: String? = null,
    val richSyncLyrics: String? = null,
    val plainLyrics: String? = null,
    val plainLyric: String? = null,
    val vote: Int? = null
)

@Serializable
data class NetEaseSearchResponseDto(
    val result: NetEaseSearchResultDto? = null
)

@Serializable
data class NetEaseSearchResultDto(
    val songs: List<NetEaseSongDto> = emptyList()
)

@Serializable
data class NetEaseSongDto(
    val id: Long,
    val name: String = "",
    val duration: Long = 0L,
    val artists: List<NetEaseArtistDto> = emptyList()
)

@Serializable
data class NetEaseArtistDto(
    val name: String = ""
)

@Serializable
data class NetEaseLyricResponseDto(
    val lrc: NetEaseLyricBodyDto? = null,
    val klyric: NetEaseLyricBodyDto? = null
)

@Serializable
data class NetEaseLyricBodyDto(
    val lyric: String? = null
)

@Serializable
data class LyricsOvhResponseDto(
    val lyrics: String? = null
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

private enum class LrclibStatus {
    FOUND,
    NOT_FOUND,
    NETWORK_ERROR
}

private data class LrclibFetchResult(
    val status: LrclibStatus,
    val candidates: List<LrclibTrackDto> = emptyList()
)

private data class ScoredTrackCandidate(
    val track: LyricTrack,
    val score: Int
)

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
        defaultOffsetMs: Long = 0L
    ): Result<LyricTrack> = runCatching {
        val cacheKey = buildTrackKey(title, artist, durationMs)
        val cached = cacheStore.getSavedTrack(cacheKey)
        if (!forceRefresh && cached != null) {
            return@runCatching cached
        }
        val legacyCached = if (durationMs > 0L) cacheStore.getSavedTrack(buildTrackKey(title, artist, 0L)) else null
        val preservedOffset = cached?.offsetMs ?: legacyCached?.offsetMs ?: defaultOffsetMs

        val cleanTitle = cleanQueryMetadata(title)
        val cleanArtist = cleanQueryMetadata(artist)

        val candidates = mutableListOf<ScoredTrackCandidate>()
        var artworkUrl: String? = null
        var lrclibResult = LrclibFetchResult(LrclibStatus.NOT_FOUND)

        coroutineScope {
            val artworkDeferred = async { fetchArtworkUrl(cleanTitle, cleanArtist) }
            val lrclibDeferred = async { fetchLrclibCandidates(title, artist, cleanTitle, cleanArtist, album, durationMs) }
            val simpMusicDeferred = async { fetchSimpMusicCandidates(title, artist, cleanTitle, cleanArtist) }
            val betterLyricsDeferred = async { fetchBetterLyricsTtml(cleanTitle, cleanArtist, durationMs) }

            artworkUrl = artworkDeferred.await()
            lrclibResult = lrclibDeferred.await()
            val simpDtos = simpMusicDeferred.await()
            val ttmlPayload = betterLyricsDeferred.await()

            if (!ttmlPayload.isNullOrBlank()) {
                val parsedTtml = TtmlParser.parse(ttmlPayload)
                if (parsedTtml.lines.isNotEmpty()) {
                    val lastLineEndMs = parsedTtml.lines.lastOrNull()?.endTimeMs ?: 0L
                    val track = LyricTrack(
                        id = cacheKey,
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = if (durationMs > 0L) durationMs else lastLineEndMs,
                        syncType = parsedTtml.syncType,
                        rawFormat = LyricFormat.TTML,
                        rawContent = ttmlPayload,
                        lines = parsedTtml.lines,
                        offsetMs = preservedOffset,
                        artworkUrl = artworkUrl,
                        sourceProvider = "betterlyrics"
                    )
                    candidates += ScoredTrackCandidate(
                        track = track,
                        score = scoreBetterLyrics(track, lastLineEndMs, durationMs)
                    )
                }
            }

            lrclibResult.candidates.forEach { dto ->
                val mapped = mapLrclibDtoToTrack(
                    cacheKey = cacheKey,
                    dto = dto,
                    artworkUrl = artworkUrl,
                    fallbackDurationMs = durationMs,
                    defaultOffsetMs = preservedOffset
                )
                if (mapped.lines.isNotEmpty() || mapped.syncType == LyricSyncType.INSTRUMENTAL) {
                    val candDurMs = ((dto.duration ?: 0.0) * 1_000.0).toLong()
                    candidates += ScoredTrackCandidate(
                        track = mapped,
                        score = scoreMetadataCandidate(
                            track = mapped,
                            candidateDurationMs = candDurMs,
                            targetDurationMs = durationMs,
                            targetTitle = cleanTitle,
                            targetArtist = cleanArtist
                        )
                    )
                }
            }

            simpDtos.forEach { dto ->
                val mapped = mapSimpMusicDtoToTrack(
                    cacheKey = cacheKey,
                    dto = dto,
                    artworkUrl = artworkUrl,
                    fallbackTitle = title,
                    fallbackArtist = artist,
                    fallbackDurationMs = durationMs,
                    defaultOffsetMs = preservedOffset
                )
                if (mapped != null && mapped.lines.isNotEmpty()) {
                    val candDurMs = (((dto.durationSeconds ?: dto.duration) ?: 0.0) * 1_000.0).toLong()
                    val voteBonus = ((dto.vote ?: 0).coerceIn(0, 20) * 4)
                    candidates += ScoredTrackCandidate(
                        track = mapped,
                        score = scoreMetadataCandidate(
                            track = mapped,
                            candidateDurationMs = candDurMs,
                            targetDurationMs = durationMs,
                            targetTitle = cleanTitle,
                            targetArtist = cleanArtist
                        ) + voteBonus
                    )
                }
            }
        }

        // Fallback sources if LRCLIB returned Not Found (or no synced candidate succeeded across primary providers)
        val hasSyncedPrimary = candidates.any {
            it.track.syncType == LyricSyncType.WORD || it.track.syncType == LyricSyncType.LINE
        }
        if (lrclibResult.status == LrclibStatus.NOT_FOUND || !hasSyncedPrimary) {
            val neteaseCandidate = fetchNetEaseBestMatch(
                cacheKey = cacheKey,
                title = cleanTitle,
                artist = cleanArtist,
                durationMs = durationMs,
                artworkUrl = artworkUrl,
                defaultOffsetMs = preservedOffset
            )
            if (neteaseCandidate != null) {
                candidates += neteaseCandidate
            }
        }

        if (candidates.isEmpty()) {
            val plainOvh = fetchLyricsOvhPlain(cleanTitle, cleanArtist)
            if (!plainOvh.isNullOrBlank()) {
                val parsedPlain = LrcParser.parse(plainOvh, durationMs)
                if (parsedPlain.lines.isNotEmpty()) {
                    return@runCatching LyricTrack(
                        id = cacheKey,
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durationMs,
                        syncType = LyricSyncType.PLAIN,
                        rawFormat = LyricFormat.PLAIN,
                        rawContent = plainOvh,
                        lines = parsedPlain.lines,
                        offsetMs = preservedOffset,
                        artworkUrl = artworkUrl,
                        sourceProvider = "lyrics.ovh"
                    )
                }
            }
        }

        val best = candidates.maxByOrNull { it.score }?.track
        if (best != null) {
            return@runCatching best
        }

        error("No synchronized or plain lyrics found for \"$title\" by $artist.")
    }

    suspend fun searchTracks(query: String, targetDurationMs: Long = 0L): Result<List<LyricTrack>> = runCatching {
        val response = httpClient.get("https://lrclib.net/api/search") {
            header(HttpHeaders.UserAgent, USER_AGENT)
            parameter("q", query.trim())
        }
        if (!response.status.isSuccess()) {
            error("LRCLIB search failed with HTTP ${response.status.value}")
        }
        val items: List<LrclibTrackDto> = response.body()
        items
            .map { dto ->
                val durMs = ((dto.duration ?: 0.0) * 1_000.0).toLong()
                mapLrclibDtoToTrack(
                    cacheKey = buildTrackKey(dto.trackName, dto.artistName, durMs),
                    dto = dto,
                    artworkUrl = null,
                    fallbackDurationMs = durMs
                )
            }
            .sortedBy { tr ->
                if (targetDurationMs > 0L && tr.durationMs > 0L) {
                    abs(tr.durationMs - targetDurationMs)
                } else {
                    0L
                }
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
        val cacheKey = buildTrackKey(title, artist, durationMs)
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

    private fun scoreBetterLyrics(
        track: LyricTrack,
        ttmlEndMs: Long,
        targetDurationMs: Long
    ): Int {
        var score = if (track.syncType == LyricSyncType.WORD) 1300 else 1100
        if (targetDurationMs <= 0L || ttmlEndMs <= 0L) {
            return score + 500
        }
        // BetterLyrics doesn't report song duration; infer mismatch if lyrics end far too early (e.g. shorter studio track vs long cover) or run past track end
        return when {
            ttmlEndMs > targetDurationMs + 5_000L -> score - 750
            (targetDurationMs - ttmlEndMs) > 28_000L -> score - 350
            (targetDurationMs - ttmlEndMs) > 18_000L -> score + 220
            else -> score + 700
        }
    }

    private fun scoreMetadataCandidate(
        track: LyricTrack,
        candidateDurationMs: Long,
        targetDurationMs: Long,
        targetTitle: String,
        targetArtist: String
    ): Int {
        var score = when (track.syncType) {
            LyricSyncType.WORD -> 1300
            LyricSyncType.LINE -> 1100
            LyricSyncType.PLAIN -> 220
            LyricSyncType.INSTRUMENTAL -> 120
        }

        if (targetDurationMs > 0L && candidateDurationMs > 0L) {
            val diffSec = abs(candidateDurationMs - targetDurationMs) / 1000.0
            score += when {
                diffSec <= 2.5 -> 1200
                diffSec <= 5.0 -> 950
                diffSec <= 10.0 -> 650
                diffSec <= 18.0 -> 250
                diffSec <= 35.0 -> -150
                else -> (-650 - ((diffSec - 35.0) * 10.0)).toInt()
            }
        }

        val normTargetTitle = cleanQueryMetadata(targetTitle).lowercase()
        val normCandTitle = cleanQueryMetadata(track.title).lowercase()
        val normTargetArtist = cleanQueryMetadata(targetArtist).lowercase()
        val normCandArtist = cleanQueryMetadata(track.artist).lowercase()

        if (normCandTitle == normTargetTitle) score += 160
        else if (normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle)) score += 80
        else score -= 140

        if (normCandArtist == normTargetArtist) score += 120
        else if (normCandArtist.contains(normTargetArtist) || normTargetArtist.contains(normCandArtist)) score += 60

        return score
    }

    private suspend fun fetchBetterLyricsTtml(
        title: String,
        artist: String,
        durationMs: Long
    ): String? {
        return runCatching {
            val response = httpClient.get("https://lyrics-api.boidu.dev/getLyrics") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("s", title)
                parameter("a", artist)
                if (durationMs > 0L) {
                    val sec = (durationMs / 1_000L).toInt()
                    parameter("d", sec)
                    parameter("duration", sec)
                }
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

    private suspend fun fetchLrclibCandidates(
        rawTitle: String,
        rawArtist: String,
        cleanTitle: String,
        cleanArtist: String,
        album: String?,
        durationMs: Long
    ): LrclibFetchResult {
        val collected = LinkedHashMap<Long, LrclibTrackDto>()
        var sawNotFound = false
        var sawNetworkError = false

        // 1. Exact endpoint with duration parameter
        runCatching {
            val response = httpClient.get("https://lrclib.net/api/get") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("track_name", rawTitle)
                parameter("artist_name", rawArtist)
                if (!album.isNullOrBlank()) parameter("album_name", album)
                if (durationMs > 0L) parameter("duration", (durationMs / 1_000L).toInt())
            }
            when {
                response.status.isSuccess() -> {
                    val dto = response.body<LrclibTrackDto>()
                    collected[dto.id] = dto
                }
                response.status == HttpStatusCode.NotFound -> sawNotFound = true
                else -> sawNetworkError = true
            }
        }.onFailure { sawNetworkError = true }

        // 2. Search endpoint to inspect all version durations (original, extended, cover, live)
        suspend fun runLrclibSearch(block: io.ktor.client.request.HttpRequestBuilder.() -> Unit) {
            runCatching {
                val response = httpClient.get("https://lrclib.net/api/search") {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    block()
                }
                when {
                    response.status.isSuccess() -> {
                        val list = response.body<List<LrclibTrackDto>>()
                        if (list.isEmpty()) sawNotFound = true
                        list.forEach { collected[it.id] = it }
                    }
                    response.status == HttpStatusCode.NotFound -> sawNotFound = true
                    else -> sawNetworkError = true
                }
            }.onFailure { sawNetworkError = true }
        }

        runLrclibSearch {
            parameter("track_name", rawTitle)
            parameter("artist_name", rawArtist)
        }

        if (collected.isEmpty() && (cleanTitle != rawTitle || cleanArtist != rawArtist)) {
            runLrclibSearch {
                parameter("track_name", cleanTitle)
                parameter("artist_name", cleanArtist)
            }
        }

        if (collected.isEmpty()) {
            runLrclibSearch {
                parameter("q", "$cleanTitle $cleanArtist".trim())
            }
        }

        return when {
            collected.isNotEmpty() -> LrclibFetchResult(LrclibStatus.FOUND, collected.values.toList())
            sawNotFound -> LrclibFetchResult(LrclibStatus.NOT_FOUND)
            sawNetworkError -> LrclibFetchResult(LrclibStatus.NETWORK_ERROR)
            else -> LrclibFetchResult(LrclibStatus.NOT_FOUND)
        }
    }

    private suspend fun fetchSimpMusicCandidates(
        rawTitle: String,
        rawArtist: String,
        cleanTitle: String,
        cleanArtist: String
    ): List<SimpMusicLyricDto> {
        suspend fun querySimp(query: String): List<SimpMusicLyricDto> {
            return runCatching {
                val response = httpClient.get("https://api-lyrics.simpmusic.org/v1/search") {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    parameter("q", query.trim())
                    parameter("limit", 15)
                }
                if (!response.status.isSuccess()) return@runCatching emptyList()
                val raw = response.bodyAsText().trim()
                if (raw.isBlank()) return@runCatching emptyList()
                val elem = jsonConfig.parseToJsonElement(raw)
                val array: JsonArray? = when (elem) {
                    is JsonArray -> elem
                    is JsonObject -> (elem["data"] as? JsonArray) ?: (elem["results"] as? JsonArray)
                    else -> null
                }
                array?.mapNotNull { item ->
                    runCatching { jsonConfig.decodeFromJsonElement<SimpMusicLyricDto>(item) }.getOrNull()
                } ?: emptyList()
            }.getOrDefault(emptyList())
        }

        val primary = querySimp("$rawTitle $rawArtist")
        if (primary.isNotEmpty() || (cleanTitle == rawTitle && cleanArtist == rawArtist)) {
            return primary
        }
        return querySimp("$cleanTitle $cleanArtist")
    }

    private suspend fun fetchNetEaseBestMatch(
        cacheKey: String,
        title: String,
        artist: String,
        durationMs: Long,
        artworkUrl: String?,
        defaultOffsetMs: Long
    ): ScoredTrackCandidate? {
        return runCatching {
            val searchResp = httpClient.get("https://music.163.com/api/search/get/web") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                header("Referer", "https://music.163.com/")
                parameter("s", "$title $artist".trim())
                parameter("type", 1)
                parameter("limit", 10)
            }
            if (!searchResp.status.isSuccess()) return@runCatching null
            val songs = searchResp.body<NetEaseSearchResponseDto>().result?.songs.orEmpty()
            if (songs.isEmpty()) return@runCatching null

            val bestSong = songs.minByOrNull { song ->
                if (durationMs > 0L && song.duration > 0L) abs(song.duration - durationMs) else 0L
            } ?: return@runCatching null

            val lyricResp = httpClient.get("https://music.163.com/api/song/lyric") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                header("Referer", "https://music.163.com/")
                parameter("id", bestSong.id)
                parameter("lv", 1)
                parameter("kv", 1)
                parameter("tv", -1)
            }
            if (!lyricResp.status.isSuccess()) return@runCatching null
            val lyricBody = lyricResp.body<NetEaseLyricResponseDto>()
            val rawLrc = lyricBody.klyric?.lyric?.takeIf { it.isNotBlank() }
                ?: lyricBody.lrc?.lyric?.takeIf { it.isNotBlank() }
                ?: return@runCatching null

            val songDur = bestSong.duration.takeIf { it > 0L } ?: durationMs
            val parsed = LrcParser.parse(rawLrc, songDur)
            if (parsed.lines.isEmpty()) return@runCatching null

            val track = LyricTrack(
                id = cacheKey,
                title = bestSong.name.ifBlank { title },
                artist = bestSong.artists.firstOrNull()?.name?.ifBlank { artist } ?: artist,
                durationMs = songDur,
                syncType = parsed.syncType,
                rawFormat = parsed.format,
                rawContent = rawLrc,
                lines = parsed.lines,
                offsetMs = if (parsed.offsetMs != 0L) parsed.offsetMs else defaultOffsetMs,
                artworkUrl = artworkUrl,
                sourceProvider = "netease"
            )
            ScoredTrackCandidate(
                track = track,
                score = scoreMetadataCandidate(
                    track = track,
                    candidateDurationMs = bestSong.duration,
                    targetDurationMs = durationMs,
                    targetTitle = title,
                    targetArtist = artist
                )
            )
        }.getOrNull()
    }

    private suspend fun fetchLyricsOvhPlain(title: String, artist: String): String? {
        return runCatching {
            val encodedArtist = artist.trim().encodeURLPathPart()
            val encodedTitle = title.trim().encodeURLPathPart()
            val response = httpClient.get("https://api.lyrics.ovh/v1/$encodedArtist/$encodedTitle") {
                header(HttpHeaders.UserAgent, USER_AGENT)
            }
            if (!response.status.isSuccess()) return@runCatching null
            response.body<LyricsOvhResponseDto>().lyrics?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun mapSimpMusicDtoToTrack(
        cacheKey: String,
        dto: SimpMusicLyricDto,
        artworkUrl: String?,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackDurationMs: Long,
        defaultOffsetMs: Long
    ): LyricTrack? {
        val duration = (((dto.durationSeconds ?: dto.duration) ?: 0.0) * 1_000.0).toLong()
            .takeIf { it > 0L } ?: fallbackDurationMs
        val resolvedTitle = dto.songTitle?.ifBlank { null } ?: dto.title?.ifBlank { null } ?: fallbackTitle
        val resolvedArtist = dto.artistName?.ifBlank { null } ?: dto.artist?.ifBlank { null } ?: fallbackArtist

        val rich = dto.richSyncLyrics?.takeIf { it.isNotBlank() }
        if (rich != null) {
            if (rich.contains("<tt", ignoreCase = true) || rich.contains("<p ", ignoreCase = true)) {
                val parsed = TtmlParser.parse(rich)
                if (parsed.lines.isNotEmpty()) {
                    return LyricTrack(
                        id = cacheKey,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        album = dto.albumName,
                        durationMs = duration,
                        syncType = parsed.syncType,
                        rawFormat = LyricFormat.TTML,
                        rawContent = rich,
                        lines = parsed.lines,
                        offsetMs = defaultOffsetMs,
                        artworkUrl = artworkUrl,
                        sourceProvider = "simpmusic"
                    )
                }
            } else {
                val parsed = LrcParser.parse(rich, duration)
                if (parsed.lines.isNotEmpty()) {
                    return LyricTrack(
                        id = cacheKey,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        album = dto.albumName,
                        durationMs = duration,
                        syncType = parsed.syncType,
                        rawFormat = parsed.format,
                        rawContent = rich,
                        lines = parsed.lines,
                        offsetMs = if (parsed.offsetMs != 0L) parsed.offsetMs else defaultOffsetMs,
                        artworkUrl = artworkUrl,
                        sourceProvider = "simpmusic"
                    )
                }
            }
        }

        val synced = dto.syncedLyrics?.takeIf { it.isNotBlank() }
        if (synced != null) {
            val parsed = LrcParser.parse(synced, duration)
            if (parsed.lines.isNotEmpty()) {
                return LyricTrack(
                    id = cacheKey,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    album = dto.albumName,
                    durationMs = duration,
                    syncType = parsed.syncType,
                    rawFormat = parsed.format,
                    rawContent = synced,
                    lines = parsed.lines,
                    offsetMs = if (parsed.offsetMs != 0L) parsed.offsetMs else defaultOffsetMs,
                    artworkUrl = artworkUrl,
                    sourceProvider = "simpmusic"
                )
            }
        }

        val plain = (dto.plainLyrics ?: dto.plainLyric)?.takeIf { it.isNotBlank() } ?: return null
        val parsedPlain = LrcParser.parse(plain, duration)
        return LyricTrack(
            id = cacheKey,
            title = resolvedTitle,
            artist = resolvedArtist,
            album = dto.albumName,
            durationMs = duration,
            syncType = LyricSyncType.PLAIN,
            rawFormat = LyricFormat.PLAIN,
            rawContent = plain,
            lines = parsedPlain.lines,
            offsetMs = defaultOffsetMs,
            artworkUrl = artworkUrl,
            sourceProvider = "simpmusic"
        )
    }

    private fun mapLrclibDtoToTrack(
        cacheKey: String,
        dto: LrclibTrackDto,
        artworkUrl: String?,
        fallbackDurationMs: Long,
        defaultOffsetMs: Long = 0L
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
            offsetMs = defaultOffsetMs,
            artworkUrl = artworkUrl,
            sourceProvider = "lrclib"
        )
    }

    companion object {
        const val USER_AGENT = "LyricPulse/0.1.0 (https://github.com/lyricpulse)"

        private val PARENS_NOISE_REGEX = Regex("""\s*[\(\[]([^)\]]*(official|video|audio|lyrics?|mv|hd|4k|visualizer|cover|live|remix|version|edit|feat\.?|ft\.?)[^)\]]*)[\)\]]""", RegexOption.IGNORE_CASE)
        private val FEAT_SUFFIX_REGEX = Regex("""\s+(feat\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE)

        private val jsonConfig = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        fun cleanQueryMetadata(value: String): String {
            val cleaned = value
                .replace(PARENS_NOISE_REGEX, "")
                .replace(FEAT_SUFFIX_REGEX, "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return cleaned.ifBlank { value.trim() }
        }

        fun buildTrackKey(title: String, artist: String, durationMs: Long = 0L): String {
            val base = "${artist.trim().lowercase()}::${title.trim().lowercase()}"
            if (durationMs <= 0L) return base
            val bucketSec = ((durationMs / 1_000L) / 2L) * 2L
            return "$base::${bucketSec}s"
        }

        fun defaultHttpClient(): HttpClient = HttpClient {
            install(ContentNegotiation) {
                json(jsonConfig)
            }
        }
    }
}
