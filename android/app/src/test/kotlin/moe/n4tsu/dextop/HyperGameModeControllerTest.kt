package moe.n4tsu.dextop

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HyperGameModeControllerTest {
    @Test
    fun crashCriticalAndFrameworkPackagesCanNeverBeCulledEvenWhenUserOverrides() {
        val cfg = HyperGameModeController.ConfigState(
            preset = HyperGameModeController.PRESET_EXTREME,
            keepGoogleSignIn = true,
            persistentHud = false,
            userAllowed = setOf("com.spotify.music"),
            userCulled = setOf("android", "com.android.systemui", "com.android.phone", "com.sec.android.app.launcher"),
        )
        val installed = listOf(
            "android" to true,
            "com.android.systemui" to true,
            "com.android.phone" to true,
            "com.sec.android.app.launcher" to true,
            "com.example.game" to false,
            "com.varifocal.vdex" to false,
            "com.google.android.gms" to true,
            "com.google.android.gsf" to true,
            "com.google.android.play.games" to false,
            "com.android.vending" to true,
            "com.samsung.android.game.gos" to true,
            "com.samsung.android.app.cocktailbarservice" to true,
            "android.auto_generated_rro_vendor__" to true,
            "vendor.qti.hardware.cacert.server" to true,
            "com.sec.android.sdhms" to true,
            "com.whatsapp" to false,
            "com.spotify.music" to false,
            "com.gboard.ime" to false,
        )
        val culled = HyperGameModeController.computePackagesToCull(
            installed = installed,
            cfg = cfg,
            targetPackage = "com.example.game",
            selfPackage = "com.varifocal.vdex",
            homePackage = "com.sec.android.app.launcher",
            activeImePackage = "com.gboard.ime",
        )

        assertTrue("com.android.vending" in culled)
        assertTrue("com.samsung.android.game.gos" in culled)
        assertTrue("com.samsung.android.app.cocktailbarservice" in culled)
        assertTrue("com.whatsapp" in culled)
        assertFalse("com.spotify.music" in culled) // user allowed override
        assertFalse("android" in culled)
        assertFalse("com.android.systemui" in culled)
        assertFalse("com.android.phone" in culled)
        assertFalse("com.sec.android.app.launcher" in culled)
        assertFalse("com.example.game" in culled)
        assertFalse("com.varifocal.vdex" in culled)
        assertFalse("com.google.android.gms" in culled)
        assertFalse("com.google.android.gsf" in culled)
        assertFalse("com.google.android.play.games" in culled)
        assertFalse("com.gboard.ime" in culled)
        assertFalse("android.auto_generated_rro_vendor__" in culled)
        assertFalse("vendor.qti.hardware.cacert.server" in culled)
        assertFalse("com.sec.android.sdhms" in culled)
    }

    @Test
    fun cullingAndAlarmsDndScriptsAreSymmetricAndTouchZeroPowerOrClockKnobs() {
        val snapshot = mapOf(
            "saved_zen_mode" to "0",
            "saved_heads_up" to "1",
            "saved_win_anim_scale" to "1.0",
            "saved_trans_anim_scale" to "1.0",
            "saved_monitor_phantom_procs" to "true",
            "saved_disable_window_blurs" to "0",
            "saved_back_gesture_left" to "1.0",
            "saved_back_gesture_right" to "1.0",
            "oem_global_task_bar" to "1",
            "oem_global_nav_gesture_hint" to "1",
        )
        val engage = HyperGameModeController.buildEngageScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            componentShort = "com.example.game/.MainActivity",
            snapshot = snapshot,
            isSamsung = true,
            homePackage = "com.sec.android.app.launcher",
            packagesToCull = listOf("com.android.vending", "com.samsung.android.game.gos"),
        )
        // Keeps culling, Alarms-only DND (media volume unmuted), SystemUI & edge-scrim hiding.
        assertContains(engage, "cmd notification set_dnd alarms")
        assertContains(engage, "settings put global zen_mode 3")
        assertContains(engage, "settings put global navigation_bar_gesture_hint 0")
        assertContains(engage, "settings put secure back_gesture_inset_scale_left 0")
        assertContains(engage, "am force-stop com.android.vending")
        assertContains(engage, "am force-stop com.samsung.android.game.gos")
        assertContains(engage, "cmd appops set com.android.vending RUN_IN_BACKGROUND ignore")
        assertContains(engage, "am kill-all")

        // Must NEVER touch CPU, GPU, RAM/VM, DDR/L3, overclock, or power profile knobs!
        assertFalse(engage.contains("cpufreq"))
        assertFalse(engage.contains("msm_performance"))
        assertFalse(engage.contains("kgsl"))
        assertFalse(engage.contains("bus_dcvs"))
        assertFalse(engage.contains("swappiness"))
        assertFalse(engage.contains("drop_caches"))
        assertFalse(engage.contains("compact_memory"))
        assertFalse(engage.contains("pm trim-caches"))
        assertFalse(engage.contains("set-fixed-performance-mode-enabled"))
        assertFalse(engage.contains("uclamp"))
        assertFalse(engage.contains("walt/sched_boost"))
        assertFalse(engage.contains("core_ctl"))

        val restore = HyperGameModeController.buildRestoreScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            closeTargetApp = true,
            snapshot = snapshot,
            mutatedOemIds = setOf("oem_global_task_bar"),
            culledPackages = listOf("com.android.vending", "com.samsung.android.game.gos"),
            demotedHomePkg = "com.sec.android.app.launcher",
            policyControlApplied = true,
        )
        assertContains(restore, "am force-stop com.example.game")
        assertContains(restore, "cmd appops set com.android.vending RUN_IN_BACKGROUND allow")
        assertContains(restore, "cmd notification set_dnd off")
        assertContains(restore, "settings put global navigation_bar_gesture_hint 1")
        assertContains(restore, "settings put secure back_gesture_inset_scale_left 1.0")
        assertContains(restore, "am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0")

        // Self-healing restore: even if a snapshot was poisoned with our own culled values,
        // restore must never re-apply immersive.full=* or back_gesture_inset_scale=0.
        val poisonedRestore = HyperGameModeController.buildRestoreScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            closeTargetApp = true,
            snapshot = mapOf(
                "saved_policy_control" to "immersive.full=*",
                "saved_back_gesture_left" to "0",
                "saved_back_gesture_right" to "0",
                "oem_global_nav_gesture_hint" to "0",
                "saved_nav_gesture_while_hidden" to "0",
                "oem_global_navbar_hide_bar" to "1",
                "oem_secure_hide_navbar_enable" to "3",
            ),
            mutatedOemIds = emptySet(),
            culledPackages = emptyList(),
            demotedHomePkg = null,
            policyControlApplied = true,
        )
        assertFalse(poisonedRestore.contains("immersive.full=*"))
        assertContains(poisonedRestore, "settings delete global policy_control")
        assertContains(poisonedRestore, "settings put secure back_gesture_inset_scale_left 1.0")
        assertContains(poisonedRestore, "settings put secure back_gesture_inset_scale_right 1.0")
        assertContains(poisonedRestore, "settings put global navigation_bar_gesture_hint 1")
        assertContains(poisonedRestore, "settings delete global navigationbar_hide_bar_enabled")
        assertContains(poisonedRestore, "settings delete secure hide_navigationbar_enable")
    }

    @Test
    fun hudParsesAndroid16LayerNamesAndComputesFps() {
        val layer = HyperGameHudView.parseLayerName(
            "RequestedLayerState{SurfaceView[com.example.game/com.example.game.Main]#142 parentId=88}",
        )
        assertEquals("SurfaceView[com.example.game/com.example.game.Main]#142", layer)

        val step = 1_000_000_000L / 60L
        val stamps = (0..60).map { 10_000_000_000L + it * step }
        val fps = HyperGameHudView.computeFps(stamps)
        assertTrue(fps in 59..61)
    }
}
