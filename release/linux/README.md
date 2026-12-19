# Linux Platform Module (`./linux`)

Platform-specific Linux adapters for LyricPulse (**Milestone 4 — Implemented**):

- **Now Playing & Timeline (`LinuxMprisNowPlayingProvider.kt`)**: MPRIS2 D-Bus (`org.mpris.MediaPlayer2.Player`) metadata, position polling, and transport controls (`PlayPause`, `SetPosition`, `Seek`) via `gdbus`.
- **Internal Audio Capture (`LinuxLoopbackAudioCapture.kt`)**: PipeWire / PulseAudio default sink `.monitor` PCM stream (`parec` / `pw-record`) -> `Radix2Fft` spectrum analyzer (zero microphone usage) with automatic cadence fallback when silent.
- **Idle & Display Modes (`LinuxIdleAndInhibitController.kt`)**:
  - Idle time monitoring via GNOME Mutter `IdleMonitor`, `xprintidle`, or X11 `libXss` (`XScreenSaverQueryInfo`) via JNA.
  - Display sleep inhibition via `org.freedesktop.ScreenSaver` D-Bus (and `systemd-inhibit` fallback) for Keep-Screen-On and Idle-Triggered OLED Always-On Display.

### Run / Package on Linux
```bash
./gradlew :desktopApp:run
./gradlew :desktopApp:packageAppImage
```
