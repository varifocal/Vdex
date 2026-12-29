# Shell Modes

Vdex lets you switch between three desktop backends from the **Vdex** home screen before starting a session.

## Mode comparison

| Mode | How windows run | Best for |
| --- | --- | --- |
| **Vbook** (default) | Each app runs on its own 90 Hz `VirtualDisplay` with Vdex window chrome, taskbar, and AOSP SystemUI panels | Daily tablet and phone use; cleanest multi-window layout and input behavior |
| **Native (Exp.)** | Hybrid mode using Android's built-in freeform window stack paired with Vdex panels | Testing native Android freeform behavior on ROMs with strong freeform support |
| **System DeX** | Hands off session control to Samsung DeX on One UI devices | One UI devices where you want stock Samsung DeX alongside Vdex toggles |

## Display settings

Open **Display** in Vdex settings to adjust:

- **Size & resolution:** Pick a preset or custom canvas resolution (for example `1920x1200`).
- **Sharpness / DPI:** Lower DPI fits more content on screen; higher DPI scales UI elements up for touch.
- **Rotation:** Lock landscape, portrait, or flip 180 degrees from either Display settings or the floating quick panel.
- **Look & feel:** Customize UI scale, window corner rounding, and icon packs.
