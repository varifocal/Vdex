package moe.n4tsu.dextop.plasma.root

import android.view.KeyEvent

/**
 * Pure, zero-allocation global keyboard shortcut decoder for Root Plasma.
 *
 * Only consumes explicit desktop modifier chords (`Meta+*`, `Alt+Tab`, `Alt+F4`, or
 * `Escape` when a Plasma overlay is open) so normal typing inside focused app windows
 * is never intercepted.
 */
internal object PlasmaKeyboardShortcuts {
    enum class Action {
        NONE,
        TOGGLE_LAUNCHER,
        SHOW_DESKTOP,
        CYCLE_WINDOW_NEXT,
        CYCLE_WINDOW_PREV,
        SNAP_LEFT,
        SNAP_RIGHT,
        MAXIMIZE_FOCUSED,
        MINIMIZE_FOCUSED,
        CLOSE_FOCUSED,
        DISMISS_OVERLAYS,
    }

    private var metaPressedAlone = false

    fun resolve(
        action: Int,
        keyCode: Int,
        metaPressed: Boolean,
        altPressed: Boolean,
        shiftPressed: Boolean,
        ctrlPressed: Boolean,
        overlayOpen: Boolean,
    ): Action {
        val isMetaKey = keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT
        if (isMetaKey) {
            if (action == KeyEvent.ACTION_DOWN) {
                metaPressedAlone = !altPressed && !ctrlPressed && !shiftPressed
                return Action.NONE
            }
            if (action == KeyEvent.ACTION_UP) {
                val fire = metaPressedAlone
                metaPressedAlone = false
                return if (fire) Action.TOGGLE_LAUNCHER else Action.NONE
            }
            return Action.NONE
        }

        if (action != KeyEvent.ACTION_DOWN) {
            return Action.NONE
        }
        // Any non-Meta key pressed while Meta is held cancels standalone Meta tap.
        metaPressedAlone = false

        if (keyCode == KeyEvent.KEYCODE_ESCAPE && !metaPressed && !altPressed && !ctrlPressed) {
            return if (overlayOpen) Action.DISMISS_OVERLAYS else Action.NONE
        }

        if (altPressed && !ctrlPressed && !metaPressed) {
            return when (keyCode) {
                KeyEvent.KEYCODE_TAB -> if (shiftPressed) Action.CYCLE_WINDOW_PREV else Action.CYCLE_WINDOW_NEXT
                KeyEvent.KEYCODE_F4 -> Action.CLOSE_FOCUSED
                else -> Action.NONE
            }
        }

        if (metaPressed && !altPressed && !ctrlPressed) {
            return when (keyCode) {
                KeyEvent.KEYCODE_SPACE -> Action.TOGGLE_LAUNCHER
                KeyEvent.KEYCODE_D -> Action.SHOW_DESKTOP
                KeyEvent.KEYCODE_DPAD_LEFT -> Action.SNAP_LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> Action.SNAP_RIGHT
                KeyEvent.KEYCODE_DPAD_UP -> Action.MAXIMIZE_FOCUSED
                KeyEvent.KEYCODE_DPAD_DOWN -> Action.MINIMIZE_FOCUSED
                else -> Action.NONE
            }
        }

        return Action.NONE
    }

    fun resolve(event: KeyEvent, overlayOpen: Boolean): Action = resolve(
        action = event.action,
        keyCode = event.keyCode,
        metaPressed = event.isMetaPressed,
        altPressed = event.isAltPressed,
        shiftPressed = event.isShiftPressed,
        ctrlPressed = event.isCtrlPressed,
        overlayOpen = overlayOpen,
    )

    internal fun resetForTest() {
        metaPressedAlone = false
    }
}
