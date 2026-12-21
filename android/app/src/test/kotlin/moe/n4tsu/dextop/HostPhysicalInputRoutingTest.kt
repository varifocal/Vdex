package moe.n4tsu.dextop

import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HostPhysicalInputRoutingTest {

    @Test fun forwardsHostMouseOnDeviceScreenWithoutExplicitRoutingFlag() {
        assertTrue(
            HostPhysicalInputPolicy.shouldForwardMouse(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                targetDisplayId = 2,
                explicitMouseRouting = false,
                hasExternalDisplay = false,
            )
        )
    }

    @Test fun skipsHostMouseWhenExternalDisplayIsConnectedWithoutExplicitRouting() {
        assertFalse(
            HostPhysicalInputPolicy.shouldForwardMouse(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                targetDisplayId = 2,
                explicitMouseRouting = false,
                hasExternalDisplay = true,
            )
        )
        assertTrue(
            HostPhysicalInputPolicy.shouldForwardMouse(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                targetDisplayId = 2,
                explicitMouseRouting = true,
                hasExternalDisplay = true,
            )
        )
    }

    @Test fun blocksHostMouseWhenSessionIsInactiveOrOverlayOwnsInput() {
        fun check(
            active: Boolean = true,
            paused: Boolean = false,
            textInput: Boolean = false,
            menuVisible: Boolean = false,
            targetDisplayId: Int = 2,
        ) = HostPhysicalInputPolicy.shouldForwardMouse(
            active = active,
            pausedForAndroid = paused,
            overlayTextInputActive = textInput,
            menuOverlayVisible = menuVisible,
            targetDisplayId = targetDisplayId,
            explicitMouseRouting = false,
            hasExternalDisplay = false,
        )

        assertFalse(check(active = false))
        assertFalse(check(paused = true))
        assertFalse(check(textInput = true))
        assertFalse(check(menuVisible = true))
        assertFalse(check(targetDisplayId = -1))
    }

    @Test fun forwardsHostKeysInSystemModeOnDeviceScreen() {
        assertTrue(
            HostPhysicalInputPolicy.shouldForwardKey(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                carCompanionInputActive = false,
                plasmaShellActive = false,
                targetDisplayId = 2,
                eventDisplayId = 0,
                keyCode = KeyEvent.KEYCODE_A,
                explicitKeyboardRouting = false,
                hasExternalDisplay = false,
            )
        )
    }

    @Test fun defersKeyForwardingWhenPlasmaOrBookShellIsActive() {
        assertFalse(
            HostPhysicalInputPolicy.shouldForwardKey(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                carCompanionInputActive = false,
                plasmaShellActive = true,
                targetDisplayId = 2,
                eventDisplayId = 0,
                keyCode = KeyEvent.KEYCODE_A,
                explicitKeyboardRouting = false,
                hasExternalDisplay = false,
            )
        )
    }

    @Test fun skipsKeysAlreadyAddressedToTargetDisplay() {
        assertFalse(
            HostPhysicalInputPolicy.shouldForwardKey(
                active = true,
                pausedForAndroid = false,
                overlayTextInputActive = false,
                menuOverlayVisible = false,
                carCompanionInputActive = false,
                plasmaShellActive = false,
                targetDisplayId = 2,
                eventDisplayId = 2,
                keyCode = KeyEvent.KEYCODE_ENTER,
                explicitKeyboardRouting = false,
                hasExternalDisplay = false,
            )
        )
    }

    @Test fun leavesHostPowerAndBrightnessKeysUnhandled() {
        val hostKeys = listOf(
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_SOFT_SLEEP,
            KeyEvent.KEYCODE_BRIGHTNESS_UP,
            KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
        )
        for (code in hostKeys) {
            assertFalse(
                HostPhysicalInputPolicy.shouldForwardKey(
                    active = true,
                    pausedForAndroid = false,
                    overlayTextInputActive = false,
                    menuOverlayVisible = false,
                    carCompanionInputActive = false,
                    plasmaShellActive = false,
                    targetDisplayId = 2,
                    eventDisplayId = 0,
                    keyCode = code,
                    explicitKeyboardRouting = false,
                    hasExternalDisplay = false,
                ),
                "expected host keycode $code to stay on host display"
            )
        }
    }

    @Test fun blocksHostKeyForwardingWhenExternalDisplayOrOverlayIsActive() {
        fun check(
            active: Boolean = true,
            paused: Boolean = false,
            textInput: Boolean = false,
            menuVisible: Boolean = false,
            carCompanion: Boolean = false,
            externalDisplay: Boolean = false,
            explicitRouting: Boolean = false,
            targetDisplayId: Int = 2,
        ) = HostPhysicalInputPolicy.shouldForwardKey(
            active = active,
            pausedForAndroid = paused,
            overlayTextInputActive = textInput,
            menuOverlayVisible = menuVisible,
            carCompanionInputActive = carCompanion,
            plasmaShellActive = false,
            targetDisplayId = targetDisplayId,
            eventDisplayId = 0,
            keyCode = KeyEvent.KEYCODE_SPACE,
            explicitKeyboardRouting = explicitRouting,
            hasExternalDisplay = externalDisplay,
        )

        assertFalse(check(active = false))
        assertFalse(check(paused = true))
        assertFalse(check(textInput = true))
        assertFalse(check(menuVisible = true))
        assertFalse(check(carCompanion = true))
        assertFalse(check(externalDisplay = true, explicitRouting = false))
        assertTrue(check(externalDisplay = true, explicitRouting = true))
        assertFalse(check(targetDisplayId = -1))
    }

    @Test fun usesAsyncInjectionOnlyForHighFrequencyPointerMotion() {
        assertTrue(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_HOVER_MOVE))
        assertTrue(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_MOVE))
        assertFalse(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_DOWN))
        assertFalse(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_UP))
        assertFalse(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_BUTTON_PRESS))
        assertFalse(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_BUTTON_RELEASE))
        assertFalse(HostPhysicalInputPolicy.isAsyncMouseAction(MotionEvent.ACTION_SCROLL))
    }

    @Test fun trackerConsumesRecordedKeyOnceAndSeparatesActions() {
        val tracker = ForwardedKeyTracker(maxEntries = 4)
        val downSig = tracker.signature(1000L, 1000L, KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN)
        val upSig = tracker.signature(1050L, 1000L, KeyEvent.KEYCODE_A, KeyEvent.ACTION_UP)

        assertNotEquals(downSig, upSig)
        assertFalse(tracker.consume(downSig))

        tracker.record(downSig)
        assertTrue(tracker.consume(downSig))
        assertFalse(tracker.consume(downSig))
    }

    @Test fun trackerBoundsStoredEntries() {
        val tracker = ForwardedKeyTracker(maxEntries = 2)
        val first = tracker.signature(1L, 1L, KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN)
        val second = tracker.signature(2L, 2L, KeyEvent.KEYCODE_B, KeyEvent.ACTION_DOWN)
        val third = tracker.signature(3L, 3L, KeyEvent.KEYCODE_C, KeyEvent.ACTION_DOWN)

        tracker.record(first)
        tracker.record(second)
        tracker.record(third)

        assertFalse(tracker.consume(first))
        assertEquals(true, tracker.consume(third))
    }

    @Test fun trackerSeparatesRepeatedKeyDownCounts() {
        val tracker = ForwardedKeyTracker(maxEntries = 8)
        val initial = tracker.signature(1000L, 1000L, KeyEvent.KEYCODE_DEL, KeyEvent.ACTION_DOWN, repeatCount = 0)
        val repeat1 = tracker.signature(1000L, 1000L, KeyEvent.KEYCODE_DEL, KeyEvent.ACTION_DOWN, repeatCount = 1)
        val repeat2 = tracker.signature(1000L, 1000L, KeyEvent.KEYCODE_DEL, KeyEvent.ACTION_DOWN, repeatCount = 2)

        assertNotEquals(initial, repeat1)
        assertNotEquals(repeat1, repeat2)
        tracker.record(repeat1)
        assertFalse(tracker.consume(initial))
        assertTrue(tracker.consume(repeat1))
    }
}
