package moe.n4tsu.dextop

import android.view.KeyEvent

internal enum class DesktopShortcutAction {
    TOGGLE_GAME_MOUSE,
    RECENTS,
    HOME,
    OPEN_FILES,
    LOCK_SCREEN,
    CLOSE_WINDOW,
    SWITCH_IME,
    SCREENSHOT,
    SNAP_LEFT,
    SNAP_RIGHT,
    MAXIMIZE_WINDOW,
    RESTORE_WINDOW,
}

/**
 * Matches standard desktop keyboard shortcuts in System/DeX mode and tracks
 * swallowed key-down codes so their matching ACTION_UP events never leak.
 */
internal class DesktopShortcutRouter {
    private val swallowedKeys = HashSet<Int>()

    fun match(keyCode: Int, metaState: Int, action: Int, repeatCount: Int): DesktopShortcutAction? {
        if (action == KeyEvent.ACTION_UP) {
            return if (swallowedKeys.remove(keyCode)) DesktopShortcutAction.entries.firstOrNull { false } else null
        }
        if (action != KeyEvent.ACTION_DOWN || repeatCount > 0) return null

        val ctrl = (metaState and KeyEvent.META_CTRL_ON) != 0
        val alt = (metaState and KeyEvent.META_ALT_ON) != 0
        val meta = (metaState and KeyEvent.META_META_ON) != 0

        val matched = when {
            ctrl && alt && keyCode == KeyEvent.KEYCODE_G -> DesktopShortcutAction.TOGGLE_GAME_MOUSE
            alt && !ctrl && !meta && keyCode == KeyEvent.KEYCODE_TAB -> DesktopShortcutAction.RECENTS
            meta && !ctrl && !alt && (keyCode == KeyEvent.KEYCODE_D || keyCode == KeyEvent.KEYCODE_H) -> DesktopShortcutAction.HOME
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_E -> DesktopShortcutAction.OPEN_FILES
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_L -> DesktopShortcutAction.LOCK_SCREEN
            alt && !ctrl && !meta && keyCode == KeyEvent.KEYCODE_F4 -> DesktopShortcutAction.CLOSE_WINDOW
            ctrl && !alt && !meta && keyCode == KeyEvent.KEYCODE_SPACE -> DesktopShortcutAction.SWITCH_IME
            !ctrl && !alt && !meta && keyCode == KeyEvent.KEYCODE_SYSRQ -> DesktopShortcutAction.SCREENSHOT
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> DesktopShortcutAction.SNAP_LEFT
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> DesktopShortcutAction.SNAP_RIGHT
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_DPAD_UP -> DesktopShortcutAction.MAXIMIZE_WINDOW
            meta && !ctrl && !alt && keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> DesktopShortcutAction.RESTORE_WINDOW
            else -> null
        }
        if (matched != null) swallowedKeys += keyCode
        return matched
    }

    fun shouldSwallowKeyUp(keyCode: Int, action: Int): Boolean =
        action == KeyEvent.ACTION_UP && swallowedKeys.remove(keyCode)

    fun clear() {
        swallowedKeys.clear()
    }
}
