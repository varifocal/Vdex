package moe.n4tsu.dextop.plasma

import android.view.KeyEvent

/**
 * Synthesizes key-repeat ACTION_DOWN events when the accessibility key filter
 * consumes hardware key presses before InputDispatcher can repeat them.
 *
 * Yields automatically if the OS delivers native repeats (repeatCount > 0) so
 * held keys never double-fire.
 */
internal class HardwareKeyRepeater(
    private val initialDelayMs: Long,
    private val repeatIntervalMs: Long,
    private val schedule: (delayMs: Long, action: Runnable) -> Unit,
    private val cancelScheduled: (action: Runnable) -> Unit,
    private val onRepeat: (keyCode: Int, nextRepeatCount: Int) -> Unit,
) {
    private var activeKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var repeatCount: Int = 0
    private var pending: Runnable? = null

    fun onKeyDown(keyCode: Int, eventRepeatCount: Int) {
        if (!isRepeatableKeyCode(keyCode)) return
        if (eventRepeatCount > 0) {
            // Native OS repeat arrived; stop synthesizing so the key never double-fires.
            if (activeKeyCode == keyCode) cancel()
            return
        }
        cancel()
        activeKeyCode = keyCode
        repeatCount = 0
        scheduleNext(initialDelayMs)
    }

    fun onKeyUp(keyCode: Int) {
        if (activeKeyCode == keyCode) cancel()
    }

    fun cancel() {
        pending?.let(cancelScheduled)
        pending = null
        activeKeyCode = KeyEvent.KEYCODE_UNKNOWN
        repeatCount = 0
    }

    private fun scheduleNext(delayMs: Long) {
        val code = activeKeyCode
        if (code == KeyEvent.KEYCODE_UNKNOWN) return
        val runnable = object : Runnable {
            override fun run() {
                if (pending !== this || activeKeyCode != code) return
                repeatCount += 1
                val count = repeatCount
                onRepeat(code, count)
                if (activeKeyCode == code && pending === this) {
                    scheduleNext(repeatIntervalMs)
                }
            }
        }
        pending = runnable
        schedule(delayMs, runnable)
    }

    companion object {
        fun isRepeatableKeyCode(keyCode: Int): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_UNKNOWN,
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_SHIFT_RIGHT,
            KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT,
            KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.KEYCODE_ALT_RIGHT,
            KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.KEYCODE_META_RIGHT,
            KeyEvent.KEYCODE_CAPS_LOCK,
            KeyEvent.KEYCODE_NUM_LOCK,
            KeyEvent.KEYCODE_SCROLL_LOCK,
            KeyEvent.KEYCODE_FUNCTION,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> false
            else -> true
        }
    }
}
