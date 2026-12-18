# LyricPulse — Native Step-by-Step Build Plan

Native **Kotlin Multiplatform + Compose Multiplatform** application (inspired by SimpMusic's architecture) that separates platform-independent core logic and shared UI from OS-specific platform adapters (**Android**, **Windows**, **Linux**).

We build **incrementally milestone by milestone**, pausing between steps to review behavior, customize visuals, and verify on target devices (**Android first**, then **Windows** and **Linux**).

---

## Core Feature Requirements (Confirmed)

1. **Shared Cross-Platform UI & Settings** (Identical UX across Android, Windows, Linux)
   - **Borderless Full-Screen Stage**: Covers the entire window/screen without borders.
   - **Tap-to-Reveal Auto-Hiding Controls**: Tapping/clicking the screen reveals a minimal settings icon and quick controls, then automatically hides after inactivity.
   - **Display Mode Toggle**: Show **Visualizer Only**, **Lyrics Only**, or **Visualizer + Lyrics**.
   - **Frame Rate Settings**: Selectable **45 / 60 / 90 / 120 FPS** target refresh rate for lyric interpolation and visualizer rendering.
   - **Lyric Visualization Styles (SimpMusic-Inspired)**:
     - **Liquid Crystal** effect (translucent glass layers, fluid shader/blur backdrop, luminous highlight wave).
     - **Dynamic Raising Words** (active words lift and scale smoothly with progress).
     - **Classic SimpMusic Highlighted** (smooth word/line fill highlight).
     - **Popping-Up Style** (kinetic pop-in word/line emphasis).
   - **Background Options**:
     - **Song Artwork / Profile** blurred & reactive backdrop (from track metadata / Better Lyrics artwork).
     - **Custom GIF / Image** user-selectable background.
     - **Pure OLED Black (`#000000`)** & **Theme Gradient** options.
   - **NCS-Style Audio Visualizer & Customization**:
     - Styles: **NCS Circular/Radial Halo**, **Linear Spectrum Bars**, **Dual Mirror Wave**, **Screen Border Pulse**.
     - Controls: **Resolution** (FFT bands: 32 / 64 / 128 / 256), **Strength / Gain**, **Bass Reactivity**, **Smoothing / Decay**, and **Color Themes**.
   - **Real-Time Lyrics Sync**:
     - Fetches from **Better Lyrics** (word-level TTML) & **LRCLIB** (line-level LRC & plain lyrics), plus local `.lrc` / `.ttml` import and offline saved tracks.
     - Quick sync nudge (`±100ms` / `±500ms`) persisted per track.

2. **Platform-Specific Capabilities**
   - **Android (Tested First)**
     - Live Now Playing & timeline listener (`NotificationListenerService` + `MediaSessionManager`).
     - Internal audio capture (**no microphone**): `AudioPlaybackCapture` (`MediaProjection`) primary + `Visualizer(sessionId = 0)` fallback + timeline cadence fallback if DRM blocks capture.
     - **Keep Screen On** stage mode (`FLAG_KEEP_SCREEN_ON`).
     - **Display Over Other Apps** (`SYSTEM_ALERT_WINDOW`) Foreground Service rendering a border visualizer around the screen even when the app is closed.
     - **Custom Always-On Display (AOD)**: Launches `#000000` OLED-black lock-screen overlay on screen-off + native Android `DreamService` Screen Saver.
   - **Desktop (`./windows` & `./linux`)**
     - **Windowed**, **Borderless Full-Screen**, and **Idle-Triggered OLED AOD** (detects idle input before OS monitor sleep, inhibits display sleep, and renders `#000000` AOD until activity resumes).
     - **Windows (`./windows`)**: SMTC Now Playing listener + WASAPI Loopback FFT + `GetLastInputInfo` / `SetThreadExecutionState` AOD.
     - **Linux (`./linux`)**: MPRIS2 D-Bus Now Playing listener + PipeWire/PulseAudio monitor FFT + X11/Wayland idle inhibit & AOD.

---

## Incremental Milestones

- [x] **Milestone 1 — KMP Foundation, Core Parsers, API Clients & Sync Clock**
  - Workspace Gradle KMP setup (`shared`, `androidApp`, `desktopApp`, plus `./windows` & `./linux` platform directories).
  - Domain models (`PlaybackState`, `SpectrumFrame`, `VisualizerConfig` with 45/60/90/120 FPS, `LyricStyle`, `BackgroundConfig`).
  - Multi-format TTML (Better Lyrics) + Enhanced LRC + Standard LRC + Plain text parsers.
  - LRCLIB & Better Lyrics repository client + `SyncClockEngine` + `commonTest` unit tests.
- [x] **Milestone 2 — Shared Compose UI, Liquid Crystal Lyrics & NCS Visualizer**
  - Borderless stage, tap-to-reveal auto-hiding settings overlay, display mode toggle (Visualizer / Lyrics / Both), and 45/60/90/120 FPS selection.
  - Skia/AGSL Liquid Crystal shader + Compose Canvas NCS radial, spectrum bars, dual wave, and border pulse visualizers with resolution, strength, bass, smoothing, and 5 theme controls.
  - SimpMusic-styled Liquid Crystal lyric renderer, Dynamic Raising / Classic / Popping-Up styles, and artwork/custom GIF-image/OLED-black background layer.
- [x] **Milestone 3 — Android Native Integration & Device Testing**
  - `MainActivity` launcher entry, borderless immersive edge-to-edge mode, Keep-Screen-On, and permission flows.
  - `NowPlayingNotificationListenerService` + `MediaSessionManager` live playback & timeline tracker.
  - `AudioPlaybackCaptureService` (`MediaProjection`) + `Visualizer(0)` FFT pipeline + DRM cadence fallback.
  - `BorderOverlayService` (`SYSTEM_ALERT_WINDOW`), `CustomAodActivity` (`ACTION_SCREEN_OFF`), and `LyricDreamService`.
- [x] **Milestone 3.5 — Reference-Driven Visual Upgrades, Controls & Fixes**
  - Saved reference screenshots in `./references/`.
  - Upgraded NCS visualizer to **Particle Mesh Wave Sphere** with Move (X/Y & drag) and Resize (scale) controls.
  - Added **Fluid Bloom** wave effect to Screen Border Overlay & Compose Border Pulse visualizer.
  - Added **SimpMusic Depth-of-Field Lyric Blur** + new **Inside Round Visualizer** radial-mask blur mode.
  - Added **Google Rainbow** color theme, **+100ms** default sync offset, **Reset Settings**, **Refresh Lyrics**, **Refresh Now Playing**, **Explicit AOD Customization** overrides, and Android Adaptive **App Icon**.
  - Fixed bottom **Play/Pause** and **Seek** controls to dispatch `MediaController.transportControls` to the active external player on Android.
- [ ] **Milestone 4 — Windows & Linux Desktop Modules (`./windows` & `./linux`)** *(Next Step)*
  - Windows SMTC + WASAPI Loopback + Idle AOD (`./windows`).
  - Linux MPRIS2 + PipeWire/PulseAudio + Idle AOD (`./linux`).
  - Shared Desktop Compose window manager (Windowed / Borderless Fullscreen / Idle AOD).
