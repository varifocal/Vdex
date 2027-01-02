package moe.n4tsu.dextop.plasma

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GamingModeControllerTest {

    @Test
    fun enterAndExitSaveZeroAndRestoreSystemAnimationsAndClocks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val commands = ArrayList<String>()
        val controller = GamingModeController(
            context = context,
            executor = { it.run() },
            readSetting = { key -> if (key == "window_animation_scale") "0.5" else "1.0" },
            command = { args -> commands += args.joinToString(" "); "ok" },
        )

        controller.enter(
            windowId = 42,
            packageName = "com.example.game",
            disableAnimations = true,
            clearRam = true,
            boostClocks = true,
        )

        assertTrue(controller.isActive)
        assertEquals(42, controller.activeWindowId)
        assertTrue(commands.contains("settings put global window_animation_scale 0"))
        assertTrue(commands.contains("settings put global transition_animation_scale 0"))
        assertTrue(commands.contains("settings put global animator_duration_scale 0"))
        assertTrue(commands.contains("am kill-all"))
        assertFalse(commands.contains("cmd power set-fixed-performance-mode-enabled true"))
        assertTrue(commands.contains("cmd game mode performance com.example.game"))

        commands.clear()
        controller.exit()

        assertFalse(controller.isActive)
        assertTrue(commands.contains("settings put global window_animation_scale 0.5"))
        assertTrue(commands.contains("settings put global transition_animation_scale 1.0"))
        assertTrue(commands.contains("settings put global animator_duration_scale 1.0"))
        assertTrue(commands.contains("cmd power set-fixed-performance-mode-enabled false"))
        assertTrue(commands.contains("cmd game mode standard com.example.game"))

        // Double exit is a safe no-op.
        commands.clear()
        controller.exit()
        assertTrue(commands.isEmpty())
    }

    @Test
    fun recoverIfDirtyRestoresAfterSimulatedCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val commands = ArrayList<String>()
        val first = GamingModeController(
            context = context,
            executor = { it.run() },
            readSetting = { "0.75" },
            command = { "ok" },
        )
        first.enter(7, "com.example.shooter", disableAnimations = true, clearRam = false, boostClocks = true)

        // Simulate app restart without exit() having run.
        val restarted = GamingModeController(
            context = context,
            executor = { it.run() },
            readSetting = { "0" },
            command = { args -> commands += args.joinToString(" "); "ok" },
        )
        restarted.recoverIfDirty()

        assertTrue(commands.contains("settings put global window_animation_scale 0.75"))
        assertTrue(commands.contains("settings put global transition_animation_scale 0.75"))
        assertTrue(commands.contains("settings put global animator_duration_scale 0.75"))
        assertTrue(commands.contains("cmd power set-fixed-performance-mode-enabled false"))
        assertTrue(commands.contains("cmd game mode standard com.example.shooter"))
    }
}
