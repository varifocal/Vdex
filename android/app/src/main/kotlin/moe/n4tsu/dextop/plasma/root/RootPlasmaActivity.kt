package moe.n4tsu.dextop.plasma.root

import android.content.Intent
import android.content.IntentFilter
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import moe.n4tsu.dextop.plasma.SystemUiCuller
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Zero-mirroring Root Plasma desktop host Activity.
 *
 * When started by [RootPlasmaShell] with [EXTRA_BACKDROP_ONLY]=true, renders only
 * Plasma's native wallpaper behind freeform Android apps while [RootPlasmaShell]
 * floats Top Bar and Dock overlays above apps. When started standalone (e.g., offscreen
 * verification), hosts the full Root Plasma desktop directly on the assigned display.
 */
class RootPlasmaActivity : ComponentActivity() {
    companion object {
        private const val TAG = "VdexRootPlasmaAct"
        const val EXTRA_BACKDROP_ONLY = "vdex_backdrop_only"
        const val EXTRA_TARGET_DISPLAY_ID = "vdex_target_display_id"
        const val EXTRA_LAUNCH_APPS = "vdex_launch_apps"

        @Volatile
        internal var activeInstance: RootPlasmaActivity? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootPlasmaActIO").apply { isDaemon = true }
    }

    private var shellState by mutableStateOf(RootPlasmaShellState())
    private val interaction = RootPlasmaInteractionState()
    private var backdropOnly = false
    private var targetDisplayId = Display.DEFAULT_DISPLAY
    private var controller: RootWindowController? = null
    private var metricsThread: HandlerThread? = null
    private var running = false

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
        activeInstance = this
        backdropOnly = intent?.getBooleanExtra(EXTRA_BACKDROP_ONLY, false) ?: false
        val actualDisplay = display?.displayId ?: Display.DEFAULT_DISPLAY
        targetDisplayId = intent?.getIntExtra(EXTRA_TARGET_DISPLAY_ID, actualDisplay) ?: actualDisplay

        SystemUiCuller.applyImmersiveChrome(window)
        VdexNativeBridge.tuneRenderThread()
        VdexNativeBridge.resetFrameStats()

        val dm = resources.displayMetrics
        val topBarPx = (34f * dm.density).toInt()
        val dockPx = (78f * dm.density).toInt()

        shellState = shellState.copy(
            displayId = targetDisplayId,
            displayWidth = dm.widthPixels,
            displayHeight = dm.heightPixels,
            topBarHeightPx = topBarPx,
            dockHeightPx = dockPx,
        )

        val wmCtrl = RootWindowController(applicationContext, targetDisplayId)
        controller = wmCtrl

        setContentView(
            ComposeView(this).apply {
                setContent {
                    RootPlasmaDesktopHost(
                        state = shellState,
                        interaction = interaction,
                        showChrome = !backdropOnly,
                        onToggleLauncher = {
                            shellState = shellState.copy(
                                launcherOpen = !shellState.launcherOpen,
                                qsOpen = false,
                                contextMenu = null,
                            )
                        },
                        onToggleQs = {
                            shellState = shellState.copy(
                                qsOpen = !shellState.qsOpen,
                                launcherOpen = false,
                                contextMenu = null,
                            )
                        },
                        onAppClick = { entry -> launchOrFocus(entry) },
                        onAppContextMenu = { entry ->
                            shellState = shellState.copy(
                                launcherOpen = false,
                                qsOpen = false,
                                contextMenu = RootPlasmaContextMenuState(
                                    title = entry.label,
                                    packageName = entry.packageName,
                                    taskId = entry.runningTaskId,
                                ),
                            )
                        },
                        onAppMiddleClick = { entry ->
                            if (entry.runningTaskId >= 0) {
                                bgExecutor.execute { controller?.closeTask(entry.runningTaskId) }
                            } else {
                                launchOrFocus(entry)
                            }
                        },
                        onDesktopContextMenu = { x, y ->
                            shellState = shellState.copy(
                                launcherOpen = false,
                                qsOpen = false,
                                contextMenu = RootPlasmaContextMenuState(
                                    title = "Desktop",
                                    anchorX = x.toInt(),
                                    anchorY = y.toInt(),
                                ),
                            )
                        },
                        onContextMenuAction = { action -> handleContextMenuAction(action) },
                        onLaunchApp = { entry ->
                            shellState = shellState.copy(launcherOpen = false, contextMenu = null)
                            launchOrFocus(entry)
                        },
                        onDismissOverlays = {
                            if (shellState.launcherOpen || shellState.qsOpen || shellState.contextMenu != null) {
                                shellState = shellState.copy(
                                    launcherOpen = false,
                                    qsOpen = false,
                                    contextMenu = null,
                                )
                            }
                        },
                        onExitSession = { finish() },
                    )
                }
            }
        )

        if (!backdropOnly) {
            refreshStatusBar()
            loadAppsAsync(wmCtrl)
        }

        val initialApps = intent?.getStringExtra(EXTRA_LAUNCH_APPS)
        if (!initialApps.isNullOrBlank()) {
            val packages = initialApps.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            mainHandler.postDelayed({
                launchInitialApps(wmCtrl, packages)
            }, 400L)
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
            val overlayOpen = shellState.launcherOpen || shellState.qsOpen || shellState.contextMenu != null
            when (PlasmaKeyboardShortcuts.resolve(event, overlayOpen)) {
                PlasmaKeyboardShortcuts.Action.TOGGLE_LAUNCHER -> {
                    shellState = shellState.copy(
                        launcherOpen = !shellState.launcherOpen,
                        qsOpen = false,
                        contextMenu = null,
                    )
                    return true
                }
                PlasmaKeyboardShortcuts.Action.DISMISS_OVERLAYS -> {
                    shellState = shellState.copy(launcherOpen = false, qsOpen = false, contextMenu = null)
                    return true
                }
                else -> Unit
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleContextMenuAction(action: String) {
        val menu = shellState.contextMenu ?: return
        shellState = shellState.copy(contextMenu = null)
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

    override fun onDestroy() {
        running = false
        runCatching { window.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
        metricsThread?.quitSafely()
        metricsThread = null
        mainHandler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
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
            val pinned = apps.take(6)
            mainHandler.post {
                if (!isDestroyed) {
                    shellState = shellState.copy(allApps = apps, dockApps = pinned)
                }
            }
        }
    }

    private fun refreshStatusBar() {
        val now = Date()
        val clock = DateFormat.getTimeFormat(this).format(now)
        val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
        val batteryIntent = runCatching {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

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
