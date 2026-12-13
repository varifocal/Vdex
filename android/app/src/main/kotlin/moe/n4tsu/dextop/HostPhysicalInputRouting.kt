package moe.n4tsu.dextop

import android.view.KeyEvent
import android.view.MotionEvent
import java.util.Arrays

/**
 * Forwarding rules for physical mouse and keyboard events that arrive on the
 * host display while Dextop mirrors its virtual desktop onto the device screen.
 */
internal object HostPhysicalInputPolicy {
    private val HOST_SYSTEM_KEYCODES = setOf(
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_SLEEP,
        KeyEvent.KEYCODE_WAKEUP,
        KeyEvent.KEYCODE_SOFT_SLEEP,
        KeyEvent.KEYCODE_BRIGHTNESS_UP,
        KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
    )

    fun shouldForwardMouse(
        active: Boolean,
        pausedForAndroid: Boolean,
        overlayTextInputActive: Boolean,
        menuOverlayVisible: Boolean,
        targetDisplayId: Int,
        explicitMouseRouting: Boolean,
        hasExternalDisplay: Boolean,
    ): Boolean {
        if (!active || pausedForAndroid || overlayTextInputActive || menuOverlayVisible) return false
        if (targetDisplayId < 0) return false
        return explicitMouseRouting || !hasExternalDisplay
    }

    fun shouldForwardKey(
        active: Boolean,
        pausedForAndroid: Boolean,
        overlayTextInputActive: Boolean,
        menuOverlayVisible: Boolean,
        carCompanionInputActive: Boolean,
        plasmaShellActive: Boolean,
        targetDisplayId: Int,
        eventDisplayId: Int?,
        keyCode: Int,
        explicitKeyboardRouting: Boolean,
        hasExternalDisplay: Boolean,
    ): Boolean {
        if (!active || pausedForAndroid || overlayTextInputActive || menuOverlayVisible || carCompanionInputActive) {
            return false
        }
        // Book and Plasma shells own keyboard routing and inject directly to
        // their active window displays.
        if (plasmaShellActive || targetDisplayId < 0) return false
        if (!explicitKeyboardRouting && hasExternalDisplay) return false
        if (keyCode in HOST_SYSTEM_KEYCODES) return false
        if (eventDisplayId == targetDisplayId) return false
        return true
    }

    fun isAsyncMouseAction(actionMasked: Int): Boolean =
        actionMasked == MotionEvent.ACTION_HOVER_MOVE || actionMasked == MotionEvent.ACTION_MOVE
}

/**
 * Tracks keys injected into the desktop display so AccessibilityService.onKeyEvent
 * lets its own injected events pass through instead of re-injecting them in a loop.
 */
internal class ForwardedKeyTracker(private val maxEntries: Int = 512) {
    private val lock = Any()
    private val ring = LongArray(maxEntries.coerceAtLeast(1))
    private val occupied = BooleanArray(maxEntries.coerceAtLeast(1))
    private var cursor = 0

    fun signature(
        eventTime: Long,
        downTime: Long,
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
    ): Long =
        (eventTime shl 24) xor
            (repeatCount.toLong() shl 16) xor
            (downTime shl 8) xor
            (keyCode.toLong() shl 2) xor
            action.toLong()

    fun signature(event: KeyEvent): Long =
        signature(event.eventTime, event.downTime, event.keyCode, event.action, event.repeatCount)

    fun record(sig: Long) {
        synchronized(lock) {
            ring[cursor] = sig
            occupied[cursor] = true
            cursor = (cursor + 1) % ring.size
        }
    }

    fun consume(sig: Long): Boolean = synchronized(lock) {
        for (i in ring.indices) {
            if (occupied[i] && ring[i] == sig) {
                occupied[i] = false
                return true
            }
        }
        false
    }

    fun remove(sig: Long) {
        consume(sig)
    }

    fun clear() {
        synchronized(lock) {
            Arrays.fill(occupied, false)
            cursor = 0
        }
    }
}
