# Setup and recovery

## Requirements

- Android 13 or later (`arm64-v8a`)
- [Shizuku](https://shizuku.rikka.app/) running via Wireless Debugging or ADB

## Initial setup

1. Install and start Shizuku on your device.
2. Install `Vdex-arm64-release.apk` from [Releases](https://github.com/varifocal/Vdex/releases).
3. Open Vdex and grant Shizuku authorization, Draw Over Other Apps, and Notification Access (needed for the Quick Settings and Notifications shade).
4. Pick a shell mode on the Vdex home screen:
   - **Vbook**: Each app runs on a 90 Hz VirtualDisplay with Vdex window chrome, taskbar, and AOSP panels. Best default for tablets and phones.
   - **Native (Exp.)**: Hybrid native freeform mode using Android's built-in freeform stack with Vdex panels.
   - **System DeX**: Hands off to Samsung DeX on One UI devices.
5. Choose your target resolution and DPI (for example `1920x1200 @ 240 dpi` on tablets) and tap **Start desktop**.

## If system navigation or display settings get stuck

First try **Unstick phone navigation** on the Vdex home screen. If the display scale or navigation bar still looks off after a force-close or reboot, run these over ADB:

```bash
adb shell wm size reset
adb shell wm density reset
adb shell settings put global policy_control null
adb shell settings put global window_animation_scale 1
adb shell settings put global transition_animation_scale 1
adb shell settings put global animator_duration_scale 1
```
