package moe.n4tsu.dextop.plasma.root

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import moe.n4tsu.dextop.plasma.DextopNotification
import moe.n4tsu.dextop.plasma.NotificationCenter
import moe.n4tsu.dextop.plasma.OverlayLayer
import moe.n4tsu.dextop.plasma.AospEasings
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.SystemUiCuller
import moe.n4tsu.dextop.plasma.VdexAssetCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ground-up Root Plasma desktop environment with zero display mirroring.
 *
 * Runs directly on the target hardware display (no outer VirtualDisplay, no SurfaceView
 * or TextureView mirror). Drives native AOSP freeform tasks via [RootWindowController],
 * wires all root system controls & notifications via [RootSystemSurfaceBridge], and
 * renders Material 3 Expressive Top Bar, Dock, floating window titlebars, Launcher,
 * Quick Settings, Notification Center, Power Menu, Heads-Up pills, and Volume OSD.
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
        private const val TASK_RECONCILE_FALLBACK_MS = 3_000L
        private const val TASK_SYNC_DEBOUNCE_MS = 250L
        private const val DRAG_RESIZE_INTERVAL_MS = 90L
        private const val CLOCK_POLL_MS = 15_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val wmExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootPlasmaWM").apply { isDaemon = true }
    }
    private val sysExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootPlasmaSys").apply { isDaemon = true }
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
    private val systemBridge = RootSystemSurfaceBridge(
        context = service,
        privilegedCommand = { args -> host.privilegedCommand(*args) },
    )
    private val lifecycleOwner = OverlayComposeLifecycleOwner()

    private var width = displayWidth
    private var height = displayHeight
    private var running = false
    private var screenAwake = true
    private var screenReceiverRegistered = false
    private val titlebarHeightPx = layer.dp(32)
    private val pinnedPackages = LinkedHashSet<String>()
    private val dateFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
    private val timeFormat: java.text.DateFormat by lazy(LazyThreadSafetyMode.PUBLICATION) {
        DateFormat.getTimeFormat(service.applicationContext)
    }

    private var state by mutableStateOf(
        RootPlasmaShellState(
            displayId = displayId,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            topBarHeightPx = layer.dp(36),
            dockHeightPx = layer.dp(78),
        )
    )
    private val interaction = RootPlasmaInteractionState()

    private var topBarView: ComposeView? = null
    private var dockView: ComposeView? = null
    private var popupView: ComposeView? = null
    private var hudView: ComposeView? = null
    private var snapPreviewView: ComposeView? = null
    private val titlebarViews = HashMap<Int, ComposeView>()
    private val titlebarStates = HashMap<Int, androidx.compose.runtime.MutableState<RootPlasmaWindow>>()

    // Active drag tracking (primitive fields, zero per-move allocations).
    private var dragTaskId = -1
    private var dragStartBounds = Rect()
    private val dragTitlebarRect = Rect()
    private val lastHudBounds = Rect(0, 0, 1, 1)
    private var dragAccumDx = 0
    private var dragAccumDy = 0
    private var lastResizeDispatchMs = 0L
    private val taskSyncInFlight = AtomicBoolean(false)

    private fun runWm(block: () -> Unit) {
        if (!running || wmExecutor.isShutdown) return
        try {
            wmExecutor.execute(block)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Shell stopped concurrently.
        }
    }

    private fun runSys(block: () -> Unit) {
        if (!running || sysExecutor.isShutdown) return
        try {
            sysExecutor.execute(block)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Shell stopped concurrently.
        }
    }

    private fun hideAndDispose(view: ComposeView) {
        layer.hide(view)
        runCatching { view.disposeComposition() }
    }

    private val debouncedTaskSync = Runnable { if (running) syncTasksAsync() }
    private val hideVolumeOsd = Runnable {
        if (state.volumeOsd.visible) {
            state = state.copy(volumeOsd = state.volumeOsd.copy(visible = false))
            syncHudOverlay()
        }
    }
    private val hideHeadsUp = Runnable {
        if (state.headsUp != null) {
            state = state.copy(headsUp = null)
            syncHudOverlay()
        }
    }
    private val collapsePopupOverlay = Runnable {
        if (!state.hasAnyPopup) {
            popupView?.let { v ->
                v.visibility = android.view.View.GONE
                layer.show(v, Rect(0, 0, 1, 1), touchable = false, focusable = false, title = "VdexRootPopup")
            }
        }
    }
    private val collapseHudOverlay = Runnable {
        if (state.headsUp == null && !state.volumeOsd.visible) {
            hudView?.let { v ->
                v.visibility = android.view.View.GONE
                layer.show(v, Rect(0, 0, 1, 1), touchable = false, focusable = false, title = "VdexRootHud")
            }
        }
    }

    private val notifListener: () -> Unit = {
        handler.post { if (running) refreshNotifications() }
    }
    private val headsUpListener: (DextopNotification) -> Unit = { item ->
        handler.post {
            if (running && !state.notificationsOpen) {
                state = state.copy(
                    headsUp = RootHeadsUpState(
                        key = item.key,
                        appName = item.app.ifBlank { item.owner.substringAfterLast('.') },
                        title = item.title.ifBlank { item.app },
                        text = item.text,
                    )
                )
                syncHudOverlay()
                handler.removeCallbacks(hideHeadsUp)
                handler.postDelayed(hideHeadsUp, 3_500L)
            }
        }
    }

    private val taskReconcileRunnable = object : Runnable {
        override fun run() {
            if (!running || !screenAwake) return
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
            if (!running || !screenAwake) return
            refreshTopBarSystemState()
            handler.postDelayed(this, CLOCK_POLL_MS)
        }
    }

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!running) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenAwake = false
                    handler.removeCallbacks(taskReconcileRunnable)
                    handler.removeCallbacks(clockRunnable)
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenAwake = true
                    handler.removeCallbacks(taskReconcileRunnable)
                    handler.removeCallbacks(clockRunnable)
                    handler.post(clockRunnable)
                    handler.post(taskReconcileRunnable)
                }
            }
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
        registerScreenPowerReceiver()
        NotificationCenter.addListener(notifListener)
        NotificationCenter.addPopupListener(headsUpListener)
        launchBackdropActivity()

        topBarView = buildOverlayComposeView {
            val darkTheme by remember { derivedStateOf { state.darkTheme } }
            val topBarState by remember { derivedStateOf { state.topBar } }
            val tokens = rememberRootPlasmaTokens(darkTheme)
            val metrics = rememberRootAdaptiveMetrics()
            val onLauncher = remember { { togglePanel(RootPlasmaPanel.LAUNCHER) } }
            val onNotifs = remember { { togglePanel(RootPlasmaPanel.NOTIFICATIONS) } }
            val onQs = remember { { togglePanel(RootPlasmaPanel.QUICK_SETTINGS) } }
            val onPower = remember { { togglePanel(RootPlasmaPanel.POWER_MENU) } }
            RootPlasmaTopBar(
                state = topBarState,
                tokens = tokens,
                onToggleLauncher = onLauncher,
                onToggleNotifications = onNotifs,
                onToggleQs = onQs,
                onTogglePowerMenu = onPower,
                compact = metrics.compact,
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
            val darkTheme by remember { derivedStateOf { state.darkTheme } }
            val dockItems by remember { derivedStateOf { state.dockApps } }
            val launcherOpen by remember { derivedStateOf { state.launcherOpen } }
            val tokens = rememberRootPlasmaTokens(darkTheme)
            val onLauncher = remember { { togglePanel(RootPlasmaPanel.LAUNCHER) } }
            val onDesk = remember { { showHome(); Unit } }
            val onAppClick = remember { { entry: RootPlasmaAppEntry -> handleDockClick(entry) } }
            val onAppMenu = remember { { entry: RootPlasmaAppEntry -> openDockContextMenu(entry) } }
            val onAppMid = remember { { entry: RootPlasmaAppEntry -> handleDockMiddleClick(entry) } }
            RootPlasmaDock(
                items = dockItems,
                launcherOpen = launcherOpen,
                interaction = interaction,
                tokens = tokens,
                onToggleLauncher = onLauncher,
                onShowDesktop = onDesk,
                onAppClick = onAppClick,
                onAppContextMenu = onAppMenu,
                onAppMiddleClick = onAppMid,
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

        runWm {
            val registered = windowController.registerTaskListener {
                handler.removeCallbacks(debouncedTaskSync)
                handler.postDelayed(debouncedTaskSync, TASK_SYNC_DEBOUNCE_MS)
            }
            host.log("RootPlasmaShell ITaskStackListener registered=$registered")
        }

        ensureWarmPopupOverlay()
        ensureWarmHudOverlay()
        runSys {
            if (!VdexAssetCache.isCompiledFor(width, height, densityDpi)) {
                VdexAssetCache.precompileAllBlocking(displayContext, width, height, densityDpi)
            }
        }
        refreshTopBarSystemState()
        refreshNotifications()
        refreshSystemSnapshotAsync()
        loadAppsAsync()
        handler.post(taskReconcileRunnable)
        handler.post(clockRunnable)
        host.log("RootPlasmaShell active display=$displayId ${width}x$height/$densityDpi (zero-mirror)")
    }

    override fun stop(restoreWindows: Boolean) {
        if (!running) return
        running = false
        taskSyncInFlight.set(false)
        unregisterScreenPowerReceiver()
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        NotificationCenter.removeListener(notifListener)
        NotificationCenter.removePopupListener(headsUpListener)
        handler.removeCallbacksAndMessages(null)
        hideSnapPreview()
        clearTitlebarOverlays()
        dismissPopups()
        hudView?.let { hideAndDispose(it) }
        topBarView?.let { hideAndDispose(it) }
        dockView?.let { hideAndDispose(it) }
        layer.clear()
        topBarView = null
        dockView = null
        popupView = null
        hudView = null
        snapPreviewView = null
        lifecycleOwner.destroy()
        RootPlasmaActivity.activeInstance?.finish()
        runCatching { wmExecutor.execute { windowController.unregisterTaskListener() } }
        wmExecutor.shutdown()
        sysExecutor.shutdownNow()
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

    override fun onVolumeChanged() {
        if (!running) return
        runSys {
            val osd = systemBridge.readMediaVolume()
            handler.post {
                if (!running) return@post
                state = state.copy(volumeOsd = osd)
                syncHudOverlay()
                handler.removeCallbacks(hideVolumeOsd)
                handler.postDelayed(hideVolumeOsd, 2_200L)
            }
        }
    }

    override fun handleKey(event: KeyEvent): Boolean {
        return when (PlasmaKeyboardShortcuts.resolve(event, state.hasAnyPopup)) {
            PlasmaKeyboardShortcuts.Action.NONE -> false
            PlasmaKeyboardShortcuts.Action.TOGGLE_LAUNCHER -> { togglePanel(RootPlasmaPanel.LAUNCHER); true }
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

    fun setLockScreenHidden(hidden: Boolean) {
        layer.setLockScreenHidden(hidden)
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
        if (state.hasAnyPopup) {
            popupView?.let { layer.show(it, Rect(0, 0, width, height), touchable = true, focusable = true, watchOutside = true, title = "VdexRootPopup", secure = true) }
        }
        if (state.headsUp != null || state.volumeOsd.visible) syncHudOverlay()
        val newWork = currentWorkArea()
        val currentWins = state.windows
        runWm {
            windowController.clampAllToWorkArea(currentWins, newWork)
            syncTasksBlocking()
        }
    }

    override fun reloadSettings() {
        RootPlasmaTheme.invalidateCache()
        refreshTopBarSystemState()
        refreshSystemSnapshotAsync()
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
        // Tasks are ordered front-to-back; hide titlebars occluded by higher-Z windows
        // so accessibility overlays never float over a foreground app's content.
        val visibleById = LinkedHashMap<Int, RootPlasmaWindow>(windows.size)
        val higherRects = ArrayList<Rect>(windows.size)
        for (w in windows) {
            val minBarW = layer.dp(160)
            val minWinH = layer.dp(120)
            if (w.minimized || (w.right - w.left) < minBarW || (w.bottom - w.top) < minWinH) continue
            val winRect = Rect(w.left, w.top, w.right, w.bottom)
            val barRect = Rect(
                w.left.coerceIn(0, (width - minBarW).coerceAtLeast(0)),
                w.top.coerceIn(state.topBarHeightPx, (height - state.dockHeightPx - titlebarHeightPx).coerceAtLeast(state.topBarHeightPx)),
                w.right.coerceIn(minBarW, width),
                (w.top + titlebarHeightPx).coerceIn(state.topBarHeightPx + titlebarHeightPx, height),
            )
            val occluded = w.taskId != dragTaskId && higherRects.any { Rect.intersects(it, barRect) }
            if (!occluded) {
                visibleById[w.taskId] = w
            }
            higherRects.add(winRect)
        }
        val staleIds = titlebarViews.keys.filter { !visibleById.containsKey(it) }
        for (id in staleIds) {
            titlebarViews.remove(id)?.let { hideAndDispose(it) }
            titlebarStates.remove(id)
        }
        for ((taskId, win) in visibleById) {
            val minBarW = layer.dp(160)
            val barRect = Rect(
                win.left.coerceIn(0, (width - minBarW).coerceAtLeast(0)),
                win.top.coerceIn(state.topBarHeightPx, (height - state.dockHeightPx - titlebarHeightPx).coerceAtLeast(state.topBarHeightPx)),
                win.right.coerceIn(minBarW, width),
                (win.top + titlebarHeightPx).coerceIn(state.topBarHeightPx + titlebarHeightPx, height),
            )
            val existingState = titlebarStates[taskId]
            val existingView = titlebarViews[taskId]
            if (existingState != null && existingView != null) {
                if (existingState.value != win) existingState.value = win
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
                            runWm {
                                windowController.focusTask(current.taskId)
                                syncTasksBlocking()
                            }
                        },
                        onDragStart = { beginWindowDrag(current) },
                        onDragDelta = { dx, dy -> stepWindowDrag(dx, dy) },
                        onDragEnd = { finishWindowDrag() },
                        onContextMenu = { openWindowContextMenu(current) },
                        onMinimize = {
                            runWm {
                                val ok = windowController.minimizeTask(
                                    current.taskId,
                                    Rect(current.left, current.top, current.right, current.bottom),
                                )
                                if (!ok) handler.post { launchBackdropActivity() }
                                syncTasksBlocking()
                            }
                        },
                        onToggleMaximize = {
                            val work = currentWorkArea()
                            runWm {
                                windowController.toggleMaximize(
                                    current.taskId,
                                    Rect(current.left, current.top, current.right, current.bottom),
                                    work,
                                )
                                syncTasksBlocking()
                            }
                        },
                        onClose = {
                            runWm {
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
        titlebarViews.values.forEach { hideAndDispose(it) }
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
        val zone = VdexNativeBridge.hitTestSnapZone(
            (moved.left + moved.right) / 2,
            moved.top,
            work.left, work.top, work.right, work.bottom,
            layer.dp(24),
        )
        if (zone != interaction.activeSnapZone) {
            interaction.activeSnapZone = zone
            updateSnapPreview(zone, work)
        }
        titlebarViews[tid]?.let { view ->
            dragTitlebarRect.set(moved.left, moved.top, moved.right, moved.top + titlebarHeightPx)
            layer.show(
                view,
                dragTitlebarRect,
                focusable = false,
                title = "VdexRootTitle_$tid",
            )
        }
        if (windowController.hasBinderBridge) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastResizeDispatchMs >= DRAG_RESIZE_INTERVAL_MS) {
                lastResizeDispatchMs = now
                val snapshotRect = Rect(moved)
                runWm { windowController.resizeTask(tid, snapshotRect) }
            }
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
        runWm {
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
        snapPreviewView?.let { hideAndDispose(it) }
    }

    private fun togglePanel(target: RootPlasmaPanel) {
        val next = if (state.activePanel == target) RootPlasmaPanel.NONE else target
        state = state.copy(
            activePanel = next,
            contextMenu = null,
            launcherQuery = if (next == RootPlasmaPanel.LAUNCHER) state.launcherQuery else "",
        )
        if (next == RootPlasmaPanel.QUICK_SETTINGS) {
            refreshSystemSnapshotAsync()
        } else if (next == RootPlasmaPanel.NOTIFICATIONS) {
            refreshNotifications()
        }
        syncPopupOverlay()
    }

    private fun openDockContextMenu(entry: RootPlasmaAppEntry) {
        state = state.copy(
            activePanel = RootPlasmaPanel.NONE,
            contextMenu = RootPlasmaContextMenuState(
                title = entry.label,
                packageName = entry.packageName,
                taskId = entry.runningTaskId,
                pinned = pinnedPackages.contains(entry.packageName),
            ),
        )
        syncPopupOverlay()
    }

    private fun openWindowContextMenu(win: RootPlasmaWindow) {
        state = state.copy(
            activePanel = RootPlasmaPanel.NONE,
            contextMenu = RootPlasmaContextMenuState(
                title = win.label,
                packageName = win.packageName,
                taskId = win.taskId,
                pinned = pinnedPackages.contains(win.packageName),
            ),
        )
        syncPopupOverlay()
    }

    private fun handleDockMiddleClick(entry: RootPlasmaAppEntry) {
        if (entry.runningTaskId >= 0) {
            runWm {
                windowController.closeTask(entry.runningTaskId)
                syncTasksBlocking()
            }
        } else {
            handleDockClick(entry)
        }
    }

    private fun togglePinPackage(packageName: String) {
        if (!pinnedPackages.remove(packageName)) {
            pinnedPackages.add(packageName)
        }
        val byPkg = state.allApps.associateBy { it.packageName }
        val pinned = pinnedPackages.mapNotNull { byPkg[it] }
        state = state.copy(dockApps = mergeDockApps(pinned, state.windows))
    }

    private fun handleContextMenuAction(action: String) {
        val menu = state.contextMenu ?: return
        dismissPopups()
        if (action == "pin" && menu.packageName != null) {
            togglePinPackage(menu.packageName)
            return
        }
        val work = currentWorkArea()
        val curWin = state.windows.firstOrNull { it.taskId == menu.taskId }
        val curBounds = curWin?.let { Rect(it.left, it.top, it.right, it.bottom) } ?: Rect()
        runWm {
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
        runWm {
            windowController.focusTask(targetId)
            syncTasksBlocking()
        }
    }

    private fun snapFocusedWindow(snapZone: Int) {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val work = currentWorkArea()
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        runWm {
            windowController.snapTask(focused.taskId, curBounds, work, snapZone)
            syncTasksBlocking()
        }
    }

    private fun toggleMaximizeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val work = currentWorkArea()
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        runWm {
            windowController.toggleMaximize(focused.taskId, curBounds, work)
            syncTasksBlocking()
        }
    }

    private fun minimizeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        val curBounds = Rect(focused.left, focused.top, focused.right, focused.bottom)
        runWm {
            val ok = windowController.minimizeTask(focused.taskId, curBounds)
            if (!ok) handler.post { launchBackdropActivity() }
            syncTasksBlocking()
        }
    }

    private fun closeFocusedWindow() {
        val focused = state.windows.firstOrNull { it.focused } ?: state.windows.firstOrNull() ?: return
        runWm {
            windowController.closeTask(focused.taskId)
            syncTasksBlocking()
        }
    }

    private fun dismissPopups() {
        if (state.hasAnyPopup) {
            state = state.copy(
                activePanel = RootPlasmaPanel.NONE,
                contextMenu = null,
                launcherQuery = "",
            )
        }
        syncPopupOverlay()
    }

    private fun ensureWarmHudOverlay(): ComposeView {
        hudView?.let { return it }
        return buildOverlayComposeView {
            val darkTheme by remember { derivedStateOf { state.darkTheme } }
            val headsUp by remember { derivedStateOf { state.headsUp } }
            val volumeOsd by remember { derivedStateOf { state.volumeOsd } }
            val tokens = rememberRootPlasmaTokens(darkTheme)
            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedVisibility(
                    visible = headsUp != null,
                    enter = fadeIn(tween(150, easing = AospEasings.EmphasizedDecelerate)) +
                        scaleIn(initialScale = 0.94f, animationSpec = AospMotion.spatialFast()),
                    exit = fadeOut(tween(110, easing = AospEasings.EmphasizedAccelerate)) +
                        scaleOut(targetScale = 0.96f, animationSpec = tween(110, easing = AospEasings.EmphasizedAccelerate)),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    headsUp?.let { hu ->
                        RootHeadsUpPill(
                            headsUp = hu,
                            tokens = tokens,
                            onDismiss = {
                                state = state.copy(headsUp = null)
                                syncHudOverlay()
                            },
                        )
                    }
                }
                AnimatedVisibility(
                    visible = volumeOsd.visible,
                    enter = fadeIn(tween(140, easing = AospEasings.EmphasizedDecelerate)) +
                        scaleIn(initialScale = 0.92f, animationSpec = AospMotion.spatialFast()),
                    exit = fadeOut(tween(100, easing = AospEasings.EmphasizedAccelerate)) +
                        scaleOut(targetScale = 0.95f, animationSpec = tween(100, easing = AospEasings.EmphasizedAccelerate)),
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    RootVolumeOsdPill(
                        osd = volumeOsd,
                        tokens = tokens,
                        onChange = { lvl ->
                            state = state.copy(volumeOsd = state.volumeOsd.copy(level = lvl))
                            runSys { systemBridge.setVolume(AudioManager.STREAM_MUSIC, lvl) }
                        },
                    )
                }
            }
        }.also { view ->
            hudView = view
            view.visibility = android.view.View.GONE
            layer.show(view, Rect(0, 0, 1, 1), touchable = false, focusable = false, title = "VdexRootHud")
            SystemUiCuller.applyImmersiveChrome(view)
        }
    }

    private fun syncHudOverlay() {
        val hasHeadsUp = state.headsUp != null
        val needHud = hasHeadsUp || state.volumeOsd.visible
        handler.removeCallbacks(collapseHudOverlay)
        if (!needHud) {
            hudView?.let { v ->
                // Keep existing pill rect (non-touchable) during exit fade instead of expanding fullscreen.
                layer.show(v, lastHudBounds, touchable = false, focusable = false, title = "VdexRootHud")
                handler.postDelayed(collapseHudOverlay, 150L)
            }
            return
        }
        val hudBounds = computeHudBounds(hasHeadsUp, state.volumeOsd.visible)
        lastHudBounds.set(hudBounds)
        val view = ensureWarmHudOverlay()
        if (view.visibility != android.view.View.VISIBLE) {
            view.visibility = android.view.View.VISIBLE
        }
        layer.show(view, hudBounds, touchable = true, focusable = false, title = "VdexRootHud", secure = hasHeadsUp)
    }

    private fun computeHudBounds(hasHeadsUp: Boolean, hasVolume: Boolean): Rect {
        return when {
            hasHeadsUp && !hasVolume -> {
                val pillW = layer.dp(424).coerceAtMost(width)
                val pillH = layer.dp(80).coerceAtMost(height)
                val left = ((width - pillW) / 2).coerceAtLeast(0)
                val top = state.topBarHeightPx + layer.dp(8)
                Rect(left, top, left + pillW, (top + pillH).coerceAtMost(height))
            }
            hasVolume && !hasHeadsUp -> {
                // RootVolumeOsdPill is a horizontal 240dp slider + 16dp end padding.
                val pillW = layer.dp(272).coerceAtMost(width)
                val pillH = layer.dp(72).coerceAtMost(height)
                val top = ((height - pillH) / 2).coerceAtLeast(state.topBarHeightPx)
                Rect((width - pillW).coerceAtLeast(0), top, width, (top + pillH).coerceAtMost(height))
            }
            else -> {
                val top = state.topBarHeightPx + layer.dp(8)
                val hudH = (height - state.dockHeightPx - top).coerceAtLeast(layer.dp(120))
                Rect(0, top, width, (top + hudH).coerceAtMost(height))
            }
        }
    }

    private fun ensureWarmPopupOverlay(): ComposeView {
        popupView?.let { return it }
        return buildOverlayComposeView {
            val darkTheme by remember { derivedStateOf { state.darkTheme } }
            val hasPopup by remember { derivedStateOf { state.hasAnyPopup } }
            val activeMenu by remember { derivedStateOf { state.contextMenu } }
            val activePanel by remember { derivedStateOf { state.activePanel } }
            val tokens = rememberRootPlasmaTokens(darkTheme)
            val metrics = rememberRootAdaptiveMetrics()

            // Hold last active panel/menu so exit transitions fade out real content instead of a blank box.
            var lastPanel by remember { mutableStateOf(RootPlasmaPanel.NONE) }
            var lastMenu by remember { mutableStateOf<RootPlasmaContextMenuState?>(null) }
            if (activeMenu != null) {
                lastMenu = activeMenu
                lastPanel = RootPlasmaPanel.NONE
            } else if (activePanel != RootPlasmaPanel.NONE) {
                lastPanel = activePanel
                lastMenu = null
            }

            val onDismiss = remember { { dismissPopups() } }
            val onExit = remember { { dismissPopups(); host.stopSession() } }
            val onOpenLauncher = remember { { togglePanel(RootPlasmaPanel.LAUNCHER) } }
            val onOpenPower = remember { { togglePanel(RootPlasmaPanel.POWER_MENU) } }

            AnimatedVisibility(
                visible = hasPopup,
                enter = fadeIn(tween(160, easing = AospEasings.EmphasizedDecelerate)) +
                    scaleIn(initialScale = 0.95f, animationSpec = AospMotion.spatialExpressive()),
                exit = fadeOut(tween(115, easing = AospEasings.EmphasizedAccelerate)) +
                    scaleOut(targetScale = 0.97f, animationSpec = tween(115, easing = AospEasings.EmphasizedAccelerate)),
            ) {
                val menu = activeMenu ?: lastMenu
                val panel = if (activePanel != RootPlasmaPanel.NONE) activePanel else lastPanel
                if (menu != null) {
                    RootPlasmaContextMenuSheet(
                        menu = menu,
                        tokens = tokens,
                        onDismiss = onDismiss,
                        onOpenOrFocus = remember { { handleContextMenuAction("open") } },
                        onTogglePin = remember { { handleContextMenuAction("pin") } },
                        onSnapLeft = remember { { handleContextMenuAction("snap_left") } },
                        onSnapRight = remember { { handleContextMenuAction("snap_right") } },
                        onCloseTask = remember { { handleContextMenuAction("close") } },
                        onOpenLauncher = onOpenLauncher,
                        onOpenPowerMenu = onOpenPower,
                        onExitSession = onExit,
                    )
                } else {
                    when (panel) {
                        RootPlasmaPanel.NONE -> Unit
                        RootPlasmaPanel.LAUNCHER -> {
                            val apps by remember { derivedStateOf { state.allApps } }
                            val query by remember { derivedStateOf { state.launcherQuery } }
                            val runningOnly by remember { derivedStateOf { state.launcherFilterRunningOnly } }
                            RootPlasmaLauncherSheet(
                                apps = apps,
                                query = query,
                                runningOnly = runningOnly,
                                tokens = tokens,
                                metrics = metrics,
                                onQueryChange = remember { { q: String -> state = state.copy(launcherQuery = q) } },
                                onFilterChange = remember { { f: Boolean -> state = state.copy(launcherFilterRunningOnly = f) } },
                                onLaunch = remember {
                                    { entry: RootPlasmaAppEntry ->
                                        dismissPopups()
                                        handleDockClick(entry)
                                    }
                                },
                                onPinToggle = remember { { entry: RootPlasmaAppEntry -> togglePinPackage(entry.packageName) } },
                                onDismiss = onDismiss,
                            )
                        }
                        RootPlasmaPanel.QUICK_SETTINGS -> {
                            val topBarState by remember { derivedStateOf { state.topBar } }
                            val qsState by remember { derivedStateOf { state.qs } }
                            RootPlasmaQsPanel(
                                topBar = topBarState,
                                qs = qsState,
                                tokens = tokens,
                                metrics = metrics,
                                onToggleTile = remember {
                                    { tile: RootQsTileState ->
                                        if (tile.id == "dark_theme") {
                                            state = state.copy(darkTheme = !state.darkTheme)
                                        }
                                        runSys {
                                            systemBridge.toggleTile(tile)
                                            refreshSystemSnapshotAsync()
                                        }
                                    }
                                },
                                onBrightnessChange = remember {
                                    { lvl: Float ->
                                        state = state.copy(qs = state.qs.copy(brightness = lvl))
                                        runSys { systemBridge.setBrightness(lvl) }
                                    }
                                },
                                onVolumeChange = remember {
                                    { stream: Int, lvl: Float ->
                                        val cur = state.qs
                                        val nextQs = when (stream) {
                                            AudioManager.STREAM_RING -> cur.copy(ringVolume = lvl)
                                            AudioManager.STREAM_ALARM -> cur.copy(alarmVolume = lvl)
                                            else -> cur.copy(mediaVolume = lvl)
                                        }
                                        state = state.copy(qs = nextQs)
                                        runSys { systemBridge.setVolume(stream, lvl) }
                                    }
                                },
                                onMediaKey = remember { { code: Int -> runSys { systemBridge.sendMediaKey(code) } } },
                                onScreenshot = remember {
                                    {
                                        dismissPopups()
                                        runSys { systemBridge.takeScreenshot(displayId) }
                                    }
                                },
                                onToggleRecord = remember {
                                    {
                                        runSys {
                                            systemBridge.toggleScreenRecord()
                                            refreshSystemSnapshotAsync()
                                        }
                                    }
                                },
                                onOpenPowerMenu = onOpenPower,
                                onExitSession = onExit,
                                onDismiss = onDismiss,
                            )
                        }
                        RootPlasmaPanel.NOTIFICATIONS -> {
                            val notifications by remember { derivedStateOf { state.notifications } }
                            RootNotificationPanel(
                                notifications = notifications,
                                tokens = tokens,
                                metrics = metrics,
                                onDismissItem = remember {
                                    { key: String ->
                                        runSys {
                                            systemBridge.dismissNotification(key)
                                            refreshNotifications()
                                        }
                                    }
                                },
                                onClearAll = remember {
                                    {
                                        runSys {
                                            systemBridge.clearAllNotifications()
                                            refreshNotifications()
                                        }
                                    }
                                },
                                onDismissPanel = onDismiss,
                            )
                        }
                        RootPlasmaPanel.POWER_MENU -> RootPowerMenuSheet(
                            tokens = tokens,
                            metrics = metrics,
                            onSoftExit = onExit,
                            onLockScreen = remember {
                                {
                                    dismissPopups()
                                    runSys { systemBridge.lockScreen() }
                                }
                            },
                            onScreenshot = remember {
                                {
                                    dismissPopups()
                                    runSys { systemBridge.takeScreenshot(displayId) }
                                }
                            },
                            onReboot = remember {
                                { recovery: Boolean ->
                                    dismissPopups()
                                    runSys { systemBridge.rebootDevice(recovery) }
                                }
                            },
                            onDismiss = onDismiss,
                        )
                    }
                }
            }
        }.also { view ->
            popupView = view
            view.visibility = android.view.View.GONE
            layer.show(view, Rect(0, 0, 1, 1), touchable = false, focusable = false, title = "VdexRootPopup")
            SystemUiCuller.applyImmersiveChrome(view)
        }
    }

    private fun syncPopupOverlay() {
        handler.removeCallbacks(collapsePopupOverlay)
        if (!state.hasAnyPopup) {
            popupView?.let { v ->
                layer.show(v, Rect(0, 0, width, height), touchable = false, focusable = false, title = "VdexRootPopup", secure = true)
                handler.postDelayed(collapsePopupOverlay, 160L)
            }
            return
        }
        val view = ensureWarmPopupOverlay()
        if (view.visibility != android.view.View.VISIBLE) {
            view.visibility = android.view.View.VISIBLE
        }
        layer.show(
            view,
            Rect(0, 0, width, height),
            touchable = true,
            focusable = true,
            watchOutside = true,
            title = "VdexRootPopup",
            secure = true,
        )
    }

    private fun handleDockClick(entry: RootPlasmaAppEntry) {
        val work = currentWorkArea()
        val cascadeIdx = state.windows.size
        runWm {
            if (entry.runningTaskId >= 0) {
                windowController.focusTask(entry.runningTaskId)
            } else {
                windowController.launchApp(entry.packageName, work, cascadeIdx)
            }
            syncTasksBlocking()
        }
    }

    private fun refreshSystemSnapshotAsync() {
        val dark = state.darkTheme
        runSys {
            val snap = runCatching { systemBridge.readFullSnapshot(dark) }.getOrNull() ?: return@runSys
            handler.post {
                if (!running) return@post
                state = state.copy(
                    qs = snap.qs,
                    topBar = state.topBar.copy(
                        wifiConnected = snap.wifiConnected,
                        wifiSsid = snap.wifiSsid,
                        bluetoothOn = snap.bluetoothOn,
                        dndActive = snap.dndActive,
                        airplaneOn = snap.airplaneOn,
                        micBlocked = snap.micBlocked,
                        cameraBlocked = snap.cameraBlocked,
                        batteryPct = snap.batteryPct,
                        charging = snap.charging,
                    ),
                )
            }
        }
    }

    private fun refreshNotifications() {
        runSys {
            val list = systemBridge.readNotifications()
            handler.post {
                if (!running) return@post
                if (state.notifications != list || state.topBar.notificationCount != list.size) {
                    state = state.copy(
                        notifications = list,
                        topBar = state.topBar.copy(notificationCount = list.size),
                    )
                }
            }
        }
    }

    private fun loadAppsAsync() {
        runWm {
            val apps = windowController.loadLaunchableApps()
            // Prewarm dock and initial launcher icons off the main thread so first open has zero pop-in.
            RootAppIconCache.prewarm(displayContext, apps.take(24).map { it.packageName })
            handler.post {
                if (!running) return@post
                if (pinnedPackages.isEmpty()) {
                    apps.take(6).forEach { pinnedPackages.add(it.packageName) }
                }
                val byPkg = apps.associateBy { it.packageName }
                val pinned = pinnedPackages.mapNotNull { byPkg[it] }
                val mergedDock = mergeDockApps(pinned, state.windows)
                state = state.copy(allApps = apps, dockApps = mergedDock)
            }
        }
    }

    private fun syncTasksAsync() {
        if (!taskSyncInFlight.compareAndSet(false, true)) return
        runWm {
            try {
                syncTasksBlocking()
            } finally {
                taskSyncInFlight.set(false)
            }
        }
    }

    private fun syncTasksBlocking() {
        val work = currentWorkArea()
        val tasks = runCatching { windowController.queryTasks(service.packageName, work) }.getOrDefault(emptyList())
        handler.post {
            if (!running) return@post
            val activeTitle = tasks.firstOrNull { it.focused }?.label
                ?: tasks.firstOrNull { !it.minimized }?.label
                ?: "Desktop"
            val byPkg = state.allApps.associateBy { it.packageName }
            val pinned = if (pinnedPackages.isNotEmpty()) pinnedPackages.mapNotNull { byPkg[it] } else state.dockApps
            val mergedDock = mergeDockApps(pinned, tasks)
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
        runSys {
            val now = Date()
            val clock = synchronized(timeFormat) { timeFormat.format(now) }
            val date = synchronized(dateFormat) { dateFormat.format(now) }
            val batteryIntent = runCatching {
                service.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            val pct = if (level >= 0) (level * 100) / scale else 100
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            handler.post {
                if (!running) return@post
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
        }
    }

    private fun registerScreenPowerReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                service.applicationContext.registerReceiver(screenPowerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                service.applicationContext.registerReceiver(screenPowerReceiver, filter)
            }
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenPowerReceiver() {
        if (!screenReceiverRegistered) return
        screenReceiverRegistered = false
        runCatching { service.applicationContext.unregisterReceiver(screenPowerReceiver) }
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
