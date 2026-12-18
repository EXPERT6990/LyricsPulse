package com.lyricpulse.shared.data

import com.lyricpulse.shared.model.LyricTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class JsonFileTrackCacheStore(
    private val readTextFile: () -> String?,
    private val writeTextFile: (String) -> Unit
) : TrackCacheStore {

    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }
    private var loaded = false
    private val cache = LinkedHashMap<String, LyricTrack>()

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val raw = runCatching { readTextFile() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val items = json.decodeFromString<List<LyricTrack>>(raw)
            items.forEach { cache[it.id] = it }
        }
    }

    private fun persist() {
        runCatching {
            val encoded = json.encodeToString(cache.values.toList())
            writeTextFile(encoded)
        }
    }

    override suspend fun getSavedTrack(key: String): LyricTrack? = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            cache[key]
        }
    }

    override suspend fun saveTrack(track: LyricTrack) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            cache[track.id] = track.copy(savedLocally = true)
            persist()
        }
    }

    override suspend fun updateOffset(key: String, offsetMs: Long) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            val existing = cache[key]
            if (existing != null) {
                cache[key] = existing.copy(offsetMs = offsetMs)
                persist()
            }
        }
    }

    override suspend fun listSavedTracks(): List<LyricTrack> = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            cache.values.toList()
        }
    }

    override suspend fun removeTrack(key: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureLoaded()
            cache.remove(key)
            persist()
        }
    }
}
