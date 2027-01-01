package moe.n4tsu.dextop.plasma

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SystemUiCullerTest {
    @Test
    fun batchedSnapshotScriptAndParserNormalizeNullAndValues() {
        val specs = listOf(
            SystemUiCuller.SettingSpec("k1", "global", "task_bar", "0"),
            SystemUiCuller.SettingSpec("k2", "secure", "edge_enable", "0"),
            SystemUiCuller.SettingSpec("k3", "global", "missing_key", "1"),
        )
        val script = SystemUiCuller.buildBatchedSnapshotScript(specs)
        assertContains(script, "settings list global")
        assertContains(script, "settings list secure")

        val parsed = SystemUiCuller.parseBatchedSnapshotOutput(
            "__NS__=global\ntask_bar=1\nmissing_key=null\nother_key=foo\n__NS__=secure\nedge_enable=0\n",
            specs,
        )
        assertEquals("1", parsed["k1"])
        assertEquals("0", parsed["k2"])
        assertEquals("", parsed["k3"])
        assertFalse(parsed.containsKey("other_key"))
    }

    @Test
    fun cullOnlyMutatesPresentOemKeysAndRestoresCleanly() {
        val snapshot = mapOf(
            "oem_global_task_bar" to "1",
            "oem_secure_edge_enable" to "0", // already hidden, should not be touched
            "oem_global_nav_gesture_hint" to "1",
            "oem_global_force_fsg_nav" to "", // absent on this ROM
            "oem_desk_global_desktop_mode" to "1",
        )
        val (cullScript, mutated) = SystemUiCuller.buildCullScript(
            sdkInt = 36,
            snapshot = snapshot,
            disengageOemDesktop = true,
            isSamsung = false,
        )
        assertContains(cullScript, "cmd statusbar disable-for-setup true")
        assertContains(cullScript, "cmd statusbar send-disable-flag search home recents")
        assertContains(cullScript, "wm disable-blur true")
        assertContains(cullScript, "am send-trim-memory com.android.systemui COMPLETE")
        assertContains(cullScript, "background/cgroup.procs")
        assertContains(cullScript, "renice -n 10")
        assertTrue(mutated.contains("oem_global_task_bar"))
        assertTrue(mutated.contains("oem_global_nav_gesture_hint"))
        assertTrue(mutated.contains("oem_desk_global_desktop_mode"))
        assertFalse(mutated.contains("oem_secure_edge_enable"))
        assertFalse(mutated.contains("oem_global_force_fsg_nav"))

        val restoreScript = SystemUiCuller.buildRestoreScript(
            sdkInt = 36,
            snapshot = snapshot,
            mutatedIds = mutated,
            policyControlApplied = false,
            savedPolicyControl = null,
        )
        assertContains(restoreScript, "cmd statusbar send-disable-flag none")
        assertContains(restoreScript, "cmd statusbar disable-for-setup false")
        assertContains(restoreScript, "wm disable-blur false")
        assertContains(restoreScript, "foreground/cgroup.procs")
        assertContains(restoreScript, "renice -n 0")
        assertContains(restoreScript, "settings put global task_bar 1")
        assertContains(restoreScript, "settings put global navigation_bar_gesture_hint 1")
        assertContains(restoreScript, "settings put global desktop_mode 1")
        assertFalse(restoreScript.contains("force_fsg_nav_bar"))
    }

    @Test
    fun legacyAndroid10UsesPolicyControl() {
        val (cullScript, _) = SystemUiCuller.buildCullScript(
            sdkInt = 29,
            snapshot = emptyMap(),
            disengageOemDesktop = false,
            isSamsung = false,
        )
        assertContains(cullScript, "settings put global policy_control immersive.full=*")
        assertFalse(cullScript.contains("disable-for-setup"))
    }
}
