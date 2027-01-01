package moe.n4tsu.dextop

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HyperGameModeControllerTest {
    @Test
    fun stopListProtectsGoogleSignInTargetImeHomeAndStopsPlayStoreAndThirdPartyApps() {
        val toStop = HyperGameModeController.computePackagesToStop(
            thirdPartyPackages = listOf(
                "com.example.game",
                "com.varifocal.vdex",
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.google.android.play.games",
                "com.google.android.webview",
                "com.whatsapp",
                "com.spotify.music",
                "com.gboard.ime",
            ),
            targetPackage = "com.example.game",
            selfPackage = "com.varifocal.vdex",
            homePackage = "com.sec.android.app.launcher",
            activeImePackage = "com.gboard.ime",
        )

        assertTrue("com.android.vending" in toStop)
        assertTrue("com.whatsapp" in toStop)
        assertTrue("com.spotify.music" in toStop)
        assertFalse("com.example.game" in toStop)
        assertFalse("com.varifocal.vdex" in toStop)
        assertFalse("com.google.android.gms" in toStop)
        assertFalse("com.google.android.gsf" in toStop)
        assertFalse("com.google.android.play.games" in toStop)
        assertFalse("com.google.android.webview" in toStop)
        assertFalse("com.sec.android.app.launcher" in toStop)
        assertFalse("com.gboard.ime" in toStop)
    }

    @Test
    fun engageAndRestoreScriptsAreSymmetricAndSafe() {
        val snapshot = mapOf(
            "saved_zen_mode" to "0",
            "saved_heads_up" to "1",
            "saved_win_anim_scale" to "1.0",
            "saved_trans_anim_scale" to "1.0",
            "saved_min_refresh_rate" to "",
            "saved_peak_refresh_rate" to "90.0",
            "saved_monitor_phantom_procs" to "true",
            "saved_disable_window_blurs" to "0",
            "oem_global_task_bar" to "1",
        )
        val cpuGovs = mapOf(
            "/sys/devices/system/cpu/cpufreq/policy0" to "walt",
            "/sys/devices/system/cpu/cpufreq/policy6" to "walt",
        )
        val gpuNodes = listOf(
            HyperGameModeController.GpuNodeState(
                dir = "/sys/class/kgsl/kgsl-3d0/devfreq",
                governor = "msm-adreno-tz",
                minFreq = "266000000",
                maxFreq = "840000000",
                supportsPerformanceGov = false,
            ),
        )
        val engage = HyperGameModeController.buildEngageScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            componentShort = "com.example.game/.MainActivity",
            snapshot = snapshot,
            isSamsung = true,
            maxHz = 90,
            homePackage = "com.sec.android.app.launcher",
            packagesToStop = listOf("com.android.vending", "com.whatsapp"),
            cpuGovernors = cpuGovs,
            gpuNodes = gpuNodes,
        )
        assertContains(engage, "cmd notification set_dnd none")
        assertContains(engage, "cmd statusbar send-disable-flag back home recents")
        assertContains(engage, "am force-stop com.android.vending")
        assertContains(engage, "cmd appops set com.android.vending RUN_IN_BACKGROUND ignore")
        assertContains(engage, "echo 3 > /proc/sys/vm/drop_caches")
        assertContains(engage, "cmd power set-fixed-performance-mode-enabled true")
        assertContains(engage, "cmd game mode performance com.example.game")
        assertContains(engage, "echo performance > /sys/devices/system/cpu/cpufreq/policy0/scaling_governor")
        assertContains(engage, "echo 840000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(engage, "am start --user current --display 0 --windowingMode 1")

        val restore = HyperGameModeController.buildRestoreScript(
            sdkInt = 36,
            targetPackage = "com.example.game",
            snapshot = snapshot,
            mutatedOemIds = setOf("oem_global_task_bar"),
            savedCpuGovs = cpuGovs,
            savedGpuNodes = gpuNodes,
            demotedHomePkg = "com.sec.android.app.launcher",
            policyControlApplied = false,
        )
        assertContains(restore, "am force-stop com.example.game")
        assertContains(restore, "cmd game reset com.example.game")
        assertContains(restore, "cmd power set-fixed-performance-mode-enabled false")
        assertContains(restore, "echo walt > /sys/devices/system/cpu/cpufreq/policy0/scaling_governor")
        assertContains(restore, "echo 266000000 > /sys/class/kgsl/kgsl-3d0/devfreq/min_freq")
        assertContains(restore, "cmd appops set com.android.vending RUN_IN_BACKGROUND allow")
        assertContains(restore, "cmd notification set_dnd off")
        assertContains(restore, "cmd statusbar send-disable-flag none")
        assertContains(restore, "cmd statusbar disable-for-setup false")
        assertContains(restore, "settings put global task_bar 1")
        assertContains(restore, "am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0")
    }
}
