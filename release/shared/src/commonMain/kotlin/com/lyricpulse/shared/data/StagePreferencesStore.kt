package com.lyricpulse.shared.data

import com.lyricpulse.shared.model.StagePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

@Serializable
data class PersistedStageState(
    val preferences: StagePreferences = StagePreferences(),
    val borderOverlayEnabled: Boolean = false,
    val customAodEnabled: Boolean = false
)

interface StagePreferencesStore {
    fun loadStateSync(): PersistedStageState
    suspend fun loadState(): PersistedStageState
    suspend fun saveState(state: PersistedStageState)
}

class JsonFilePreferencesStore(
    private val readTextFile: () -> String?,
    private val writeTextFile: (String) -> Unit
) : StagePreferencesStore {

    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    @Volatile
    private var cachedState: PersistedStageState? = null

    override fun loadStateSync(): PersistedStageState {
        cachedState?.let { return it }
        val raw = runCatching { readTextFile() }.getOrNull()?.takeIf { it.isNotBlank() }
        val decoded = if (raw != null) {
            runCatching { json.decodeFromString<PersistedStageState>(raw) }.getOrNull()
        } else {
            null
        } ?: PersistedStageState()
        cachedState = decoded
        return decoded
    }

    override suspend fun loadState(): PersistedStageState = withContext(Dispatchers.Default) {
        mutex.withLock {
            loadStateSync()
        }
    }

    override suspend fun saveState(state: PersistedStageState) {
        withContext(Dispatchers.Default) {
            mutex.withLock {
                cachedState = state
                runCatching {
                    val encoded = json.encodeToString(state)
                    writeTextFile(encoded)
                }
            }
        }
    }
}
