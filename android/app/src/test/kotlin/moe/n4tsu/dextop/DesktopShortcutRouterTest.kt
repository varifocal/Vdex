package moe.n4tsu.dextop

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopShortcutRouterTest {
    @Test fun matchesCoreDesktopShortcutsAndSwallowsKeyUp() {
        val router = DesktopShortcutRouter()
        assertEquals(
            DesktopShortcutAction.TOGGLE_GAME_MOUSE,
            router.match(KeyEvent.KEYCODE_G, KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertTrue(router.shouldSwallowKeyUp(KeyEvent.KEYCODE_G, KeyEvent.ACTION_UP))
        assertFalse(router.shouldSwallowKeyUp(KeyEvent.KEYCODE_G, KeyEvent.ACTION_UP))

        assertEquals(
            DesktopShortcutAction.RECENTS,
            router.match(KeyEvent.KEYCODE_TAB, KeyEvent.META_ALT_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.HOME,
            router.match(KeyEvent.KEYCODE_D, KeyEvent.META_META_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.CLOSE_WINDOW,
            router.match(KeyEvent.KEYCODE_F4, KeyEvent.META_ALT_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.LOCK_SCREEN,
            router.match(KeyEvent.KEYCODE_L, KeyEvent.META_META_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.SCREENSHOT,
            router.match(KeyEvent.KEYCODE_SYSRQ, 0, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.SNAP_LEFT,
            router.match(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.META_META_ON, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            DesktopShortcutAction.MAXIMIZE_WINDOW,
            router.match(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.META_META_ON, KeyEvent.ACTION_DOWN, 0),
        )
    }

    @Test fun ignoresRepeatedKeyDownsAndRegularTyping() {
        val router = DesktopShortcutRouter()
        assertNull(router.match(KeyEvent.KEYCODE_G, KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON, KeyEvent.ACTION_DOWN, 1))
        assertNull(router.match(KeyEvent.KEYCODE_A, 0, KeyEvent.ACTION_DOWN, 0))
    }
}
