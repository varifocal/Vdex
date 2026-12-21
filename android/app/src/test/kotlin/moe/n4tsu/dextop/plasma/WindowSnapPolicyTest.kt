package moe.n4tsu.dextop.plasma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WindowSnapPolicyTest {
    private val output = SnapBounds(0, 0, 1920, 1200)
    private val workArea = SnapBounds(0, 32, 1920, 1136)

    @Test
    fun detectSnapZoneRecognizesFourQuadrantsAndAllEdges() {
        assertEquals(TileZone.TOP_LEFT, WindowSnapPolicy.detectSnapZone(5f, 10f, output, 12f))
        assertEquals(TileZone.TOP_RIGHT, WindowSnapPolicy.detectSnapZone(1915f, 10f, output, 12f))
        assertEquals(TileZone.BOTTOM_LEFT, WindowSnapPolicy.detectSnapZone(5f, 1190f, output, 12f))
        assertEquals(TileZone.BOTTOM_RIGHT, WindowSnapPolicy.detectSnapZone(1915f, 1190f, output, 12f))
        assertEquals(TileZone.MAXIMIZE, WindowSnapPolicy.detectSnapZone(960f, 4f, output, 12f))
        assertEquals(TileZone.BOTTOM, WindowSnapPolicy.detectSnapZone(960f, 1196f, output, 12f))
        assertEquals(TileZone.LEFT, WindowSnapPolicy.detectSnapZone(4f, 600f, output, 12f))
        assertEquals(TileZone.RIGHT, WindowSnapPolicy.detectSnapZone(1916f, 600f, output, 12f))
        assertEquals(TileZone.NONE, WindowSnapPolicy.detectSnapZone(960f, 600f, output, 12f))
    }

    @Test
    fun computeTileBoundsCoversQuadrantsThirdsAndCenter() {
        val tl = WindowSnapPolicy.computeTileBounds(TileZone.TOP_LEFT, workArea)
        val br = WindowSnapPolicy.computeTileBounds(TileZone.BOTTOM_RIGHT, workArea)
        assertEquals(SnapBounds(0, 32, 960, 584), tl)
        assertEquals(SnapBounds(960, 584, 1920, 1136), br)

        val left23 = WindowSnapPolicy.computeTileBounds(TileZone.LEFT_TWO_THIRDS, workArea)
        val right13 = WindowSnapPolicy.computeTileBounds(TileZone.RIGHT_ONE_THIRD, workArea)
        assertEquals(left23.right, right13.left)
        assertEquals(workArea.left, left23.left)
        assertEquals(workArea.right, right13.right)

        val center = WindowSnapPolicy.computeTileBounds(TileZone.CENTER_LARGE, workArea)
        assertEquals(true, center.left > workArea.left && center.right < workArea.right)
    }

    @Test
    fun dualResizePairsSideBySideWindowsAndClampsMinimumWidth() {
        val left = WindowSnapPolicy.computeTileBounds(TileZone.LEFT, workArea)
        val right = WindowSnapPolicy.computeTileBounds(TileZone.RIGHT, workArea)
        val candidates = listOf(SnapCandidate(2, right, TileZone.RIGHT))

        val partner = WindowSnapPolicy.findDualResizePartner(
            primaryId = 1,
            primaryBounds = left,
            primaryZone = TileZone.LEFT,
            edge = ResizeAxisEdge.RIGHT,
            candidates = candidates,
            seamTolerancePx = 18,
        )
        assertNotNull(partner)
        assertEquals(2, partner!!.id)

        val (nextLeft, nextRight) = WindowSnapPolicy.computeDualResize(
            primaryStart = left,
            partnerStart = right,
            edge = ResizeAxisEdge.RIGHT,
            dx = 200,
            dy = 0,
            minW = 300,
            minH = 200,
        )
        assertEquals(1160, nextLeft.right)
        assertEquals(1160, nextRight.left)

        val (clampedLeft, clampedRight) = WindowSnapPolicy.computeDualResize(
            primaryStart = left,
            partnerStart = right,
            edge = ResizeAxisEdge.RIGHT,
            dx = 1500,
            dy = 0,
            minW = 300,
            minH = 200,
        )
        assertEquals(1620, clampedLeft.right)
        assertEquals(1620, clampedRight.left)
    }

    @Test
    fun dualResizeIgnoresUnpairedOrFloatingWindows() {
        val floating = SnapBounds(100, 100, 700, 600)
        val right = WindowSnapPolicy.computeTileBounds(TileZone.RIGHT, workArea)
        val partner = WindowSnapPolicy.findDualResizePartner(
            primaryId = 1,
            primaryBounds = floating,
            primaryZone = TileZone.NONE,
            edge = ResizeAxisEdge.RIGHT,
            candidates = listOf(SnapCandidate(2, right, TileZone.RIGHT)),
            seamTolerancePx = 18,
        )
        assertNull(partner)
    }
}
