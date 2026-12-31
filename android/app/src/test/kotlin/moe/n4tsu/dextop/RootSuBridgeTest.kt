package moe.n4tsu.dextop

import org.junit.Assert.assertEquals
import org.junit.Test

class RootSuBridgeTest {
    @Test
    fun shellQuoteLeavesSafeTokensUntouched() {
        assertEquals("wm", RootSuBridge.shellQuote("wm"))
        assertEquals("-d", RootSuBridge.shellQuote("-d"))
        assertEquals("enable_freeform_support", RootSuBridge.shellQuote("enable_freeform_support"))
        assertEquals("/dev/cpuset/top-app/cgroup.procs", RootSuBridge.shellQuote("/dev/cpuset/top-app/cgroup.procs"))
    }

    @Test
    fun shellQuoteWrapsSpacesAndEscapesSingleQuotes() {
        assertEquals("''", RootSuBridge.shellQuote(""))
        assertEquals("'hello world'", RootSuBridge.shellQuote("hello world"))
        assertEquals("'a'\\''b'", RootSuBridge.shellQuote("a'b"))
    }

    @Test
    fun joinShellCommandBuildsValidShellInvocation() {
        val cmd = RootSuBridge.joinShellCommand(
            arrayOf("cmd", "window", "set-display-windowing-mode", "-d", "0", "5"),
        )
        assertEquals("cmd window set-display-windowing-mode -d 0 5", cmd)
    }
}
