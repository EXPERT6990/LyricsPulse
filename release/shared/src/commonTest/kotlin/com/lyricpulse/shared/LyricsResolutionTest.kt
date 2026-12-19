package com.lyricpulse.shared

import com.lyricpulse.shared.data.LyricsRepository
import com.lyricpulse.shared.model.LyricSyncType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LyricsResolutionTest {

    private fun jsonClient(engine: MockEngine): HttpClient = HttpClient(engine) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    @Test
    fun selectsCoverVersionMatchingTrackDurationOverShortOriginal() = runTest {
        val shortOriginalTtml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:10.000" end="00:15.000"><span>Short original</span></p>
                <p begin="02:40.000" end="02:55.000"><span>Early outro</span></p>
              </div></body>
            </tt>
        """.trimIndent()

        val lrclibSearchJson = """
            [
              {
                "id": 101,
                "trackName": "Echo Song",
                "artistName": "Luna",
                "duration": 180.0,
                "syncedLyrics": "[00:10.00]Short studio version"
              },
              {
                "id": 102,
                "trackName": "Echo Song",
                "artistName": "Luna",
                "duration": 245.0,
                "syncedLyrics": "[00:24.00]Extended cover intro\n[03:52.00]Longer outro line"
              }
            ]
        """.trimIndent()

        val engine = MockEngine { request ->
            val url = request.url.toString()
            when {
                url.contains("lyrics-api.boidu.dev/getLyrics") -> respond(
                    content = shortOriginalTtml,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString())
                )
                url.contains("lrclib.net/api/get") -> respond(
                    content = """{"message":"Track not found"}""",
                    status = HttpStatusCode.NotFound,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                url.contains("lrclib.net/api/search") -> respond(
                    content = lrclibSearchJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                url.contains("api-lyrics.simpmusic.org") -> respond(
                    content = "[]",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond(
                    content = "",
                    status = HttpStatusCode.NotFound
                )
            }
        }

        val repo = LyricsRepository(httpClient = jsonClient(engine))
        val coverResult = repo.resolveLyrics(
            title = "Echo Song",
            artist = "Luna",
            durationMs = 245_000L
        ).getOrThrow()

        assertEquals("lrclib", coverResult.sourceProvider)
        assertTrue(coverResult.lines.first().text.contains("Extended cover intro"))
        assertNotEquals(
            LyricsRepository.buildTrackKey("Echo Song", "Luna", 180_000L),
            LyricsRepository.buildTrackKey("Echo Song", "Luna", 245_000L)
        )
    }

    @Test
    fun fallsBackToSimpMusicOrSecondarySourceWhenLrclibReturnsNotFound() = runTest {
        val simpResponse = """
            {
              "data": [
                {
                  "id": "simp-99",
                  "songTitle": "Rare Cover",
                  "artistName": "Nova",
                  "durationSeconds": 212.0,
                  "syncedLyrics": "[00:12.00]Fetched from SimpMusic fallback"
                }
              ]
            }
        """.trimIndent()

        val engine = MockEngine { request ->
            val url = request.url.toString()
            when {
                url.contains("lrclib.net") -> respond(
                    content = "[]",
                    status = HttpStatusCode.NotFound,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                url.contains("api-lyrics.simpmusic.org/v1/search") -> respond(
                    content = simpResponse,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond(content = "", status = HttpStatusCode.NotFound)
            }
        }

        val repo = LyricsRepository(httpClient = jsonClient(engine))
        val resolved = repo.resolveLyrics(
            title = "Rare Cover",
            artist = "Nova",
            durationMs = 212_000L
        ).getOrThrow()

        assertEquals("simpmusic", resolved.sourceProvider)
        assertEquals(LyricSyncType.LINE, resolved.syncType)
        assertEquals("Fetched from SimpMusic fallback", resolved.lines.first().text)
    }
}
