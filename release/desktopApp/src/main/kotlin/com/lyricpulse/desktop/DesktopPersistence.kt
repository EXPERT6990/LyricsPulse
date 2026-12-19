package com.lyricpulse.desktop

import com.lyricpulse.shared.data.JsonFilePreferencesStore
import com.lyricpulse.shared.data.JsonFileTrackCacheStore
import com.lyricpulse.shared.data.StagePreferencesStore
import com.lyricpulse.shared.data.TrackCacheStore
import java.io.File

object DesktopPersistence {
    private fun atomicWrite(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun createTrackStore(baseDir: File = DesktopStoragePaths.appDataDir()): TrackCacheStore {
        val file = File(baseDir, "saved_tracks.json")
        return JsonFileTrackCacheStore(
            readTextFile = { if (file.exists()) file.readText(Charsets.UTF_8) else null },
            writeTextFile = { encoded -> atomicWrite(file, encoded) }
        )
    }

    fun createPreferencesStore(baseDir: File = DesktopStoragePaths.appDataDir()): StagePreferencesStore {
        val file = File(baseDir, "stage_preferences.json")
        return JsonFilePreferencesStore(
            readTextFile = { if (file.exists()) file.readText(Charsets.UTF_8) else null },
            writeTextFile = { encoded -> atomicWrite(file, encoded) }
        )
    }
}
