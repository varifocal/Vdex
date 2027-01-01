package moe.n4tsu.dextop.plasma.root

import android.graphics.Rect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

@Immutable
internal data class RootPlasmaWindow(
    val taskId: Int,
    val packageName: String,
    val label: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val focused: Boolean,
    val maximized: Boolean = false,
    val minimized: Boolean = false,
)

@Immutable
internal data class RootPlasmaAppEntry(
    val packageName: String,
    val label: String,
    val runningTaskId: Int = -1,
    val focused: Boolean = false,
) {
    val searchKey: String = "${label.lowercase()} ${packageName.lowercase()}"
}

@Immutable
internal data class RootPlasmaTopBarState(
    val clockText: String = "",
    val dateText: String = "",
    val batteryPct: Int = 100,
    val charging: Boolean = false,
    val wifiConnected: Boolean = true,
    val wifiSsid: String = "",
    val bluetoothOn: Boolean = false,
    val dndActive: Boolean = false,
    val airplaneOn: Boolean = false,
    val micBlocked: Boolean = false,
    val cameraBlocked: Boolean = false,
    val notificationCount: Int = 0,
    val activeTitle: String = "Desktop",
    val openWindowCount: Int = 0,
)

@Immutable
internal data class RootQsTileState(
    val id: String,
    val label: String,
    val subtitle: String = "",
    val active: Boolean = false,
    val available: Boolean = true,
    val oemComponent: String? = null,
)

internal data class RootQsState(
    val tiles: List<RootQsTileState> = emptyList(),
    val oemTiles: List<RootQsTileState> = emptyList(),
    val brightness: Float = 0.65f,
    val mediaVolume: Float = 0.5f,
    val ringVolume: Float = 0.5f,
    val alarmVolume: Float = 0.7f,
    val mediaTitle: String? = null,
    val mediaArtist: String? = null,
    val mediaPlaying: Boolean = false,
    val screenRecording: Boolean = false,
)

@Immutable
internal data class RootNotificationItem(
    val key: String,
    val appName: String,
    val title: String,
    val text: String,
    val timeText: String,
    val clearable: Boolean = true,
    val ongoing: Boolean = false,
)

@Immutable
internal data class RootHeadsUpState(
    val key: String,
    val appName: String,
    val title: String,
    val text: String,
)

@Immutable
internal data class RootVolumeOsdState(
    val visible: Boolean = false,
    val streamLabel: String = "Media",
    val level: Float = 0.5f,
    val muted: Boolean = false,
)

internal enum class RootPlasmaPanel {
    NONE,
    LAUNCHER,
    QUICK_SETTINGS,
    NOTIFICATIONS,
    POWER_MENU,
}

@Immutable
internal data class RootPlasmaContextMenuState(
    val title: String,
    val packageName: String? = null,
    val taskId: Int = -1,
    val pinned: Boolean = false,
    val anchorX: Int = 0,
    val anchorY: Int = 0,
)

internal data class RootPlasmaShellState(
    val displayId: Int = 0,
    val displayWidth: Int = 1280,
    val displayHeight: Int = 720,
    val topBarHeightPx: Int = 48,
    val dockHeightPx: Int = 88,
    val windows: List<RootPlasmaWindow> = emptyList(),
    val dockApps: List<RootPlasmaAppEntry> = emptyList(),
    val allApps: List<RootPlasmaAppEntry> = emptyList(),
    val activePanel: RootPlasmaPanel = RootPlasmaPanel.NONE,
    val launcherQuery: String = "",
    val launcherFilterRunningOnly: Boolean = false,
    val contextMenu: RootPlasmaContextMenuState? = null,
    val topBar: RootPlasmaTopBarState = RootPlasmaTopBarState(),
    val qs: RootQsState = RootQsState(),
    val notifications: List<RootNotificationItem> = emptyList(),
    val headsUp: RootHeadsUpState? = null,
    val volumeOsd: RootVolumeOsdState = RootVolumeOsdState(),
    val darkTheme: Boolean = true,
    val dockAutoHide: Boolean = false,
) {
    val launcherOpen: Boolean get() = activePanel == RootPlasmaPanel.LAUNCHER
    val qsOpen: Boolean get() = activePanel == RootPlasmaPanel.QUICK_SETTINGS
    val notificationsOpen: Boolean get() = activePanel == RootPlasmaPanel.NOTIFICATIONS
    val powerMenuOpen: Boolean get() = activePanel == RootPlasmaPanel.POWER_MENU
    val hasAnyPopup: Boolean get() = activePanel != RootPlasmaPanel.NONE || contextMenu != null
}

/**
 * Isolated high-frequency drag/hover state. Read inside `Modifier.offset { ... }` or
 * `Modifier.graphicsLayer { ... }` so dragging or hovering never recomposes the desktop tree.
 */
@Stable
internal class RootPlasmaInteractionState {
    var draggedTaskId by mutableIntStateOf(-1)
    var dragOffsetX by mutableIntStateOf(0)
    var dragOffsetY by mutableIntStateOf(0)
    var hoveredDockIndex by mutableIntStateOf(-1)
    var activeSnapZone by mutableIntStateOf(VdexNativeBridge.SNAP_NONE)

    fun resetDrag() {
        draggedTaskId = -1
        dragOffsetX = 0
        dragOffsetY = 0
        activeSnapZone = VdexNativeBridge.SNAP_NONE
    }
}

/** Pure integer workspace geometry helpers for zero-mirroring AOSP freeform placement. */
internal object RootWorkspaceGeometry {
    const val MIN_WINDOW_WIDTH_PX = 320
    const val MIN_WINDOW_HEIGHT_PX = 240

    const val EDGE_LEFT = 1 shl 0
    const val EDGE_TOP = 1 shl 1
    const val EDGE_RIGHT = 1 shl 2
    const val EDGE_BOTTOM = 1 shl 3

    fun workArea(
        displayWidth: Int,
        displayHeight: Int,
        topBarHeightPx: Int,
        dockHeightPx: Int,
        marginPx: Int = 8,
    ): Rect {
        val left = marginPx.coerceAtLeast(0)
        val top = (topBarHeightPx + marginPx).coerceAtLeast(0)
        val right = (displayWidth - marginPx).coerceAtLeast(left + 200)
        val bottom = (displayHeight - dockHeightPx - marginPx).coerceAtLeast(top + 200)
        return Rect(left, top, right, bottom)
    }

    fun cascadeBounds(workArea: Rect, index: Int): Rect {
        val workW = workArea.width().coerceAtLeast(MIN_WINDOW_WIDTH_PX)
        val workH = workArea.height().coerceAtLeast(MIN_WINDOW_HEIGHT_PX)
        val winW = ((workW * 64) / 100).coerceIn(360.coerceAtMost(workW), workW)
        val winH = ((workH * 78) / 100).coerceIn(280.coerceAtMost(workH), workH)

        val stepX = (workW / 20).coerceIn(20, 48)
        val stepY = (workH / 16).coerceIn(18, 40)
        val slot = index.coerceAtLeast(0) % 6

        val baseLeft = workArea.left + ((workW - winW) / 4).coerceAtLeast(0)
        val baseTop = workArea.top + ((workH - winH) / 6).coerceAtLeast(0)
        val left = (baseLeft + slot * stepX).coerceIn(workArea.left, (workArea.right - winW).coerceAtLeast(workArea.left))
        val top = (baseTop + slot * stepY).coerceIn(workArea.top, (workArea.bottom - winH).coerceAtLeast(workArea.top))
        return Rect(left, top, left + winW, top + winH)
    }

    fun snapBounds(workArea: Rect, snapZone: Int, gapPx: Int = 6): Rect? {
        val midX = (workArea.left + workArea.right) / 2
        val halfGap = (gapPx / 2).coerceAtLeast(0)
        return when (snapZone) {
            VdexNativeBridge.SNAP_LEFT -> Rect(workArea.left, workArea.top, (midX - halfGap).coerceAtLeast(workArea.left + MIN_WINDOW_WIDTH_PX), workArea.bottom)
            VdexNativeBridge.SNAP_RIGHT -> Rect((midX + halfGap).coerceAtMost(workArea.right - MIN_WINDOW_WIDTH_PX), workArea.top, workArea.right, workArea.bottom)
            VdexNativeBridge.SNAP_MAXIMIZE -> Rect(workArea)
            else -> null
        }
    }

    /** Translates [startBounds] by ([dx], [dy]) while keeping the titlebar reachable inside [workArea]. */
    fun clampDragBounds(
        startBounds: Rect,
        dx: Int,
        dy: Int,
        workArea: Rect,
        minVisibleTitlePx: Int = 96,
    ): Rect {
        val w = startBounds.width().coerceAtLeast(MIN_WINDOW_WIDTH_PX)
        val h = startBounds.height().coerceAtLeast(MIN_WINDOW_HEIGHT_PX)
        val minLeft = workArea.left - (w - minVisibleTitlePx).coerceAtLeast(0)
        val maxLeft = (workArea.right - minVisibleTitlePx).coerceAtLeast(workArea.left)
        val minTop = workArea.top
        val maxTop = (workArea.bottom - 48).coerceAtLeast(workArea.top)
        val newLeft = (startBounds.left + dx).coerceIn(minLeft, maxLeft)
        val newTop = (startBounds.top + dy).coerceIn(minTop, maxTop)
        return Rect(newLeft, newTop, newLeft + w, newTop + h)
    }

    /** Applies an 8-way edge/corner resize clamped to minimum size and [workArea]. */
    fun clampResizeBounds(
        startBounds: Rect,
        edgeMask: Int,
        dx: Int,
        dy: Int,
        workArea: Rect,
    ): Rect {
        var left = startBounds.left
        var top = startBounds.top
        var right = startBounds.right
        var bottom = startBounds.bottom

        if ((edgeMask and EDGE_LEFT) != 0) {
            left = (left + dx).coerceIn(workArea.left, right - MIN_WINDOW_WIDTH_PX)
        }
        if ((edgeMask and EDGE_RIGHT) != 0) {
            right = (right + dx).coerceIn(left + MIN_WINDOW_WIDTH_PX, workArea.right)
        }
        if ((edgeMask and EDGE_TOP) != 0) {
            top = (top + dy).coerceIn(workArea.top, bottom - MIN_WINDOW_HEIGHT_PX)
        }
        if ((edgeMask and EDGE_BOTTOM) != 0) {
            bottom = (bottom + dy).coerceIn(top + MIN_WINDOW_HEIGHT_PX, workArea.bottom)
        }
        return Rect(left, top, right, bottom)
    }

    fun isEffectivelyMaximized(bounds: Rect, workArea: Rect, tolerancePx: Int = 20): Boolean {
        return kotlin.math.abs(bounds.left - workArea.left) <= tolerancePx &&
            kotlin.math.abs(bounds.top - workArea.top) <= tolerancePx &&
            kotlin.math.abs(bounds.right - workArea.right) <= tolerancePx &&
            kotlin.math.abs(bounds.bottom - workArea.bottom) <= tolerancePx
    }

    /** Clamps an existing window back inside a rotated/resized [workArea]. */
    fun clampToWorkArea(bounds: Rect, workArea: Rect): Rect {
        val w = bounds.width().coerceIn(MIN_WINDOW_WIDTH_PX.coerceAtMost(workArea.width()), workArea.width())
        val h = bounds.height().coerceIn(MIN_WINDOW_HEIGHT_PX.coerceAtMost(workArea.height()), workArea.height())
        val left = bounds.left.coerceIn(workArea.left, (workArea.right - w).coerceAtLeast(workArea.left))
        val top = bounds.top.coerceIn(workArea.top, (workArea.bottom - h).coerceAtLeast(workArea.top))
        return Rect(left, top, left + w, top + h)
    }
}
