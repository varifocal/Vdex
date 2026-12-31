package moe.n4tsu.dextop.plasma.root

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import moe.n4tsu.dextop.plasma.DesktopShell
import moe.n4tsu.dextop.plasma.OverlayLayer
import moe.n4tsu.dextop.plasma.SystemUiCuller
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Ground-up Root Plasma desktop environment with zero display mirroring.
 *
 * Runs directly on the target hardware display (no outer VirtualDisplay, no SurfaceView
 * or TextureView mirror). Uses `ITaskStackListener` + `WindowContainerTransaction` via
 * [RootWindowController] for event-driven DeX-class freeform window management, floating
 * Plasma titlebars pinned to live window bounds, snap previews, and multi-display resilience.
 */
internal class RootPlasmaShell(
    private val service: Context,
    override val displayId: Int,
    displayWidth: Int,
    displayHeight: Int,
    private val densityDpi: Int,
    private val host: DesktopShell.Host,
    private val applicationOverlay: Boolean = false,
) : DesktopShell {

    companion object {
        private const val TAG = "VdexRootPlasma"
        private const val TASK_RECONCILE_LISTENER_MS = 6_000L
        private const val TASK_RECONCILE_FALLBACK_MS = 2_000L
        private const val TASK_SYNC_DEBOUNCE_MS = 60L
        private const val CLOCK_POLL_MS = 15_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val wmExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootPlasmaWM").apply { isDaemon = true }
    }
    private val displayManager: DisplayManager = service.getSystemService(DisplayManager::class.java)
    private val displayContext: Context = service.createDisplayContext(
        displayManager.getDisplay(displayId) ?: error("Display $displayId is unavailable"),
    )
    private val layer = OverlayLayer(
        displayContext,
        TAG,
        if (applicationOverlay) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        },
    )
    private val windowController = RootWindowController(
        context = service,
        displayId = displayId,
        privilegedService = host::privilegedService,
        privilegedCommand = { args -> host.privilegedCommand(*args) },
    )
    private val lifecycleOwner = OverlayComposeLifecycleOwner()

    private var width = displayWidth
    private var height = displayHeight
    private var running = false
    private val titlebarHeightPx = layer.dp(32)

    private var state by mutableStateOf(
        RootPlasmaShellState(
            displayId = displayId,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            topBarHeightPx = layer.dp(34),
            dockHeightPx = layer.dp(78),
        )
    )
    private val interaction = RootPlasmaInteractionState()

    private var topBarView: ComposeView? = null
    private var dockView: ComposeView? = null
    private var popupView: ComposeView? = null
    private var snapPreviewView: ComposeView? = null
    private val titlebarViews = HashMap<Int, ComposeView>()
    private val titlebarStates = HashMap<Int, androidx.compose.runtime.MutableState<RootPlasmaWindow>>()

    // Active drag tracking (primitive fields, zero per-move allocations).
    private var dragTaskId = -1
    private var dragStartBounds = Rect()
    private var dragAccumDx = 0
    private var dragAccumDy = 0
    private var lastResizeDispatchMs = 0L

    private val debouncedTaskSync = Runnable {
        if (running) syncTasksAsync()
    }

    private val taskReconcileRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            syncTasksAsync()
            val interval = if (windowController.hasLiveTaskStackListener) {
                TASK_RECONCILE_LISTENER_MS
            } else {
                TASK_RECONCILE_FALLBACK_MS
            }
            handler.postDelayed(this, interval)
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            refreshTopBarSystemState()
            handler.postDelayed(this, CLOCK_POLL_MS)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit

        override fun onDisplayRemoved(id: Int) {
            if (running && id == displayId) {
                host.log("RootPlasmaShell target display=$displayId removed; stopping session")
                host.stopSession()
            }
        }

        override fun onDisplayChanged(id: Int) {
            if (!running || id != displayId) return
            val disp = displayManager.getDisplay(displayId) ?: return
            val size = Point()
            @Suppress("DEPRECATION")
            disp.getRealSize(size)
            if (size.x > 0 && size.y > 0 && (size.x != width || size.y != height)) {
                onDisplayResized(size.x, size.y)
            }
        }
    }

    override fun start() {
        if (running) return
        running = true
        lifecycleOwner.start()
        VdexNativeBridge.tuneRenderThread()
        VdexNativeBridge.resetFrameStats()

        displayManager.registerDisplayListener(displayListener, handler)
        launchBackdropActivity()

        topBarView = buildOverlayComposeView {
            RootPlasmaTopBar(
                state = state.topBar,
                onToggleLauncher = { toggleLauncher() },
                onToggleQs = { toggleQs() },
            )
        }.also { view ->
            layer.show(
                view,
                Rect(0, 0, width, state.topBarHeightPx),
                focusable = false,
                title = "VdexRootTopBar",
            )
            SystemUiCuller.applyImmersiveChrome(view)
        }

        dockView = buildOverlayComposeView {
            RootPlasmaDock(
                items = state.dockApps,
                launcherOpen = state.launcherOpen,
                interaction = interaction,
                onToggleLauncher = { toggleLauncher() },
                onAppClick = { entry -> handleDockClick(entry) },
                onAppContextMenu = { entry -> openDockContextMenu(entry) },
                onAppMiddleClick = { entry -> handleDockMiddleClick(entry) },
            )
        }.also { view ->
            val dockTop = (height - state.dockHeightPx).coerceAtLeast(state.topBarHeightPx)
            layer.show(
                view,
                Rect(0, dockTop, width, height),
                focusable = false,
                title = "VdexRootDock",
            )
            SystemUiCuller.applyImmersiveChrome(view)
        }

        wmExecutor.execute {
            val registered = windowController.registerTaskListener {
                handler.removeCallbacks(debouncedTaskSync)
                handler.postDelayed(debouncedTaskSync, TASK_SYNC_DEBOUNCE_MS)
            }
            host.log("RootPlasmaShell ITaskStackListener registered=$registered")
        }

        refreshTopBarSystemState()
        loadAppsAsync()
        handler.post(taskReconcileRunnable)
        handler.post(clockRunnable)
        host.log("RootPlasmaShell active display=$displayId ${width}x$height/$densityDpi (zero-mirror)")
    }

    override fun stop(restoreWindows: Boolean) {
        if (!running) return
        running = false
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        handler.removeCallbacksAndMessages(null)
        hideSnapPreview()
        clearTitlebarOverlays()
        dismissPopups()
        layer.clear()
        topBarView = null
        dockView = null
        popupView = null
        snapPreviewView = null
        lifecycleOwner.destroy()
        RootPlasmaActivity.activeInstance?.finish()
        wmExecutor.execute { windowController.unregisterTaskListener() }
        wmExecutor.shutdownNow()
        val stats = VdexNativeBridge.snapshotFrameStats(16.67f)
        if (stats.sampleCount > 0) {
            host.log(
                "RootPlasmaShell stopped frames=${stats.sampleCount} p50=${"%.2f".format(stats.p50Ms)}ms " +
                    "p95=${"%.2f".format(stats.p95Ms)}ms jank=${stats.jankCount}",
            )
        }
    }

    override fun showHome(): Boolean {
        launchBackdropActivity()
        dismissPopups()
        return true
    }

    override fun handleKey(event: KeyEvent): Boolean {
        val overlayOpen = state.launcherOpen || state.qsOpen || state.contextMenu != null
        return when (PlasmaKeyboardShortcuts.resolve(event, overlayOpen)) {
            PlasmaKeyboardShortcuts.Action.NONE -> false
            PlasmaKeyboardShortcuts.Action.TOGGLE_LAUNCHER -> { toggleLauncher(); true }
            PlasmaKeyboardShortcuts.Action.SHOW_DESKTOP -> { showHome(); true }
            PlasmaKeyboardShortcuts.Action.DISMISS_OVERLAYS -> { dismissPopups(); true }
            PlasmaKeyboardShortcuts.Action.CYCLE_WINDOW_NEXT -> { cycleFocusedWindow(forward = true); true }
            PlasmaKeyboardShortcuts.Action.CYCLE_WINDOW_PREV -> { cycleFocusedWindow(forward = false); true }
            PlasmaKeyboardShortcuts.Action.SNAP_LEFT -> { snapFocusedWindow(VdexNativeBridge.SNAP_LEFT); true }
            PlasmaKeyboardShortcuts.Action.SNAP_RIGHT -> { snapFocusedWindow(VdexNativeBridge.SNAP_RIGHT); true }
            PlasmaKeyboardShortcuts.Action.MAXIMIZE_FOCUSED -> { toggleMaximizeFocusedWindow(); true }
            PlasmaKeyboardShortcuts.Action.MINIMIZE_FOCUSED -> { minimizeFocusedWindow(); true }
            PlasmaKeyboardShortcuts.Action.CLOSE_FOCUSED -> { closeFocusedWindow(); true }
        }
    }

    override fun onWindowsChanged() {
        if (!running) return
        handler.removeCallbacks(debouncedTaskSync)
        handler.postDelayed(debouncedTaskSync, TASK_SYNC_DEBOUNCE_MS)
    }

    override fun onDisplayResized(newWidth: Int, newHeight: Int) {
        if (newWidth <= 0 || newHeight <= 0 || (newWidth == width && newHeight == height)) return
        width = newWidth
        height = newHeight
        state = state.copy(displayWidth = width, displayHeight = height)
        topBarView?.let { layer.show(it, Rect(0, 0, width, state.topBarHeightPx), focusable = false, title = "VdexRootTopBar") }
        dockView?.let {
            val dockTop = (height - state.dockHeightPx).coerceAtLeast(state.topBarHeightPx)
            layer.show(it, Rect(0, dockTop, width, height), focusable = false, title = "VdexRootDock")
        }
        popupView?.let { layer.show(it, Rect(0, 0, width, height), focusable = true, watchOutside = true, title = "VdexRootPopup") }
        val newWork = currentWorkArea()
        val currentWins = state.windows
        wmExecutor.execute {
            windowController.clampAllToWorkArea(currentWins, newWork)
            syncTasksBlocking()
        }
    }

    override fun reloadSettings() {
        refreshTopBarSystemState()
    }

    private fun currentWorkArea(): Rect =
        RootWorkspaceGeometry.workArea(width, height, state.topBarHeightPx, state.dockHeightPx)

    private fun launchBackdropActivity() {
        val intent = Intent(service, RootPlasmaActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(RootPlasmaActivity.EXTRA_BACKDROP_ONLY, true)
            putExtra(RootPlasmaActivity.EXTRA_TARGET_DISPLAY_ID, displayId)
        }
        runCatching {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            runCatching {
                ActivityOptions::class.java
                    .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                    .invoke(opts, RootWindowController.WINDOWING_MODE_FULLSCREEN)
            }
            service.startActivity(intent, opts.toBundle())
        }.onFailure {
            Log.w(TAG, "failed launching RootPlasmaActivity backdrop: ${it.message}")
        }
    }

    private fun syncTitlebarOverlays(windows: List<RootPlasmaWindow>) {
        val visibleById = HashMap<Int, RootPlasmaWindow>(windows.size)
        for (w in windows) {
            if (!w.minimized && (w.right - w.left) >= 160 && (w.bottom - w.top) >= 120) {
                visibleById[w.taskId] = w
            }
        }

        // Remove overlays for closed or minimized windows.
        val staleIds = titlebarViews.keys.filter { !visibleById.containsKey(it) }
        for (id in staleIds) {
            titlebarViews.remove(id)?.let { layer.hide(it) }
            titlebarStates.remove(id)
        }

        for ((taskId, win) in visibleById) {
            val barRect = Rect(
                win.left.coerceIn(0, (width - 160).coerceAtLeast(0)),
                win.top.coerceIn(state.topBarHeightPx, (height - state.dockHeightPx - titlebarHeightPx).coerceAtLeast(state.topBarHeightPx)),
                win.right.coerceIn(160, width),
                (win.top + titlebarHeightPx).coerceIn(state.topBarHeightPx + titlebarHeightPx, height),
            )
            val existingState = titlebarStates[taskId]
            val existingView = titlebarViews[taskId]
            if (existingState != null && existingView != null) {
                if (existingState.value != win) {
                    existingState.value = win
                }
                if (dragTaskId != taskId) {
                    layer.show(existingView, barRect, focusable = false, title = "VdexRootTitle_$taskId")
                }
            } else {
                val winState = mutableStateOf(win)
                titlebarStates[taskId] = winState
                val view = buildOverlayComposeView {
                    val current = winState.value
                    RootWindowTitlebar(
                        window = current,
                        onFocus = {
                            wmExecutor.execute {
                                windowController.focusTask(current.taskId)
                                syncTasksBlocking()
                            }
                        },
                        onDragStart = { beginWindowDrag(current) },
                        onDragDelta = { dx, dy -> stepWindowDrag(dx, dy) },
                        onDragEnd = { finishWindowDrag() },
                        onContextMenu = {
                            openWindowContextMenu(current)
                        },
                        onMinimize = {
                            wmExecutor.execute {
                                val ok = windowController.minimizeTask(
                                    current.taskId,
                                    Rect(current.left, current.top, current.right, current.bottom),
                                )
                                if (!ok) {
                                    handler.post { launchBackdropActivity() }
                                }
                                syncTasksBlocking()
                            }
                        },
                        onToggleMaximize = {
                            val work = currentWorkArea()
                            wmExecutor.execute {
                                windowController.toggleMaximize(
                                    current.taskId,
                                    Rect(current.left, current.top, current.right, current.bottom),
                                    work,
                                )
                                syncTasksBlocking()
                            }
                        },
                        onClose = {
                            wmExecutor.execute {
                                windowController.closeTask(current.taskId)
                                syncTasksBlocking()
                            }
                        },
                    )
                }
                titlebarViews[taskId] = view
                layer.show(view, barRect, focusable = false, title = "VdexRootTitle_$taskId")
                SystemUiCuller.applyImmersiveChrome(view)
            }
        }
    }

    private fun clearTitlebarOverlays() {
        titlebarViews.values.forEach { layer.hide(it) }
        titlebarViews.clear()
        titlebarStates.clear()
    }

    private fun beginWindowDrag(win: RootPlasmaWindow) {
        dragTaskId = win.taskId
        dragStartBounds.set(win.left, win.top, win.right, win.bottom)
        dragAccumDx = 0
        dragAccumDy = 0
        interaction.draggedTaskId = win.taskId
        interaction.activeSnapZone = VdexNativeBridge.SNAP_NONE
    }

    private fun stepWindowDrag(dx: Int, dy: Int) {
        val tid = dragTaskId
        if (tid < 0) return
        dragAccumDx += dx
        dragAccumDy += dy
        val work = currentWorkArea()
        val moved = RootWorkspaceGeometry.clampDragBounds(dragStartBounds, dragAccumDx, dragAccumDy, work)
        val ptrX = (moved.left + moved.right) / 2
        val ptrY = moved.top
        val zone = VdexNativeBridge.hitTestSnapZone(ptrX, ptrY, work.left, work.top, work.right, work.bottom, layer.dp(24))
        if (zone != interaction.activeSnapZone) {
            interaction.activeSnapZone = zone
            updateSnapPreview(zone, work)
        }

        titlebarViews[tid]?.let { view ->
            layer.show(
                view,
                Rect(moved.left, moved.top, moved.right, moved.top + titlebarHeightPx),
                focusable = false,
                title = "VdexRootTitle_$tid",
            )
        }

        // Throttle live WM resize transactions (~30Hz during active drag) to avoid flooding Binder.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastResizeDispatchMs >= 32L) {
            lastResizeDispatchMs = now
            val snapshotRect = Rect(moved)
            wmExecutor.execute { windowController.resizeTask(tid, snapshotRect) }
        }
    }

    private fun finishWindowDrag() {
        val tid = dragTaskId
        if (tid < 0) return
        val work = currentWorkArea()
        val zone = interaction.activeSnapZone
        val startCopy = Rect(dragStartBounds)
        val moved = RootWorkspaceGeometry.clampDragBounds(startCopy, dragAccumDx, dragAccumDy, work)

        dragTaskId = -1
        dragAccumDx = 0
        dragAccumDy = 0
        interaction.resetDrag()
        hideSnapPreview()

        wmExecutor.execute {
            if (zone != VdexNativeBridge.SNAP_NONE) {
                windowController.snapTask(tid, startCopy, work, zone)
            } else {
                windowController.resizeTask(tid, moved)
                windowController.focusTask(tid)
            }
            syncTasksBlocking()
        }
    }

    private fun updateSnapPreview(snapZone: Int, workArea: Rect) {
        val previewRect = RootWorkspaceGeometry.snapBounds(workArea, snapZone)
        if (previewRect == null) {
            hideSnapPreview()
            return
        }
        val view = snapPreviewView ?: buildOverlayComposeView { RootSnapPreviewBox() }.also {
            snapPreviewView = it
        }
        layer.show(view, previewRect, touchable = false, focusable = false, title = "VdexRootSnapPreview")
    }

    private fun hideSnapPreview() {
        snapPreviewView?.let { layer.hide(it) }
    }

    private fun toggleLauncher() {
        val open = !state.launcherOpen
        state = state.copy(launcherOpen = open, qsOpen = false, contextMenu = null)
        syncPopupOverlay()
    }

    private fun toggleQs() {
        val open = !state.qsOpen
        state = state.copy(qsOpen = open, launcherOpen = false, contextMenu = null)
        syncPopupOverlay()
    }

    private fun openDockContextMenu(entry: RootPlasmaAppEntry) {
        state = state.copy(
            launcherOpen = false,
            qsOpen = false,
            contextMenu = RootPlasmaContextMenuState(
                title = entry.label,
                packageName = entry.packageName,
                taskId = entry.runningTaskId,
            ),
        )
        syncPopupOverlay()
    }

    private fun openWindowContextMenu(win: RootPlasmaWindow) {
        state = state.copy(
            launcherOpen = false,
            qsOpen = false,
            contextMenu = RootPlasmaContextMenuState(
                title = win.label,
                packageName = win.packageName,
                taskId = win.taskId,
            ),
        )
        syncPopupOverlay()
    }

    private fun handleDockMiddleClick(entry: RootPlasmaAppEntry) {
        if (entry.runningTaskId >= 0) {
            wmExecutor.execute {
                windowController.closeTask(entry.runningTaskId)
                syncTasksBlocking()
            }
        } else {
            handleDockClick(entry)
        }
    }

    private fun handleContextMenuAction(action: String) {
        val menu = state.contextMenu ?: return
        dismissPopups()
        val work = currentWorkArea()
        val curWin = state.windows.firstOrNull { it.taskId == menu.taskId }
        val curBounds = curWin?.let { Rect(it.left, it.top, it.right, it.bottom) } ?: Rect()
        wmExecutor.execute {
            when (action) {
                "open" -> {
                    if (menu.taskId >= 0) {
                        windowController.focusTask(menu.taskId)
                    } else if (menu.packageName != null) {
                        windowController.launchApp(menu.packageName, work, state.windows.size)
                    }
                }
                "snap_left" -> windowController.snapTask(menu.taskId, curBounds, work, VdexNativeBridge.SNAP_LEFT)
                "snap_right" -> windowController.snapTask(menu.taskId, curBounds, work, VdexNativeBridge.SNAP_RIGHT)
                "close" -> windowController.closeTask(menu.taskId)
            }
            syncTasksBlocking()
        }
    }

    private fun cycleFocusedWindow(forward: Boolean) {
        val list = state.windows
        if (list.isEmpty()) return
        val curIdx = list.indexOfFirst { it.focused }.coerceAtLeast(0)
        val nextIdx = if (forward) (curIdx + 1) % list.size else (curIdx - 1 + list.size) % list.size
        val targetId = list[nextIdx].taskId
        wmExecutor.execute {
            windowController.focusTask(targetId)
            syncTasksBlocking()
        }
    }

    private fun snapFocusedWindow(snapZone: Int) {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val work = currentWorkArea()
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        wmExecutor.execute {
            windowController.snapTask(focused.taskId, curBounds, work, snapZone)
            syncTasksBlocking()
        }
    }

    private fun toggleMaximizeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val work = currentWorkArea()
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        wmExecutor.execute {
            windowController.toggleMaximize(focused.taskId, curBounds, work)
            syncTasksBlocking()
        }
    }

    private fun minimizeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        wmExecutor.execute {
            val ok = windowController.minimizeTask(focused.taskId, curBounds)
            if (!ok) handler.post { launchBackdropActivity() }
            syncTasksBlocking()
        }
    }

    private fun closeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        wmExecutor.execute {
            windowController.closeTask(focused.taskId)
            syncTasksBlocking()
        }
    }

    private fun dismissPopups() {
        if (state.launcherOpen || state.qsOpen || state.contextMenu != null) {
            state = state.copy(launcherOpen = false, qsOpen = false, contextMenu = null)
        }
        syncPopupOverlay()
    }

    private fun syncPopupOverlay() {
        val needPopup = state.launcherOpen || state.qsOpen || state.contextMenu != null
        if (!needPopup) {
            popupView?.let { layer.hide(it) }
            popupView = null
            return
        }
        if (popupView != null) return
        popupView = buildOverlayComposeView {
            val menu = state.contextMenu
            if (menu != null) {
                RootPlasmaContextMenuSheet(
                    menu = menu,
                    onDismiss = { dismissPopups() },
                    onOpenOrFocus = { handleContextMenuAction("open") },
                    onSnapLeft = { handleContextMenuAction("snap_left") },
                    onSnapRight = { handleContextMenuAction("snap_right") },
                    onCloseTask = { handleContextMenuAction("close") },
                    onOpenLauncher = { toggleLauncher() },
                    onExitSession = {
                        dismissPopups()
                        host.stopSession()
                    },
                )
            } else if (state.launcherOpen) {
                RootPlasmaLauncherSheet(
                    apps = state.allApps,
                    onLaunch = { entry ->
                        dismissPopups()
                        handleDockClick(entry)
                    },
                    onDismiss = { dismissPopups() },
                )
            } else if (state.qsOpen) {
                RootPlasmaQsSheet(
                    topBar = state.topBar,
                    onDismiss = { dismissPopups() },
                    onExitSession = {
                        dismissPopups()
                        host.stopSession()
                    },
                )
            }
        }.also { view ->
            layer.show(
                view,
                Rect(0, 0, width, height),
                focusable = true,
                watchOutside = true,
                title = "VdexRootPopup",
            )
            SystemUiCuller.applyImmersiveChrome(view)
        }
    }

    private fun handleDockClick(entry: RootPlasmaAppEntry) {
        val work = currentWorkArea()
        val cascadeIdx = state.windows.size
        wmExecutor.execute {
            if (entry.runningTaskId >= 0) {
                windowController.focusTask(entry.runningTaskId)
            } else {
                windowController.launchApp(entry.packageName, work, cascadeIdx)
            }
            syncTasksBlocking()
        }
    }

    private fun loadAppsAsync() {
        wmExecutor.execute {
            val apps = windowController.loadLaunchableApps()
            handler.post {
                if (!running) return@post
                val mergedDock = mergeDockApps(apps.take(6), state.windows)
                state = state.copy(allApps = apps, dockApps = mergedDock)
            }
        }
    }

    private fun syncTasksAsync() {
        wmExecutor.execute { syncTasksBlocking() }
    }

    private fun syncTasksBlocking() {
        val work = currentWorkArea()
        val tasks = runCatching { windowController.queryTasks(service.packageName, work) }.getOrDefault(emptyList())
        handler.post {
            if (!running) return@post
            val activeTitle = tasks.firstOrNull { it.focused }?.label
                ?: tasks.firstOrNull { !it.minimized }?.label
                ?: "Desktop"
            val baseDock = if (state.allApps.isNotEmpty()) state.allApps.take(6) else state.dockApps
            val mergedDock = mergeDockApps(baseDock, tasks)
            if (state.windows != tasks || state.dockApps != mergedDock ||
                state.topBar.activeTitle != activeTitle || state.topBar.openWindowCount != tasks.size
            ) {
                state = state.copy(
                    windows = tasks,
                    dockApps = mergedDock,
                    topBar = state.topBar.copy(
                        activeTitle = activeTitle,
                        openWindowCount = tasks.size,
                    ),
                )
            }
            syncTitlebarOverlays(tasks)
        }
    }

    private fun mergeDockApps(
        pinned: List<RootPlasmaAppEntry>,
        windows: List<RootPlasmaWindow>,
    ): List<RootPlasmaAppEntry> {
        val byPkg = HashMap<String, RootPlasmaWindow>(windows.size)
        for (w in windows) {
            if (!byPkg.containsKey(w.packageName) || w.focused) {
                byPkg[w.packageName] = w
            }
        }
        val out = ArrayList<RootPlasmaAppEntry>(pinned.size + windows.size)
        val seen = HashSet<String>(pinned.size + windows.size)
        for (p in pinned) {
            if (!seen.add(p.packageName)) continue
            val runningWin = byPkg[p.packageName]
            out.add(
                p.copy(
                    runningTaskId = runningWin?.taskId ?: -1,
                    focused = runningWin?.focused ?: false,
                )
            )
        }
        for (w in windows) {
            if (!seen.add(w.packageName)) continue
            out.add(
                RootPlasmaAppEntry(
                    packageName = w.packageName,
                    label = w.label,
                    runningTaskId = w.taskId,
                    focused = w.focused,
                )
            )
        }
        return out
    }

    private fun refreshTopBarSystemState() {
        val now = Date()
        val clock = DateFormat.getTimeFormat(service).format(now)
        val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
        val batteryIntent = runCatching {
            service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cur = state.topBar
        if (cur.clockText != clock || cur.dateText != date || cur.batteryPct != pct || cur.charging != charging) {
            state = state.copy(
                topBar = cur.copy(
                    clockText = clock,
                    dateText = date,
                    batteryPct = pct,
                    charging = charging,
                )
            )
        }
    }

    private fun buildOverlayComposeView(content: @androidx.compose.runtime.Composable () -> Unit): ComposeView {
        return ComposeView(displayContext).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setContent(content)
        }
    }

    private class OverlayComposeLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val viewModelStore = ViewModelStore()
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

        fun start() {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
            viewModelStore.clear()
        }
    }
}
