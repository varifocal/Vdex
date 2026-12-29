# Setup & Permissions

<p align="center">
  <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/docs/screenshots/vdex-home-settings.png" width="85%" alt="Vdex Home and Settings screen" />
</p>

## Requirements

- Android 13 or later (`arm64-v8a`)
- [Shizuku](https://shizuku.rikka.app/) installed and running (via Wireless Debugging on Android 11+ or via `adb` from a PC)

## Installation

1. Start **Shizuku** and verify its status shows running.
2. Download and install `Vdex-arm64-release.apk` from [Releases](https://github.com/varifocal/Vdex/releases).
3. Open Vdex and head to **Permissions** in the left sidebar.

## Required permissions

| Permission | Why Vdex needs it |
| --- | --- |
| **Shizuku** | Creates virtual displays, forwards privileged input (`uinput`/`EVIOCGRAB`), manages window tasks, and runs direct `screenrecord` capture |
| **Draw Over Other Apps** | Renders the taskbar, floating quick controls panel, and AOSP Quick Settings / App Launcher overlays |
| **Notification Access** | Populates live notifications, reply/dismiss actions, and media controls inside the Quick Settings shade |

## First launch

1. On the **Vdex** home tab, choose your **Shell mode** (`Vbook` is the recommended default).
2. Open **Display** to set your preferred resolution and DPI (for example `1920x1200 @ 240 dpi` on tablets).
3. Optional: tap **Pin a home screen toggle** on the Vdex home screen to drop a one-tap launcher shortcut.
4. Tap **Start desktop**.

If your normal Android navigation bar or display scale ever gets stuck after a crash or force-close, see [[Troubleshooting & Recovery|Troubleshooting-and-Recovery]].
