package moe.n4tsu.dextop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMouseControllerTest {
    @Test fun accumulatesSubpixelDeltasWhenEnabledAndResetsOnToggle() {
        val gm = GameMouseController()
        assertFalse(gm.enabled)
        assertEquals(0 to 0, gm.accumulate(5f, 5f))

        assertTrue(gm.toggle())
        assertEquals(0 to 0, gm.accumulate(0.4f, -0.6f))
        assertEquals(0 to -1, gm.accumulate(0.4f, -0.6f))
        assertEquals(1 to 0, gm.accumulate(0.4f, 0f))

        assertFalse(gm.toggle())
        assertTrue(gm.toggle())
        assertEquals(0 to 0, gm.accumulate(0.4f, 0f))
    }
}
