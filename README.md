<p align="center">
  <a href="https://varifocal.github.io/projects/">
    <img src="./.github/readme-card.svg" width="100%" alt="Vdex" />
  </a>
</p>

# Vdex

Desktop mode for Android tablets and phones, powered by Shizuku.

Vdex runs a windowed desktop shell (**Vdex Book**) directly on your device screen or hands off to **Samsung DeX** on One UI devices. It also includes a companion receiver app (`vdex-display/`) for streaming a secondary display to another Android phone, tablet, or TV over LAN or USB.

## Screenshots

<p align="center">
  <img src="./docs/screenshots/book-multitasking-dark.png" width="49%" alt="Vdex Book multi-window desktop" />
  <img src="./docs/screenshots/book-game-overlay-dark.png" width="49%" alt="Game Capture overlay editor over Silver Palace" />
</p>

<p align="center">
  <img src="./docs/screenshots/book-qs-notifications-dark.png" width="49%" alt="Unified Quick Settings and Notifications panel" />
  <img src="./docs/screenshots/book-launcher-dark.png" width="49%" alt="App launcher and desktop settings" />
</p>

<p align="center">
  <img src="./docs/screenshots/dex-mode-dark.png" width="49%" alt="Samsung DeX mode" />
  <img src="./docs/screenshots/book-settings-dark.png" width="49%" alt="Vdex Book settings" />
</p>

<p align="center">
  <img src="./docs/screenshots/home-tablet-dark.png" width="49%" alt="Vdex home screen" />
  <img src="./docs/screenshots/settings-tablet-dark.png" width="49%" alt="Vdex settings screen" />
</p>

## What it does

### Vdex Book
- Windowed Android apps on a direct `VirtualDisplay` with snapping, tiling, resize handles, minimize/maximize, pin-on-top, and Force Fullscreen (`F11`) with a 2-second top-edge hover reveal.
- Unified Quick Settings and Notifications panel pulling stock OEM tiles, live brightness/volume sliders, media controls, full-width notification cards, and 2-second incoming notification toasts.
- App launcher with instant search, pinned apps, keyboard arrow navigation, inline math calculation, and Google search fallback.
- Native C++20 `evdev`/`uinput` input engine (`android/app/src/main/cpp/`) for physical mouse/keyboard routing and touch gestures.

### Game Capture & Gaming Mode
- Game Capture uses kernel `EVIOCGRAB` via Shizuku to lock the physical mouse for 360-degree camera aim, 8-way WASD movement (with Gacha center-to-edge stick drag), custom key-to-touch bindings, hold-`Alt` free-cursor touch, and a live overlay editor.
- Gaming Mode (`Ctrl+Shift+G`) hides desktop chrome, detaches background displays, kills cached background processes, sets system animation scales to `0x`, and restores everything when you exit.

### Vdex Display (`vdex-display/`)
- Standalone Jetpack Compose receiver APK for phones, tablets, and Android TV.
- Streams hardware-encoded H.264 video and 48 kHz PCM audio over AES-256-GCM encrypted LAN or USB OTG connections.
- Hidden by default in the host app: open **Settings -> App info** and tap the app logo 10 times to unlock it permanently.

## Getting started

1. Install and start [Shizuku](https://shizuku.rikka.app/) via Wireless Debugging or ADB.
2. Grab `Vdex-arm64-release.apk` from [Releases](https://github.com/varifocal/Vdex/releases) and grant Shizuku + overlay permissions.
3. Pick a resolution and tap **Start**.

Requires Android 13 or later (`arm64-v8a`).

## Building

Main app (Flutter + Android + C++20 NDK):

```bash
flutter pub get
flutter build apk --release --flavor github --target-platform android-arm64
```

Companion display receiver:

```bash
cd android
./gradlew -p ../vdex-display :app:assembleRelease
```

## Credits & license

Vdex is maintained by **varifocal** and built on [Dextop](https://github.com/n4tsu) by **NarYuki (n4tsu)**. Game input mapping takes inspiration from KeySync and XtMapper.

Licensed under **GNU AGPL-3.0-or-later** ([LICENSE](LICENSE)). Google Sans Flex is bundled under the SIL Open Font License 1.1.
