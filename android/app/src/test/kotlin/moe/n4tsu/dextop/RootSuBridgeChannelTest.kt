package moe.n4tsu.dextop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootSuBridgeChannelTest {

    @Test
    fun persistentChannelReusesSingleShellProcessAndIsolatesSubshellExit() {
        val channel = RootSuBridge.PersistentSuChannel(arrayOf("/bin/sh"))
        try {
            // $$ inside a subshell still prints the parent shell PID in POSIX sh.
            val first = channel.execute("echo \$\$", timeoutSeconds = 5L)
            assertNotNull(first)
            assertEquals(0, first!!.exitCode)

            val second = channel.execute("echo \$\$", timeoutSeconds = 5L)
            assertNotNull(second)
            assertEquals(0, second!!.exitCode)
            assertEquals("Expected same persistent shell PID across commands", first.output, second.output)

            // Non-zero exit inside payload must not kill the persistent shell.
            val fail = channel.execute("echo out_line; echo err_line >&2; exit 7", timeoutSeconds = 5L)
            assertNotNull(fail)
            assertEquals(7, fail!!.exitCode)
            assertEquals("out_line", fail.output)
            assertEquals("err_line", fail.error)

            val third = channel.execute("echo \$\$", timeoutSeconds = 5L)
            assertNotNull(third)
            assertEquals(0, third!!.exitCode)
            assertEquals("Shell should survive subshell exit", first.output, third.output)
        } finally {
            channel.close()
        }
    }

    @Test
    fun persistentChannelEnforcesTimeoutAndAutoRespawns() {
        val channel = RootSuBridge.PersistentSuChannel(arrayOf("/bin/sh"))
        try {
            val before = channel.execute("echo \$\$", timeoutSeconds = 5L)
            assertNotNull(before)
            assertEquals(0, before!!.exitCode)

            val timedOut = channel.execute("sleep 5", timeoutSeconds = 1L)
            assertNotNull(timedOut)
            assertEquals(-1, timedOut!!.exitCode)
            assertTrue(timedOut.error.contains("timed out"))

            // Next command must automatically respawn a clean shell with a new PID.
            val after = channel.execute("echo \$\$", timeoutSeconds = 5L)
            assertNotNull(after)
            assertEquals(0, after!!.exitCode)
            assertNotEquals("Expected fresh shell PID after timeout recovery", before.output, after.output)
        } finally {
            channel.close()
        }
    }
}
