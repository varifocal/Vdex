package moe.n4tsu.dextop.plasma

import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method

/**
 * Zero-latency hardware input relay for the currently focused Vdex Book window.
 *
 * Key design choices:
 * - Only activates for the explicitly focused (clicked) window — never switches
 *   focus on hover.
 * - Synthesizes clean mouse events with `deviceId = 0`, `SOURCE_MOUSE`, and
 *   `TOOL_TYPE_MOUSE` via [MotionEventFactory] so Android's `InputDispatcher`
 *   never drops or misroutes `ACTION_HOVER_MOVE` / clicks due to the physical
 *   mouse's `AssociatedDisplayUniqueId` being bound to the desktop display.
 * - Injects directly inline with `INJECT_INPUT_EVENT_MODE_ASYNC` (0) — zero
 *   executor queue hop, zero GC allocations on the hot path, sub-millisecond
 *   delivery to the focused window's virtual display.
 */
internal class FocusedWindowInputRelay(
    private val inputService: Any,
    private val injectMethod: Method,
    private val setEventDisplay: Method,
    private val motionFactory: MotionEventFactory,
    private val virtualMouse: VirtualMouseBridge,
) {
    companion object {
        private const val TAG = "VdexFocusedRelay"
        private const val INJECT_ASYNC = 0
    }

    @Volatile var focusedWindowId: Int = -1
        private set
    @Volatile var focusedDisplayId: Int = -1
        private set

    private var mouseDownTime: Long = 0L
    private var lastInjectedDisplayId: Int = -1
    private val touchMatrix = ThreadLocal.withInitial { Matrix() }
    private var virtualMousePressedButtons = 0
    private var virtualMouseDisplayId = -1
    private var reusableProps = Array(4) { MotionEvent.PointerProperties() }
    private var reusableCoords = Array(4) { MotionEvent.PointerCoords() }

    fun isActiveFor(windowId: Int): Boolean = focusedWindowId == windowId && focusedDisplayId >= 0

    fun engage(windowId: Int, displayId: Int) {
        if (windowId < 0 || displayId < 0) return
        focusedWindowId = windowId
        focusedDisplayId = displayId
    }

    fun release() {
        releaseVirtualMouseButtons(virtualMouseDisplayId)
        focusedWindowId = -1
        focusedDisplayId = -1
        mouseDownTime = 0L
    }

    /** Relays a hardware key event directly to the focused window's virtual display (~0 latency). */
    fun relayKey(event: KeyEvent): Boolean {
        val target = focusedDisplayId
        if (target < 0) return false
        return injectInline(event, target, recycle = false)
    }

    /**
     * Relays mouse hover, clicks, drag, scroll, and touch directly to [targetDisplayId]
     * using clean `deviceId = 0` mouse synthesis so Chrome `:hover`, tooltips, and
     * all mouse buttons work natively on the virtual display.
     */
    fun relayMotion(
        event: MotionEvent,
        targetDisplayId: Int,
        scaleX: Float,
        scaleY: Float,
        displayWidth: Int,
        displayHeight: Int,
    ) {
        if (targetDisplayId < 0) return
        val maxX = (displayWidth - 1).coerceAtLeast(1).toFloat()
        val maxY = (displayHeight - 1).coerceAtLeast(1).toFloat()

        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            val action = event.actionMasked
            val x = (event.x * scaleX).coerceIn(0f, maxX)
            val y = (event.y * scaleY).coerceIn(0f, maxY)
            val now = SystemClock.uptimeMillis()

            // Primary path (Android 14+): real kernel VirtualMouse on the window's IVirtualDevice display.
            // Produces 100% genuine InputReader/PointerController hover (Chrome CSS :hover, tooltips, cursors).
            if (virtualMouse.hasMouse(targetDisplayId)) {
                when (action) {
                    MotionEvent.ACTION_HOVER_ENTER -> {
                        virtualMouse.markNeedsSync(targetDisplayId)
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        return
                    }
                    MotionEvent.ACTION_HOVER_MOVE,
                    MotionEvent.ACTION_MOVE -> {
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        return
                    }
                    MotionEvent.ACTION_HOVER_EXIT -> {
                        virtualMouse.markNeedsSync(targetDisplayId)
                        return
                    }
                    MotionEvent.ACTION_BUTTON_PRESS -> {
                        if (virtualMouseDisplayId >= 0 && virtualMouseDisplayId != targetDisplayId && virtualMousePressedButtons != 0) {
                            releaseVirtualMouseButtons(virtualMouseDisplayId)
                        }
                        virtualMouseDisplayId = targetDisplayId
                        virtualMousePressedButtons = virtualMousePressedButtons or event.actionButton
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        virtualMouse.sendButton(targetDisplayId, event.actionButton, pressed = true)
                        return
                    }
                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                        val releaseDisplay = if (virtualMouseDisplayId >= 0) virtualMouseDisplayId else targetDisplayId
                        virtualMousePressedButtons = virtualMousePressedButtons and event.actionButton.inv()
                        virtualMouse.moveTo(releaseDisplay, x, y)
                        virtualMouse.sendButton(releaseDisplay, event.actionButton, pressed = false)
                        return
                    }
                    MotionEvent.ACTION_DOWN -> {
                        // Resync cursor before ACTION_BUTTON_PRESS so clicks land accurately on small selection handles.
                        virtualMouse.markNeedsSync(targetDisplayId)
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        return
                    }
                    MotionEvent.ACTION_UP -> {
                        // Mouse clicks also emit ACTION_BUTTON_PRESS/RELEASE; keep cursor synced without double-clicking.
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        return
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        releaseVirtualMouseButtons(targetDisplayId)
                        return
                    }
                    MotionEvent.ACTION_SCROLL -> {
                        virtualMouse.moveTo(targetDisplayId, x, y)
                        virtualMouse.sendScroll(
                            targetDisplayId,
                            event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                            event.getAxisValue(MotionEvent.AXIS_VSCROLL),
                        )
                        return
                    }
                }
            }

            when (action) {
                MotionEvent.ACTION_HOVER_ENTER,
                MotionEvent.ACTION_HOVER_MOVE -> {
                    // Android InputDispatcher synthesizes HOVER_ENTER/HOVER_MOVE for
                    // apps (including Chrome Blink CSS :hover) from injected ACTION_HOVER_MOVE
                    // with deviceId=0, SOURCE_MOUSE, TOOL_TYPE_MOUSE.
                    val hover = motionFactory.obtainMouseHover(
                        action = MotionEvent.ACTION_HOVER_MOVE,
                        x = x,
                        y = y,
                        metaState = event.metaState,
                    )
                    lastInjectedDisplayId = targetDisplayId
                    injectInline(hover, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    val exit = motionFactory.obtainMouseHover(
                        action = MotionEvent.ACTION_HOVER_EXIT,
                        x = x,
                        y = y,
                        metaState = event.metaState,
                    )
                    injectInline(exit, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_DOWN -> {
                    mouseDownTime = now
                    val down = motionFactory.obtainMouseEvent(
                        downTime = mouseDownTime,
                        eventTime = now,
                        action = MotionEvent.ACTION_DOWN,
                        x = x,
                        y = y,
                        pressure = 1f,
                        metaState = event.metaState,
                        buttonState = event.buttonState,
                        deviceId = 0,
                    )
                    injectInline(down, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_BUTTON_PRESS,
                MotionEvent.ACTION_BUTTON_RELEASE -> {
                    if (mouseDownTime == 0L) mouseDownTime = now
                    val btnEv = motionFactory.obtainMouseEvent(
                        downTime = mouseDownTime,
                        eventTime = now,
                        action = action,
                        x = x,
                        y = y,
                        pressure = if (event.buttonState != 0) 1f else 0f,
                        metaState = event.metaState,
                        buttonState = event.buttonState,
                        actionButton = event.actionButton,
                        deviceId = 0,
                    )
                    injectInline(btnEv, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mouseDownTime == 0L) mouseDownTime = now
                    val move = motionFactory.obtainMouseEvent(
                        downTime = mouseDownTime,
                        eventTime = now,
                        action = MotionEvent.ACTION_MOVE,
                        x = x,
                        y = y,
                        pressure = if (event.buttonState != 0) 1f else 0f,
                        metaState = event.metaState,
                        buttonState = event.buttonState,
                        deviceId = 0,
                    )
                    injectInline(move, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (mouseDownTime == 0L) mouseDownTime = now
                    val up = motionFactory.obtainMouseEvent(
                        downTime = mouseDownTime,
                        eventTime = now,
                        action = action,
                        x = x,
                        y = y,
                        pressure = 0f,
                        metaState = event.metaState,
                        buttonState = event.buttonState,
                        deviceId = 0,
                    )
                    mouseDownTime = 0L
                    injectInline(up, targetDisplayId, recycle = true)
                    return
                }
                MotionEvent.ACTION_SCROLL -> {
                    val scroll = motionFactory.obtainMouseEvent(
                        downTime = now,
                        eventTime = now,
                        action = MotionEvent.ACTION_SCROLL,
                        x = x,
                        y = y,
                        pressure = 0f,
                        metaState = event.metaState,
                        buttonState = event.buttonState,
                        deviceId = 0,
                        vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL),
                        hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                    )
                    injectInline(scroll, targetDisplayId, recycle = true)
                    return
                }
            }
        }

        // Touchscreen / stylus / multi-pointer path: synthesize a clean deviceId=0 event in
        // VirtualDisplay coordinates so rawX/rawY match x/y (required by Android Editor selection
        // handles) and InputDispatcher never ties the touch to display 0's physical touchscreen.
        val count = event.pointerCount.coerceAtLeast(1)
        if (reusableProps.size < count) {
            reusableProps = Array(count) { MotionEvent.PointerProperties() }
            reusableCoords = Array(count) { MotionEvent.PointerCoords() }
        }
        for (i in 0 until count) {
            event.getPointerProperties(i, reusableProps[i])
            val c = reusableCoords[i]
            event.getPointerCoords(i, c)
            c.x = (event.getX(i) * scaleX).coerceIn(0f, maxX)
            c.y = (event.getY(i) * scaleY).coerceIn(0f, maxY)
        }
        val cleanTouch = MotionEvent.obtain(
            event.downTime,
            event.eventTime,
            event.action,
            count,
            reusableProps,
            reusableCoords,
            event.metaState,
            event.buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        injectInline(cleanTouch, targetDisplayId, recycle = true)
    }

    private fun releaseVirtualMouseButtons(displayId: Int) {
        val mask = virtualMousePressedButtons
        if (mask == 0 || displayId < 0) {
            virtualMousePressedButtons = 0
            return
        }
        virtualMousePressedButtons = 0
        val buttons = intArrayOf(
            MotionEvent.BUTTON_PRIMARY,
            MotionEvent.BUTTON_SECONDARY,
            MotionEvent.BUTTON_TERTIARY,
            MotionEvent.BUTTON_BACK,
            MotionEvent.BUTTON_FORWARD,
        )
        for (btn in buttons) {
            if ((mask and btn) != 0) virtualMouse.sendButton(displayId, btn, pressed = false)
        }
    }

    private fun injectInline(event: InputEvent, targetDisplayId: Int, recycle: Boolean): Boolean {
        return try {
            setEventDisplay.invoke(event, targetDisplayId)
            injectMethod.invoke(inputService, event, INJECT_ASYNC)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "inline input relay failed display=$targetDisplayId: ${e.message}")
            false
        } finally {
            if (recycle && event is MotionEvent) event.recycle()
        }
    }
}
