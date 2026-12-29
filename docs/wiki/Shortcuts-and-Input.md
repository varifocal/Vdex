# Shortcuts, Input & Gaming

## Keyboard shortcuts

| Shortcut | Action |
| --- | --- |
| `Alt+Tab` | Cycle open windows and restore minimized windows |
| `Win+D` | Minimize all windows to show the desktop; press again to restore |
| `F11` | Toggle Force Fullscreen on the focused window (hover the top edge for 2 seconds to reveal controls) |
| `Ctrl+Shift+G` | Toggle Gaming Mode |
| Hold `Alt` (in Game Capture) | Temporarily release the cursor for UI clicks |

## C++20 input engine and VirtualMouse

Vdex ships a modular C++20 `evdev`/`uinput` input engine (`android/app/src/main/cpp/`) paired with `FocusedWindowInputRelay` and per-window `IVirtualDevice` forwarding:

- **Native pointer hover:** Browsers like Chrome and desktop apps receive proper hover events without hover-to-focus fights between overlapping windows.
- **Laptop mode:** Toggle from the floating quick panel to use the device screen as an input deck / trackpad surface when paired with a display.

## Game Capture

Game Capture uses kernel `EVIOCGRAB` via Shizuku (`raw_mouse_grabber.cpp`) so FPS and action games receive direct relative mouse movement:

- 360-degree mouse aim without hitting screen edges
- 8-way WASD and virtual stick drag mapping
- Custom key-to-touch bindings and overlay presets
- Localized capture box with touch passthrough outside the capture region

## Gaming Mode (`Ctrl+Shift+G`)

Pressing `Ctrl+Shift+G` suspends desktop chrome and background virtual displays and sets system animation scales to `0x` to minimize overhead. Pressing it again restores the desktop chrome, displays, and animation scales cleanly.
