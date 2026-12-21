package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSettingsLayoutTest {
    @Test
    fun encodesAndDecodesRoundTrip() {
        val encoded = QuickSettingsLayout.encode(QuickSettingsLayout.defaultTiles)
        assertEquals(QuickSettingsLayout.defaultTiles, QuickSettingsLayout.decode(encoded))
    }

    @Test
    fun packsMixedOneByOneAndTwoByOneTilesWithoutOverflow() {
        val tiles = listOf(
            QsTileSpec("wifi", 2),
            QsTileSpec("dnd", 1),
            QsTileSpec("bluetooth", 2),
            QsTileSpec("airplane", 1),
        )
        val rows = QuickSettingsLayout.packRows(tiles, columns = 4)
        assertEquals(2, rows.size)
        assertEquals(listOf("wifi", "dnd"), rows[0].map { it.id })
        assertEquals(listOf("bluetooth", "airplane"), rows[1].map { it.id })
        rows.forEach { row -> assertTrue(row.sumOf { it.clampedSpan } <= 4) }
    }

    @Test
    fun toggleSizeAddRemoveAndMoveWorkCleanly() {
        val base = listOf(QsTileSpec("wifi", 2), QsTileSpec("dnd", 1))
        val shrunk = QuickSettingsLayout.toggleSize(base, "wifi")
        assertEquals(1, shrunk.first().span)
        val grown = QuickSettingsLayout.toggleSize(shrunk, "dnd")
        assertEquals(2, grown.last().span)
        val moved = QuickSettingsLayout.moveTile(grown, "dnd", -1)
        assertEquals(listOf("dnd", "wifi"), moved.map { it.id })
        val added = QuickSettingsLayout.addTile(moved, "night_light", span = 1)
        assertEquals(3, added.size)
        val removed = QuickSettingsLayout.removeTile(added, "wifi")
        assertEquals(listOf("dnd", "night_light"), removed.map { it.id })
    }

    @Test
    fun resolvesStockAndOemTokensWithHardwareFiltering() {
        assertEquals(QsTileSpec("wifi", 2), QuickSettingsLayout.resolveStockToken("Wifi"))
        assertEquals(QsTileSpec("night_light", 2), QuickSettingsLayout.resolveStockToken("BlueLightFilter"))
        assertEquals(null, QuickSettingsLayout.resolveStockToken("Flashlight", hasTorch = false))
        assertEquals(null, QuickSettingsLayout.resolveStockToken("MobileData", hasTelephony = false))
        assertEquals(
            QsTileSpec("oem:com.sec.android.app.dolby/.DolbyTile", 1),
            QuickSettingsLayout.resolveStockToken("custom(com.sec.android.app.dolby/.DolbyTile)"),
        )
        val withOem = QuickSettingsLayout.addTile(listOf(QsTileSpec("wifi", 2)), "oem:com.example/.CustomTile")
        assertEquals(2, withOem.size)
        assertEquals("oem:com.example/.CustomTile", withOem.last().id)
    }
}
