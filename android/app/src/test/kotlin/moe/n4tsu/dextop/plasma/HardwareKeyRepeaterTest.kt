package moe.n4tsu.dextop.plasma

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareKeyRepeaterTest {
    private class FakeScheduler {
        data class Scheduled(val delayMs: Long, val action: Runnable)

        val pending = mutableListOf<Scheduled>()

        fun schedule(delayMs: Long, action: Runnable) {
            pending += Scheduled(delayMs, action)
        }

        fun cancel(action: Runnable) {
            pending.removeAll { it.action === action }
        }

        fun runNext(): Long {
            val next = pending.removeAt(0)
            next.action.run()
            return next.delayMs
        }
    }

    @Test
    fun heldBackspaceRepeatsAfterInitialDelayAndStopsOnKeyUp() {
        val scheduler = FakeScheduler()
        val repeats = mutableListOf<Pair<Int, Int>>()
        val repeater = HardwareKeyRepeater(
            initialDelayMs = 400L,
            repeatIntervalMs = 50L,
            schedule = scheduler::schedule,
            cancelScheduled = scheduler::cancel,
            onRepeat = { code, count -> repeats += code to count },
        )

        repeater.onKeyDown(KeyEvent.KEYCODE_DEL, eventRepeatCount = 0)
        assertEquals(1, scheduler.pending.size)

        assertEquals(400L, scheduler.runNext())
        assertEquals(50L, scheduler.runNext())
        assertEquals(50L, scheduler.runNext())

        assertEquals(
            listOf(
                KeyEvent.KEYCODE_DEL to 1,
                KeyEvent.KEYCODE_DEL to 2,
                KeyEvent.KEYCODE_DEL to 3,
            ),
            repeats,
        )

        repeater.onKeyUp(KeyEvent.KEYCODE_DEL)
        assertTrue(scheduler.pending.isEmpty())
    }

    @Test
    fun yieldsWhenNativeOsRepeatArrives() {
        val scheduler = FakeScheduler()
        val repeats = mutableListOf<Pair<Int, Int>>()
        val repeater = HardwareKeyRepeater(
            initialDelayMs = 400L,
            repeatIntervalMs = 50L,
            schedule = scheduler::schedule,
            cancelScheduled = scheduler::cancel,
            onRepeat = { code, count -> repeats += code to count },
        )

        repeater.onKeyDown(KeyEvent.KEYCODE_DEL, eventRepeatCount = 0)
        assertEquals(1, scheduler.pending.size)

        // OS delivered a native repeat before the synthetic timer fired.
        repeater.onKeyDown(KeyEvent.KEYCODE_DEL, eventRepeatCount = 1)
        assertTrue(scheduler.pending.isEmpty())
        assertTrue(repeats.isEmpty())
    }

    @Test
    fun ignoresModifierAndSystemKeys() {
        val scheduler = FakeScheduler()
        val repeater = HardwareKeyRepeater(
            initialDelayMs = 400L,
            repeatIntervalMs = 50L,
            schedule = scheduler::schedule,
            cancelScheduled = scheduler::cancel,
            onRepeat = { _, _ -> },
        )

        assertFalse(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertFalse(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_CTRL_LEFT))
        assertFalse(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_META_LEFT))
        assertFalse(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_ESCAPE))
        assertTrue(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_DEL))
        assertTrue(HardwareKeyRepeater.isRepeatableKeyCode(KeyEvent.KEYCODE_DPAD_LEFT))

        repeater.onKeyDown(KeyEvent.KEYCODE_SHIFT_LEFT, eventRepeatCount = 0)
        repeater.onKeyDown(KeyEvent.KEYCODE_META_LEFT, eventRepeatCount = 0)
        assertTrue(scheduler.pending.isEmpty())
    }

    @Test
    fun newKeyDownReplacesPreviousHeldKey() {
        val scheduler = FakeScheduler()
        val repeats = mutableListOf<Pair<Int, Int>>()
        val repeater = HardwareKeyRepeater(
            initialDelayMs = 400L,
            repeatIntervalMs = 50L,
            schedule = scheduler::schedule,
            cancelScheduled = scheduler::cancel,
            onRepeat = { code, count -> repeats += code to count },
        )

        repeater.onKeyDown(KeyEvent.KEYCODE_DEL, eventRepeatCount = 0)
        repeater.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, eventRepeatCount = 0)
        assertEquals(1, scheduler.pending.size)

        scheduler.runNext()
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_RIGHT to 1), repeats)
    }
}
