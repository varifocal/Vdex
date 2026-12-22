<p align="center">
  <a href="https://varifocal.github.io/projects/">
    <img src="./.github/readme-card.svg" width="100%" alt="Vdex" />
  </a>
</p>

# Vdex

A modern, high-performance **desktop mode for Android tablets and phones**, powered directly by **Shizuku**. Run the full **Vdex Book** windowed desktop environment directly on your device screen, or stream a low-latency encrypted secondary display to any other Android phone, tablet, or Android TV using the companion **Vdex Display** app.

---

## Screenshots

<p align="center">
  <img src="./docs/screenshots/home-tablet-dark.png" width="49%" alt="Vdex Home — Tablet Dark" />
  <img src="./docs/screenshots/home-tablet-light.png" width="49%" alt="Vdex Home — Tablet Light" />
</p>

<p align="center">
  <img src="./docs/screenshots/book-qs-notifications-dark.png" width="56%" alt="Vdex Book — Unified Quick Settings & Notifications Panel" />
  <img src="./docs/screenshots/home-phone-dark.png" width="24%" alt="Vdex Home — Phone Dark" />
</p>

<p align="center">
  <img src="./docs/screenshots/book-settings-dark.png" width="82%" alt="Vdex Book — Settings & Customization" />
</p>

---

## Highlights

### Vdex Book Desktop
- **Material 3 Expressive UI:** Spring-physics transitions, dynamic Material You color schemes, and **Google Sans Flex** variable-axis typography across every menu, popup, panel, and settings page.
- **Unified Quick Settings & Notifications:** Side-by-side notifications and Quick Settings panel with dynamic stock OEM tile discovery, live media player controls, AOSP-style tile press physics, and a full-panel power menu.
- **Desktop-class window management:** Single-click focus, 4-quadrant & third/center snapping, shared-seam dual resize, left/right titlebar buttons, double-click titlebar actions, focus-follows-mouse, inactive window opacity, pin-on-top, and **Force Fullscreen** (`F11`) with a 2-second top-edge hover titlebar reveal.
- **App Launcher & Menus:** Instant-typing App Launcher with All/Pinned/Recent filters, live KRunner-style math calculator, icon pack support, and rich context menus.
- **Keyboard & Mouse Capture:** Direct mouse and keyboard pass-through (`Ctrl+Alt+G`) with automatic focus handling for in-app text fields, plus Win11/KDE shortcuts (`Super+Up/Down/D/M/L/E/I/A`, `Alt+F4`, `F11`, `PrintScreen`).

### Gaming Mode (`Ctrl+Shift+G`)
- **Zero-overhead focus:** Forces the active game fullscreen while hiding all Vdex Book UI chrome (status bar, dock, desktop icons, widgets, wallpaper, and other windows) and detaching background `VirtualDisplay` surfaces so 100% of GPU/CPU goes to the game.
- **RAM & System Tuning:** Reclaims cached background RAM (`am kill-all`), enables Android Game Mode performance + fixed performance clocks via Shizuku, and sets Android system animation scales to `0x` while gaming.
- **Crash-safe restore:** Persists your original animation scales and power state before entering, automatically restoring everything on exit (or on next launch if interrupted). The 2-second top-edge hover titlebar stays available so you can exit anytime.

### Vdex Display Companion (`vdex-display/`)
A standalone **Jetpack Compose + Material 3 Expressive** receiver APK for phones, tablets, and Android TV (`LEANBACK_LAUNCHER`):
- **Encrypted OTA streaming:** VDX2 mutual challenge-response authentication (`PBKDF2-HMAC-SHA256` + `HMAC-SHA256` proofs) with per-IP brute-force lockout and **AES-256-GCM** encryption for all video, audio, clipboard, and reverse input frames.
- **Ultra-low-latency pipeline:** Zero-copy `VirtualDisplay` → hardware H.264 `MediaCodec` (`KEY_LATENCY = 0`, `KEY_LOW_LATENCY = 1`, `KEY_MAX_B_FRAMES = 0`, on-demand IDR) + 48 kHz stereo PCM audio.
- **Flexible connections:** Auto-discovery over Wi-Fi LAN (`_vdex._tcp.` via NSD + JmDNS), recent hosts, manual `IP:port`, and wired USB OTG (AOA 2.0) or `adb reverse`.
- **Live floating HUD:** Collapsible M3E telemetry pill (3-finger tap to toggle) showing live resolution, FPS, and bitrate, with one-tap keyframe refresh and disconnect.

---

## Quick Start

1. Install **Shizuku** on your host Android device and start it via Wireless Debugging or ADB.
2. Install the **Vdex** arm64 APK on your host device and grant Shizuku + overlay permissions.
3. Choose your display profile on the Vdex Home screen and tap **Start** to launch **Vdex Book**.
4. *(Optional)* Install **Vdex Display** on a second Android phone, tablet, or Android TV, tap **Share** on the Vdex Home screen, and connect over Wi-Fi LAN or USB OTG.

---

## Building from Source

### Main App (Flutter + Android)

```bash
flutter pub get
flutter analyze --no-fatal-infos --no-fatal-warnings
flutter test
cd android && ./gradlew :app:testGithubDebugUnitTest
cd .. && flutter build apk --release --flavor github --target-platform android-arm64
```

### Companion Receiver App (`vdex-display/`)

```bash
cd android
./gradlew -p ../vdex-display :app:testDebugUnitTest :app:assembleRelease
```

---

## Credits & License

Vdex builds upon the open-source foundation of **Dextop** by **NarYuki (NARI)** and contributors.

Licensed under the **GNU General Public License / AGPL** — see [LICENSE](LICENSE). Google Sans Flex is bundled under the SIL Open Font License 1.1.
