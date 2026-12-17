# Windows Platform Module (`./windows`)

Platform-specific Windows adapters for LyricPulse (implemented in **Milestone 4** after Android Milestone 3 validation):

- **Now Playing & Timeline**: Windows System Media Transport Controls (SMTC) listener via WinRT/JNA bridge.
- **Internal Audio Capture (No Mic)**: WASAPI Loopback (`AUDCLNT_STREAMFLAGS_LOOPBACK`) PCM stream -> FFT spectrum analyzer.
- **Display Modes**:
  - Windowed
  - Borderless Full-Screen
  - Idle-Triggered OLED Always-On Display (monitors `GetLastInputInfo` before OS display sleep, manages `SetThreadExecutionState`, and renders `#000000` AOD stage until input resumes).
