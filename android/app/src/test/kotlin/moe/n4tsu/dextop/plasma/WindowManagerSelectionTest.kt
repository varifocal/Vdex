package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowManagerSelectionTest {
    @Test fun defaultsNullToBookAndSupportsSystemDex() {
        assertEquals(WindowManagerSelection.DEXTOP_BOOK, WindowManagerSelection.normalize(null))
        assertEquals(WindowManagerSelection.SYSTEM, WindowManagerSelection.normalize("system"))
        assertEquals(WindowManagerSelection.DEXTOP_BOOK, WindowManagerSelection.normalize("dextop_book"))
        assertEquals(WindowManagerSelection.DEXTOP_NATIVE, WindowManagerSelection.normalize("dextop_native"))
        assertEquals(WindowManagerSelection.DEXTOP_BOOK, WindowManagerSelection.normalize("dextop_plasma"))
        assertEquals(WindowManagerSelection.DEXTOP_BOOK, WindowManagerSelection.normalize("dextop_plasma_v2"))
    }
}
