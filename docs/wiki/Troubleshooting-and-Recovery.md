# Troubleshooting & Recovery

## Navigation bar or display scale is stuck

1. Open Vdex and tap **Unstick phone navigation** on the home screen.
2. If the display size, density, immersive policy, or animation scales still look wrong after a force-close or reboot, reset them over ADB:

```bash
adb shell wm size reset
adb shell wm density reset
adb shell settings put global policy_control null
adb shell settings put global window_animation_scale 1
adb shell settings put global transition_animation_scale 1
adb shell settings put global animator_duration_scale 1
```

## Shizuku not detected or stops working

- Open the **Shizuku** app and confirm the service is active. On Android 13+, Shizuku needs to be restarted after every reboot unless you use root.
- Re-check **Authorized applications** inside Shizuku and ensure **Vdex** is enabled.
- Make sure battery optimization is set to **Unrestricted** for both Shizuku and Vdex so Android does not kill the background relay.

## Notifications or media controls missing in Quick Settings

- Open Vdex **Permissions** and confirm **Notification Access** is granted to Vdex.
- Toggle Notification Access off and back on if Android revoked the listener binding after an app update.

## Reporting a bug

When opening an [issue](https://github.com/varifocal/Vdex/issues), include:
- Device model and Android / One UI version
- Shell mode (`Vbook`, `Native`, or `System DeX`) and display resolution/DPI
- Steps to reproduce and whether it happens on the internal display or an external monitor
