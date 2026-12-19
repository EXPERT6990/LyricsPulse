package com.lyricpulse.android.data

import android.content.Context
import com.lyricpulse.shared.data.JsonFilePreferencesStore
import com.lyricpulse.shared.data.JsonFileTrackCacheStore
import com.lyricpulse.shared.data.StagePreferencesStore
import com.lyricpulse.shared.data.TrackCacheStore
import java.io.File

object AndroidPersistence {
    fun createTrackStore(context: Context): TrackCacheStore {
        val file = File(context.applicationContext.filesDir, "saved_tracks.json")
        return JsonFileTrackCacheStore(
            readTextFile = { if (file.exists()) file.readText() else null },
            writeTextFile = { content -> file.writeText(content) }
        )
    }

    fun createPreferencesStore(context: Context): StagePreferencesStore {
        val file = File(context.applicationContext.filesDir, "stage_preferences.json")
        return JsonFilePreferencesStore(
            readTextFile = { if (file.exists()) file.readText() else null },
            writeTextFile = { content -> file.writeText(content) }
        )
    }
}
