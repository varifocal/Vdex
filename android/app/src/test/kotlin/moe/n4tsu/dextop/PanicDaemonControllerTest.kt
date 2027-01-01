package moe.n4tsu.dextop

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PanicDaemonControllerTest {
    @Test
    fun formatRestoreScriptIncludesShebangAndCommands() {
        val script = PanicDaemonController.formatRestoreScript(
            "cmd statusbar disable-for-setup false\nsettings put global task_bar 1"
        )
        assertTrue(script.startsWith("#!/system/bin/sh\n"))
        assertContains(script, "cmd statusbar disable-for-setup false")
        assertContains(script, "settings put global task_bar 1")
        assertTrue(script.trimEnd().endsWith("exit 0"))
    }

    @Test
    fun buildLaunchCommandQuotesPackageAndUsesValidPosixSyntax() {
        val cmd = PanicDaemonController.buildLaunchCommand("com.varifocal.vdex")
        assertContains(cmd, PanicDaemonController.DAEMON_PATH)
        assertContains(cmd, "--package com.varifocal.vdex")
        assertContains(cmd, "--restore-script ${PanicDaemonController.RESTORE_SCRIPT_PATH}")
        assertContains(cmd, "--pid-file ${PanicDaemonController.PID_FILE_PATH}")
        assertTrue(cmd.startsWith("if command -v setsid"))
        assertTrue(cmd.endsWith("fi"))
        assertFalse(cmd.contains("& ||"))
        assertFalse(cmd.contains("--overlay-action"))

        val withOverlay = PanicDaemonController.buildLaunchCommand(
            "com.varifocal.vdex",
            PanicDaemonController.ACTION_HYPER_OVERLAY_TOGGLE,
        )
        assertContains(withOverlay, "--overlay-action ${PanicDaemonController.ACTION_HYPER_OVERLAY_TOGGLE}")
    }
}
