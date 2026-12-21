package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowZOrderPolicyTest {
    @Test
    fun pinnedWindowsAlwaysStayAboveActiveUnpinnedWindows() {
        val entries = listOf(
            WindowZOrderPolicy.Entry(id = 1, alwaysOnTop = true, lastActivated = 100L),
            WindowZOrderPolicy.Entry(id = 2, alwaysOnTop = false, lastActivated = 500L),
            WindowZOrderPolicy.Entry(id = 3, alwaysOnTop = false, lastActivated = 300L),
        )
        // Even when window 2 is active and most recently activated, pinned window 1 stays last (top-most).
        assertEquals(listOf(3, 2, 1), WindowZOrderPolicy.orderedIds(entries, activeId = 2))
    }

    @Test
    fun multiplePinnedWindowsRespectRecencyWithinPinnedTier() {
        val entries = listOf(
            WindowZOrderPolicy.Entry(id = 10, alwaysOnTop = true, lastActivated = 200L),
            WindowZOrderPolicy.Entry(id = 11, alwaysOnTop = true, lastActivated = 400L),
            WindowZOrderPolicy.Entry(id = 12, alwaysOnTop = false, lastActivated = 999L),
        )
        assertEquals(listOf(12, 10, 11), WindowZOrderPolicy.orderedIds(entries, activeId = 11))
    }
}
