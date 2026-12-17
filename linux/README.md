# Linux Platform Module (`./linux`)

Platform-specific Linux adapters for LyricPulse (implemented in **Milestone 4** after Android Milestone 3 validation):

- **Now Playing & Timeline**: MPRIS2 D-Bus (`org.mpris.MediaPlayer2.Player`) metadata & position listener.
- **Internal Audio Capture (No Mic)**: PipeWire / PulseAudio monitor source PCM stream -> FFT spectrum analyzer.
- **Display Modes**:
  - Windowed
  - Borderless Full-Screen
  - Idle-Triggered OLED Always-On Display (monitors X11/Wayland idle time + `org.freedesktop.ScreenSaver` inhibit before OS DPMS monitor sleep, rendering `#000000` AOD stage until input resumes).
