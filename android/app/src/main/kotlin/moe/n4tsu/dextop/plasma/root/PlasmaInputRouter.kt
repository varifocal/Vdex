package moe.n4tsu.dextop.plasma.root

import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import kotlin.math.abs

/**
 * Zero-allocation, tool-type-aware input state machine for Root Plasma surfaces.
 *
 * Separates finger touch (`TOOL_TOUCH`), mouse (`TOOL_MOUSE`), and stylus (`TOOL_STYLUS`)
 * cleanly so hover, instant mouse drag, right-click, middle-click, scroll wheel, generous
 * touch slop, and touch long-press work simultaneously without one input device breaking
 * or stealing state from another.
 */
internal class PlasmaInputRouter(
    private val touchSlopPx: Float = 18f,
    private val mouseSlopPx: Float = 2f,
    private val stylusSlopPx: Float = 4f,
    private val longPressTimeoutMs: Long = 450L,
) {
    companion object {
        const val TOOL_TOUCH = 0
        const val TOOL_MOUSE = 1
        const val TOOL_STYLUS = 2

        const val BUTTON_NONE = 0
        const val BUTTON_PRIMARY = 1
        const val BUTTON_SECONDARY = 2
        const val BUTTON_TERTIARY = 3

        const val RESULT_NONE = 0
        const val RESULT_PRIMARY_CLICK = 1
        const val RESULT_CONTEXT_MENU = 2
        const val RESULT_MIDDLE_CLICK = 3
        const val RESULT_DRAG_START = 4
        const val RESULT_DRAG_MOVE = 5
        const val RESULT_DRAG_END = 6
        const val RESULT_HOVER_ENTER = 7
        const val RESULT_HOVER_MOVE = 8
        const val RESULT_HOVER_EXIT = 9
        const val RESULT_SCROLL = 10

        const val CURSOR_DEFAULT = 0
        const val CURSOR_HAND = 1
        const val CURSOR_RESIZE_H = 2
        const val CURSOR_RESIZE_V = 3
        const val CURSOR_RESIZE_NWSE = 4
        const val CURSOR_RESIZE_NESW = 5
        const val CURSOR_GRAB = 6
        const val CURSOR_GRABBING = 7

        fun classifyMotionEvent(event: MotionEvent, pointerIndex: Int = 0): Int {
            val tool = if (pointerIndex in 0 until event.pointerCount) {
                event.getToolType(pointerIndex)
            } else {
                MotionEvent.TOOL_TYPE_UNKNOWN
            }
            return when {
                tool == MotionEvent.TOOL_TYPE_MOUSE -> TOOL_MOUSE
                tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER -> TOOL_STYLUS
                tool == MotionEvent.TOOL_TYPE_FINGER -> TOOL_TOUCH
                event.isFromSource(InputDevice.SOURCE_MOUSE) -> TOOL_MOUSE
                event.isFromSource(InputDevice.SOURCE_STYLUS) -> TOOL_STYLUS
                else -> TOOL_TOUCH
            }
        }

        fun resolvePointerIconType(cursorRole: Int): Int = when (cursorRole) {
            CURSOR_HAND -> PointerIcon.TYPE_HAND
            CURSOR_RESIZE_H -> PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
            CURSOR_RESIZE_V -> PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
            CURSOR_RESIZE_NWSE -> PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
            CURSOR_RESIZE_NESW -> PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
            CURSOR_GRAB -> PointerIcon.TYPE_GRAB
            CURSOR_GRABBING -> PointerIcon.TYPE_GRABBING
            else -> PointerIcon.TYPE_ARROW
        }
    }

    var activeTool: Int = TOOL_TOUCH
        private set
    var pressed: Boolean = false
        private set
    var dragging: Boolean = false
        private set
    var hoverActive: Boolean = false
        private set
    var hoverX: Float = 0f
        private set
    var hoverY: Float = 0f
        private set
    var downX: Float = 0f
        private set
    var downY: Float = 0f
        private set
    var lastX: Float = 0f
        private set
    var lastY: Float = 0f
        private set
    var deltaX: Float = 0f
        private set
    var deltaY: Float = 0f
        private set
    var scrollX: Float = 0f
        private set
    var scrollY: Float = 0f
        private set
    var pressedButton: Int = BUTTON_NONE
        private set
    var downTimeMs: Long = 0L
        private set
    var hoverClearedByTouch: Boolean = false
        private set

    private var activePointerId: Int = -1
    private var contextMenuFired: Boolean = false

    fun slopForTool(tool: Int): Float = when (tool) {
        TOOL_MOUSE -> mouseSlopPx
        TOOL_STYLUS -> stylusSlopPx
        else -> touchSlopPx
    }

    fun onHoverEnter(tool: Int, x: Float, y: Float): Int {
        if (tool == TOOL_TOUCH) return RESULT_NONE
        activeTool = tool
        hoverActive = true
        hoverClearedByTouch = false
        hoverX = x
        hoverY = y
        return RESULT_HOVER_ENTER
    }

    fun onHoverMove(tool: Int, x: Float, y: Float): Int {
        if (tool == TOOL_TOUCH) return RESULT_NONE
        activeTool = tool
        val wasHovering = hoverActive
        hoverActive = true
        hoverClearedByTouch = false
        hoverX = x
        hoverY = y
        return if (wasHovering) RESULT_HOVER_MOVE else RESULT_HOVER_ENTER
    }

    fun onHoverExit(tool: Int): Int {
        if (tool == TOOL_TOUCH || !hoverActive) return RESULT_NONE
        hoverActive = false
        return RESULT_HOVER_EXIT
    }

    fun onScroll(tool: Int, dx: Float, dy: Float): Int {
        activeTool = tool
        scrollX = dx
        scrollY = dy
        return RESULT_SCROLL
    }

    fun onDown(
        pointerId: Int,
        tool: Int,
        button: Int,
        x: Float,
        y: Float,
        timeMs: Long,
    ): Int {
        // Switching from mouse hover to finger touch clears stale hover cleanly on the same frame.
        hoverClearedByTouch = false
        if (tool == TOOL_TOUCH && hoverActive) {
            hoverActive = false
            hoverClearedByTouch = true
        }

        activeTool = tool
        activePointerId = pointerId
        pressed = true
        dragging = false
        contextMenuFired = false
        pressedButton = if (tool == TOOL_TOUCH) BUTTON_PRIMARY else button
        downX = x
        downY = y
        lastX = x
        lastY = y
        deltaX = 0f
        deltaY = 0f
        downTimeMs = timeMs

        if (tool != TOOL_TOUCH) {
            if (button == BUTTON_SECONDARY) {
                contextMenuFired = true
                pressed = false
                return RESULT_CONTEXT_MENU
            }
            if (button == BUTTON_TERTIARY) {
                pressed = false
                return RESULT_MIDDLE_CLICK
            }
        }
        return RESULT_NONE
    }

    fun onMove(pointerId: Int, x: Float, y: Float, timeMs: Long): Int {
        if (!pressed || pointerId != activePointerId) return RESULT_NONE

        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        deltaX = dx
        deltaY = dy

        if (dragging) {
            return RESULT_DRAG_MOVE
        }

        val totalDx = abs(x - downX)
        val totalDy = abs(y - downY)
        val slop = slopForTool(activeTool)
        if (totalDx >= slop || totalDy >= slop) {
            dragging = true
            return RESULT_DRAG_START
        }

        // Touch stationary hold beyond longPressTimeoutMs triggers context menu.
        if (activeTool == TOOL_TOUCH && !contextMenuFired && (timeMs - downTimeMs) >= longPressTimeoutMs) {
            contextMenuFired = true
            pressed = false
            return RESULT_CONTEXT_MENU
        }
        return RESULT_NONE
    }

    /** External timer check so stationary touch long-press fires even if no move event arrives. */
    fun checkTouchLongPress(nowMs: Long): Int {
        if (!pressed || dragging || contextMenuFired || activeTool != TOOL_TOUCH) {
            return RESULT_NONE
        }
        if ((nowMs - downTimeMs) >= longPressTimeoutMs) {
            contextMenuFired = true
            pressed = false
            return RESULT_CONTEXT_MENU
        }
        return RESULT_NONE
    }

    fun onUp(pointerId: Int, x: Float, y: Float, timeMs: Long): Int {
        if (!pressed || pointerId != activePointerId) return RESULT_NONE
        lastX = x
        lastY = y
        val wasDragging = dragging
        val wasContext = contextMenuFired
        val tool = activeTool
        val heldMs = timeMs - downTimeMs

        pressed = false
        dragging = false
        activePointerId = -1
        pressedButton = BUTTON_NONE
        deltaX = 0f
        deltaY = 0f

        if (wasContext) return RESULT_NONE
        if (wasDragging) return RESULT_DRAG_END
        if (tool == TOOL_TOUCH && heldMs >= longPressTimeoutMs) {
            return RESULT_CONTEXT_MENU
        }
        return RESULT_PRIMARY_CLICK
    }

    fun onCancel() {
        pressed = false
        dragging = false
        activePointerId = -1
        pressedButton = BUTTON_NONE
        contextMenuFired = false
        deltaX = 0f
        deltaY = 0f
    }
}
