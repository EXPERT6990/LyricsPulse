# Windows Platform Module (`./windows`)

Platform-specific Windows adapters for LyricPulse (**Milestone 4 — Implemented**):

- **Now Playing & Timeline (`WindowsSmtcNowPlayingProvider.kt`)**: Windows System Media Transport Controls (SMTC) listener and transport controls (`Play/Pause`, `Seek`, `Refresh`) via a persistent WinRT PowerShell host.
- **Internal Audio Capture (`WindowsWasapiLoopbackCapture.kt`)**: WASAPI Loopback (`AUDCLNT_STREAMFLAGS_LOOPBACK`) 44.1 kHz mono PCM stream -> `Radix2Fft` spectrum analyzer (zero microphone usage) with automatic cadence fallback when silent.
- **Idle & Display Modes (`WindowsIdleAndSleepController.kt`)**:
  - Monitors system-wide idle time via `User32.GetLastInputInfo` and triggers `#000000` OLED Always-On Display before monitor sleep.
  - Manages `Kernel32.SetThreadExecutionState` (`ES_CONTINUOUS | ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED`) for Keep-Screen-On and OLED AOD.

### Run / Package on Windows
```powershell
.\gradlew.bat :desktopApp:run
.\gradlew.bat :desktopApp:packageMsi
```
