package moe.n4tsu.dextop.plasma.root

import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RootWindowManagerTest {

    @Test
    fun dragAndResizeStayClampedToWorkAreaAndMinSize() {
        val work = Rect(8, 42, 1272, 634)
        val start = Rect(200, 100, 700, 480)

        // Dragging above top bar clamps top to work.top
        val draggedUp = RootWorkspaceGeometry.clampDragBounds(start, 0, -300, work)
        assertEquals(work.top, draggedUp.top)
        assertEquals(500, draggedUp.width())
        assertEquals(380, draggedUp.height())

        // Resizing bottom-right corner too small respects minimum size
        val shrunk = RootWorkspaceGeometry.clampResizeBounds(
            start,
            RootWorkspaceGeometry.EDGE_RIGHT or RootWorkspaceGeometry.EDGE_BOTTOM,
            dx = -450,
            dy = -350,
            workArea = work,
        )
        assertEquals(RootWorkspaceGeometry.MIN_WINDOW_WIDTH_PX, shrunk.width())
        assertEquals(RootWorkspaceGeometry.MIN_WINDOW_HEIGHT_PX, shrunk.height())

        // Resizing past workArea right/bottom clamps to workArea
        val expanded = RootWorkspaceGeometry.clampResizeBounds(
            start,
            RootWorkspaceGeometry.EDGE_RIGHT or RootWorkspaceGeometry.EDGE_BOTTOM,
            dx = 2000,
            dy = 2000,
            workArea = work,
        )
        assertEquals(work.right, expanded.right)
        assertEquals(work.bottom, expanded.bottom)
    }

    @Test
    fun rotationClampPullsOffscreenWindowBackInsideNewWorkArea() {
        val portraitWork = Rect(8, 42, 712, 1190)
        val landscapeBounds = Rect(900, 100, 1500, 600)
        val clamped = RootWorkspaceGeometry.clampToWorkArea(landscapeBounds, portraitWork)
        assertTrue(portraitWork.contains(clamped))
        assertEquals(600, clamped.width())
    }

    @Test
    fun controllerTracksMinimizeRestoreMaximizeAndBatchTiling() {
        val commands = mutableListOf<List<String>>()
        val ctrl = RootWindowController(
            context = ApplicationProvider.getApplicationContext(),
            displayId = 0,
            privilegedCommand = { args ->
                commands.add(args.toList())
                ""
            },
        )
        val work = Rect(8, 42, 1272, 634)
        val orig = Rect(120, 80, 680, 480)

        // Maximize saves restore bounds and resizes to workArea
        assertTrue(ctrl.toggleMaximize(42, orig, work))
        assertEquals(orig, ctrl.savedRestoreBounds(42))
        assertTrue(commands.any { it.take(3) == listOf("am", "task", "resize") && it[3] == "42" })

        // Toggle maximize again restores original bounds
        commands.clear()
        assertTrue(ctrl.toggleMaximize(42, work, work))
        val restoreCmd = commands.first { it.take(3) == listOf("am", "task", "resize") }
        assertEquals(listOf("am", "task", "resize", "42", "120", "80", "680", "480"), restoreCmd)

        // Minimize marks task minimized and remembers bounds; focus un-minimizes
        ctrl.minimizeTask(42, orig)
        assertTrue(ctrl.isMinimized(42))
        ctrl.focusTask(42)
        assertFalse(ctrl.isMinimized(42))

        // Side-by-side tiling resizes both tasks cleanly
        commands.clear()
        assertTrue(ctrl.tileSideBySide(10, 11, work))
        assertTrue(commands.any { it.take(4) == listOf("am", "task", "resize", "10") })
        assertTrue(commands.any { it.take(4) == listOf("am", "task", "resize", "11") })

        // Close dispatches `am task remove <taskId>` first (falling back to `am stack remove`)
        commands.clear()
        assertTrue(ctrl.closeTask(10))
        assertTrue(
            commands.any { it == listOf("am", "task", "remove", "10") || it == listOf("am", "stack", "remove", "10") },
        )
    }

    @Test
    fun stackListParserFiltersByTargetDisplayId() {
        val ctrl = RootWindowController(ApplicationProvider.getApplicationContext(), displayId = 25)
        val sample = """
            RootTask id=100 bounds=[0,0][1920,1200] displayId=0 userId=0
              taskId=100: com.example.phone/.Main bounds=[0,0][1920,1200] userId=0 visible=true
            RootTask id=201 bounds=[20,50][620,600] displayId=25 userId=0
              taskId=201: com.example.left/.App bounds=[20,50][620,600] userId=0 visible=true
            RootTask id=202 bounds=[640,50][1260,600] displayId=25 userId=0
              taskId=202: com.example.right/.App bounds=[640,50][1260,600] userId=0 visible=true
        """.trimIndent()
        val parsed = ctrl.parseStackListOutput(sample, 25)
        assertEquals(2, parsed.size)
        assertEquals(201, parsed[0].taskId)
        assertEquals("com.example.left", parsed[0].packageName)
        assertEquals(Rect(20, 50, 620, 600), parsed[0].bounds)
        assertTrue(parsed[0].focused)
        assertEquals(202, parsed[1].taskId)
        assertFalse(parsed[1].focused)
    }
}
