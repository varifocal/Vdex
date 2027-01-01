package moe.n4tsu.dextop

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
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
import moe.n4tsu.dextop.ui.HyperGameOverlayPanel

/**
 * Ultra-lean standalone foreground service for Hyper Game Mode.
 *
 * Keeps zero desktop/accessibility UI running:
 * - While Quick Overlay is closed: ZERO Compose trees, ZERO WindowManager views for the panel,
 *   ZERO polling.
 * - On `Power + VolUp x2` (`ACTION_HYPER_OVERLAY_TOGGLE` from `vdex_panicd`): attaches the
 *   M3 Expressive Quick Overlay on-demand and temporarily unlocks the optional persistent HUD
 *   so it can be dragged; locks it back to click-through the instant the overlay closes.
 * - On `Power + VolUp + VolDown x3` (`ACTION_PANIC_STOP`): cleans up and stops immediately.
 */
class HyperGameOverlayService : Service() {

    companion object {
        private const val TAG = "VdexHyperOverlaySvc"
        private const val CHANNEL_ID = "vdex_hyper_game_channel"
        private const val NOTIF_ID = 7912
        private const val EXTRA_TARGET_PKG = "target_pkg"
        private const val EXTRA_TARGET_LABEL = "target_label"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeInstance: HyperGameOverlayService? = null

        fun stopClampGuardNow() {
            activeInstance?.stopClampGuard()
        }

        fun start(context: Context, targetPkg: String, targetLabel: String) {
            val intent = Intent(context, HyperGameOverlayService::class.java).apply {
                putExtra(EXTRA_TARGET_PKG, targetPkg)
                putExtra(EXTRA_TARGET_LABEL, targetLabel)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                Log.w(TAG, "failed to start HyperGameOverlayService: ${it.message}")
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, HyperGameOverlayService::class.java)) }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    private var targetPkg = ""
    private var targetLabel = ""

    private var overlayView: ComposeView? = null
    private var overlayOwner: OverlayLifecycleOwner? = null

    private var hudView: HyperGameHudView? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var clampGuardThread: Thread? = null
    @Volatile private var guardRunning = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PanicDaemonController.ACTION_HYPER_OVERLAY_TOGGLE -> {
                    mainHandler.post { toggleOverlay() }
                }
                PanicDaemonController.ACTION_PANIC_STOP -> {
                    mainHandler.post {
                        detachOverlay()
                        detachHud()
                        stopSelf()
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        activeInstance = this
        wm = getSystemService(WindowManager::class.java)
        startMinimalForeground()
        val filter = IntentFilter().apply {
            addAction(PanicDaemonController.ACTION_HYPER_OVERLAY_TOGGLE)
            addAction(PanicDaemonController.ACTION_PANIC_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        targetPkg = intent?.getStringExtra(EXTRA_TARGET_PKG).orEmpty().ifBlank {
            HyperGameModeController.activeTargetPackage
        }
        targetLabel = intent?.getStringExtra(EXTRA_TARGET_LABEL).orEmpty().ifBlank {
            HyperGameModeController.activeTargetLabel
        }
        if (HyperGameModeController.isPersistentHudEnabled(this)) {
            attachHud()
        } else {
            detachHud()
        }
        startClampGuard()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) activeInstance = null
        stopClampGuard()
        runCatching { unregisterReceiver(receiver) }
        detachOverlay()
        detachHud()
        super.onDestroy()
    }

    private fun startClampGuard() {
        if (guardRunning) return
        guardRunning = true
        clampGuardThread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            // Initial re-check shortly after game launch to beat OEM PowerHAL/GOS launch hooks.
            try {
                Thread.sleep(2500L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            while (guardRunning) {
                runCatching { HyperGameModeController.runClampGuardOnce(applicationContext) }
                try {
                    Thread.sleep(1500L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "VdexHyperClampGuard").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopClampGuard() {
        guardRunning = false
        val t = clampGuardThread
        clampGuardThread = null
        t?.interrupt()
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(250L) }
        }
    }

    private fun startMinimalForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Hyper Game Mode",
                    NotificationManager.IMPORTANCE_MIN,
                ).apply {
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                }
                nm?.createNotificationChannel(ch)
            }
        }
        val notif = (if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Hyper Game Mode")
            .setContentText("Power+VolUp x2: Overlay · 3-Btn x3: Exit")
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIF_ID,
                    notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }
    }

    private fun toggleOverlay() {
        if (overlayView != null) {
            detachOverlay()
        } else {
            attachOverlay()
        }
    }

    private fun attachOverlay() {
        if (overlayView != null) return
        val owner = OverlayLifecycleOwner()
        owner.moveToResumed()
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                HyperGameOverlayPanel(
                    context = this@HyperGameOverlayService,
                    gameLabel = targetLabel,
                    persistentHudEnabled = HyperGameModeController.isPersistentHudEnabled(this@HyperGameOverlayService),
                    onTogglePersistentHud = { enabled ->
                        HyperGameModeController.setPersistentHudEnabled(this@HyperGameOverlayService, enabled)
                        if (enabled) {
                            attachHud()
                            setHudDraggable(true)
                        } else {
                            detachHud()
                        }
                    },
                    onDismiss = { detachOverlay() },
                    onAttendCall = {
                        detachOverlay()
                        detachHud()
                        Thread {
                            HyperGameModeController.exitToAndroid(this@HyperGameOverlayService, attendCall = true)
                        }.start()
                    },
                    onExitAndCloseGame = {
                        detachOverlay()
                        detachHud()
                        Thread {
                            HyperGameModeController.exitToAndroid(this@HyperGameOverlayService, attendCall = false)
                        }.start()
                    },
                )
            }
        }
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "VdexHyperOverlay"
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        runCatching {
            wm.addView(view, params)
            overlayView = view
            overlayOwner = owner
            // Unlock persistent HUD for dragging while the Quick Overlay is open, and bring HUD on top!
            setHudDraggable(true)
        }.onFailure {
            owner.destroy()
            Log.w(TAG, "failed to attach HyperGameOverlay: ${it.message}")
        }
    }

    private fun detachOverlay() {
        val view = overlayView
        val owner = overlayOwner
        overlayView = null
        overlayOwner = null
        if (view != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
        owner?.destroy()
        // Immediately restore HUD to 100% click-through when Quick Overlay closes.
        setHudDraggable(false)
    }

    private fun attachHud() {
        if (hudView != null) return
        val (savedX, savedY) = HyperGameModeController.getHudPosition(this)
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val clickThrough = overlayView == null
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            if (clickThrough) baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else baseFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
            title = "VdexHyperHud"
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val view = HyperGameHudView(
            context = this,
            targetPackageProvider = { targetPkg },
            onDragMoved = { dx, dy ->
                val p = hudParams ?: return@HyperGameHudView
                val dm = resources.displayMetrics
                p.x = (p.x + dx).coerceIn(0, (dm.widthPixels - 120).coerceAtLeast(0))
                p.y = (p.y + dy).coerceIn(0, (dm.heightPixels - 40).coerceAtLeast(0))
                hudView?.let { v -> runCatching { wm.updateViewLayout(v, p) } }
            },
            onDragFinished = {
                hudParams?.let { p -> HyperGameModeController.saveHudPosition(this, p.x, p.y) }
            },
        )
        view.setDraggable(!clickThrough)
        runCatching {
            wm.addView(view, params)
            hudView = view
            hudParams = params
            view.startSampling()
        }.onFailure {
            Log.w(TAG, "failed to attach HyperGameHud: ${it.message}")
        }
    }

    private fun setHudDraggable(draggable: Boolean) {
        val view = hudView ?: return
        val params = hudParams ?: return
        view.setDraggable(draggable)
        val newFlags = if (draggable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (params.flags != newFlags) {
            params.flags = newFlags
            // When unlocked for dragging while overlay is open, re-add above the overlay so touches reach it!
            if (draggable && overlayView != null) {
                runCatching {
                    wm.removeViewImmediate(view)
                    wm.addView(view, params)
                }
            } else {
                runCatching { wm.updateViewLayout(view, params) }
            }
        }
    }

    private fun detachHud() {
        val view = hudView
        hudView = null
        hudParams = null
        if (view != null) {
            view.stopSampling()
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val viewModelStore = ViewModelStore()
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

        init {
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun moveToResumed() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            viewModelStore.clear()
        }
    }
}
