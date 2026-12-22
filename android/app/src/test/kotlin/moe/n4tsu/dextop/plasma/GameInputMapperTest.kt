package moe.n4tsu.dextop.plasma

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GameInputMapperTest {

    @Test
    fun multiTouchStateTracksDownPointerDownMovePointerUpAndUp() {
        val state = MultiTouchState(10)
        assertEquals(MotionEvent.ACTION_DOWN, state.down(0, 100f, 200f))
        assertEquals(1, state.count)

        val secondDown = state.down(1, 500f, 600f)
        assertEquals((1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or MotionEvent.ACTION_POINTER_DOWN, secondDown)
        assertEquals(2, state.count)

        assertEquals(MotionEvent.ACTION_MOVE, state.move(0, 150f, 250f))
        assertEquals(150f to 250f, state.positionOf(0))

        val firstUp = state.prepareUp(0)
        assertEquals((0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or MotionEvent.ACTION_POINTER_UP, firstUp)
        state.commitUp(0)
        assertEquals(1, state.count)

        assertEquals(MotionEvent.ACTION_UP, state.prepareUp(1))
        state.commitUp(1)
        assertEquals(0, state.count)
    }

    @Test
    fun keymapStoreRoundTripsProfileAndGachaToggle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = GameKeymapProfile(
            packageName = "com.test.silverpalace",
            aimSensitivity = 1.45f,
            gachaDragJoystick = true,
            toggleKeyCode = KeyEvent.KEYCODE_GRAVE,
            nodes = GameKeymapProfile.defaultNodes(),
        )
        GameKeymapStore.save(context, original)
        val loaded = GameKeymapStore.load(context, "com.test.silverpalace")
        assertEquals(original.aimSensitivity, loaded.aimSensitivity, 0.01f)
        assertTrue(loaded.gachaDragJoystick)
        assertEquals(original.nodes.size, loaded.nodes.size)
        assertEquals(GameNodeType.CROSSHAIR, loaded.nodes.first().type)
        assertEquals(0.50f, loaded.nodes.first().normX, 0.01f)
        assertEquals(0.50f, loaded.nodes.first().normY, 0.01f)
    }

    @Test
    fun captureEngineWasd45DiagonalsSimultaneousSpace500msAimReleaseAndAltPrisonToggle() {
        val injected = ArrayList<MotionEvent>()
        var lockState = false
        val engine = GameCaptureEngine(
            injectTouch = { injected += it },
            onCaptureLockChanged = { lockState = it },
        )
        val profile = GameKeymapProfile("com.test.gacha", aimSensitivity = 1.0f, gachaDragJoystick = true)
        engine.configure(profile, 1920, 1200)
        engine.setMouseLocked(true)
        assertTrue(lockState)

        // Exact 45-degree W+A vector
        assertTrue(engine.handleKey(KeyEvent.KEYCODE_W, KeyEvent.ACTION_DOWN))
        assertTrue(engine.handleKey(KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN))
        val (nx, ny) = engine.computeWasdUnitVector()
        assertTrue(abs(nx + 0.70710678f) < 0.001f)
        assertTrue(abs(ny + 0.70710678f) < 0.001f)
        ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)

        // Simultaneous Space hold while WASD is held -> ACTION_POINTER_DOWN (2 fingers active)
        assertTrue(engine.handleKey(KeyEvent.KEYCODE_SPACE, KeyEvent.ACTION_DOWN))
        assertTrue(injected.any { it.actionMasked == MotionEvent.ACTION_POINTER_DOWN && it.pointerCount == 2 })

        // Crosshair mouse move -> click-hold-drag, then auto-release after 500ms stillness
        val beforeAim = injected.size
        engine.applyCrosshairDelta(40f, 0f)
        assertTrue(injected.subList(beforeAim, injected.size).any { it.actionMasked == MotionEvent.ACTION_MOVE })
        ShadowLooper.idleMainLooper(520, TimeUnit.MILLISECONDS)
        assertTrue(injected.subList(beforeAim, injected.size).any { it.actionMasked == MotionEvent.ACTION_POINTER_UP || it.actionMasked == MotionEvent.ACTION_UP })

        // Hold Alt -> temporarily frees mouse; release Alt -> snaps right back into prison
        assertTrue(engine.handleKey(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(engine.altFreeCursor)
        assertFalse(engine.mouseLocked)
        assertFalse(lockState)

        assertTrue(engine.handleKey(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.ACTION_UP))
        assertFalse(engine.altFreeCursor)
        assertTrue(engine.mouseLocked)
        assertTrue(lockState)

        // Raw evdev mouse deltas + BTN_LEFT / BTN_RIGHT hold-until-release
        assertTrue(engine.handleRawMouse(25, -10, 0, 0))
        assertTrue(engine.handleRawMouse(0, 0, GameCaptureEngine.EVDEV_BTN_LEFT, 1))
        assertTrue(engine.handleRawMouse(0, 0, GameCaptureEngine.EVDEV_BTN_LEFT, 0))
        assertTrue(engine.handleRawMouse(0, 0, GameCaptureEngine.EVDEV_BTN_RIGHT, 1))
        assertTrue(engine.handleRawMouse(0, 0, GameCaptureEngine.EVDEV_BTN_RIGHT, 0))

        // All injected pointer IDs must be strictly within Android MAX_POINTER_ID (0..31)
        assertTrue(injected.all { ev -> (0 until ev.pointerCount).all { i -> ev.getPointerId(i) in 0..31 } })

        engine.releaseAll()
        injected.forEach { it.recycle() }
    }
}
