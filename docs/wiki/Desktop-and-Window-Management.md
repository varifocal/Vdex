# Desktop & Window Management

## Vbook window system

Vbook uses a DWM-style window lifecycle over direct virtual displays:

- **Floating and tiled windows:** Drag titlebars to move, drag edges or corners to resize, and snap windows to screen halves with square tiled corners.
- **Titlebar menus:** Click an app's title or chevron in the window header for pin-on-top, snap/tile, resize, and close actions.
- **Taskbar hover previews:** Hover a taskbar app icon with a mouse or trackpad to preview open windows for that app.
- **Desktop drag marquee:** Click and drag on empty wallpaper space.
- **Display 0 dialog forwarding:** System permission prompts and dialogs spawned on the main display are pulled into Vdex so you do not have to drop back to the phone screen.

## AOSP SystemUI panels

<p align="center">
  <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/docs/screenshots/vdex-app-launcher.png" width="49%" alt="Vdex App Launcher" />
  <img src="https://raw.githubusercontent.com/varifocal/Vdex/master/docs/screenshots/vdex-quick-controls.png" width="49%" alt="Vdex floating quick controls panel" />
</p>

- **Quick Settings & Notifications:** Click the clock and status pill on the right side of the taskbar for brightness and volume sliders, Wi-Fi and Bluetooth toggles, OEM tile sync, squiggly media progress bar, clipboard toast, and privacy peek indicator.
- **App Launcher:** Click the app grid icon on the left side of the taskbar for instant app and web search, **All apps**, **Pinned**, and **Running** filters, navigable by touch or keyboard.
- **Floating quick controls:** Quick overlay for volume, brightness, live resolution switching, **Temporarily return to Android**, **Laptop mode**, screen recording, rotation, 180-degree flip, Google Cast, and panel placement editing.

## Screenshots and screen recording

- **Screen recording:** Runs direct Shizuku `screenrecord` from the peek REC button in the floating quick panel or from the Samsung OEM screen recorder tile.
- **Screenshots:** Supports keyboard screenshot chords and area snip directly inside the desktop session.
