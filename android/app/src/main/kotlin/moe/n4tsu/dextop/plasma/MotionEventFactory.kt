package moe.n4tsu.dextop.plasma

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent

/**
 * Zero-allocation main-thread factory for synthesized mouse and touch [MotionEvent]s.
 *
 * Android's [MotionEvent.obtain] immediately copies the passed [PointerProperties] and
 * [PointerCoords] into native memory, so reusing single-pointer scratch buffers on the
 * UI thread eliminates thousands of per-second GC allocations during 90 Hz+ mouse/touch
 * forwarding.
 */
internal class MotionEventFactory {
    private val singleProp = arrayOf(MotionEvent.PointerProperties())
    private val singleCoord = arrayOf(MotionEvent.PointerCoords())

    private val setActionButtonMethod by lazy {
        runCatching {
            MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    fun obtainMouseHover(
        action: Int,
        x: Float,
        y: Float,
        metaState: Int,
    ): MotionEvent {
        val now = SystemClock.uptimeMillis()
        val prop = singleProp[0]
        prop.clear()
        prop.id = 0
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coord = singleCoord[0]
        coord.clear()
        coord.x = x
        coord.y = y
        coord.pressure = 0f
        coord.size = 1f

        // deviceId = 0 avoids InputDispatcher conflicts with Display 0's physical mouse state.
        return MotionEvent.obtain(
            now, now, action, 1, singleProp, singleCoord,
            metaState, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_MOUSE, 0,
        )
    }

    fun obtainMouseEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        pressure: Float,
        metaState: Int,
        buttonState: Int,
        actionButton: Int = 0,
        deviceId: Int = 0,
        flags: Int = 0,
        relX: Float = 0f,
        relY: Float = 0f,
        vScroll: Float = 0f,
        hScroll: Float = 0f,
    ): MotionEvent {
        val prop = singleProp[0]
        prop.clear()
        prop.id = 0
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val coord = singleCoord[0]
        coord.clear()
        coord.x = x
        coord.y = y
        coord.pressure = pressure
        coord.size = 1f
        if (relX != 0f) coord.setAxisValue(MotionEvent.AXIS_RELATIVE_X, relX)
        if (relY != 0f) coord.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, relY)
        if (action == MotionEvent.ACTION_SCROLL) {
            coord.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
            coord.setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
        }

        val ev = MotionEvent.obtain(
            downTime, eventTime, action, 1, singleProp, singleCoord,
            metaState, buttonState, 1f, 1f, deviceId, 0,
            InputDevice.SOURCE_MOUSE, flags,
        )
        if (actionButton != 0 &&
            (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE)
        ) {
            runCatching { setActionButtonMethod?.invoke(ev, actionButton) }
        }
        return ev
    }

    fun obtainTouchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        pointerId: Int = 0,
    ): MotionEvent {
        val prop = singleProp[0]
        prop.clear()
        prop.id = pointerId
        prop.toolType = MotionEvent.TOOL_TYPE_FINGER

        val coord = singleCoord[0]
        coord.clear()
        coord.x = x
        coord.y = y
        coord.pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
        coord.size = 1f

        return MotionEvent.obtain(
            downTime, eventTime, action, 1, singleProp, singleCoord,
            0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }
}
