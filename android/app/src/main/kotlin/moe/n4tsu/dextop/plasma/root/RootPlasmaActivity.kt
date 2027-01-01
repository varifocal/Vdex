package moe.n4tsu.dextop.plasma.root

import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.Display
import android.view.FrameMetrics
import android.view.KeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import moe.n4tsu.dextop.plasma.DextopNotification
import moe.n4tsu.dextop.plasma.NotificationCenter
import moe.n4tsu.dextop.plasma.SystemUiCuller
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Zero-mirroring Root Plasma desktop host Activity.
 *
 * Renders the full-screen native wallpaper backdrop when hosted behind [RootPlasmaShell]
 * overlays (`EXTRA_BACKDROP_ONLY = true`), or hosts the complete AOSP SystemUI replacement
 * suite (Top Bar, Dock, Launcher, QS, Notifications, Power Menu, Volume OSD) standalone.
 */
class RootPlasmaActivity : ComponentActivity() {
    companion object {
        private const val TAG = "VdexRootPlasmaAct"
        const val EXTRA_BACKDROP_ONLY = "vdex_backdrop_only"
        const val EXTRA_TARGET_DISPLAY_ID = "vdex_target_display_id"
        const val EXTRA_LAUNCH_APPS = "vdex_launch_apps"
        const val EXTRA_INITIAL_PANEL = "vdex_initial_panel"
        const val EXTRA_LIGHT_THEME = "vdex_light_theme"

        @Volatile
        private var activeRef: WeakReference<RootPlasmaActivity>? = null

        internal val activeInstance: RootPlasmaActivity?
            get() = activeRef?.get()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootPlasmaActIO").apply { isDaemon = true }
    }

    private var shellState by mutableStateOf(RootPlasmaShellState())
    private val interaction = RootPlasmaInteractionState()
    private val pinnedPackages = LinkedHashSet<String>()
    private var backdropOnly = false
    private var targetDisplayId = Display.DEFAULT_DISPLAY
    private var controller: RootWindowController? = null
    private var systemBridge: RootSystemSurfaceBridge? = null
    private var metricsThread: HandlerThread? = null
    private var running = false
    private val dateFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
    private val timeFormat: java.text.DateFormat by lazy(LazyThreadSafetyMode.PUBLICATION) {
        DateFormat.getTimeFormat(applicationContext)
    }

    private val hideVolumeOsd = Runnable {
        if (shellState.volumeOsd.visible) {
            shellState = shellState.copy(volumeOsd = shellState.volumeOsd.copy(visible = false))
        }
    }
    private val hideHeadsUp = Runnable {
        if (shellState.headsUp != null) {
            shellState = shellState.copy(headsUp = null)
        }
    }

    private val notifListener: () -> Unit = {
        mainHandler.post { if (running && !backdropOnly) refreshNotifications() }
    }
    private val headsUpListener: (DextopNotification) -> Unit = { item ->
        mainHandler.post {
            if (running && !backdropOnly && !shellState.notificationsOpen) {
                shellState = shellState.copy(
                    headsUp = RootHeadsUpState(
                        key = item.key,
                        appName = item.app.ifBlank { item.owner.substringAfterLast('.') },
                        title = item.title.ifBlank { item.app },
                        text = item.text,
                    )
                )
                mainHandler.removeCallbacks(hideHeadsUp)
                mainHandler.postDelayed(hideHeadsUp, 3_500L)
            }
        }
    }

    // Receives real hardware UI+RenderThread durations only when frames are drawn (0 idle wakeups).
    private val frameMetricsListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (totalNs > 0L) {
            VdexNativeBridge.recordFrameDeltaNs(totalNs)
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            refreshStatusBar()
            mainHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeRef = WeakReference(this)
        backdropOnly = intent?.getBooleanExtra(EXTRA_BACKDROP_ONLY, false) ?: false
        val actualDisplay = display?.displayId ?: Display.DEFAULT_DISPLAY
        targetDisplayId = intent?.getIntExtra(EXTRA_TARGET_DISPLAY_ID, actualDisplay) ?: actualDisplay
        val lightTheme = intent?.getBooleanExtra(EXTRA_LIGHT_THEME, false) ?: false
        val initialPanel = parseInitialPanel(intent?.getStringExtra(EXTRA_INITIAL_PANEL))

        if (!backdropOnly && android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching { window.setHideOverlayWindows(true) }
        }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF0E131D.toInt()))
        if (!backdropOnly) {
            window.decorView.filterTouchesWhenObscured = true
        }
        SystemUiCuller.applyImmersiveChrome(window)
        VdexNativeBridge.tuneRenderThread()
        VdexNativeBridge.resetFrameStats()

        val dm = resources.displayMetrics
        val topBarPx = (36f * dm.density).toInt()
        val dockPx = (78f * dm.density).toInt()

        shellState = shellState.copy(
            displayId = targetDisplayId,
            displayWidth = dm.widthPixels,
            displayHeight = dm.heightPixels,
            topBarHeightPx = topBarPx,
            dockHeightPx = dockPx,
            darkTheme = !lightTheme,
            activePanel = initialPanel,
        )

        if (backdropOnly) {
            setContentView(
                ComposeView(this).apply {
                    setContent {
                        moe.n4tsu.dextop.plasma.PlasmaWallpaperLayer()
                    }
                }
            )
            return
        }

        val wmCtrl = RootWindowController(applicationContext, targetDisplayId)
        val sysBridge = RootSystemSurfaceBridge(applicationContext)
        controller = wmCtrl
        systemBridge = sysBridge

        setContentView(
            ComposeView(this).apply {
                setContent {
                    val onToggleLauncher = remember { { togglePanel(RootPlasmaPanel.LAUNCHER) } }
                    val onToggleNotifications = remember { { togglePanel(RootPlasmaPanel.NOTIFICATIONS) } }
                    val onToggleQs = remember { { togglePanel(RootPlasmaPanel.QUICK_SETTINGS) } }
                    val onTogglePowerMenu = remember { { togglePanel(RootPlasmaPanel.POWER_MENU) } }
                    val onShowDesktop = remember { { dismissAllPanels() } }
                    val onAppClick = remember { { entry: RootPlasmaAppEntry -> launchOrFocus(entry) } }
                    val onAppContextMenu = remember {
                        { entry: RootPlasmaAppEntry ->
                            shellState = shellState.copy(
                                activePanel = RootPlasmaPanel.NONE,
                                contextMenu = RootPlasmaContextMenuState(
                                    title = entry.label,
                                    packageName = entry.packageName,
                                    taskId = entry.runningTaskId,
                                    pinned = pinnedPackages.contains(entry.packageName),
                                ),
                            )
                        }
                    }
                    val onAppMiddleClick = remember {
                        { entry: RootPlasmaAppEntry ->
                            if (entry.runningTaskId >= 0) {
                                bgExecutor.execute { wmCtrl.closeTask(entry.runningTaskId) }
                            } else {
                                launchOrFocus(entry)
                            }
                        }
                    }
                    val onDesktopContextMenu = remember {
                        { x: Float, y: Float ->
                            shellState = shellState.copy(
                                activePanel = RootPlasmaPanel.NONE,
                                contextMenu = RootPlasmaContextMenuState(
                                    title = "Desktop",
                                    anchorX = x.toInt(),
                                    anchorY = y.toInt(),
                                ),
                            )
                        }
                    }
                    val onContextMenuAction = remember { { action: String -> handleContextMenuAction(action) } }
                    val onLauncherQueryChange = remember { { q: String -> shellState = shellState.copy(launcherQuery = q) } }
                    val onLauncherFilterChange = remember {
                        { runningOnly: Boolean -> shellState = shellState.copy(launcherFilterRunningOnly = runningOnly) }
                    }
                    val onLaunchApp = remember {
                        { entry: RootPlasmaAppEntry ->
                            shellState = shellState.copy(
                                activePanel = RootPlasmaPanel.NONE,
                                launcherQuery = "",
                                contextMenu = null,
                            )
                            launchOrFocus(entry)
                        }
                    }
                    val onPinToggle = remember { { entry: RootPlasmaAppEntry -> togglePinPackage(entry.packageName) } }
                    val onToggleQsTile = remember { { tile: RootQsTileState -> handleToggleQsTile(tile) } }
                    val onBrightnessChange = remember {
                        { lvl: Float ->
                            shellState = shellState.copy(qs = shellState.qs.copy(brightness = lvl))
                            bgExecutor.execute { sysBridge.setBrightness(lvl) }
                        }
                    }
                    val onVolumeChange = remember {
                        { stream: Int, lvl: Float ->
                            updateLocalVolume(stream, lvl)
                            bgExecutor.execute { sysBridge.setVolume(stream, lvl) }
                        }
                    }
                    val onMediaKey = remember { { code: Int -> bgExecutor.execute { sysBridge.sendMediaKey(code) } } }
                    val onScreenshot = remember {
                        {
                            dismissAllPanels()
                            bgExecutor.execute { sysBridge.takeScreenshot(targetDisplayId) }
                        }
                    }
                    val onToggleRecord = remember {
                        {
                            bgExecutor.execute {
                                sysBridge.toggleScreenRecord()
                                refreshSystemSnapshotAsync()
                            }
                        }
                    }
                    val onDismissNotification = remember {
                        { key: String ->
                            bgExecutor.execute {
                                sysBridge.dismissNotification(key)
                                refreshNotifications()
                            }
                        }
                    }
                    val onClearAllNotifications = remember {
                        {
                            bgExecutor.execute {
                                sysBridge.clearAllNotifications()
                                refreshNotifications()
                            }
                        }
                    }
                    val onDismissHeadsUp = remember { { shellState = shellState.copy(headsUp = null) } }
                    val onLockScreen = remember {
                        {
                            dismissAllPanels()
                            bgExecutor.execute { sysBridge.lockScreen() }
                        }
                    }
                    val onReboot = remember {
                        { recovery: Boolean ->
                            dismissAllPanels()
                            bgExecutor.execute { sysBridge.rebootDevice(recovery) }
                        }
                    }
                    val onDismissOverlays = remember { { dismissAllPanels() } }
                    val onExitSession = remember { { finish() } }

                    RootPlasmaDesktopHost(
                        state = shellState,
                        interaction = interaction,
                        showChrome = !backdropOnly,
                        onToggleLauncher = onToggleLauncher,
                        onToggleNotifications = onToggleNotifications,
                        onToggleQs = onToggleQs,
                        onTogglePowerMenu = onTogglePowerMenu,
                        onShowDesktop = onShowDesktop,
                        onAppClick = onAppClick,
                        onAppContextMenu = onAppContextMenu,
                        onAppMiddleClick = onAppMiddleClick,
                        onDesktopContextMenu = onDesktopContextMenu,
                        onContextMenuAction = onContextMenuAction,
                        onLauncherQueryChange = onLauncherQueryChange,
                        onLauncherFilterChange = onLauncherFilterChange,
                        onLaunchApp = onLaunchApp,
                        onPinToggle = onPinToggle,
                        onToggleQsTile = onToggleQsTile,
                        onBrightnessChange = onBrightnessChange,
                        onVolumeChange = onVolumeChange,
                        onMediaKey = onMediaKey,
                        onScreenshot = onScreenshot,
                        onToggleRecord = onToggleRecord,
                        onDismissNotification = onDismissNotification,
                        onClearAllNotifications = onClearAllNotifications,
                        onDismissHeadsUp = onDismissHeadsUp,
                        onLockScreen = onLockScreen,
                        onReboot = onReboot,
                        onDismissOverlays = onDismissOverlays,
                        onExitSession = onExitSession,
                    )
                }
            }
        )

        if (!backdropOnly) {
            NotificationCenter.addListener(notifListener)
            NotificationCenter.addPopupListener(headsUpListener)
            refreshStatusBar()
            refreshNotifications()
            loadAppsAsync(wmCtrl)
            refreshSystemSnapshotAsync()
        }

        val initialApps = intent?.getStringExtra(EXTRA_LAUNCH_APPS)
        if (!initialApps.isNullOrBlank()) {
            val packages = initialApps.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            mainHandler.postDelayed({ launchInitialApps(wmCtrl, packages) }, 400L)
        }
    }

    override fun onResume() {
        super.onResume()
        SystemUiCuller.applyImmersiveChrome(window)
        running = true
        if (metricsThread == null) {
            val ht = HandlerThread("VdexFrameMetrics").apply { start() }
            metricsThread = ht
            runCatching { window.addOnFrameMetricsAvailableListener(frameMetricsListener, Handler(ht.looper)) }
        }
        if (!backdropOnly) {
            mainHandler.removeCallbacks(clockRunnable)
            mainHandler.post(clockRunnable)
        }
    }

    override fun onPause() {
        super.onPause()
        running = false
        mainHandler.removeCallbacks(clockRunnable)
        runCatching { window.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
        metricsThread?.quitSafely()
        metricsThread = null
        val stats = VdexNativeBridge.snapshotFrameStats(16.67f)
        if (stats.sampleCount > 0) {
            Log.i(
                TAG,
                "native_framestats samples=${stats.sampleCount} p50=${"%.2f".format(stats.p50Ms)}ms " +
                    "p95=${"%.2f".format(stats.p95Ms)}ms p99=${"%.2f".format(stats.p99Ms)}ms jank=${stats.jankCount}",
            )
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!backdropOnly) {
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
            ) {
                showVolumeOsdAsync()
            }
            when (PlasmaKeyboardShortcuts.resolve(event, shellState.hasAnyPopup)) {
                PlasmaKeyboardShortcuts.Action.TOGGLE_LAUNCHER -> {
                    togglePanel(RootPlasmaPanel.LAUNCHER)
                    return true
                }
                PlasmaKeyboardShortcuts.Action.DISMISS_OVERLAYS -> {
                    dismissAllPanels()
                    return true
                }
                else -> Unit
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        running = false
        NotificationCenter.removeListener(notifListener)
        NotificationCenter.removePopupListener(headsUpListener)
        runCatching { window.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
        metricsThread?.quitSafely()
        metricsThread = null
        mainHandler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        if (activeRef?.get() === this) activeRef = null
        super.onDestroy()
    }

    private fun parseInitialPanel(raw: String?): RootPlasmaPanel = when (raw?.lowercase()) {
        "launcher" -> RootPlasmaPanel.LAUNCHER
        "qs", "quick_settings" -> RootPlasmaPanel.QUICK_SETTINGS
        "notifications", "notifs" -> RootPlasmaPanel.NOTIFICATIONS
        "power", "power_menu" -> RootPlasmaPanel.POWER_MENU
        else -> RootPlasmaPanel.NONE
    }

    private fun togglePanel(target: RootPlasmaPanel) {
        val next = if (shellState.activePanel == target) RootPlasmaPanel.NONE else target
        shellState = shellState.copy(
            activePanel = next,
            contextMenu = null,
            launcherQuery = if (next == RootPlasmaPanel.LAUNCHER) shellState.launcherQuery else "",
        )
        if (next == RootPlasmaPanel.QUICK_SETTINGS) {
            refreshSystemSnapshotAsync()
        } else if (next == RootPlasmaPanel.NOTIFICATIONS) {
            refreshNotifications()
        }
    }

    private fun dismissAllPanels() {
        if (shellState.hasAnyPopup) {
            shellState = shellState.copy(
                activePanel = RootPlasmaPanel.NONE,
                contextMenu = null,
                launcherQuery = "",
            )
        }
    }

    private fun handleToggleQsTile(tile: RootQsTileState) {
        if (tile.id == "dark_theme") {
            shellState = shellState.copy(darkTheme = !shellState.darkTheme)
        }
        val sysBridge = systemBridge ?: return
        bgExecutor.execute {
            sysBridge.toggleTile(tile)
            refreshSystemSnapshotAsync()
        }
    }

    private fun updateLocalVolume(stream: Int, level: Float) {
        val cur = shellState.qs
        val nextQs = when (stream) {
            AudioManager.STREAM_RING -> cur.copy(ringVolume = level)
            AudioManager.STREAM_ALARM -> cur.copy(alarmVolume = level)
            else -> cur.copy(mediaVolume = level)
        }
        shellState = shellState.copy(qs = nextQs)
    }

    private fun showVolumeOsdAsync() {
        val sysBridge = systemBridge ?: return
        bgExecutor.execute {
            val osd = sysBridge.readMediaVolume()
            mainHandler.post {
                if (!running) return@post
                shellState = shellState.copy(volumeOsd = osd)
                mainHandler.removeCallbacks(hideVolumeOsd)
                mainHandler.postDelayed(hideVolumeOsd, 2_200L)
            }
        }
    }

    private fun refreshSystemSnapshotAsync() {
        val sysBridge = systemBridge ?: return
        val dark = shellState.darkTheme
        bgExecutor.execute {
            val snap = runCatching { sysBridge.readFullSnapshot(dark) }.getOrNull() ?: return@execute
            mainHandler.post {
                if (isDestroyed) return@post
                shellState = shellState.copy(
                    qs = snap.qs,
                    topBar = shellState.topBar.copy(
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
        val sysBridge = systemBridge ?: return
        bgExecutor.execute {
            val list = sysBridge.readNotifications()
            mainHandler.post {
                if (isDestroyed) return@post
                if (shellState.notifications != list || shellState.topBar.notificationCount != list.size) {
                    shellState = shellState.copy(
                        notifications = list,
                        topBar = shellState.topBar.copy(notificationCount = list.size),
                    )
                }
            }
        }
    }

    private fun togglePinPackage(packageName: String) {
        if (!pinnedPackages.remove(packageName)) {
            pinnedPackages.add(packageName)
        }
        val byPkg = shellState.allApps.associateBy { it.packageName }
        val dock = pinnedPackages.mapNotNull { byPkg[it] }
        if (dock.isNotEmpty()) {
            shellState = shellState.copy(dockApps = dock)
        }
    }

    private fun handleContextMenuAction(action: String) {
        val menu = shellState.contextMenu ?: return
        shellState = shellState.copy(contextMenu = null)
        if (action == "pin" && menu.packageName != null) {
            togglePinPackage(menu.packageName)
            return
        }
        val wmCtrl = controller ?: return
        val work = RootWorkspaceGeometry.workArea(
            shellState.displayWidth,
            shellState.displayHeight,
            shellState.topBarHeightPx,
            shellState.dockHeightPx,
        )
        bgExecutor.execute {
            when (action) {
                "open" -> {
                    if (menu.taskId >= 0) {
                        wmCtrl.focusTask(menu.taskId)
                    } else if (menu.packageName != null) {
                        wmCtrl.launchApp(menu.packageName, work, shellState.windows.size)
                    }
                }
                "snap_left" -> RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_LEFT)
                    ?.let { wmCtrl.resizeTask(menu.taskId, it) }
                "snap_right" -> RootWorkspaceGeometry.snapBounds(work, VdexNativeBridge.SNAP_RIGHT)
                    ?.let { wmCtrl.resizeTask(menu.taskId, it) }
                "close" -> wmCtrl.closeTask(menu.taskId)
            }
        }
    }

    private fun launchInitialApps(wmCtrl: RootWindowController, packages: List<String>) {
        val work = RootWorkspaceGeometry.workArea(
            shellState.displayWidth,
            shellState.displayHeight,
            shellState.topBarHeightPx,
            shellState.dockHeightPx,
        )
        bgExecutor.execute {
            packages.forEachIndexed { idx, pkg ->
                val ok = wmCtrl.launchApp(pkg, work, idx)
                Log.i(TAG, "launched initial app pkg=$pkg display=$targetDisplayId ok=$ok")
                Thread.sleep(350L)
            }
        }
    }

    private fun launchOrFocus(entry: RootPlasmaAppEntry) {
        val wmCtrl = controller ?: return
        val work = RootWorkspaceGeometry.workArea(
            shellState.displayWidth,
            shellState.displayHeight,
            shellState.topBarHeightPx,
            shellState.dockHeightPx,
        )
        val cascadeIdx = shellState.windows.size
        bgExecutor.execute {
            if (entry.runningTaskId >= 0) {
                wmCtrl.focusTask(entry.runningTaskId)
            } else {
                wmCtrl.launchApp(entry.packageName, work, cascadeIdx)
            }
        }
    }

    private fun loadAppsAsync(wmCtrl: RootWindowController) {
        bgExecutor.execute {
            val apps = wmCtrl.loadLaunchableApps()
            val initialPinned = apps.take(6)
            mainHandler.post {
                if (!isDestroyed) {
                    if (pinnedPackages.isEmpty()) {
                        initialPinned.forEach { pinnedPackages.add(it.packageName) }
                    }
                    shellState = shellState.copy(allApps = apps, dockApps = initialPinned)
                }
            }
        }
    }

    private fun refreshStatusBar() {
        bgExecutor.execute {
            val now = Date()
            val clock = synchronized(timeFormat) { timeFormat.format(now) }
            val date = synchronized(dateFormat) { dateFormat.format(now) }
            val batteryIntent = runCatching {
                applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            val pct = if (level >= 0) (level * 100) / scale else 100
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            mainHandler.post {
                if (isDestroyed) return@post
                val cur = shellState.topBar
                if (cur.clockText != clock || cur.dateText != date || cur.batteryPct != pct || cur.charging != charging) {
                    shellState = shellState.copy(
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
}
