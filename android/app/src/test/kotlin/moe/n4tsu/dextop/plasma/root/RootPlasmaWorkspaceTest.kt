package moe.n4tsu.dextop.plasma.root

import android.graphics.Rect
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RootPlasmaWorkspaceTest {
    @Test
    fun workAreaExcludesTopBarAndDock() {
        val work = RootWorkspaceGeometry.workArea(1920, 1200, topBarHeightPx = 48, dockHeightPx = 92, marginPx = 8)
        assertEquals(8, work.left)
        assertEquals(56, work.top)
        assertEquals(1912, work.right)
        assertEquals(1100, work.bottom)
    }

    @Test
    fun cascadeBoundsStayInsideWorkArea() {
        val work = Rect(8, 56, 1912, 1100)
        val first = RootWorkspaceGeometry.cascadeBounds(work, 0)
        val second = RootWorkspaceGeometry.cascadeBounds(work, 1)
        assertTrue(work.contains(first))
        assertTrue(work.contains(second))
        assertTrue(second.left > first.left)
        assertTrue(second.top > first.top)
    }

    @Test
    fun snapZoneHitTestAndBoundsMatchEdges() {
        val work = Rect(0, 48, 1280, 640)
        assertEquals(
            VdexNativeBridge.SNAP_LEFT,
            VdexNativeBridge.hitTestSnapZone(10, 300, work.left, work.top, work.right, work.bottom, 24),
        )
        assertEquals(
            VdexNativeBridge.SNAP_RIGHT,
            VdexNativeBridge.hitTestSnapZone(1270, 300, work.left, work.top, work.right, work.bottom, 24),
        )
        assertEquals(
            VdexNativeBridge.SNAP_MAXIMIZE,
            VdexNativeBridge.hitTestSnapZone(640, 52, work.left, work.top, work.right, work.bottom, 24),
        )
        assertEquals(
            VdexNativeBridge.SNAP_NONE,
            VdexNativeBridge.hitTestSnapZone(640, 300, work.left, work.top, work.right, work.bottom, 24),
        )

        val leftHalf = RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_LEFT, gapPx = 0)
        val rightHalf = RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_RIGHT, gapPx = 0)
        val maxRect = RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_MAXIMIZE)
        assertEquals(Rect(0, 48, 640, 640), leftHalf)
        assertEquals(Rect(640, 48, 1280, 640), rightHalf)
        assertEquals(work, maxRect)
        assertNull(RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_NONE))
    }
}
