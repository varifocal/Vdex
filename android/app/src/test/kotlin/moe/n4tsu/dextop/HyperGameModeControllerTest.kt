package moe.n4tsu.dextop

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HyperGameModeControllerTest {
    @Test
    fun deviceCheckwallLocksGameModeExclusivelyToSmX216b() {
        assertTrue(HyperGameModeController.isDeviceSupported("SM-X216B", "blair", "gta9p"))
        assertTrue(HyperGameModeController.isDeviceSupported("sm-x216b", "BLAIR", "gta9p"))
        assertFalse(HyperGameModeController.isDeviceSupported("SM-X210", "blair", "gta9pwifi"))
        assertFalse(HyperGameModeController.isDeviceSupported("SM-S928B", "pineapple", "e3q"))
        assertFalse(HyperGameModeController.isDeviceSupported("Pixel 9 Pro", "caiman", "caiman"))
        assertFalse(HyperGameModeController.isDeviceSupported("SM-X216B", "taro", "other"))
    }

    @Test
    fun thermalGovernorStepsDownAndHoldsHysteresisUntilCooled() {
        // 65C-76C Die with cool chassis/battery must stay NOMINAL (no premature culling at 61C!)
        val (t0, l0) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 76, skinC = 42, battC = 38),
            HyperPowerProfiles.ThermalTier.NOMINAL,
            wasLatched = false,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.NOMINAL, t0)
        assertFalse(l0)

        // Warm (>=80C die) -> STEP_DOWN_1
        val (t1, l1) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 81, skinC = 45, battC = 40),
            t0,
            wasLatched = l0,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.STEP_DOWN_1, t1)
        assertFalse(l1)

        // Hard limit (>=85C die or >=52C chassis or >=45C batt) -> STEP_DOWN_2 latched
        val (t2, l2) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 86, skinC = 47, battC = 41),
            t1,
            wasLatched = l1,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.STEP_DOWN_2, t2)
        assertTrue(l2)

        // Partial cool to 78C die -> stays latched in STEP_DOWN_2 until <=74C die & <=44C chassis & <=40C batt
        val (tHold, lHold) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 78, skinC = 43, battC = 39),
            t2,
            wasLatched = l2,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.STEP_DOWN_2, tHold)
        assertTrue(lHold)

        // Full cool to 73C die / 42C chassis / 39C batt -> clears latch back to NOMINAL
        val (tRec, lRec) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 73, skinC = 42, battC = 39),
            tHold,
            wasLatched = lHold,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.NOMINAL, tRec)
        assertFalse(lRec)

        // Emergency (>=90C die or >=56C chassis or >=47C batt) -> EMERGENCY_COOL
        val (tEm, lEm) = HyperPowerProfiles.evaluateThermalTier(
            HyperPowerProfiles.ThermalReading(dieC = 75, skinC = 46, battC = 47),
            HyperPowerProfiles.ThermalTier.NOMINAL,
            wasLatched = false,
        )
        assertEquals(HyperPowerProfiles.ThermalTier.EMERGENCY_COOL, tEm)
        assertTrue(lEm)
    }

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
    fun dynamicPowerProfilesAndAlarmsDndScriptsAreSymmetric() {
        val hw = HyperPowerProfiles.parseProbeOutput(
            output = """
                __CPU__
                /sys/devices/system/cpu/cpufreq/policy0|0 1 2 3 4 5|300000|1804800|300000|1324800|walt|walt conservative powersave performance schedutil|300000 576000 1113600 1324800 1804800|/sys/devices/system/cpu/cpufreq/policy0/walt/hispeed_freq|1113600|/sys/devices/system/cpu/cpufreq/policy0/walt/hispeed_load|90|/sys/devices/system/cpu/cpufreq/policy0/walt/rtg_boost_freq|680000
                /sys/devices/system/cpu/cpufreq/policy6|6 7|691200|2208000|691200|1228800|walt|walt conservative powersave performance schedutil|691200 940800 1228800 1651200 2208000|/sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_freq|1228800|/sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_load|90|/sys/devices/system/cpu/cpufreq/policy6/walt/rtg_boost_freq|0
                __MSMPERF__
                max=0:1324800 1:1324800 2:1324800 3:1324800 4:1324800 5:1324800 6:1228800 7:1228800
                min=0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0
                __CORECTL__
                /sys/devices/system/cpu/cpu0/core_ctl|1|4|6
                __GPU__
                /sys/class/kgsl/kgsl-3d0/devfreq|msm-adreno-tz|msm-adreno-tz|390000000|490000000|266000000 390000000 490000000 650000000 770000000 840000000|/sys/class/kgsl/kgsl-3d0|0|0|0|1|80|3
                __BUS__
                ddr_boost=200000
                ddr_gold=547000
                ddr_silver=300000
                l3_boost=300000
                l3_gold=556800
                l3_silver=300000
                ufs_ra=128
                ufs_io=1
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
        assertContains(profiles.last().specBadge, "2.21GHz")
        assertContains(profiles.last().specBadge, "840MHz")
        // Persisted snapshot round-trip must preserve true hardware max (840MHz even if probed at 490MHz) + bus snapshot.
        val roundTrip = HyperPowerProfiles.deserialize(HyperPowerProfiles.serialize(hw))
        assertEquals(840_000_000L, roundTrip?.gpuNodes?.firstOrNull()?.hwMaxFreq)
        assertEquals("200000", roundTrip?.busStorage?.ddrBoost)
        assertEquals("128", roundTrip?.busStorage?.ufsReadAhead)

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
        // Never use thermal-suicide knobs: no `performance` governor, no `force_clk_on=1`,
        // no `sched_boost=2`, no shader-wiping `pm trim-caches`/`drop_caches`, no blanket `renice -n -15`.
        assertContains(engage, "echo walt > /sys/devices/system/cpu/cpufreq/policy6/scaling_governor")
        assertFalse(engage.contains("echo performance >"))
        assertFalse(engage.contains("echo 1 > /sys/class/kgsl/kgsl-3d0/force_clk_on"))
        assertFalse(engage.contains("echo 1 > /sys/class/kgsl/kgsl-3d0/force_bus_on"))
        assertFalse(engage.contains("echo 2 > /proc/sys/walt/sched_boost"))
        assertFalse(engage.contains("pm trim-caches"))
        assertFalse(engage.contains("drop_caches"))
        assertFalse(engage.contains("renice -n -15"))
        assertContains(engage, "echo 35 > /dev/cpuctl/top-app/cpu.uclamp.min")
        assertContains(engage, "echo 1 > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive")
        assertContains(engage, "echo 1 > /proc/sys/walt/sched_boost")
        assertContains(engage, "echo 2092000 > /sys/devices/system/cpu/bus_dcvs/DDR/boost_freq")
        assertContains(engage, "echo 1497600 > /sys/devices/system/cpu/bus_dcvs/L3/boost_freq")
        assertContains(engage, "echo 256 > /sys/block/sda/queue/read_ahead_kb")
        assertContains(engage, "echo 0 > /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel")
        assertContains(engage, "settings put global navigation_bar_gesture_hint 0")
        assertContains(engage, "am force-stop com.android.vending")
        assertContains(engage, "am force-stop com.samsung.android.game.gos")
        assertContains(engage, "echo 2208000 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        assertContains(engage, "echo 840000000 > /sys/class/kgsl/kgsl-3d0/devfreq/max_freq")
        assertContains(engage, "echo 770000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(engage, "echo 1 > /sys/class/kgsl/kgsl-3d0/min_pwrlevel")
        assertContains(engage, "echo 1 > /sys/class/kgsl/kgsl-3d0/default_pwrlevel")
        assertContains(engage, "echo 770 > /sys/class/kgsl/kgsl-3d0/min_clock_mhz")
        assertContains(engage, "echo 1 > /sys/class/kgsl/kgsl-3d0/force_no_nap")
        assertContains(engage, "echo 1 > /sys/class/kgsl/kgsl-3d0/l3_vote")
        assertContains(engage, "echo 770000000 > /sys/class/devfreq/kgsl-busmon/min_freq")
        assertContains(engage, "echo 10 > /proc/sys/vm/swappiness")

        val stepDown2 = HyperPowerProfiles.buildThermalEnforcementScript(
            tier = HyperPowerProfiles.ThermalTier.STEP_DOWN_2,
            requestedProfileId = HyperPowerProfiles.PROFILE_OVERCLOCK,
            hw = hw,
            targetPackage = "com.example.game",
        )
        assertContains(stepDown2, "echo 1516800 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        assertContains(stepDown2, "echo 650000000 > /sys/class/kgsl/kgsl-3d0/devfreq/max_freq")
        assertContains(stepDown2, "echo 2 > /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel")
        assertContains(stepDown2, "echo 200000 > /sys/devices/system/cpu/bus_dcvs/DDR/boost_freq")

        val emergency = HyperPowerProfiles.buildThermalEnforcementScript(
            tier = HyperPowerProfiles.ThermalTier.EMERGENCY_COOL,
            requestedProfileId = HyperPowerProfiles.PROFILE_ECO,
            hw = hw,
            targetPackage = "com.example.game",
        )
        assertContains(emergency, "echo 1228800 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        assertContains(emergency, "echo 390000000 > /sys/class/kgsl/kgsl-3d0/devfreq/max_freq")
        assertContains(emergency, "settings put system peak_refresh_rate 60")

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
        assertContains(restore, "echo 90 > /sys/devices/system/cpu/cpufreq/policy6/walt/hispeed_load")
        assertContains(restore, "echo 200000 > /sys/devices/system/cpu/bus_dcvs/DDR/boost_freq")
        assertContains(restore, "echo 300000 > /sys/devices/system/cpu/bus_dcvs/L3/boost_freq")
        assertContains(restore, "echo 128 > /sys/block/sda/queue/read_ahead_kb")
        assertContains(restore, "echo 1 > /sys/block/sda/queue/iostats")
        assertContains(restore, "echo 1.00 > /dev/cpuctl/top-app/cpu.uclamp.min")
        assertContains(restore, "echo 0 > /proc/sys/walt/sched_boost")
        assertContains(restore, "settings put global restricted_device_performance 1,1")
        assertContains(restore, "settings put global sem_enhanced_cpu_responsiveness 0")
        assertContains(restore, "echo walt > /sys/devices/system/cpu/cpufreq/policy6/scaling_governor")
        assertContains(restore, "echo 5 > /sys/class/kgsl/kgsl-3d0/min_pwrlevel")
        assertContains(restore, "echo 5 > /sys/class/kgsl/kgsl-3d0/default_pwrlevel")
        assertContains(restore, "echo 266 > /sys/class/kgsl/kgsl-3d0/min_clock_mhz")
        assertContains(restore, "echo 0 > /sys/class/kgsl/kgsl-3d0/force_no_nap")
        assertContains(restore, "echo 0 > /sys/class/kgsl/kgsl-3d0/l3_vote")
        assertContains(restore, "echo 266000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(restore, "echo 840000000 > /sys/class/kgsl/kgsl-3d0/devfreq/max_freq")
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
