package com.lyricpulse.windows

import com.lyricpulse.desktop.DesktopOs
import com.lyricpulse.desktop.DesktopPlatformAdapter

class WindowsPlatformAdapter : DesktopPlatformAdapter {
    override val os: DesktopOs = DesktopOs.WINDOWS
    override val nowPlayingProvider = WindowsSmtcNowPlayingProvider()
    override val audioCaptureProvider = WindowsWasapiLoopbackCapture()
    override val idleAndSleepController = WindowsIdleAndSleepController()

    override fun isInternalLoopbackActive(): Boolean = audioCaptureProvider.isLoopbackActive

    override fun restartInternalAudioCapture(bandCount: Int) {
        audioCaptureProvider.stopCapture()
        audioCaptureProvider.startCapture(bandCount)
    }
}
