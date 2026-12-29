# Shortcuts and controls

## Window management

- `Alt+Tab`: Cycle open windows and restore minimized windows.
- `Win+D`: Minimize all windows to show the desktop, press again to restore them.
- `F11`: Toggle Force Fullscreen on the focused window (hover the top edge for 2 seconds to reveal controls).
- **Titlebar menus**: Click the app title or chevron in a window header for pin-on-top, snap/tile, resize, and close actions.
- **Taskbar hover**: Hover a taskbar icon to preview open windows for that app.
- **Desktop drag marquee**: Click and drag on empty wallpaper space.

## Quick controls, screenshots, and recording

- **Quick Settings & Notifications**: Click the clock/status pill on the right side of the taskbar for brightness, volume, Wi-Fi/Bluetooth, OEM tiles, media controls, and notifications.
- **Vdex floating quick panel**: Switch resolution, toggle Laptop mode, temporarily return to Android, rotate, cast, or start screen recording.
- **Screen recording**: Uses direct Shizuku `screenrecord` from the peek REC button or the Samsung OEM screen recorder tile.
- **Screenshots**: Supports keyboard screenshot chords and area snip.

## Input and Gaming Mode

- **VirtualMouse hover**: Chrome and desktop apps receive native pointer hover via per-window `IVirtualDevice` forwarding without hover-to-focus fights.
- **Game Capture**: Uses kernel `EVIOCGRAB` via Shizuku for 360-degree mouse aim, 8-way WASD / stick drag, custom key-to-touch bindings, hold-`Alt` free cursor, and a localized capture box with touch passthrough.
- **`Ctrl+Shift+G` (Gaming Mode)**: Suspends desktop chrome and background displays, sets system animations to `0x`, and restores normal state when toggled off.
