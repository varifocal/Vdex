<p align="center">
  <a href="https://varifocal.github.io/projects/">
    <img src="./.github/readme-card.svg" width="100%" alt="Vdex" />
  </a>
</p>

# Vdex

Desktop mode for Android tablets and phones, powered by Shizuku and written in native Jetpack Compose, Kotlin, and C++20.

Vdex runs a windowed desktop shell (**Vbook**) on a direct `VirtualDisplay`, offers an experimental **Native Freeform** hybrid mode, or hands off to **Samsung DeX** on One UI devices.

## Screenshots

<p align="center">
  <img src="./docs/screenshots/vdex-desktop-window.png" width="49%" alt="Vbook floating Chrome desktop window and taskbar" />
  <img src="./docs/screenshots/vdex-qs-notifications.png" width="49%" alt="AOSP Quick Settings and Notifications shade" />
</p>

<p align="center">
  <img src="./docs/screenshots/vdex-app-launcher.png" width="49%" alt="Vdex App Launcher with search, pinned, and running filters" />
  <img src="./docs/screenshots/vdex-quick-controls.png" width="49%" alt="Vdex quick controls overlay" />
</p>

<p align="center">
  <img src="./docs/screenshots/vdex-home-settings.png" width="49%" alt="Vdex Home and Settings" />
  <img src="./docs/screenshots/vdex-about.png" width="49%" alt="Vdex About and open-source credits" />
</p>

## What it does

### Vbook desktop
- Runs Android apps in resizable floating windows on a direct `VirtualDisplay` with DWM-style lifecycle, snapping, square tiled corners, taskbar hover previews, global `Alt+Tab` restore for minimized windows, `Win+D` desktop toggle, and drag marquee selection.
- Pulls Display 0 system dialogs and permission prompts into Vdex so you do not have to switch back to the phone screen.
- Includes built-in Shizuku `screenrecord` capture (hooked into the Samsung OEM screen recorder tile and quick peek REC button), screenshot chords, and area snip.
- Supports external monitor mirror, extend, and external-only output alongside Laptop mode.

### AOSP SystemUI panels
- Unified Quick Settings and Notifications shade with AOSP tile physics, live brightness and volume sliders, OEM tile sync, squiggly media progress bar, clipboard toast, and privacy peek indicator.
- App Launcher with instant app and web search, pinned apps, running filter, and touch or keyboard navigation.

### Input, mouse, and gaming
- Modular C++20 `evdev`/`uinput` input engine (`android/app/src/main/cpp/`) with `FocusedWindowInputRelay` and per-window `IVirtualDevice` VirtualMouse hover for Chrome and desktop apps.
- Game Capture uses kernel `EVIOCGRAB` via Shizuku for 360-degree mouse aim, 8-way WASD and stick drag, localized capture box with touch passthrough, and overlay presets.
- Gaming Mode (`Ctrl+Shift+G`) suspends desktop chrome and background displays, disables system animations, and restores everything cleanly on exit.

## Documentation

Full guides live in the **[Vdex Wiki](https://github.com/varifocal/Vdex/wiki)** (synced from [`docs/wiki/`](docs/wiki/)):

- [Setup & Permissions](https://github.com/varifocal/Vdex/wiki/Setup-and-Permissions)
- [Shell Modes](https://github.com/varifocal/Vdex/wiki/Shell-Modes)
- [Desktop & Window Management](https://github.com/varifocal/Vdex/wiki/Desktop-and-Window-Management)
- [Shortcuts, Input & Gaming](https://github.com/varifocal/Vdex/wiki/Shortcuts-and-Input)
- [External Displays & Cast](https://github.com/varifocal/Vdex/wiki/External-Displays-and-Cast)
- [Android Auto (CarDex)](https://github.com/varifocal/Vdex/wiki/Android-Auto-CarDex)
- [Building from Source](https://github.com/varifocal/Vdex/wiki/Building-from-Source)
- [Troubleshooting & Recovery](https://github.com/varifocal/Vdex/wiki/Troubleshooting-and-Recovery)

## Getting started

1. Install and start [Shizuku](https://shizuku.rikka.app/) via Wireless Debugging or ADB.
2. Download `Vdex-arm64-release.apk` from [Releases](https://github.com/varifocal/Vdex/releases) and grant Shizuku and overlay permissions.
3. Choose a shell mode (`Vbook`, `Native`, or `System DeX`), pick a resolution, and tap **Start desktop**.

Requires Android 13 or later (`arm64-v8a`).

## Building

Requires JDK 17, Android SDK 36, NDK `28.2.13676358`, and CMake `3.22.1`.

```bash
cd android
./gradlew :app:assembleGithubDebug
```

For a release build (uses `DEXTOP_KEYSTORE_FILE`, `DEXTOP_KEY_ALIAS`, `DEXTOP_STORE_PASSWORD`, and `DEXTOP_KEY_PASSWORD` from `.env` or environment):

```bash
cd android
./gradlew :app:assembleGithubRelease
```

## Credits & license

Maintained by **varifocal**, built on [Dextop](https://github.com/n4tsu) by **NarYuki (n4tsu)**, with game input ideas inspired by KeySync and XtMapper.

Licensed under **GNU AGPL-3.0-or-later** ([LICENSE](LICENSE)).
