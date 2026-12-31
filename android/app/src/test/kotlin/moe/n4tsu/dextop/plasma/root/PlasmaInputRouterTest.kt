package moe.n4tsu.dextop.plasma.root

import android.view.KeyEvent
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlasmaInputRouterTest {

    @BeforeTest
    fun resetShortcuts() {
        PlasmaKeyboardShortcuts.resetForTest()
    }

    @Test
    fun interleavedTouchMouseTouchDoesNotStickHoverOrDropFirstTap() {
        val router = PlasmaInputRouter(touchSlopPx = 20f, mouseSlopPx = 2f)

        // 1. Mouse hovers over item
        assertEquals(PlasmaInputRouter.RESULT_HOVER_ENTER, router.onHoverEnter(PlasmaInputRouter.TOOL_MOUSE, 100f, 50f))
        assertTrue(router.hoverActive)

        // 2. Finger taps immediately: clears hover on same frame, processes click cleanly
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.onDown(0, PlasmaInputRouter.TOOL_TOUCH, PlasmaInputRouter.BUTTON_PRIMARY, 100f, 50f, 1000L))
        assertFalse(router.hoverActive)
        assertTrue(router.hoverClearedByTouch)
        assertEquals(PlasmaInputRouter.RESULT_PRIMARY_CLICK, router.onUp(0, 104f, 52f, 1080L))

        // 3. Mouse resumes hover and left-clicks on the very next frame
        assertEquals(PlasmaInputRouter.RESULT_HOVER_ENTER, router.onHoverMove(PlasmaInputRouter.TOOL_MOUSE, 105f, 53f))
        assertTrue(router.hoverActive)
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.onDown(1, PlasmaInputRouter.TOOL_MOUSE, PlasmaInputRouter.BUTTON_PRIMARY, 105f, 53f, 1120L))
        assertEquals(PlasmaInputRouter.RESULT_PRIMARY_CLICK, router.onUp(1, 105f, 53f, 1150L))
    }

    @Test
    fun mouseRightClickAndMiddleClickFireImmediatelyWhileTouchUsesLongPress() {
        val router = PlasmaInputRouter(touchSlopPx = 20f, mouseSlopPx = 2f, longPressTimeoutMs = 450L)

        // Mouse right-click fires context menu immediately on down
        assertEquals(
            PlasmaInputRouter.RESULT_CONTEXT_MENU,
            router.onDown(0, PlasmaInputRouter.TOOL_MOUSE, PlasmaInputRouter.BUTTON_SECONDARY, 50f, 50f, 100L),
        )
        assertFalse(router.pressed)

        // Mouse middle-click fires immediately on down
        assertEquals(
            PlasmaInputRouter.RESULT_MIDDLE_CLICK,
            router.onDown(0, PlasmaInputRouter.TOOL_MOUSE, PlasmaInputRouter.BUTTON_TERTIARY, 50f, 50f, 200L),
        )

        // Finger down + short move stays within slop, then long-press fires context menu
        assertEquals(
            PlasmaInputRouter.RESULT_NONE,
            router.onDown(1, PlasmaInputRouter.TOOL_TOUCH, PlasmaInputRouter.BUTTON_PRIMARY, 50f, 50f, 1000L),
        )
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.onMove(1, 56f, 54f, 1200L))
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.checkTouchLongPress(1300L))
        assertEquals(PlasmaInputRouter.RESULT_CONTEXT_MENU, router.checkTouchLongPress(1460L))
        assertFalse(router.pressed)
    }

    @Test
    fun mouseDragStartsAtMinimalSlopWhileTouchRequiresTouchSlop() {
        val router = PlasmaInputRouter(touchSlopPx = 20f, mouseSlopPx = 2f)

        // Finger moves 8px -> still not dragging (within 20px touch slop)
        router.onDown(0, PlasmaInputRouter.TOOL_TOUCH, PlasmaInputRouter.BUTTON_PRIMARY, 100f, 100f, 100L)
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.onMove(0, 108f, 100f, 120L))
        assertFalse(router.dragging)
        // Finger moves 22px -> drag starts
        assertEquals(PlasmaInputRouter.RESULT_DRAG_START, router.onMove(0, 122f, 100f, 140L))
        assertTrue(router.dragging)
        assertEquals(PlasmaInputRouter.RESULT_DRAG_MOVE, router.onMove(0, 130f, 105f, 160L))
        assertEquals(8f, router.deltaX)
        assertEquals(5f, router.deltaY)
        assertEquals(PlasmaInputRouter.RESULT_DRAG_END, router.onUp(0, 130f, 105f, 180L))

        // Mouse moves 3px -> immediate drag start (past 2px mouse slop)
        router.onDown(1, PlasmaInputRouter.TOOL_MOUSE, PlasmaInputRouter.BUTTON_PRIMARY, 200f, 200f, 300L)
        assertEquals(PlasmaInputRouter.RESULT_DRAG_START, router.onMove(1, 203f, 200f, 310L))
        assertTrue(router.dragging)
        assertEquals(PlasmaInputRouter.RESULT_DRAG_END, router.onUp(1, 220f, 210f, 350L))
    }

    @Test
    fun scrollWheelAndTouchIgnoreHover() {
        val router = PlasmaInputRouter()
        assertEquals(PlasmaInputRouter.RESULT_NONE, router.onHoverEnter(PlasmaInputRouter.TOOL_TOUCH, 10f, 10f))
        assertFalse(router.hoverActive)

        assertEquals(PlasmaInputRouter.RESULT_SCROLL, router.onScroll(PlasmaInputRouter.TOOL_MOUSE, 0f, -3f))
        assertEquals(-3f, router.scrollY)
    }

    @Test
    fun keyboardShortcutsResolveChordsWithoutSwallowingNormalTyping() {
        // Standalone Meta press + release toggles launcher
        assertEquals(
            PlasmaKeyboardShortcuts.Action.NONE,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_META_LEFT, true, false, false, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.TOGGLE_LAUNCHER,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_META_LEFT, false, false, false, false, false),
        )

        // Meta+Left snaps left and cancels standalone Meta toggle on release
        PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_META_LEFT, true, false, false, false, false)
        assertEquals(
            PlasmaKeyboardShortcuts.Action.SNAP_LEFT,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, true, false, false, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.NONE,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_META_LEFT, false, false, false, false, false),
        )

        // Alt+Tab, Alt+Shift+Tab, Alt+F4
        assertEquals(
            PlasmaKeyboardShortcuts.Action.CYCLE_WINDOW_NEXT,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, false, true, false, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.CYCLE_WINDOW_PREV,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, false, true, true, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.CLOSE_FOCUSED,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F4, false, true, false, false, false),
        )

        // Normal typing (A, Ctrl+C, Escape with no overlay) must NEVER be consumed
        assertEquals(
            PlasmaKeyboardShortcuts.Action.NONE,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, false, false, false, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.NONE,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C, false, false, false, true, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.NONE,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, false, false, false, false, false),
        )
        assertEquals(
            PlasmaKeyboardShortcuts.Action.DISMISS_OVERLAYS,
            PlasmaKeyboardShortcuts.resolve(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, false, false, false, false, true),
        )
    }
}
