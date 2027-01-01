package moe.n4tsu.dextop

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HyperGameModeControllerTest {
    @Test
    fun crashCriticalPackagesCanNeverBeCulledEvenWhenUserOverrides() {
        val cfg = HyperGameModeController.ConfigState(
            preset = HyperGameModeController.PRESET_EXTREME,
            powerProfile = HyperPowerProfiles.PROFILE_OVERCLOCK,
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
    }

    @Test
    fun dynamicPowerProfilesAndAlarmsDndScriptsAreSymmetric() {
        val hw = HyperPowerProfiles.parseProbeOutput(
            output = """
                __CPU__
                /sys/devices/system/cpu/cpufreq/policy0|0 1 2 3 4 5|300000|1804800|300000|1324800|walt|walt conservative powersave performance schedutil|300000 1190400 1804800|/sys/devices/system/cpu/cpufreq/policy0/walt/hispeed_freq|1113600
                /sys/devices/system/cpu/cpufreq/policy6|6 7|691200|2208000|691200|1228800|walt|walt conservative powersave performance schedutil|691200 1555200 2208000|/sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_freq|1228800
                __MSMPERF__
                max=0:1324800 1:1324800 2:1324800 3:1324800 4:1324800 5:1324800 6:1228800 7:1228800
                min=0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0
                __CORECTL__
                /sys/devices/system/cpu/cpu0/core_ctl|1|4|6
                __GPU__
                /sys/class/kgsl/kgsl-3d0/devfreq|msm-adreno-tz|msm-adreno-tz|266000000|840000000|266000000 650000000 840000000|/sys/class/kgsl/kgsl-3d0|0|0|0
                __SCHED__
                uclamp_min=1.00
                latency_sensitive=0
                walt_boost=0
                __VM__
                swappiness=160
                vfs_cache_pressure=100
            """.trimIndent(),
            minHz = 60,
            maxHz = 90,
        )
        val profiles = HyperPowerProfiles.buildDynamicProfiles(hw)
        assertEquals(4, profiles.size)
        assertContains(profiles.last().specBadge, "2208MHz")
        assertContains(profiles.last().specBadge, "840MHz")

        val snapshot = mapOf(
            "saved_zen_mode" to "0",
            "saved_heads_up" to "1",
            "saved_win_anim_scale" to "1.0",
            "saved_trans_anim_scale" to "1.0",
            "saved_min_refresh_rate" to "",
            "saved_peak_refresh_rate" to "90.0",
            "saved_monitor_phantom_procs" to "true",
            "saved_disable_window_blurs" to "0",
            "saved_restricted_perf" to "1,1",
            "saved_low_power" to "0",
            "saved_sem_cpu_resp" to "0",
            "oem_global_task_bar" to "1",
            "oem_global_nav_gesture_hint" to "1",
        )
        val engage = HyperGameModeController.buildEngageScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            componentShort = "com.example.game/.MainActivity",
            snapshot = snapshot,
            isSamsung = true,
            hw = hw,
            powerProfileId = HyperPowerProfiles.PROFILE_OVERCLOCK,
            homePackage = "com.sec.android.app.launcher",
            packagesToCull = listOf("com.android.vending", "com.samsung.android.game.gos"),
        )
        // Alarms-only DND blocks calls/alerts without muting/locking media volume!
        assertContains(engage, "cmd notification set_dnd alarms")
        assertContains(engage, "settings put global zen_mode 3")
        // Never enable AOSP FIXED_PERFORMANCE (it caps CPU clocks to a low benchmark floor).
        assertContains(engage, "cmd power set-fixed-performance-mode-enabled false")
        assertFalse(engage.contains("set-fixed-performance-mode-enabled true"))
        assertContains(engage, "settings put global restricted_device_performance 0,0")
        assertContains(engage, "settings put global sem_enhanced_cpu_responsiveness 1")
        assertContains(engage, "echo 6 > /sys/devices/system/cpu/cpu0/core_ctl/min_cpus")
        assertContains(engage, "echo 0 > /sys/devices/system/cpu/cpu0/core_ctl/enable")
        // msm_performance cpu_max_freq MUST be unlocked BEFORE policy scaling_max_freq!
        val msmUnlockIdx = engage.indexOf("/sys/kernel/msm_performance/parameters/cpu_max_freq")
        val policyMaxIdx = engage.indexOf("echo 2208000 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        assertTrue(msmUnlockIdx in 0 until policyMaxIdx, "msm_performance must unlock before scaling_max_freq")
        assertContains(engage, "0:2147483647")
        assertContains(engage, "6:2147483647")
        assertContains(engage, "echo 2208000 > /sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_freq")
        assertContains(engage, "echo 85 > /dev/cpuctl/top-app/cpu.uclamp.min")
        assertContains(engage, "echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive")
        assertContains(engage, "echo 2 > /proc/sys/walt/sched_boost")
        assertContains(engage, "settings put global navigation_bar_gesture_hint 0")
        assertContains(engage, "am force-stop com.android.vending")
        assertContains(engage, "am force-stop com.samsung.android.game.gos")
        assertContains(engage, "echo 2208000 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        assertContains(engage, "echo performance > /sys/devices/system/cpu/cpufreq/policy6/scaling_governor")
        assertContains(engage, "echo 840000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(engage, "echo 10 > /proc/sys/vm/swappiness")

        val guard = HyperPowerProfiles.buildClampGuardScript(
            profileId = HyperPowerProfiles.PROFILE_OVERCLOCK,
            hw = hw,
            targetPackage = "com.example.game",
        )
        assertContains(guard, "82000")
        assertContains(guard, "/sys/kernel/msm_performance/parameters/cpu_max_freq")
        assertContains(guard, "/sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")

        val restore = HyperGameModeController.buildRestoreScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            closeTargetApp = true,
            snapshot = snapshot,
            mutatedOemIds = setOf("oem_global_task_bar"),
            hw = hw,
            culledPackages = listOf("com.android.vending", "com.samsung.android.game.gos"),
            demotedHomePkg = "com.sec.android.app.launcher",
            policyControlApplied = true,
        )
        assertContains(restore, "am force-stop com.example.game")
        assertContains(restore, "cmd power set-fixed-performance-mode-enabled false")
        assertContains(restore, "/sys/kernel/msm_performance/parameters/cpu_max_freq")
        assertContains(restore, "echo 4 > /sys/devices/system/cpu/cpu0/core_ctl/min_cpus")
        assertContains(restore, "echo 1 > /sys/devices/system/cpu/cpu0/core_ctl/enable")
        assertContains(restore, "echo 1228800 > /sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_freq")
        assertContains(restore, "echo 1.00 > /dev/cpuctl/top-app/cpu.uclamp.min")
        assertContains(restore, "echo 0 > /proc/sys/walt/sched_boost")
        assertContains(restore, "settings put global restricted_device_performance 1,1")
        assertContains(restore, "settings put global sem_enhanced_cpu_responsiveness 0")
        assertContains(restore, "echo walt > /sys/devices/system/cpu/cpufreq/policy6/scaling_governor")
        assertContains(restore, "echo 266000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(restore, "echo 160 > /proc/sys/vm/swappiness")
        assertContains(restore, "cmd appops set com.android.vending RUN_IN_BACKGROUND allow")
        assertContains(restore, "cmd notification set_dnd off")
        assertContains(restore, "settings put global navigation_bar_gesture_hint 1")
        assertContains(restore, "am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0")
    }

    @Test
    fun hudParsesAndroid16LayerNamesAndComputesFps() {
        val layer = HyperGameHudView.parseLayerName(
            "RequestedLayerState{SurfaceView[com.example.game/com.example.game.Main]#142 parentId=88}",
        )
        assertEquals("SurfaceView[com.example.game/com.example.game.Main]#142", layer)

        // 60 evenly spaced frames over 1 second -> 60 FPS
        val step = 1_000_000_000L / 60L
        val stamps = (0..60).map { 10_000_000_000L + it * step }
        val fps = HyperGameHudView.computeFps(stamps)
        assertTrue(fps in 59..61)
    }
}
