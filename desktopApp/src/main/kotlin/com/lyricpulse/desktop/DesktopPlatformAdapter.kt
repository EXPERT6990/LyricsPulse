package com.lyricpulse.desktop

import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.NowPlayingProvider
import java.io.File

enum class DesktopOs {
    WINDOWS,
    LINUX,
    OTHER;

    companion object {
        fun detect(): DesktopOs {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                osName.contains("win") -> WINDOWS
                osName.contains("nux") || osName.contains("nix") || osName.contains("aix") -> LINUX
                else -> OTHER
            }
        }
    }
}

interface DesktopIdleAndSleepController {
    /**
     * Returns OS-wide user idle duration (keyboard/mouse) in milliseconds, or 0L if unavailable.
     */
    fun getUserIdleTimeMs(): Long

    /**
     * Inhibits or releases OS monitor sleep / screen blanking (used for Keep-Screen-On and OLED AOD).
     */
    fun setPreventDisplaySleep(prevent: Boolean)

    fun dispose() {}
}

interface DesktopPlatformAdapter {
    val os: DesktopOs
    val nowPlayingProvider: NowPlayingProvider
    val audioCaptureProvider: AudioSpectrumCaptureProvider
    val idleAndSleepController: DesktopIdleAndSleepController

    fun isInternalLoopbackActive(): Boolean
    fun restartInternalAudioCapture(bandCount: Int)
    fun dispose() {
        nowPlayingProvider.stopListening()
        audioCaptureProvider.stopCapture()
        idleAndSleepController.setPreventDisplaySleep(false)
        idleAndSleepController.dispose()
    }
}

object DesktopStoragePaths {
    fun appDataDir(): File {
        val os = DesktopOs.detect()
        val baseDir = when (os) {
            DesktopOs.WINDOWS -> {
                val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                if (appData != null) File(appData) else File(System.getProperty("user.home"), "AppData/Roaming")
            }
            DesktopOs.LINUX -> {
                val xdg = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                if (xdg != null) File(xdg) else File(System.getProperty("user.home"), ".config")
            }
            DesktopOs.OTHER -> File(System.getProperty("user.home"), ".lyricpulse")
        }
        return File(baseDir, "LyricPulse").apply { mkdirs() }
    }
}
