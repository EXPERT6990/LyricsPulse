package com.lyricpulse.linux

import com.lyricpulse.desktop.DesktopOs
import com.lyricpulse.desktop.DesktopPlatformAdapter

class LinuxPlatformAdapter : DesktopPlatformAdapter {
    override val os: DesktopOs = DesktopOs.LINUX
    override val nowPlayingProvider = LinuxMprisNowPlayingProvider()
    override val audioCaptureProvider = LinuxLoopbackAudioCapture()
    override val idleAndSleepController = LinuxIdleAndInhibitController()

    override fun isInternalLoopbackActive(): Boolean = audioCaptureProvider.isMonitorCaptureActive

    override fun restartInternalAudioCapture(bandCount: Int) {
        audioCaptureProvider.stopCapture()
        audioCaptureProvider.startCapture(bandCount)
    }
}
