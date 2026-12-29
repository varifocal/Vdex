<p align="center">
  <a href="https://github.com/varifocal/Vdex">
    <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/.github/readme-card.svg" width="100%" alt="Vdex" />
  </a>
</p>

**Vdex** is a native desktop environment for Android 13+ tablets and phones, powered by Shizuku and written in Jetpack Compose, Kotlin, and C++20.

It runs apps in resizable floating windows on a direct `VirtualDisplay` (**Vbook**), offers an experimental **Native Freeform** hybrid mode, or hands off to **Samsung DeX** on One UI devices.

<p align="center">
  <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/docs/screenshots/vdex-desktop-window.png" width="49%" alt="Vbook floating Chrome desktop window and taskbar" />
  <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/docs/screenshots/vdex-qs-notifications.png" width="49%" alt="AOSP Quick Settings and Notifications shade" />
</p>

## Wiki pages

| Page | What it covers |
| --- | --- |
| [[Setup & Permissions\|Setup-and-Permissions]] | Requirements, Shizuku setup, required permissions, and first launch |
| [[Shell Modes\|Shell-Modes]] | Vbook vs. Native (Exp.) vs. System DeX, resolution, and DPI tuning |
| [[Desktop & Windows\|Desktop-and-Window-Management]] | Window chrome, snapping, AOSP Quick Settings, App Launcher, quick panel, and recording |
| [[Shortcuts, Input & Gaming\|Shortcuts-and-Input]] | Keyboard chords, C++20 input engine, VirtualMouse hover, Game Capture, and Gaming Mode |
| [[External Displays & Cast\|External-Displays-and-Cast]] | Mirror, Extend, External-only monitors, Laptop mode, and Google Cast receiver setup |
| [[Android Auto (CarDex)\|Android-Auto-CarDex]] | `:cardex` and `:cardexdriving` modules and local DHU test profiles |
| [[Building from Source\|Building-from-Source]] | Toolchain requirements, Gradle flavors, release signing, and unit tests |
| [[Troubleshooting & Recovery\|Troubleshooting-and-Recovery]] | Unsticking navigation, ADB reset commands, and Shizuku checks |

## Quick requirements

- **Android:** 13 or later (`minSdk 33`, `arm64-v8a`)
- **Privilege backend:** [Shizuku](https://shizuku.rikka.app/) running over Wireless Debugging or ADB
- **Latest APK:** Download `Vdex-arm64-release.apk` from [Releases](https://github.com/varifocal/Vdex/releases)
