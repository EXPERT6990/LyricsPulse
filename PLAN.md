# LyricPulse — Native Step-by-Step Build Plan

Native **Kotlin Multiplatform + Compose Multiplatform** application (inspired by SimpMusic's architecture) that separates platform-independent core logic and shared UI from OS-specific platform adapters (**Android**, **Windows**, **Linux**).

We build **incrementally milestone by milestone**, pausing between steps to review behavior, customize visuals, and verify on target devices (**Android first**, then **Windows** and **Linux**).

---

## Core Feature Requirements (Confirmed)

1. **Shared Cross-Platform UI & Settings** (Identical UX across Android, Windows, Linux)
   - **Borderless Full-Screen Stage**: Covers the entire window/screen without borders.
   - **Tap-to-Reveal Auto-Hiding Controls**: Tapping/clicking the screen reveals a minimal settings icon and quick controls, then automatically hides after inactivity.
   - **Persistent Settings & Track Library**: All user stage preferences, visualizer configuration, sync offsets, AOD overrides, and saved tracks persist reliably across restarts.
   - **Display Mode Toggle**: Show **Visualizer Only**, **Lyrics Only**, or **Visualizer + Lyrics**.
   - **Frame Rate Settings**: Selectable **45 / 60 / 90 / 120 FPS** target refresh rate for lyric interpolation and visualizer rendering.
   - **Lyric Visualization Styles (SimpMusic-Inspired)**:
     - **Liquid Crystal** effect (translucent glass layers, fluid shader/blur backdrop, luminous highlight wave).
     - **Dynamic Raising Words** (active words lift and scale smoothly with progress).
     - **Classic SimpMusic Highlighted** (smooth word/line fill highlight).
     - **Popping-Up Style** (kinetic pop-in word/line emphasis).
     - **Lyric Blur / Mask Modes**: SimpMusic Depth Blur, Inside Round Visualizer (sharp inside sphere, soft edge blur, heavy blur outside), and Sharp All.
   - **Background Options**:
     - **Song Artwork / Profile** blurred & reactive backdrop (from track metadata / Better Lyrics artwork).
     - **Custom GIF / Image** user-selectable background.
     - **Pure OLED Black (`#000000`)** & **Liquid Crystal Shader** options.
   - **NCS-Style Audio Visualizer & Customization**:
     - Styles: **NCS Particle Sphere** (movable/resizable), **Spectrum Bars**, **Dual Mirror Wave**, **Fluid Edge Bloom** (filled flush against screen borders).
     - Reactivity Modes: **Adaptive (Intensity/Beat)** (sphere grows with audio intensity & bass drops), **Frequency** (per-band FFT response), and **Audio Hybrid**.
     - Controls: **Resolution** (FFT bands: 32 / 64 / 128 / 256), **Strength / Gain**, **Bass Reactivity**, **Smoothing / Decay**, and **Color Themes** (including **Google Rainbow**).
   - **Real-Time Lyrics Sync**:
     - Fetches from **Better Lyrics** (word-level TTML) & **LRCLIB** (line-level LRC & plain lyrics), plus local `.lrc` / `.ttml` import and offline saved tracks.
     - Default `+100ms` sync offset with quick nudge controls (`±100ms`) persisted per track.

2. **Performance, GPU/CPU & Resource Optimization Principles** *(Ongoing Focus)*
   - **Zero-Allocation Render Loop**: Reuse FFT/DSP arrays, `Path` objects, and shader uniforms across frames to eliminate GC churn at 90/120 FPS.
   - **Scoped Recomposition & Canvas Isolation**: Keep high-frequency spectrum/time updates isolated inside `Canvas` / `graphicsLayer` draw phases so Compose tree layouts do not recompose every frame.
   - **Low-Overhead Shaders & Adaptive Pacing**: Prefer lightweight fragment shaders (AGSL/SkSL), hardware-accelerated layers, resolution scaling, and automatic frame-rate throttling in AOD or idle states to minimize GPU/CPU/battery load.

3. **Platform-Specific Capabilities**
   - **Android (Tested First)**
     - Live Now Playing & timeline listener (`NotificationListenerService` + `MediaSessionManager` + `transportControls` Play/Pause/Seek).
     - Internal audio capture (**no microphone**): `AudioPlaybackCapture` (`MediaProjection`) primary + `Visualizer(sessionId = 0)` fallback + timeline cadence fallback if DRM blocks capture.
     - **Keep Screen On** stage mode (`FLAG_KEEP_SCREEN_ON`).
     - **Display Over Other Apps** (`SYSTEM_ALERT_WINDOW`) Foreground Service rendering a border-anchored fluid visualizer around the screen when LyricPulse is closed/minimized.
     - **Custom Always-On Display (AOD)**: Launches `#000000` OLED-black lock-screen overlay on screen-off + native Android `DreamService` Screen Saver with explicit AOD overrides.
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
  - Skia/AGSL Liquid Crystal shader + Compose Canvas NCS radial, spectrum bars, dual wave, and border pulse visualizers with resolution, strength, bass, smoothing, and theme controls.
  - SimpMusic-styled Liquid Crystal lyric renderer, Dynamic Raising / Classic / Popping-Up styles, and artwork/custom GIF-image/OLED-black background layer.
- [x] **Milestone 3 — Android Native Integration & Device Testing**
  - `MainActivity` launcher entry, borderless immersive edge-to-edge mode, Keep-Screen-On, and permission flows.
  - `NowPlayingNotificationListenerService` + `MediaSessionManager` live playback & timeline tracker.
  - `AudioPlaybackCaptureService` (`MediaProjection`) + `Visualizer(0)` FFT pipeline + DRM cadence fallback.
  - `BorderOverlayService` (`SYSTEM_ALERT_WINDOW`), `CustomAodActivity` (`ACTION_SCREEN_OFF`), and `LyricDreamService`.
- [x] **Milestone 3.5 — Reference-Driven Visual Upgrades, Controls & Android Polish**
  - Saved reference screenshots in `./references/`.
  - Upgraded NCS visualizer to **Particle Mesh Wave Sphere** with Move/Resize and **Adaptive Intensity / Frequency / Hybrid** reactivity modes.
  - Upgraded **Fluid Edge Bloom** visualizer & Screen Border Overlay to fill flush against all 4 screen borders with inward bloom.
  - Fixed persistent settings storage (`stage_preferences.json`), Border Overlay foreground/background sync, and **Inside Round Visualizer** active-line centering + radial blur masking.
  - Added **Google Rainbow** color theme, **+100ms** default sync offset, **Reset Settings**, **Refresh Lyrics**, **Refresh Now Playing**, **Explicit AOD Customization**, Android Adaptive **App Icon**, and working external **Play/Pause/Seek** controls.
- [x] **Milestone 4 — Windows & Linux Desktop Modules (`./windows` & `./linux`)** *(Ready for Desktop Testing)*
  - Windows SMTC live session + transport controls, WASAPI Loopback (`AUDCLNT_STREAMFLAGS_LOOPBACK`) FFT, and `GetLastInputInfo` + `SetThreadExecutionState` Idle AOD (`./windows`).
  - Linux MPRIS2 D-Bus listener + transport controls, PipeWire/PulseAudio monitor loopback (`parec`/`pw-record`) FFT, and X11/Wayland idle + ScreenSaver/systemd inhibit Idle AOD (`./linux`).
  - Shared Desktop Compose window manager (`desktopApp`) supporting Windowed, Borderless Fullscreen, Idle-Triggered OLED AOD, persistent JSON storage, keyboard shortcuts (`F11` / `Esc`), and click-through Border Overlay window.
- [x] **Milestone 5 — Dynamic GPU Fluid Simulation Background & Visualizer + GPU/CPU Optimization** *(Ready for Android & Desktop Testing)*
  - Lightweight 2D Navier-Stokes Eulerian fluid solver (`FluidSimulationSolver`, zero-allocation array pipeline, selectable Eco `48x32` / Balanced `68x44` / Ultra `92x60` grids, hardware bilinear GPU upscaling via `FluidPixelSurface`) with interactive stage touch/cursor swirl injection and 4 reference-inspired presets (**Vortex Plumes**, **Glowing Tendrils**, **Plasma Swirl**, **Prism Bokeh**).
  - GPU Curl-Vortex Fluid Background Shader (`BackgroundStyle.FLUID_SIMULATION` via AGSL on Android 13+ / SkSL on Desktop) driven by bass & overall intensity.
  - Zero-allocation optimization pass across `VisualizerDspProcessor` (double-buffered outputs), `Radix2Fft` (cached Hann window & zero-slice accumulation), `SyncClockEngine`, Desktop Skia uniform reuse, and `VisualizerCanvas` pooled `Path`/wave buffers.
