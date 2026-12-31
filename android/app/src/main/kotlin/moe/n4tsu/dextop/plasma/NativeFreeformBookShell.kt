package moe.n4tsu.dextop.plasma

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Book Native (Freeform) shell.
 *
 * Runs Android apps natively on the target display in freeform windowing mode
 * (zero per-app VirtualDisplay or TextureView compositing) while floating Vdex
 * Book's Material 3 Expressive dock, launcher, quick settings, notifications,
 * and task menus as thin accessibility overlays.
 */
internal class NativeFreeformBookShell(
    private val service: Context,
    override val displayId: Int,
    displayWidth: Int,
    displayHeight: Int,
    private val densityDpi: Int,
    private val host: DesktopShell.Host,
    private val applicationOverlay: Boolean = false,
) : DesktopShell, PanelHost, LauncherHost, BookHost, BookChrome {

    companion object {
        private const val TAG = "VdexBookNative"
        private const val PREFS = "dextop_plasma"
        private const val POLL_INTERVAL_MS = 1_800L
        private const val REVEAL_STRIP_DP = 10
    }

    private val handler = Handler(Looper.getMainLooper())
    private val displayContext: Context = service.createDisplayContext(
        service.getSystemService(DisplayManager::class.java).getDisplay(displayId)
            ?: error("Display $displayId is unavailable"),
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
    private val bridge = TaskBridge(host::privilegedService, TAG) { args -> host.privilegedCommand(*args) }
    private val appRepository = PlasmaAppRepository(service)
    private val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun singleExecutor(name: String) = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { Thread(it, name) },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    private val wmExecutor = singleExecutor("VdexBookNativeWM")
    private val systemExecutor = singleExecutor("VdexBookNativeSys")
    private val systemControls by lazy {
        PlasmaSystemControls(service) { args -> host.privilegedCommand(*args) }
    }

    private var width = displayWidth
    private var height = displayHeight
    private var running = false
    private var dockHiddenForFullscreen = false
    private var cascadeStep = 0

    override var settings: PlasmaSettings = PlasmaSettings.load(service)
        private set
    override var palette: PlasmaPalette = BookTheme.palette(displayContext, settings)
        private set

    private var trayState = TrayState(.5f, false, 1f, false, true)
    private var trayNetwork: PlasmaSystemControls.NetworkStatus? = null
    private var trayPower: PlasmaSystemControls.PowerStatus? = null
    private var trayReading = false
    private var trayReadAgain = false

    private val managedWindows = ArrayList<ManagedWindow>()
    private var activeTaskId = -1
    private var taskStackListener: Any? = null
    private var syncPending = false

    private var bookUi: BookUi? = null
    private var dockContainer: FrameLayout? = null
    private var popupContainer: FrameLayout? = null
    private var popupKind: String? = null
    private var activeSwitcher: TaskSwitcher? = null
    private var dismissedKind: String? = null
    private var dismissedAtMs = 0L

    private val notificationListener: () -> Unit = { handler.post { if (running) bookUi?.refresh() } }

    private val trayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!running) return
            handler.post {
                refreshTray()
                if (intent.action == "android.media.VOLUME_CHANGED_ACTION" &&
                    intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == AudioManager.STREAM_MUSIC
                ) {
                    onVolumeChanged()
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            scheduleTaskSync()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private fun dp(value: Int): Int = layer.dp(value)

    private fun workArea(): Rect {
        val ui = bookUi
        val bottomInset = if (dockHiddenForFullscreen) 0 else (ui?.bottomInset ?: dp(56))
        val topInset = dp(28)
        return Rect(0, topInset, width, (height - bottomInset).coerceAtLeast(topInset + dp(120)))
    }

    override fun start() {
        if (running) return
        running = true
        settings = PlasmaSettings.load(service)
        palette = BookTheme.palette(displayContext, settings)

        // Snapshot & apply non-root freeform & background-clipboard toggles via Shizuku.
        systemExecutor.execute {
            runCatching {
                val prefs = service.getSharedPreferences("vdex_native_freeform_restore", Context.MODE_PRIVATE)
                if (!prefs.getBoolean("applied", false)) {
                    val origFreeform = host.privilegedCommand("settings", "get", "global", "enable_freeform_support")?.trim().orEmpty().takeUnless { it == "null" } ?: ""
                    val origNonRes = host.privilegedCommand("settings", "get", "global", "enable_non_resizable_multi_window")?.trim().orEmpty().takeUnless { it == "null" } ?: ""
                    val origResizable = host.privilegedCommand("settings", "get", "global", "force_resizable_activities")?.trim().orEmpty().takeUnless { it == "null" } ?: ""
                    prefs.edit()
                        .putString("orig_freeform", origFreeform)
                        .putString("orig_non_res", origNonRes)
                        .putString("orig_resizable", origResizable)
                        .putBoolean("applied", true)
                        .apply()
                }
                host.privilegedExecute("settings", "put", "global", "enable_freeform_support", "1")
                host.privilegedExecute("settings", "put", "global", "enable_non_resizable_multi_window", "1")
                host.privilegedExecute("settings", "put", "global", "force_resizable_activities", "1")
                host.privilegedExecute("appops", "set", service.packageName, "READ_CLIPBOARD_IN_BACKGROUND", "allow")
            }
        }

        val ui = BookUi(displayContext, this, this, this, this, displayId)
        bookUi = ui

        val container = object : FrameLayout(displayContext) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (dockHiddenForFullscreen && ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    temporarilyRevealDock()
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onHoverEvent(event: MotionEvent): Boolean {
                if (dockHiddenForFullscreen && event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) {
                    temporarilyRevealDock()
                }
                return super.onHoverEvent(event)
            }
        }.apply {
            clipChildren = false
            clipToPadding = false
        }
        dockContainer = container
        ui.attachLifecycle(container)
        ui.installNativeDock(container)
        ui.place(Rect(0, 0, width, height))
        updateDockOverlayBounds()

        NotificationCenter.addListener(notificationListener)
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction("android.net.conn.CONNECTIVITY_CHANGE")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                service.registerReceiver(trayReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                service.registerReceiver(trayReceiver, filter)
            }
        }

        appRepository.refresh {
            if (running) {
                bookUi?.notifyAppsChanged()
                bookUi?.refresh()
            }
        }

        // Event-driven task stack updates; only fall back to 1.8s polling if listener registration fails.
        wmExecutor.execute {
            val registered = bridge.registerTaskStackListener {
                handler.post { if (running) scheduleTaskSync() }
            }
            taskStackListener = registered
            if (registered == null && running) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
            }
        }

        refreshTray()
        scheduleTaskSync()
        host.log("Book Native (Freeform) started on display=$displayId (${width}x$height)")
    }

    override fun stop(restoreWindows: Boolean) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        NotificationCenter.removeListener(notificationListener)
        runCatching { service.unregisterReceiver(trayReceiver) }

        val listener = taskStackListener
        taskStackListener = null
        if (listener != null) {
            runCatching { bridge.unregisterTaskStackListener(listener) }
        }

        dismissPopup()
        dockContainer?.let { layer.hide(it) }
        dockContainer = null
        bookUi?.destroy()
        bookUi = null
        // Restore global freeform settings snapshotted in start().
        runCatching {
            val prefs = service.getSharedPreferences("vdex_native_freeform_restore", Context.MODE_PRIVATE)
            if (prefs.getBoolean("applied", false)) {
                fun restoreKey(key: String, saved: String?) {
                    if (saved.isNullOrBlank()) host.privilegedExecute("settings", "delete", "global", key)
                    else host.privilegedExecute("settings", "put", "global", key, saved)
                }
                restoreKey("enable_freeform_support", prefs.getString("orig_freeform", null))
                restoreKey("enable_non_resizable_multi_window", prefs.getString("orig_non_res", null))
                restoreKey("force_resizable_activities", prefs.getString("orig_resizable", null))
                prefs.edit().putBoolean("applied", false).apply()
            }
        }
        appRepository.shutdown()
        wmExecutor.shutdownNow()
        systemExecutor.shutdownNow()
        host.log("Book Native (Freeform) stopped on display=$displayId")
    }

    private val rehideDockRunnable = Runnable {
        if (!running || popupContainer != null) return@Runnable
        scheduleTaskSync()
    }

    private fun temporarilyRevealDock() {
        if (!dockHiddenForFullscreen) return
        dockHiddenForFullscreen = false
        bookUi?.setVisible(true)
        updateDockOverlayBounds()
        handler.removeCallbacks(rehideDockRunnable)
        handler.postDelayed(rehideDockRunnable, 4_000L)
    }

    private fun updateDockOverlayBounds() {
        val container = dockContainer ?: return
        val dockH = if (dockHiddenForFullscreen) {
            dp(REVEAL_STRIP_DP)
        } else {
            (bookUi?.nativeDockHeightPx ?: dp(68)).coerceAtLeast(dp(48))
        }
        val bounds = Rect(0, (height - dockH).coerceAtLeast(0), width, height)
        layer.show(
            view = container,
            bounds = bounds,
            touchable = true,
            focusable = false,
            watchOutside = false,
            title = "Vdex Book Dock",
        )
    }

    override fun onDisplayResized(newWidth: Int, newHeight: Int) {
        if (newWidth <= 0 || newHeight <= 0) return
        width = newWidth
        height = newHeight
        bookUi?.place(Rect(0, 0, width, height))
        updateDockOverlayBounds()
        scheduleTaskSync()
    }

    override fun onWindowsChanged() {
        if (running) scheduleTaskSync()
    }

    override fun reloadSettings() {
        if (!running) return
        settings = PlasmaSettings.load(service)
        palette = BookTheme.palette(displayContext, settings)
        bookUi?.recolor()
        bookUi?.refresh()
        updateDockOverlayBounds()
    }

    override fun onVolumeChanged() {
        if (!running) return
        val audio = service.getSystemService(AudioManager::class.java) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        bookUi?.showVolume(level, audio.isStreamMute(AudioManager.STREAM_MUSIC))
        refreshTray()
    }

    override fun showHome(): Boolean {
        if (!running) return false
        onShowDesktopClicked()
        return true
    }

    override fun handleKey(event: KeyEvent): Boolean {
        if (!running) return false
        val isUp = event.action == KeyEvent.ACTION_UP
        if (isUp) {
            if ((event.keyCode == KeyEvent.KEYCODE_ALT_LEFT || event.keyCode == KeyEvent.KEYCODE_ALT_RIGHT) &&
                activeSwitcher != null
            ) {
                commitNativeSwitcher()
                return true
            }
            return false
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val meta = event.isMetaPressed
        val alt = event.isAltPressed

        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && (popupContainer != null || activeSwitcher != null)) {
            activeSwitcher = null
            dismissPopup()
            return true
        }
        if (activeSwitcher != null && (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            commitNativeSwitcher()
            return true
        }
        if ((event.keyCode == KeyEvent.KEYCODE_META_LEFT || event.keyCode == KeyEvent.KEYCODE_META_RIGHT) &&
            !alt && !event.isCtrlPressed && !event.isShiftPressed
        ) {
            toggleLauncher()
            return true
        }
        if (meta && event.keyCode == KeyEvent.KEYCODE_D) {
            onShowDesktopClicked()
            return true
        }
        val active = managedWindows.firstOrNull { it.taskId == activeTaskId }
            ?: managedWindows.firstOrNull { !it.minimized }
        if (meta && active != null) {
            val zone = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> TileZone.LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> TileZone.RIGHT
                KeyEvent.KEYCODE_DPAD_UP -> TileZone.MAXIMIZE
                KeyEvent.KEYCODE_DPAD_DOWN -> TileZone.CENTER_LARGE
                else -> null
            }
            if (zone != null) {
                snapWindow(active, zone)
                return true
            }
        }
        if (alt && !meta && event.keyCode == KeyEvent.KEYCODE_TAB) {
            stepNativeSwitcher(reverse = event.isShiftPressed)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && bookUi?.isScreenshotSnipActive() == true) {
            bookUi?.dismissScreenshotSnip()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_SYSRQ || (meta && event.isShiftPressed && event.keyCode == KeyEvent.KEYCODE_S)) {
            if (!wmExecutor.isShutdown) runCatching {
                wmExecutor.execute {
                    val bmp = runCatching { systemControls.captureDisplayBitmap(displayId) }.getOrNull()
                    if (bmp != null) {
                        handler.post {
                            bookUi?.startScreenshotSnip(bmp) { crop ->
                                if (!wmExecutor.isShutdown) wmExecutor.execute {
                                    val ok = runCatching { systemControls.saveBitmapScreenshot(bmp, crop) }.getOrDefault(false)
                                    if (ok) handler.post { bookUi?.showScreenshotSavedPill() }
                                }
                            }
                        }
                    } else {
                        val ok = runCatching { systemControls.takeScreenshot(displayId) }.getOrDefault(false)
                        if (ok) handler.post { bookUi?.showScreenshotSavedPill() }
                    }
                }
            }
            return true
        }
        if (meta && !alt && event.keyCode == KeyEvent.KEYCODE_TAB) {
            if (!wmExecutor.isShutdown) runCatching { wmExecutor.execute { runCatching { bridge.focusDisplay(displayId) } } }
            return true
        }
        return false
    }

    private fun stepNativeSwitcher(reverse: Boolean) {
        val ui = bookUi ?: return
        val candidates = managedWindows.sortedByDescending { it.lastActivated }
        if (candidates.isEmpty()) return
        val existing = activeSwitcher
        if (existing != null && popupKind == "switcher") {
            val count = candidates.size.coerceAtLeast(1)
            existing.index = (existing.index + if (reverse) count - 1 else 1) % count
            return
        }
        if (!wmExecutor.isShutdown) runCatching { wmExecutor.execute { runCatching { bridge.focusDisplay(displayId) } } }
        val sw = ui.switcher(
            candidates,
            List(candidates.size) { null },
            onCommit = { chosen ->
                activeSwitcher = null
                dismissPopup()
                focusManagedWindow(chosen)
            },
        )
        if (reverse) sw.index = candidates.lastIndex
        else if (candidates.firstOrNull()?.minimized == true) sw.index = 0
        activeSwitcher = sw
        val (w, h) = sw.desiredSize((width * 0.9f).roundToInt())
        val left = ((width - w) / 2).coerceAtLeast(dp(12))
        val top = ((height - h) / 2).coerceAtLeast(dp(12))
        showPopupOverlay("switcher", sw.view, Rect(left, top, left + w, top + h), focusable = true)
    }

    private fun commitNativeSwitcher() {
        val sw = activeSwitcher ?: return
        activeSwitcher = null
        val target = sw.selectedWindow()
        dismissPopup()
        if (target != null) focusManagedWindow(target)
    }

    private fun scheduleTaskSync() {
        if (!running || syncPending || wmExecutor.isShutdown) return
        syncPending = true
        wmExecutor.execute {
            val raw = runCatching { bridge.tasks(displayId) }.getOrDefault(emptyList())
            val filtered = raw.filter { t ->
                t.activityType != TaskBridge.ACTIVITY_TYPE_HOME &&
                    t.packageName != service.packageName &&
                    t.packageName != "com.android.systemui" &&
                    t.packageName.isNotBlank()
            }
            handler.post {
                syncPending = false
                if (!running) return@post
                applyTaskSnapshots(filtered)
            }
        }
    }

    private fun applyTaskSnapshots(snapshots: List<TaskSnapshot>) {
        val existingById = managedWindows.associateBy { it.taskId }
        val nextList = ArrayList<ManagedWindow>(snapshots.size)
        val work = workArea()
        val clampBatch = ArrayList<Pair<TaskSnapshot, Rect>>()

        for (snap in snapshots) {
            val win = existingById[snap.taskId]?.also { it.task = snap } ?: ManagedWindow(snap).apply {
                label = appRepository.label(snap.packageName)
                icon = appRepository.icon(snap.packageName)
            }
            win.frame.set(snap.bounds)
            win.minimized = !snap.visible
            win.maximized = snap.windowingMode == TaskBridge.WINDOWING_MODE_FULLSCREEN ||
                (snap.bounds.width() >= work.width() - dp(12) && snap.bounds.height() >= work.height() - dp(12))
            nextList.add(win)

            // Keep native freeform windows clear of the Book dock strip.
            if (snap.visible && snap.windowingMode == TaskBridge.WINDOWING_MODE_FREEFORM &&
                snap.bounds.bottom > work.bottom && snap.bounds.height() > dp(120)
            ) {
                val clamped = Rect(snap.bounds)
                val overflow = clamped.bottom - work.bottom
                if (clamped.top - overflow >= work.top) {
                    clamped.offset(0, -overflow)
                } else {
                    clamped.bottom = work.bottom
                    if (clamped.top < work.top) clamped.top = work.top
                }
                clampBatch.add(snap to clamped)
            }
        }

        managedWindows.clear()
        managedWindows.addAll(nextList)
        activeTaskId = snapshots.firstOrNull { it.visible }?.taskId ?: -1

        // Auto-hide dock only when the top task is genuinely fullscreen (e.g. games/video).
        val topTask = snapshots.firstOrNull { it.visible }
        val wantHidden = topTask != null &&
            topTask.windowingMode == TaskBridge.WINDOWING_MODE_FULLSCREEN &&
            topTask.bounds.width() >= width - dp(8) &&
            topTask.bounds.height() >= height - dp(8)
        if (wantHidden != dockHiddenForFullscreen) {
            dockHiddenForFullscreen = wantHidden
            bookUi?.setVisible(!wantHidden)
            updateDockOverlayBounds()
        }

        if (clampBatch.isNotEmpty() && !wmExecutor.isShutdown) {
            wmExecutor.execute { bridge.applyBatchBounds(clampBatch) }
        }
        bookUi?.refresh()
    }

    private fun focusManagedWindow(window: ManagedWindow) {
        activeTaskId = window.taskId
        window.minimized = false
        window.lastActivated = SystemClock.uptimeMillis()
        wmExecutor.execute {
            bridge.focus(window.task)
            bridge.focusDisplay(displayId)
        }
        bookUi?.refresh()
    }

    private fun snapWindow(window: ManagedWindow, zone: TileZone) {
        val work = workArea()
        val snap = WindowSnapPolicy.computeTileBounds(
            zone,
            SnapBounds(work.left, work.top, work.right, work.bottom),
        )
        val rect = Rect(snap.left, snap.top, snap.right, snap.bottom)
        if (window.tile == TileZone.NONE && !window.maximized && !window.frame.isEmpty) {
            window.restoreFrame = Rect(window.frame)
        }
        window.tile = zone
        window.maximized = zone == TileZone.MAXIMIZE
        window.frame.set(rect)
        wmExecutor.execute {
            if (window.task.windowingMode != TaskBridge.WINDOWING_MODE_FREEFORM) {
                bridge.setWindowingMode(window.task, TaskBridge.WINDOWING_MODE_FREEFORM)
            }
            bridge.setBounds(window.task, rect)
            bridge.focus(window.task)
        }
        bookUi?.refresh()
    }

    private fun restoreWindow(window: ManagedWindow) {
        val target = window.restoreFrame ?: defaultFreeformBounds()
        window.tile = TileZone.NONE
        window.maximized = false
        window.minimized = false
        window.frame.set(target)
        wmExecutor.execute {
            bridge.setWindowingMode(window.task, TaskBridge.WINDOWING_MODE_FREEFORM)
            bridge.setBounds(window.task, target)
            bridge.focus(window.task)
        }
        bookUi?.refresh()
    }

    private fun minimizeWindow(window: ManagedWindow) {
        window.minimized = true
        wmExecutor.execute { bridge.sendToBack(window.task) }
        bookUi?.refresh()
    }

    private fun closeWindow(window: ManagedWindow) {
        managedWindows.removeAll { it.taskId == window.taskId }
        wmExecutor.execute { bridge.close(window.task) }
        bookUi?.refresh()
    }

    private fun defaultFreeformBounds(): Rect {
        val work = workArea()
        val w = (work.width() * 0.68f).roundToInt().coerceAtLeast(dp(480))
        val h = (work.height() * 0.76f).roundToInt().coerceAtLeast(dp(360))
        val step = (cascadeStep++ % 6) * dp(28)
        val left = (work.left + (work.width() - w) / 2 + step).coerceIn(work.left, (work.right - w).coerceAtLeast(work.left))
        val top = (work.top + (work.height() - h) / 2 + step).coerceIn(work.top, (work.bottom - h).coerceAtLeast(work.top))
        return Rect(left, top, (left + w).coerceAtMost(work.right), (top + h).coerceAtMost(work.bottom))
    }

    // region Popups

    private fun recentlyDismissed(kind: String): Boolean =
        dismissedKind == kind && SystemClock.uptimeMillis() - dismissedAtMs < 240L

    private fun showPopupOverlay(kind: String, content: View, bounds: Rect, focusable: Boolean) {
        dismissPopup()
        (content.parent as? android.view.ViewGroup)?.removeView(content)
        val holder = object : FrameLayout(displayContext) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    dismissPopup()
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            clipChildren = false
            clipToPadding = false
            bookUi?.attachLifecycle(this)
            addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        }
        popupContainer = holder
        popupKind = kind
        runCatching {
            layer.show(
                view = holder,
                bounds = bounds,
                touchable = true,
                focusable = focusable,
                watchOutside = true,
                title = "Vdex Book Popup ($kind)",
            )
        }.onFailure { err ->
            host.log("BookNative popup ($kind) failed: ${err.message}")
            popupContainer = null
            popupKind = null
        }
    }

    override fun dismissPopup() {
        activeSwitcher = null
        val oldKind = popupKind
        popupKind = null
        if (oldKind != null) {
            dismissedKind = oldKind
            dismissedAtMs = SystemClock.uptimeMillis()
        }
        popupContainer?.let { layer.hide(it) }
        popupContainer = null
        bookUi?.let { ui ->
            ui.launcherOpen = false
            ui.openPanel = null
        }
    }

    private fun toggleLauncher() {
        val ui = bookUi ?: return
        if (popupKind == "launcher") {
            dismissPopup()
            return
        }
        if (recentlyDismissed("launcher")) return
        val work = workArea()
        val popW = dp(640).coerceAtMost(work.width() - dp(32))
        val popH = dp(580).coerceAtMost(work.height() - dp(24))
        val left = ((width - popW) / 2).coerceAtLeast(dp(16))
        val bottom = ui.dockTopPx() ?: work.bottom
        val top = (bottom - popH).coerceAtLeast(work.top)
        ui.launcherQuery = ""
        ui.launcherOpen = true
        val view = ui.launcherView(bottom - top)
        showPopupOverlay("launcher", view, Rect(left, top, left + popW, bottom), focusable = true)
    }

    // endregion

    // region PanelHost

    override fun panelEntries(): List<PanelTask> {
        val pinned = pinnedPackageList()
        val grouped = managedWindows.groupBy { it.packageName }
        val result = ArrayList<PanelTask>()
        val seen = HashSet<String>()

        for (pkg in pinned) {
            seen.add(pkg)
            val wins = grouped[pkg].orEmpty()
            result.add(
                PanelTask(
                    packageName = pkg,
                    label = appRepository.label(pkg),
                    icon = appRepository.icon(pkg),
                    windows = wins,
                    pinned = true,
                    active = wins.any { it.taskId == activeTaskId && !it.minimized },
                ),
            )
        }
        for ((pkg, wins) in grouped) {
            if (!seen.add(pkg)) continue
            result.add(
                PanelTask(
                    packageName = pkg,
                    label = wins.firstOrNull()?.title?.takeIf { it.isNotBlank() } ?: appRepository.label(pkg),
                    icon = wins.firstOrNull()?.icon ?: appRepository.icon(pkg),
                    windows = wins,
                    pinned = false,
                    active = wins.any { it.taskId == activeTaskId && !it.minimized },
                ),
            )
        }
        return result
    }

    override fun currentDesktop(): Int = 0
    override fun desktopCount(): Int = 1
    override fun pagerWindows(desktop: Int): List<Pair<Rect, Boolean>> =
        managedWindows.filter { !it.minimized }.map { it.frame to (it.taskId == activeTaskId) }
    override fun displaySize(): Pair<Int, Int> = width to height
    override fun tray(): TrayState = trayState

    override fun onLauncherClicked(anchor: RectF) = toggleLauncher()

    override fun onTaskClicked(entry: PanelTask, anchor: RectF) {
        dismissPopup()
        val win = entry.windows.firstOrNull()
        if (win == null) {
            launch(entry.packageName)
            return
        }
        if (win.taskId == activeTaskId && !win.minimized) {
            minimizeWindow(win)
        } else {
            focusManagedWindow(win)
        }
    }

    override fun onTaskMiddleClicked(entry: PanelTask) {
        entry.windows.firstOrNull()?.let(::closeWindow)
    }

    override fun onTaskContextMenu(entry: PanelTask, anchor: RectF) {
        val win = entry.windows.firstOrNull()
        val items = ArrayList<MenuItem>()
        if (win != null) {
            items += MenuItem("Snap Left", Glyph.WINDOW) { snapWindow(win, TileZone.LEFT) }
            items += MenuItem("Snap Right", Glyph.WINDOW) { snapWindow(win, TileZone.RIGHT) }
            items += MenuItem(
                if (win.maximized) "Restore" else "Maximize",
                Glyph.WINDOW,
            ) {
                if (win.maximized) restoreWindow(win) else snapWindow(win, TileZone.MAXIMIZE)
            }
            items += MenuItem("Minimize", Glyph.WINDOW) { minimizeWindow(win) }
        }
        items += MenuItem(
            if (isPinned(entry.packageName)) "Unpin from taskbar" else "Pin to taskbar",
            separatorBefore = items.isNotEmpty(),
        ) {
            setPinned(entry.packageName, !isPinned(entry.packageName))
        }
        items += MenuItem("App info") { openAppInfo(entry.packageName) }
        if (win != null) {
            items += MenuItem("Close", separatorBefore = true) { closeWindow(win) }
        }
        showMenu(items, anchor.centerX(), anchor.top)
    }

    override fun onTaskHover(entry: PanelTask?, anchor: RectF?) {}

    override fun taskWindowPreviews(packageName: String): List<Pair<ManagedWindow, android.graphics.Bitmap?>> =
        managedWindows.filter { it.packageName == packageName }.map { it to null }

    override fun onPreviewWindowClicked(window: ManagedWindow) {
        focusManagedWindow(window)
    }

    override fun onPreviewWindowClosed(window: ManagedWindow) {
        closeWindow(window)
    }
    override fun onDesktopClicked(index: Int) {}
    override fun onDesktopScroll(delta: Int) {}

    override fun onTrayClicked(item: TrayItem, anchor: RectF) {
        val kind = when (item) {
            TrayItem.NETWORK, TrayItem.CELLULAR -> "internet"
            TrayItem.NOTIFICATIONS -> "notifications"
            else -> "quick"
        }
        openBookPanel(kind, anchor)
    }

    override fun onClockClicked(anchor: RectF) = openBookPanel("clock", anchor)

    private val showDesktopMinimizedIds = ArrayList<Int>()

    override fun onShowDesktopClicked() {
        dismissPopup()
        val visible = managedWindows.filter { !it.minimized }
        if (visible.isNotEmpty()) {
            showDesktopMinimizedIds.clear()
            showDesktopMinimizedIds.addAll(visible.map { it.taskId })
            visible.forEach { it.minimized = true }
            activeTaskId = -1
            wmExecutor.execute { visible.forEach { bridge.sendToBack(it.task) } }
        } else {
            val toRestore = showDesktopMinimizedIds
                .mapNotNull { id -> managedWindows.firstOrNull { it.taskId == id && it.minimized } }
                .ifEmpty { listOfNotNull(managedWindows.firstOrNull()) }
            showDesktopMinimizedIds.clear()
            toRestore.forEach(::focusManagedWindow)
        }
        bookUi?.refresh()
    }

    override fun onPanelContextMenu(rawX: Float, rawY: Float) {
        openBookPanel("taskbar", RectF(rawX - 1f, rawY - 1f, rawX + 1f, rawY + 1f))
    }

    // endregion

    // region LauncherHost & BookHost

    override val controls: PlasmaSystemControls get() = systemControls

    override fun background(work: () -> Unit) {
        if (!systemExecutor.isShutdown) {
            runCatching {
                systemExecutor.execute { runCatching(work).onFailure { host.log("BookNative: ${it.message}") } }
            }
        }
    }

    override fun apps(): List<PlasmaApp> = appRepository.apps

    private fun pinnedPackageList(): List<String> =
        prefs.getString("pinned_apps", "")?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    override fun favorites(): List<String> = pinnedPackageList()
    override fun recent(): List<String> = managedWindows.map { it.packageName }.distinct()
    override fun isFavorite(packageName: String): Boolean = isPinned(packageName)
    override fun setFavorite(packageName: String, favorite: Boolean) = setPinned(packageName, favorite)
    override fun isPinned(packageName: String): Boolean = packageName in pinnedPackageList()

    override fun setPinned(packageName: String, pinned: Boolean) {
        val current = pinnedPackageList().toMutableList()
        if (pinned) {
            if (packageName !in current) current.add(packageName)
        } else {
            current.remove(packageName)
        }
        prefs.edit().putString("pinned_apps", current.joinToString(",")).apply()
        bookUi?.refresh()
    }

    override fun pinnedApps(): List<PanelTask> = panelEntries().filter { it.pinned }

    override fun launch(packageName: String) {
        dismissPopup()
        val launchIntent = service.packageManager.getLaunchIntentForPackage(packageName) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val bounds = defaultFreeformBounds()
        runCatching {
            val opts = ActivityOptions.makeCustomAnimation(service, 0, 0).apply {
                launchDisplayId = displayId
                setLaunchBounds(bounds)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                }
                runCatching {
                    ActivityOptions::class.java
                        .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                        .invoke(this, TaskBridge.WINDOWING_MODE_FREEFORM)
                }
            }
            service.startActivity(launchIntent, opts.toBundle())
        }.onFailure {
            host.log("BookNative launch $packageName failed: ${it.message}")
            // Fallback via privileged shell am start with freeform windowing mode.
            val component = launchIntent.component?.flattenToShortString()
            if (component != null) {
                systemExecutor.execute {
                    host.privilegedExecute(
                        "am", "start",
                        "--display", displayId.toString(),
                        "--windowingMode", TaskBridge.WINDOWING_MODE_FREEFORM.toString(),
                        "-n", component,
                    )
                }
            }
        }
        handler.postDelayed({ scheduleTaskSync() }, 350L)
    }

    override fun openAppInfo(packageName: String) {
        dismissPopup()
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        openSystemSettings(intent)
    }

    override fun appInfo(packageName: String) = openAppInfo(packageName)

    override fun openSystemSettings(intent: Intent) {
        dismissPopup()
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val bounds = defaultFreeformBounds()
        runCatching {
            val opts = ActivityOptions.makeCustomAnimation(service, 0, 0).apply {
                launchDisplayId = displayId
                setLaunchBounds(bounds)
            }
            service.startActivity(intent, opts.toBundle())
        }.onFailure {
            runCatching { service.startActivity(intent) }
        }
    }

    override fun openBookSettings(page: String?) {
        dismissPopup()
        val intent = Intent(service, moe.n4tsu.dextop.VdexComposeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (page != null) putExtra("initial_page", page)
        }
        openSystemSettings(intent)
    }

    override fun openWidgetGallery() = dismissPopup()
    override fun openDesktopSettings() = openBookSettings(null)
    override fun closePanel() = dismissPopup()

    override fun showMenu(items: List<MenuItem>, rawX: Float, rawY: Float) {
        val ui = bookUi ?: return
        val view = ui.menuView(items) { dismissPopup() }
        val menuW = dp(236)
        val menuH = (items.size * dp(44) + dp(32)).coerceIn(dp(96), dp(420))
        val left = (rawX.roundToInt() - menuW / 2).coerceIn(dp(8), (width - menuW - dp(8)).coerceAtLeast(dp(8)))
        val bottom = rawY.roundToInt().coerceAtMost(workArea().bottom)
        val top = (bottom - menuH).coerceAtLeast(dp(8))
        showPopupOverlay("menu", view, Rect(left, top, left + menuW, bottom), focusable = false)
    }

    override fun leave(action: LeaveAction) {
        dismissPopup()
        when (action) {
            LeaveAction.LOGOUT -> host.switchToSystemWindowManager()
            LeaveAction.RESTART -> host.restartShell()
            LeaveAction.SHUTDOWN, LeaveAction.SLEEP -> host.stopSession()
            LeaveAction.LOCK -> systemExecutor.execute { host.privilegedExecute("input", "keyevent", "26") }
            LeaveAction.SHOW_DIALOG -> openBookPanel("power", RectF((width - dp(60)).toFloat(), (height - dp(60)).toFloat(), width.toFloat(), height.toFloat()))
        }
    }

    override fun copyToClipboard(text: String) {
        runCatching {
            service.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Vdex", text))
        }
    }

    override fun settings(): PlasmaSettings = settings

    override fun applySettings(next: PlasmaSettings) {
        settings = next
        next.save(service)
        reloadSettings()
    }

    override fun refreshTray() {
        if (!running) return
        if (trayReading) {
            trayReadAgain = true
        } else {
            trayReading = true
            systemExecutor.execute {
                val net = runCatching { systemControls.networkStatus() }.getOrNull()
                val pwr = runCatching { systemControls.powerStatus() }.getOrNull()
                handler.post {
                    trayReading = false
                    trayNetwork = net
                    trayPower = pwr
                    if (!running) return@post
                    applyTray()
                    if (trayReadAgain) {
                        trayReadAgain = false
                        refreshTray()
                    }
                }
            }
        }
        applyTray()
    }

    private fun applyTray() {
        val audio = service.getSystemService(AudioManager::class.java)
        val maxVol = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
        val vol = (audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / maxVol
        val muted = audio?.isStreamMute(AudioManager.STREAM_MUSIC) == true
        val net = trayNetwork
        val pwr = trayPower
        trayState = TrayState(
            volume = vol,
            muted = muted,
            battery = (pwr?.level ?: 1f).coerceIn(0f, 1f),
            charging = pwr?.charging == true,
            networkConnected = net?.internet ?: true,
            networkGlyph = when {
                net == null -> Glyph.NETWORK
                net.airplaneMode -> Glyph.AIRPLANE
                net.transport == PlasmaSystemControls.Transport.ETHERNET -> Glyph.ETHERNET
                net.transport == PlasmaSystemControls.Transport.WIFI -> Glyph.WIFI
                net.transport == PlasmaSystemControls.Transport.CELLULAR -> Glyph.CELLULAR
                else -> Glyph.WIFI_OFF
            },
            networkLevel = net?.wifiLevel ?: net?.cellularLevel ?: 1f,
            batterySaver = pwr?.batterySaver == true,
        )
        bookUi?.refresh()
    }

    override fun reloadIconPack() {
        appRepository.refresh {
            if (running) {
                bookUi?.notifyAppsChanged()
                bookUi?.refresh()
            }
        }
    }

    override fun openNotification(item: DextopNotification) {
        dismissPopup()
        val intent = item.contentIntent ?: DextopNotificationListener.contentIntent(item.key)
        if (intent != null) {
            runCatching {
                val opts = ActivityOptions.makeBasic().apply {
                    launchDisplayId = displayId
                    if (Build.VERSION.SDK_INT >= 34) {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                    }
                }.toBundle()
                intent.send(service, 0, null, null, null, null, opts)
            }.onFailure { launch(item.owner) }
        } else if (item.owner.isNotBlank()) {
            launch(item.owner)
        }
    }

    override fun dismissNotification(item: DextopNotification) {
        DextopNotificationListener.cancel(item.key)
        bookUi?.refresh()
    }

    // endregion

    // region BookChrome

    override fun openBookPanel(kind: String, anchor: RectF) {
        val ui = bookUi ?: return
        if (popupKind == kind) {
            dismissPopup()
            return
        }
        if (recentlyDismissed(kind)) return
        refreshTray()
        val view = ui.panelView(kind) ?: return
        val work = workArea()
        val popW = when (kind) {
            "quick", "notifications", "internet", "power" -> dp(804)
            "clock" -> dp(340)
            "taskbar" -> dp(320)
            else -> dp(420)
        }.coerceAtMost(work.width() - dp(24))
        val popH = when (kind) {
            "quick", "notifications", "internet", "power" -> dp(664)
            "clock" -> dp(380)
            "taskbar" -> dp(340)
            "media" -> dp(240)
            else -> dp(520)
        }.coerceAtMost(work.height() - dp(24))
        val left = (anchor.centerX().roundToInt() - popW / 2)
            .coerceIn(dp(12), (width - popW - dp(12)).coerceAtLeast(dp(12)))
        val bottom = ui.dockTopPx() ?: work.bottom
        val top = (bottom - popH).coerceAtLeast(work.top)
        showPopupOverlay(kind, view, Rect(left, top, left + popW, bottom), focusable = kind == "quick" || kind == "internet")
    }

    override fun primaryArea(): Rect = Rect(0, 0, width, height)
    override fun dockCovered(): Boolean = false
    override fun notifications(): List<DextopNotification> = NotificationCenter.all()
    override fun setBookFocus(wanted: Boolean) {}

    override fun grantWidgetBinding() {}

    override fun grantNotificationAccess() = background {
        val comp = DextopNotificationListener.component(service).flattenToString()
        runCatching {
            host.privilegedCommand("cmd", "notification", "allow_listener", comp)
            DextopNotificationListener.requestRebindIfNeeded(service)
        }
    }

    override fun log(message: String) = host.log("BookNative: $message")

    // endregion
}
