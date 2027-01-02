package moe.n4tsu.dextop.plasma

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.InputDevice
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import moe.n4tsu.dextop.DisplayEnvironmentSettings
import org.json.JSONArray
import org.json.JSONObject
import moe.n4tsu.dextop.VirtualDisplayPlatform
import moe.n4tsu.dextop.chooseMirrorRefreshRate
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Dextop Plasma v2: a compositing window manager.
 *
 * The whole Dextop display is covered by one Dextop-drawn surface (desktop,
 * windows, panel, popups).  Every application runs on its own private
 * virtual display whose output is shown in a TextureView inside a Breeze
 * window; touches, mouse and keys are injected into that application
 * display.  Because the windows are Dextop's own views, dragging, resizing
 * and every KWin-style animation run at full frame rate with live content.
 */
internal abstract class CompositedWindowShell(
    private val service: Context,
    override val displayId: Int,
    displayWidth: Int,
    displayHeight: Int,
    private val densityDpi: Int,
    private val host: DesktopShell.Host,
    /** See DesktopEnvironment.fullscreenApplicationDisplays. */
    private val fullscreenAppDisplays: Boolean = false,
    /** See DesktopEnvironment.passivePlasmaShellFocus. */
    private val passiveShellFocus: Boolean = false,
    /** See DesktopEnvironment.maxRateApplicationDisplays. */
    private val maxRateAppDisplays: Boolean = false,
    /** See DesktopEnvironment.plasmaApplicationOverlay. */
    private val applicationOverlay: Boolean = false,
    /** See DesktopEnvironment.privateApplicationDisplays. */
    private val privateAppDisplays: Boolean = false,
    private val autoMode: Boolean,
    /** Dextop Book: Material 3 Expressive chrome (see Book.kt) instead of Plasma's. */
    private val book: Boolean = false,
) : DesktopShell, V2WindowHost, PanelHost, LauncherHost, AutoUiHost, BookHost, BookChrome {

    companion object {
        private const val TAG = "DextopPlasmaV2"
        /** Material 3 motion curves for Book. */
        private val BOOK_EMPHASIZED = android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)
        private val BOOK_DECELERATE = android.view.animation.PathInterpolator(.05f, .7f, .1f, 1f)
        private val BOOK_ACCELERATE = android.view.animation.PathInterpolator(.3f, 0f, .8f, .15f)
        private const val PREFS = "dextop_plasma"
        private const val POLL_INTERVAL_MS = 1_600L
        /** A minimized window's scale at its taskbar icon. */
        private const val MINIMIZED_SCALE = .08f
        private const val IDLE_POLL_INTERVAL_MS = 4_500L
        /** Unchanged polls (3 s at the full rate) before slowing down. */
        private const val QUIET_POLLS = 3
        private const val EMPTY_CLOSE_MS = 900L
        /** See lateDisplayRelease: past the system's one-second destroy timeout for a removed task. */
        private const val CLOSED_TASK_DISPLAY_LINGER_MS = 1_300L
        private const val LAUNCH_TIMEOUT_MS = 12_000L
        private const val LAUNCH_FALLBACK_CHECK_MS = 1_800L
        /** How long a task must stay over a window's own before it gets a window of its own. */
        private const val STACKED_SPLIT_MS = 600L
        private const val INJECT_ASYNC = 0
        private const val DISPLAY_IME_POLICY_LOCAL = 0
        private const val DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1
    }

    // region state
    private val handler = Handler(Looper.getMainLooper())
    private val displayContext: Context = service.createDisplayContext(
        service.getSystemService(DisplayManager::class.java).getDisplay(displayId)
            ?: error(moe.n4tsu.dextop.InlineStrings.format(moe.n4tsu.dextop.localText("uiDextopDisplay0IsUnavailable"), displayId)),
    )
    private val layer = OverlayLayer(
        displayContext,
        TAG,
        if (applicationOverlay) {
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        },
        displayOverlayService = if (autoMode) service as? android.accessibilityservice.AccessibilityService else null,
    )
    private val bridge = TaskBridge(host::privilegedService, TAG) { args -> host.privilegedCommand(*args) }
    private val appRepository = PlasmaAppRepository(service)
    private val prefs = service.getSharedPreferences(if (autoMode) "dextop_auto_runtime" else PREFS, Context.MODE_PRIVATE)
    private fun safeSingleExecutor(name: String): java.util.concurrent.ExecutorService =
        java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
            { Thread(it, name) },
            java.util.concurrent.ThreadPoolExecutor.DiscardPolicy(),
        )
    private val wmExecutor = safeSingleExecutor("DextopPlasmaV2WM")
    private val inputExecutor = java.util.concurrent.ThreadPoolExecutor(
        1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue(),
        { runnable ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
                runnable.run()
            }, "DextopPlasmaV2Input")
        },
        java.util.concurrent.ThreadPoolExecutor.DiscardPolicy(),
    )
    private val systemExecutor = safeSingleExecutor("DextopPlasmaV2System")
    private val systemControls by lazy { PlasmaSystemControls(service) { arguments -> host.privilegedCommand(*arguments) } }
    private val gamingMode by lazy { GamingModeController(service, systemExecutor) { arguments -> host.privilegedCommand(*arguments) } }
    private var gamingAutoCaptured = false
    private val trayWorker by lazy { TrayWorker(systemExecutor, handler) }
    /** Keeps the tray icons current between popups. */
    private val trayReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (running) handler.post {
                refreshTray()
                if (intent.action == "android.media.VOLUME_CHANGED_ACTION" &&
                    intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == AudioManager.STREAM_MUSIC) {
                    onVolumeChanged()
                }
            }
        }
    }
    private val displayPlatform by lazy { VirtualDisplayPlatform.inspect() }
    private val displayService by lazy { host.privilegedService("display", VirtualDisplayPlatform.MANAGER_INTERFACE) }
    private val inputService by lazy { host.privilegedService("input", "android.hardware.input.IInputManager") }
    private val injectMethod by lazy {
        Class.forName("android.hardware.input.IInputManager")
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }
    private val setEventDisplay by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }
    private val motionFactory = MotionEventFactory()
    private val getEventDisplay by lazy { InputEvent::class.java.getMethod("getDisplayId") }
    private val windowService by lazy { host.privilegedService("window", "android.view.IWindowManager") }

    private var width = displayWidth
    private var height = displayHeight
    final override var settings: PlasmaSettings = PlasmaSettings.load(service)
        private set
    final override var palette: PlasmaPalette = resolveAutoPalette()
        private set

    private val windows = ArrayList<V2Window>()
    private var nextWindowId = 1
    private var activeId = -1
    private var currentDesktop = 0
    private var running = false
    private var peeking = false
    private val desktopMinimizedIds = ArrayList<Int>()
    private var trayState = TrayState(.5f, false, 1f, false, true)
    /** Tasks already pulled (or attempted) into a window; never retried. */
    private val adoptedTaskIds = HashSet<Int>()

    private lateinit var root: FrameLayout
    private val wallpaper by lazy { WallpaperView(displayContext) }
    private lateinit var dim: View
    private lateinit var windowsLayer: FrameLayout
    private lateinit var snapPreview: SnapPreviewView
    private lateinit var overviewChrome: FrameLayout
    private lateinit var popupLayer: FrameLayout

    private var volumeOsd: android.widget.TextView? = null
    private val hideVolumeOsd = Runnable {
        volumeOsd?.let { root.removeView(it) }
        volumeOsd = null
    }

    override fun onVolumeChanged() {
        if (!running || !::root.isInitialized) return
        handler.removeCallbacks(hideVolumeOsd)
        val audio = service.getSystemService(AudioManager::class.java)
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        bookUi?.let { ui ->
            ui.showVolume(level, audio.isStreamMute(AudioManager.STREAM_MUSIC))
            refreshTray()
            return
        }
        val label = volumeOsd ?: android.widget.TextView(displayContext).apply {
            gravity = Gravity.CENTER
            textSize = 18f
            setTextColor(palette.text)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(palette.popup)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), palette.separator)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isFocusable = false
            isClickable = false
            root.addView(this, FrameLayout.LayoutParams(dp(260), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(24)
            })
            volumeOsd = this
        }
        label.text = t("nativeVolume") + "  " +
            if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) "0%" else percentText(level)
        label.bringToFront()
        refreshTray()
        handler.postDelayed(hideVolumeOsd, 1800L)
    }

    private var autoUi: DextopAutoView? = null
    override val workspace = AutoWorkspace().apply {
        resize(service.getSharedPreferences("dextop_auto_ui",Context.MODE_PRIVATE).getFloat("split_ratio",.5f))
    }
    override val autoPalette get() = palette
    private var autoMediaInfo: PlasmaSystemControls.MediaInfo? = null
    private var autoStatusBusy = false
    private var pendingAutoPane: Int? = null
    private var autoRelayoutPending = false
    private val autoStatusTicker = object : Runnable {
        override fun run() {
            if (!running || !autoMode) return
            updateAutoStatus()
            handler.postDelayed(this, 10_000L)
        }
    }

    override fun showHome(): Boolean {
        if (!autoMode) return false
        autoUi?.showHome()
        return true
    }
    private fun resolveAutoPalette(): PlasmaPalette {
        if (book) return BookTheme.palette(service, settings)
        if (!autoMode) return PlasmaTheme.resolve(service, settings)
        val scheme = service.getSharedPreferences("dextop_auto_ui", Context.MODE_PRIVATE).getString("theme","system") ?: "system"
        return PlasmaTheme.resolve(service, settings.copy(colorScheme=scheme))
    }
    private fun buildAutoUi() {
        val view = DextopAutoView(displayContext,this)
        autoUi = view
        root.addView(view,FrameLayout.LayoutParams(-1,-1))
        // Give the shell a moment to lay out before the previous applications come back.
        handler.postDelayed({ restoreAutoSession() }, 400L)
        view.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            if (!autoRelayoutPending) {
                autoRelayoutPending = true
                handler.post {
                    autoRelayoutPending = false
                    if (running) layoutAutoWorkspace()
                }
            }
        }
        refreshTray()
        view.showHome()
        handler.post(autoStatusTicker)
    }
    /** Android applications and the Linux containers' applications; internal Linux placeholders are left out. */
    override fun applications(): List<PlasmaApp> = apps().filter {
        true
    }
    override fun tasks(): List<AutoTask> = windows.filter { !it.closing }.sortedByDescending { it.lastActivated }
        .map { AutoTask(it.id,it.title,it.icon,it.packageName) }
    override fun launchAuto(packageName: String,pane: Int?) {
        // An app already open on the phone is taken over as it is, not started again.
        autoPhoneTasks().firstOrNull { it.packageName == packageName }?.let {
            autoAdoptPhoneTask(it, pane)
            autoUi?.hidePage()
            return
        }
        if (pane != null) workspace.focus(pane)
        pendingAutoPane = pane ?: workspace.focusedPane
        launch(packageName)
        pendingAutoPane = null
        layoutAutoWorkspace()
    }
    override fun selectAuto(id: Int) {
        windows.firstOrNull { it.id==id }?.let(::activate)
        layoutAutoWorkspace()
    }
    override fun focusAuto(pane: Int) {
        workspace.focus(pane)
        workspace.active()?.let { id -> windows.firstOrNull { it.id==id }?.let(::activate) }
        autoUi?.refreshChrome()
    }
    override fun closeAuto(id: Int) { windows.firstOrNull { it.id==id }?.let(::close) }
    override fun splitAuto() {
        if (!workspace.split) workspace.enableSplit()
        layoutAutoWorkspace()
        if (workspace.secondary==null) autoUi?.showPage("apps",if(workspace.primary==null) 0 else 1)
        else autoUi?.hidePage()
    }
    override fun singleAuto(pane: Int) {
        workspace.focus(pane);workspace.single();layoutAutoWorkspace()
        workspace.active()?.let(::selectAuto)
    }
    override fun swapAuto() { workspace.swap();layoutAutoWorkspace() }
    override fun resizeAuto(ratio: Float,final: Boolean) {
        workspace.resize(ratio)
        if (final) service.getSharedPreferences("dextop_auto_ui",Context.MODE_PRIVATE).edit().putFloat("split_ratio",workspace.ratio).apply()
        layoutAutoWorkspace(resizeDisplays=final)
    }
    override fun autoBack() {
        val target = workspace.active()?.let { id -> windows.firstOrNull { it.id==id }?.displayId } ?: return
        if (target>=0) host.privilegedExecute("input","-d",target.toString(),"keyevent","4")
    }
    override fun autoVolume(direction: Int) {
        service.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC,direction,0)
        onVolumeChanged()
    }
    override fun autoMedia(key: Int) { systemControls.mediaKey(key);handler.postDelayed({ updateAutoStatus() },400L) }
    /** Auto draws over the whole Surface; the host's floating template buttons may overlap it. */
    override fun setAutoViewport(left: Float, top: Float, right: Float, bottom: Float) {}
    /**
     * The Auto workspace as it is now: each application's task and pane, the split and the
     * focused pane. Saved on every change, so even a crashed Dextop process can be restored.
     */
    private var autoRestorePending = true

    private fun saveAutoSession(snapshot: List<V2Window> = windows) {
        // Until the previous session is back, an empty start must not overwrite it.
        if (!autoMode || autoRestorePending) return
        val apps = org.json.JSONArray()
        snapshot.filter { !it.closing && true }
            .sortedBy { it.lastActivated }
            .forEach { window ->
                apps.put(org.json.JSONObject()
                    .put("package", window.packageName)
                    .put("task", window.taskId)
                    .put("pane", when (window.id) { workspace.primary -> 0; workspace.secondary -> 1; else -> -1 }))
            }
        val state = org.json.JSONObject().put("apps", apps).put("split", workspace.split).put("focus", workspace.focusedPane)
        prefs.edit().putString("auto_session", state.toString()).apply()
    }

    /** Reopens the previous Auto workspace: running tasks are taken over, missing ones relaunched. */
    private fun restoreAutoSession() {
        if (!autoMode || !running) return
        if (windows.isNotEmpty()) { autoRestorePending = false; return }
        val state = runCatching { org.json.JSONObject(prefs.getString("auto_session", null).orEmpty()) }.getOrNull()
        val saved = state?.optJSONArray("apps")
        if (state == null || saved == null) { autoRestorePending = false; return }
        val entries = (0 until saved.length()).mapNotNull { saved.optJSONObject(it) }
            .map { Triple(it.optString("package"), it.optInt("task", -1), it.optInt("pane", -1)) }
            .filter { it.first.isNotEmpty() && service.packageManager.getLaunchIntentForPackage(it.first) != null }
        if (entries.isEmpty()) { autoRestorePending = false; return }
        wmExecutor.execute {
            val manager = service.getSystemService(DisplayManager::class.java)
            val alive = manager.displays.flatMap { display -> runCatching { bridge.tasks(display.displayId) }.getOrDefault(emptyList()) }
                .filter { it.activityType == TaskBridge.ACTIVITY_TYPE_STANDARD }
            handler.post {
                autoRestorePending = false
                if (!running || windows.isNotEmpty()) return@post
                // Background apps first, then the panes, so the panes end up as saved.
                for ((packageName, taskId, pane) in entries.sortedBy { it.third }) {
                    if (pane == 1) workspace.enableSplit()
                    pendingAutoPane = pane.takeIf { it >= 0 }
                    val task = alive.firstOrNull { it.taskId == taskId }
                        ?: alive.firstOrNull { it.packageName == packageName && it.taskId !in adoptedTaskIds }
                    // createWindow, not launch(): launch() closes the open page, which would undo
                    // whatever the user opened in the moments since connecting.
                    if (task != null) {
                        adoptedTaskIds += task.taskId
                        createWindow(packageName, smartPlacement(), adoptTask = task)
                    } else createWindow(packageName, smartPlacement())
                    pendingAutoPane = null
                }
                if (!state.optBoolean("split") && workspace.split) workspace.single()
                workspace.focus(state.optInt("focus", 0))
                layoutAutoWorkspace()
                // Connecting lands on Home (shown when the shell was built); the restored apps wait
                // behind whatever page the user has open by now.
                autoUi?.updateTasks()
                saveAutoSession()
            }
        }
    }

    override fun relayoutAuto() {
        // The pane corner radius follows the gap setting; outlines are otherwise cached until a resize.
        windows.forEach { it.view.chrome.invalidateOutline() }
        layoutAutoWorkspace()
    }
    /** Applications already running on the phone, which Auto can take over into a pane. */
    override fun autoPhoneTasks(): List<TaskSnapshot> = runCatching { bridge.tasks(android.view.Display.DEFAULT_DISPLAY) }.getOrDefault(emptyList())
        .filter {
            it.activityType == TaskBridge.ACTIVITY_TYPE_STANDARD && it.packageName.isNotEmpty() &&
                it.packageName != service.packageName && it.taskId !in adoptedTaskIds &&
                windows.none { window -> window.packageName == it.packageName && !window.closing }
        }
    override fun autoAdoptPhoneTask(task: TaskSnapshot, pane: Int?) {
        if (pane != null) workspace.focus(pane)
        pendingAutoPane = pane ?: workspace.focusedPane
        adoptedTaskIds += task.taskId
        createWindow(task.packageName, smartPlacement(), adoptTask = task)
        pendingAutoPane = null
        layoutAutoWorkspace()
    }
    override val windowShadows get() = false
    override fun windowCornerRadius(): Float = if (autoMode) autoUi?.cornerRadius() ?: -1f else if (book) dp(BookStore.intVal(service, BookStore.WINDOW_CORNER_DP, 16).coerceIn(0, 28)).toFloat() else -1f
    override fun hasBackButton(window: V2Window): Boolean =
        !autoMode && window.displayId >= 0

    /** Back, as the phone's Back key, to the application in [window]. */
    override fun goBack(window: V2Window) {
        if (window.displayId < 0) return
        activate(window)
        val now = SystemClock.uptimeMillis()
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            injectKey(KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_VIRTUAL_HARD_KEY, InputDevice.SOURCE_KEYBOARD), window.displayId)
        }
        // If Back left the app, its window closes before the display's home shows for long.
        listOf(150L, 450L).forEach { delay -> handler.postDelayed({ if (running) onWindowsChanged() }, delay) }
    }

    private fun isEdgeOrQuadTile(zone: TileZone): Boolean = when (zone) {
        TileZone.LEFT, TileZone.RIGHT,
        TileZone.LEFT_TWO_THIRDS, TileZone.RIGHT_ONE_THIRD,
        TileZone.LEFT_ONE_THIRD, TileZone.RIGHT_TWO_THIRDS,
        TileZone.TOP, TileZone.BOTTOM,
        TileZone.TOP_LEFT, TileZone.TOP_RIGHT,
        TileZone.BOTTOM_LEFT, TileZone.BOTTOM_RIGHT -> true
        else -> false
    }

    /** True when [window] is part of a side-by-side, stacked, or 2x2 tiled layout on its output. */
    private fun isInTiledLayout(window: V2Window): Boolean {
        if (!book || !isShown(window) || !isEdgeOrQuadTile(window.tile)) return false
        val output = outputOf(window.frame)
        return windows.any {
            it !== window && isShown(it) && isEdgeOrQuadTile(it.tile) &&
                it.tile != window.tile && outputOf(it.frame) == output
        }
    }

    /** Book: tiled partners (side-by-side or 2x2) drop their shadows; one tiled window alone keeps its own. */
    override fun flatWindow(window: V2Window): Boolean = isInTiledLayout(window)

    /**
     * Book's corners: square all four corners when maximized, fullscreen, or tiled side-by-side / 2x2
     * so adjacent windows meet with zero gaps; otherwise square outer screen-edge corners only.
     */
    override fun windowCorners(window: V2Window): FloatArray? {
        if (!book) return null
        val round = dp(BookStore.intVal(service, BookStore.WINDOW_CORNER_DP, 16)).toFloat()
        if (window.maximized || window.fullscreen || isInTiledLayout(window)) return FloatArray(4)
        // From the tile, not the frame, so the corners do not flicker while the frame animates.
        val (top, left, bottom, right) = when (window.tile) {
            TileZone.LEFT, TileZone.LEFT_TWO_THIRDS, TileZone.LEFT_ONE_THIRD -> listOf(true, true, true, false)
            TileZone.RIGHT, TileZone.RIGHT_ONE_THIRD, TileZone.RIGHT_TWO_THIRDS -> listOf(true, false, true, true)
            TileZone.TOP -> listOf(true, true, false, true)
            TileZone.BOTTOM -> listOf(false, true, true, true)
            TileZone.TOP_LEFT -> listOf(true, true, false, false)
            TileZone.TOP_RIGHT -> listOf(true, false, false, true)
            TileZone.BOTTOM_LEFT -> listOf(false, true, true, false)
            TileZone.BOTTOM_RIGHT -> listOf(false, false, true, true)
            TileZone.MAXIMIZE -> listOf(true, true, true, true)
            TileZone.CENTER_LARGE, TileZone.NONE -> return floatArrayOf(round, round, round, round)
        }
        fun corner(a: Boolean, b: Boolean) = if (a && b) 0f else round
        return floatArrayOf(corner(top, left), corner(top, right), corner(bottom, right), corner(bottom, left))
    }

    override fun windowCornerRadius(window: V2Window): Float =
        if (book && (window.maximized || window.tile != TileZone.NONE)) 0f else windowCornerRadius()
    override val bookStyle get() = book
    override val autoControls get() = systemControls
    private val notificationsChanged: () -> Unit = {
        handler.post {
            bookUi?.refresh()
            refreshTray()
        }
    }

    fun setLockScreenHidden(hidden: Boolean) {
        if (hidden) {
            dismissPopup()
            hideTooltip()
        }
        layer.setLockScreenHidden(hidden)
    }

    private val packagesChanged = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            appRepository.refresh { bookUi?.notifyAppsChanged(); invalidateDesktopPanel(); if (autoMode) autoUi?.refreshPage() }
        }
    }
    override fun <T> autoLoad(owner: View, work: () -> T, done: (T) -> Unit) = trayWorker.load(owner, work, done)
    override fun autoOpenNotification(item: DextopNotification) { openNotification(item); autoUi?.hidePage() }
    override fun autoDismissNotification(item: DextopNotification) = dismissNotification(item)
    override fun autoOpenSettings(action: String) = launchIntentInWindow(Intent(action))
    override fun autoTrayChanged() = refreshTray()
    override fun autoGestureAnchor(): android.graphics.PointF? = if (autoMode) autoUi?.gestureAnchor() else null
    private val autoUiPrefs get() = service.getSharedPreferences("dextop_auto_ui", Context.MODE_PRIVATE)
    private val windowDensity = HashMap<Int, Int>()
    private fun activeAutoWindow() = workspace.active()?.let { id -> windows.firstOrNull { it.id == id && !it.closing } }
    override fun resumeAutoInput() {
        val window = activeAutoWindow() ?: return
        activate(window)
        window.view.content.requestFocus()
    }
    /** Applications in Auto keep their own zoom, applied as the density of their display. */
    private fun densityFor(window: V2Window): Int {
        if (autoMode) {
            return (densityDpi * autoUiPrefs.getFloat("scale:${window.packageName}", 1f)).roundToInt().coerceAtLeast(72)
        }
        if (outputs.size >= 2 && !window.frame.isEmpty) {
            val primary = primaryOutput()
            val out = outputOf(window.frame)
            if (out != primary && primary.height() > 0 && out.height() > 0) {
                val scale = (out.height().toFloat() / primary.height().toFloat()).coerceIn(0.55f, 1.5f)
                return (densityDpi * scale).roundToInt().coerceIn(120, 480)
            }
        }
        // Enforce tablet-class smallestWidth (>= 600dp) so apps adapt to the full window
        // instead of letterboxing in portrait phone layout or clipping right/bottom edges.
        val minDim = minOf(window.displayWidth, window.displayHeight)
        if (minDim >= 480) {
            val tabletDpi = (minDim * 160f / 600f).roundToInt().coerceIn(120, densityDpi)
            return tabletDpi
        }
        return densityDpi
    }
    override fun autoScale(): Float? = activeAutoWindow()?.let { autoUiPrefs.getFloat("scale:${it.packageName}", 1f) }
    override fun setAutoScale(scale: Float) {
        val window = activeAutoWindow() ?: return
        if (!scale.isFinite()) return
        autoUiPrefs.edit().putFloat("scale:${window.packageName}", scale.coerceIn(.5f, 2f)).apply()
        resizeWindowDisplay(window)
    }
    override fun autoControl(item: TrayItem) {
        if (item==TrayItem.EXPAND) { autoUi?.showPage("settings");return }
        onTrayClicked(item,RectF(width/2f,height.toFloat(),width/2f+1,height.toFloat()))
    }
    override fun autoTheme(value: String) {
        if (value !in setOf("dark","light","system")) return
        service.getSharedPreferences("dextop_auto_ui",Context.MODE_PRIVATE).edit().putString("theme",value).apply()
        palette = resolveAutoPalette()
        root.setBackgroundColor(AutoColors(palette).background)
        autoUi?.showPage("settings")
        windows.forEach { it.view.refreshDecorations() }
    }
    private fun layoutAutoWorkspace(resizeDisplays: Boolean = true) {
        if (!autoMode || !running) return
        val view = autoUi ?: return
        saveAutoSession()
        if (view.width<=0 || view.height<=0) return
        val bounds = view.appBounds()
        windows.filter { !it.closing }.forEach { window ->
            val pane = when(window.id) { workspace.primary -> 0; workspace.secondary -> if(workspace.split) 1 else -1; else -> -1 }
            val shown = pane in bounds.indices && !window.minimized
            val before = autoPanes.put(window.id, if (shown) pane else -1) ?: -1
            val v = window.view
            if (pane in bounds.indices) {
                val fromX = v.x
                val fromY = v.y
                setFrame(window,bounds[pane],resizeDisplays)
                window.view.titleBar.visibility=View.GONE
                if (shown && before < 0) {
                    // Comes into its pane: rises and fades in (continuing an open effect already running).
                    if (v.visibility != View.VISIBLE || v.alpha >= 1f) {
                        v.alpha = 0f; v.scaleX = .94f; v.scaleY = .94f
                    }
                    v.visibility = View.VISIBLE
                    v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(settings.duration(PlasmaTheme.LONG_MS + 80))
                        .setInterpolator(PlasmaTheme.outCubic).start()
                } else if (shown && before != pane && resizeDisplays) {
                    // Moves to the other pane (swap): it slides there.
                    val toX = v.x
                    val toY = v.y
                    v.x = fromX; v.y = fromY
                    v.animate().x(toX).y(toY).alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(settings.duration(PlasmaTheme.LONG_MS + 80))
                        .setInterpolator(PlasmaTheme.inOutCubic).start()
                } else if (shown && v.visibility != View.VISIBLE) {
                    v.visibility = View.VISIBLE
                }
            }
            if (!shown && v.visibility == View.VISIBLE) {
                if (before >= 0) {
                    // Leaves its pane: fades out under the application taking its place.
                    v.animate().alpha(0f).scaleX(.97f).scaleY(.97f)
                        .setDuration(settings.duration(PlasmaTheme.LONG_MS))
                        .setInterpolator(PlasmaTheme.inCubic)
                        .withEndAction {
                            if (autoPanes[window.id] == -1 && !window.closing) {
                                v.visibility = View.INVISIBLE
                                v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
                            }
                        }.start()
                } else v.visibility = View.INVISIBLE
            }
        }
        view.refreshChrome()
    }
    /** The pane each Auto window was last laid out in (-1 when hidden), to animate what changed. */
    private val autoPanes = HashMap<Int, Int>()
    private var autoArtworkKey: String? = null
    private var autoArtwork: android.graphics.Bitmap? = null

    private fun updateAutoStatus() {
        if (!autoMode || autoStatusBusy || !running) return
        autoStatusBusy=true
        systemExecutor.execute {
            val media=runCatching { systemControls.nowPlaying() }.getOrNull()
            // Artwork comes from the media session itself; fetch it again only when the track changes.
            val key = media?.let { "${it.packageName}|${it.title}|${it.artist}" }
            val artwork = if (key == autoArtworkKey) autoArtwork else media?.let { mediaArtwork(it.packageName) }
            handler.post {
                autoStatusBusy=false
                if (!running) return@post
                autoMediaInfo=media
                autoArtworkKey = key
                autoArtwork = artwork
                autoUi?.updateTray(trayState)
                autoUi?.updateStatus(moe.n4tsu.dextop.CardexRelayService.activeMode(),media,artwork)
            }
        }
    }

    /** Album art of the playing session; needs Dextop's notification access, otherwise null. */
    private fun mediaArtwork(packageName: String): android.graphics.Bitmap? = runCatching {
        val sessions = service.getSystemService(android.media.session.MediaSessionManager::class.java)
            .getActiveSessions(DextopNotificationListener.component(service))
        val metadata = (sessions.firstOrNull { it.packageName == packageName } ?: sessions.firstOrNull())?.metadata
            ?: return@runCatching null
        listOf(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, android.media.MediaMetadata.METADATA_KEY_ART,
            android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON).firstNotNullOfOrNull(metadata::getBitmap)
    }.getOrNull()

    private var popup: View? = null
    private var popupKind: String? = null
    private var popupScrim: View? = null
    private var popupIsTopAttached: Boolean = false
    private var popupIsBottomAttached: Boolean = false
    private var popupDismissedAt = 0L
    private var popupDismissedKind: String? = null
    /** Whether the shell overlay may take input focus; see [updateShellFocus]. */
    private var shellFocusable = !passiveShellFocus
    private var switcher: TaskSwitcher? = null
    private var switcherRequested = false

    // interaction
    private var moving: V2Window? = null
    private val moveOffset = android.graphics.PointF()
    private var snapZone = TileZone.NONE
    /** The work area [snapZone] refers to: the screen the window was dropped on. */
    private var snapArea = Rect()
    private var resizing: V2Window? = null
    private var resizeEdge = V2Edge.BOTTOM
    private val resizeStartFrame = Rect()
    private val resizeStart = android.graphics.PointF()
    private var dualResizePartner: V2Window? = null
    private val dualResizePartnerStartFrame = Rect()
    private var resizeDisplayPending = false

    // overview
    private var overviewActive = false
    private var overviewSearch: PlasmaSearchField? = null
    private val overviewTargets = HashMap<Int, RectF>()

    // keyboard
    private var metaDown = false
    private var metaCombo = false
    private var altDown = false
    private var ctrlDown = false
    private var shiftDown = false
    private val swallowedKeys = HashSet<Int>()
    private var lastHotCornerAt = 0L

    private fun dp(value: Int) = layer.dp(value)
    private val shellTitle get() = if (autoMode) "Vdex Auto" else "Vdex Book"
    private val titleHeight get() = if (autoMode) 0 else dp(40)
    /** Book's status bar and dock (Compose); null for Auto. */
    private var bookUi: BookUi? = null

    /** The top of Book's dock as it is now. */
    private fun chromeBottom(): Int = bookUi?.let { height - it.bottomInset } ?: height
    private val grip get() = if (autoMode) 0 else dp(7)
    // endregion

    private var lastElevatedActiveId = Int.MIN_VALUE

    private fun invalidateDesktopPanel() {
        if (::root.isInitialized) updateShellFocus()
        if (book && activeId != lastElevatedActiveId) {
            lastElevatedActiveId = activeId
            windows.forEach {
            it.view.refreshCorners()
            it.view.refreshElevation(it.id == activeId)
        }
        }
        bookUi?.refresh()
        // Auto's task bar shows the same titles and icons.
        if (autoMode) autoUi?.updateTasks()
    }

    // region lifecycle
    override fun start() {
        if (running) return
        running = true
        if (!Settings.canDrawOverlays(service)) {
            // Grant overlay app-op via Shizuku or Root so TYPE_APPLICATION_OVERLAY fallback always works.
            host.privilegedCommand("appops", "set", service.packageName, "SYSTEM_ALERT_WINDOW", "allow")
            host.log("Plasma v2 overlay permission granted=${Settings.canDrawOverlays(service)}")
        }
        // Allow DexBook to observe clipboard copies made inside unfocused app windows on Android 10-18+.
        runCatching {
            host.privilegedCommand("appops", "set", service.packageName, "READ_CLIPBOARD_IN_BACKGROUND", "allow")
        }
        VdexAssetCache.prewarmSymbols()
        appRepository.refresh { bookUi?.notifyAppsChanged(); invalidateDesktopPanel(); if (autoMode) autoUi?.refreshPage() }
        if (!autoMode) ensureDefaults()
        buildRoot()
        // Installed, removed or updated apps show up without reconnecting.
        service.registerReceiver(packagesChanged, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        NotificationCenter.addListener(notificationsChanged)
        gamingMode.recoverIfDirty()
        refreshTray()
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        handler.postDelayed(trayTicker, 30_000L)
        registerTrayReceiver()
        host.log("Plasma v2 compositor started display=$displayId ${width}x$height/$densityDpi")
    }

    override fun stop(restoreWindows: Boolean) {
        handler.removeCallbacks(hideVolumeOsd)
        hideVolumeOsd.run()
        if (!running) return
        running = false
        if (gamingMode.isActive) gamingMode.exit()
        detachGameControls()
        releaseDirectInputCapture()
        cancelHeldKeyRepeat()
        handler.removeCallbacksAndMessages(null)
        thumbnailCache.values.forEach { (_, bmp) -> if (bmp != null && !bmp.isRecycled) bmp.recycle() }
        thumbnailCache.clear()
        occludedDisplayWindows.clear()
        if (!autoMode) {
            PlasmaWallpaperProvider.unregisterChangeObserver(wallpaperChangedObserver)
            wallpaper.refresh()
        }
        runCatching { service.unregisterReceiver(packagesChanged) }
        NotificationCenter.removeListener(notificationsChanged)
        val snapshot = windows.toList()
        windows.clear()
        // Applications move back to the Dextop display so the platform
        // desktop shows them after the compositor goes away.
        if (autoMode) saveAutoSession(snapshot)
        val pendingDisplays = lingeringDisplayReleases.toList()
        lingeringDisplayReleases.clear()
        wmExecutor.execute {
            virtualMouseBridge.releaseAll()
            pendingDisplays.forEach { release -> runCatching { release() } }
            snapshot.forEach { window ->
                if (window.displayId >= 0) {
                    runCatching {
                        bridge.tasks(window.displayId).forEach { task ->
                            when {
                                task.activityType == TaskBridge.ACTIVITY_TYPE_HOME -> Unit
                                // When Android Auto drops, the car's applications are kept, behind the
                                // phone's home screen, so the next connection reopens them as they were.
                                autoMode -> if (bridge.moveTaskToDisplay(task, android.view.Display.DEFAULT_DISPLAY)) bridge.sendToBack(task)
                                restoreWindows -> bridge.moveTaskToDisplay(task, displayId)
                                else -> bridge.close(task)
                            }
                        }
                    }
                }
                runCatching { window.display?.attachment?.release() }
            }
        }
        wmExecutor.shutdown()
        inputExecutor.shutdown()
        systemExecutor.shutdown()
        runCatching { service.unregisterReceiver(trayReceiver) }
        bookUi?.destroy()
        layer.clear()
        appRepository.shutdown()
        host.log("Plasma v2 compositor stopped display=$displayId")
    }

    override fun onDisplayResized(newWidth: Int, newHeight: Int) {
        if (newWidth == width && newHeight == height) return
        width = newWidth
        height = newHeight
        layer.show(root, Rect(0, 0, width, height), focusable = shellFocusable, title = shellTitle, opaque = true)
        if (autoMode) root.setBackgroundColor(AutoColors(palette).background) else wallpaper.refresh()
        layoutPanel()
        bookUi?.place(primaryOutput())
        if (autoMode) { handler.post { layoutAutoWorkspace() }; return }
        windows.forEach { window ->
            when {
                window.fullscreen -> setFrame(window, Rect(outputAt(window.frame.centerX(), window.frame.centerY())), resizeDisplay = true)
                window.maximized -> setFrame(window, workAreaFor(window), resizeDisplay = true)
                window.tile != TileZone.NONE -> setFrame(window, tileRect(window.tile, workAreaFor(window)), resizeDisplay = true)
                else -> setFrame(window, clampFrame(Rect(window.frame)), resizeDisplay = true)
            }
        }
    }

    override fun onWindowsChanged() {
        quietPolls = 0
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, 80L)
    }

    override fun reloadSettings() {
        val previousDesktops = settings.virtualDesktops
        settings = PlasmaSettings.load(service)
        palette = resolveAutoPalette()
        bookUi?.recolor()
        if (settings.virtualDesktops < previousDesktops) {
            val last = settings.virtualDesktops - 1
            windows.filter { it.desktop > last }.forEach { it.desktop = last }
            if (currentDesktop > last) switchDesktop(last, animate = false)
        }
        if (autoMode) root.setBackgroundColor(AutoColors(palette).background) else wallpaper.refresh()
        windows.forEach {
            it.view.refreshDecorations()
            it.view.refreshElevation(it.id == activeId)
            it.view.titleBar.invalidate()
        }
        updatePanelFloat(force = true)
        refreshTray()
        invalidateDesktopPanel()
        if (autoMode) { layoutAutoWorkspace();autoUi?.refreshPage() }
    }

    private val trayTicker = object : Runnable {
        override fun run() {
            if (!running) return
            refreshTray()
            handler.postDelayed(this, 30_000L)
        }
    }

    private fun ensureDefaults() {
        if (prefs.contains("favorites")) return
        val candidates = listOf(
            "com.android.chrome", "org.mozilla.firefox", "com.sec.android.app.sbrowser",
            "com.google.android.apps.nbu.files", "com.sec.android.app.myfiles", "com.google.android.documentsui",
            "com.android.settings", "com.android.vending", "com.google.android.youtube",
            "com.google.android.gm", "com.google.android.calendar", "com.sec.android.app.popupcalculator",
            "com.google.android.calculator", "com.google.android.apps.photos", "com.sec.android.gallery3d",
        ).filter { runCatching { service.packageManager.getLaunchIntentForPackage(it) != null }.getOrDefault(false) }
        prefs.edit()
            .putString("favorites", candidates.take(12).joinToString(","))
            .putString("pinned", candidates.filter {
                it in setOf("com.android.settings", "com.android.vending", "com.android.chrome", "org.mozilla.firefox",
                    "com.sec.android.app.sbrowser", "com.sec.android.app.myfiles", "com.google.android.apps.nbu.files")
            }.take(4).joinToString(","))
            .apply()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildRoot() {
        root = object : V2WindowInputRoot(displayContext, { event ->
            windows.lastOrNull { isShown(it) && it.view.ownsFramePointer(event) }?.view
        }) {
            // Keys normally arrive through the accessibility service. Some
            // devices (Samsung) deliver hardware keys to this focused overlay
            // instead; route them to the active/captured window like the service does.
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                ((capturedInputWindowId >= 0 || gameControlWindowId >= 0 ||
                    event.keyCode in setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
                        KeyEvent.KEYCODE_VOLUME_MUTE)) && handleKey(event)) ||
                    super.dispatchKeyEvent(event)

            override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): android.view.PointerIcon =
                super.onResolvePointerIcon(event, pointerIndex)
                    ?: android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_ARROW)
        }.apply {
            clipChildren = false
            isFocusable = true
            isFocusableInTouchMode = true
            pointerIcon = android.view.PointerIcon.getSystemIcon(displayContext, android.view.PointerIcon.TYPE_ARROW)
        }
        if (autoMode) {
            // Auto owns the entire Surface, including the host's reserved margins.
            // Only application composition is shared with the desktop shell.
            root.setBackgroundColor(AutoColors(palette).background)
        } else {
            // Solid opaque base guarantees SurfaceFlinger/HWC culls everything underneath Display 0
            // (OEM launcher, VdexComposeActivity, stock bars) even while wallpaper/windows animate.
            root.setBackgroundColor(0xFF0A0E17.toInt())
            wallpaper.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            root.addView(wallpaper, FrameLayout.LayoutParams(-1, -1))
        }
        dim = View(displayContext).apply {
            setBackgroundColor(0xB0000000.toInt())
            alpha = 0f
            visibility = View.GONE
        }
        root.addView(dim, FrameLayout.LayoutParams(-1, -1))
        windowsLayer = FrameLayout(displayContext).apply { clipChildren = false }
        root.addView(windowsLayer, FrameLayout.LayoutParams(-1, -1))
        popupLayer = FrameLayout(displayContext)
        root.addView(popupLayer, FrameLayout.LayoutParams(-1, -1))
        if (autoMode) {
            buildAutoUi()
        } else {
            buildDesktopChrome()
        }
        layer.show(root, Rect(0, 0, width, height), focusable = shellFocusable, title = shellTitle, opaque = true)
        SystemUiCuller.applyImmersiveChrome(root)
        if (!autoMode) {
            PlasmaWallpaperProvider.registerChangeObserver(service, wallpaperChangedObserver)
        }
    }

    /** Constructed exclusively for the Plasma desktop, never for the car shell. */
    private fun buildDesktopChrome() {
        snapPreview = SnapPreviewView(displayContext) { palette }
        root.addView(snapPreview, FrameLayout.LayoutParams(-1, -1))
        overviewChrome = FrameLayout(displayContext).apply { visibility = View.GONE }
        root.addView(overviewChrome, FrameLayout.LayoutParams(-1, -1))
        BookUi(displayContext, this, this, this, this, displayId).also { ui ->
            bookUi = ui
            ui.install(root, root.indexOfChild(wallpaper) + 1, windowsLayer)
            ui.onInsetsChanged = { relayoutBookInsets() }
            ui.onStyleChanged = { windows.forEach { it.view.refreshCorners() } }
        }
        // Desktop chrome stays behind transient menus and popups.
        popupLayer.bringToFront()
        val corner = View(displayContext)
        corner.setOnHoverListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) triggerHotCorner()
            true
        }
        corner.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) triggerHotCorner()
            false
        }
        root.addView(corner, FrameLayout.LayoutParams(dp(2), dp(2)))
        layoutPanel()
    }
    // endregion

    // region windows: creation, displays and tasks
    private fun createWindow(
        packageName: String,
        frame: Rect,
        adoptTask: TaskSnapshot? = null,
        intent: Intent? = null,
    ): V2Window {
        val window = V2Window(nextWindowId++, packageName, displayContext, this, titleHeight, grip)
        window.launchIntent = intent
        window.title = appRepository.label(packageName)
        window.icon = appRepository.icon(packageName)
        window.desktop = currentDesktop
        window.pendingAdoption = adoptTask
        window.frame.set(frame)
        if (autoMode) {
            window.maximized = true
            window.view.titleBar.visibility = View.GONE
        }
        windows += window
        val params = FrameLayout.LayoutParams(frame.width() + grip * 2, frame.height() + grip * 2)
        windowsLayer.addView(window.view, params)
        window.view.x = (frame.left - grip).toFloat()
        window.view.y = (frame.top - grip).toFloat()
        // Windows 11 DWM-style in-place open: crisp centered 0.95 -> 1.0 scale + fade (150ms).
        val openDur = settings.duration(150L)
        if (openDur > 0L && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            window.view.pivotX = (frame.width() + grip * 2) / 2f
            window.view.pivotY = (frame.height() + grip * 2) / 2f
            window.view.alpha = 0f
            window.view.scaleX = 0.95f
            window.view.scaleY = 0.95f
            window.view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(openDur)
                .setInterpolator(AospMotion.VIEW_EMPHASIZED_DECELERATE)
                .start()
        }
        activate(window)
        return window
    }

    override fun onSurfaceReady(window: V2Window, surface: Surface, width: Int, height: Int) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val existing = window.display
        if (existing != null) {
            window.displayWidth = w
            window.displayHeight = h
            val dpi = densityFor(window)
            windowDensity[window.id] = dpi
            wmExecutor.execute { runCatching { existing.resize(surface, w, h, dpi) } }
            return
        }
        window.displayWidth = w
        window.displayHeight = h
        val dpi = densityFor(window)
        windowDensity[window.id] = dpi
        wmExecutor.execute {
            val vdm = if (autoMode) {
                moe.n4tsu.dextop.AutoVirtualDevice.current
            } else if (moe.n4tsu.dextop.RootSuBridge.isSuModeActive()) {
                // In uid-0 Root Binder mode, IDisplayManager.createVirtualDisplay directly grants
                // FLAG_TRUSTED and FLAG_OWN_DISPLAY_GROUP without needing IVirtualDeviceManager.
                null
            } else {
                cachedWindowVdm ?: moe.n4tsu.dextop.AutoVirtualDevice.open(
                    moe.n4tsu.dextop.PrivilegedAccess("VdexWindowVdm"),
                ).also { cachedWindowVdm = it }
            }
            val created = runCatching {
                displayPlatform.openApplicationDisplay(
                    service, displayService, "DextopWindow-${window.id}", surface, w, h, dpi,
                    requestedRefreshRate = applicationDisplayRefreshRate(),
                    publicDisplay = !privateAppDisplays,
                    // Dextop Auto's apps keep working in the car while the phone is locked.
                    alwaysUnlocked = true,
                    virtualDevice = vdm,
                )
            }.onFailure { host.log("Plasma v2 window display failed: ${it.message}") }.getOrNull()
            handler.post {
                if (created == null) {
                    val rootMode = moe.n4tsu.dextop.RootSuBridge.isSuModeActive()
                    val shizukuAlive = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)
                    val msg = when {
                        rootMode && !moe.n4tsu.dextop.privilege.RootBinderClient.isAlive() ->
                            "Built-in root binder unavailable (check su permission)"
                        !rootMode && !shizukuAlive ->
                            "Start Shizuku or enable Root mode to open desktop app windows"
                        else -> null
                    }
                    if (msg != null) {
                        android.widget.Toast.makeText(service, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    removeWindowView(window)
                    return@post
                }
                if (window.closing || !running) {
                    wmExecutor.execute { runCatching { created.attachment.release() } }
                    return@post
                }
                window.display = created
                window.displayId = created.displayId
                wmExecutor.execute {
                    if (vdm != null) virtualMouseBridge.attach(vdm, created.displayId)
                    showImeInside(created.displayId)
                    syncDisplayOrientation(created.displayId)
                    if (fullscreenAppDisplays) useFullscreenWindowing(created.displayId)
                }
                host.log("Plasma v2 window ${window.id} display=${created.displayId} ${w}x$h pkg=${window.packageName}")
                val adopt = window.pendingAdoption
                if (adopt != null) {
                    wmExecutor.execute { moveTaskIntoWindow(adopt, created.displayId) }
                } else if (fullscreenAppDisplays) {
                    // Launch only after the display's windowing mode is set.
                    wmExecutor.execute {
                        handler.post { if (running && !window.closing) startOnDisplay(window, newInstance = false) }
                    }
                } else {
                    startOnDisplay(window, newInstance = false)
                }
            }
        }
    }

    override fun onSurfaceDestroyed(window: V2Window) {
        // Detaching only happens when the window is removed; the display is released there.
    }

    private fun startOnDisplay(window: V2Window, newInstance: Boolean) {
        val intent = window.launchIntent?.let(::Intent)
            ?: service.packageManager.getLaunchIntentForPackage(window.packageName) ?: run {
                closeWindowNow(window)
                return
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (newInstance) intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        startIntentOnDisplay(intent, window.displayId, window)
    }

    private fun startIntentOnDisplay(intent: Intent, targetDisplay: Int, window: V2Window? = null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val component = intent.component ?: intent.resolveActivity(service.packageManager)
        val canUsePrivilegedAmStart = component != null && intent.data == null && intent.extras == null
        fun buildPrivilegedStartArgs(): Array<String>? {
            if (component == null) return null
            return ArrayList<String>(14).apply {
                add("am"); add("start")
                add("--user"); add("current")
                add("--display"); add(targetDisplay.toString())
                add("--windowingMode"); add("1")
                if (!intent.action.isNullOrBlank()) {
                    add("-a"); add(intent.action!!)
                }
                intent.categories?.forEach { cat ->
                    add("-c"); add(cat)
                }
                intent.dataString?.takeIf { it.isNotBlank() }?.let { uri ->
                    add("-d"); add(uri)
                }
                add("-n"); add(component.flattenToShortString())
                add("-f"); add(intent.flags.toString())
            }.toTypedArray()
        }
        fun runPrivilegedStart(): Boolean {
            val args = buildPrivilegedStartArgs() ?: return false
            return host.privilegedExecute(*args)
        }
        fun launchDirect() {
            val options = ActivityOptions.makeCustomAnimation(service, 0, 0).setLaunchDisplayId(targetDisplay)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                runCatching {
                    options.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                }
            }
            val direct = runCatching { service.startActivity(intent, options.toBundle()) }
            if (direct.isFailure) {
                runPrivilegedStart()
                host.log("Plasma v2 direct launch refused (${direct.exceptionOrNull()?.message}); used privileged launch")
                return
            }
            if (window != null && component != null) {
                handler.postDelayed({
                    if (running && !window.closing && !window.hadTask && window.displayId == targetDisplay) {
                        host.log("Plasma v2 direct launch produced no task on display=$targetDisplay; retrying privileged am start")
                        runPrivilegedStart()
                    }
                }, LAUNCH_FALLBACK_CHECK_MS)
            }
        }
        if (canUsePrivilegedAmStart) {
            // Both Root (uid 0) and Non-Root Shizuku (uid 2000) bypass Android 14-18+
            // background activity launch (BAL) silent drops via `am start --display`.
            val args = buildPrivilegedStartArgs()
            if (args != null) {
                wmExecutor.execute {
                    val out = runCatching { host.privilegedCommand(*args) }.getOrNull()
                    if (out == null || out.contains("Error:", ignoreCase = true) || out.contains("Exception", ignoreCase = true)) {
                        handler.post { if (running) launchDirect() }
                    }
                }
                return
            }
        }
        launchDirect()
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            pollTasks()
            // While nothing changes the tasks are read less often; any change, or a window
            // event, returns to the full rate.
            handler.postDelayed(this, if (quietPolls >= QUIET_POLLS) IDLE_POLL_INTERVAL_MS else POLL_INTERVAL_MS)
        }
    }

    /** Polls in a row that found the same tasks as the one before; main thread. */
    private var quietPolls = 0
    private var lastTaskSignature: List<Any>? = null

    @Volatile private var pollTasksInFlight = false

    /** Tracks tasks per window display and adopts tasks that appear on the Dextop display itself. */
    private fun pollTasks() {
        if (pollTasksInFlight) return
        pollTasksInFlight = true
        val targets = windows.filter { it.displayId >= 0 }.map { it.id to it.displayId }
        wmExecutor.execute {
            try {
            val perWindow = targets.associate { (id, display) ->
                id to runCatching { bridge.tasks(display) }.getOrNull()
            }
            // Never steal pre-existing phone tasks or OEM Home off Display 0 into virtual
            // windows; closing them on session end leaves Display 0 with only a blank wallpaper.
            val strays = if (displayId == android.view.Display.DEFAULT_DISPLAY) {
                emptyList()
            } else {
                runCatching {
                    bridge.tasks(displayId).filter { task ->
                        task.packageName.isNotEmpty() && task.packageName != service.packageName &&
                            task.activityType in setOf(TaskBridge.ACTIVITY_TYPE_UNDEFINED, TaskBridge.ACTIVITY_TYPE_STANDARD)
                    }
                }.getOrDefault(emptyList())
            }
            val signature = perWindow.map { (id, tasks) -> listOf(id, tasks?.map { "${it.taskId}/${it.packageName}/${it.displayId}" }) } +
                strays.map { "${it.taskId}/${it.packageName}" }
            handler.post {
                if (!running) return@post
                val changed = signature != lastTaskSignature
                quietPolls = if (!changed) quietPolls + 1 else 0
                lastTaskSignature = signature
                applyTasks(perWindow, strays, changed)
            }
            } finally {
                pollTasksInFlight = false
            }
        }
    }

    private fun applyTasks(perWindow: Map<Int, List<TaskSnapshot>?>, strays: List<TaskSnapshot>, changed: Boolean = true) {
        val now = SystemClock.uptimeMillis()
        var mutated = changed
        windows.toList().forEach { window ->
            val tasks = perWindow[window.id] ?: return@forEach
            // Back from an app's first screen sends its task behind the display's home, which
            // HyperOS and Xperia start there (SecondaryDisplayLauncher). The window doesn't show
            // the launcher: the app was left, as Back on a desktop closes it.
            val front = tasks.firstOrNull { it.packageName.isNotEmpty() }
            if (front?.activityType == TaskBridge.ACTIVITY_TYPE_HOME && window.hadTask &&
                front.packageName != window.packageName) {
                leaveToHome(window)
                return@forEach
            }
            var top = tasks.firstOrNull { it.packageName.isNotEmpty() && it.activityType != TaskBridge.ACTIVITY_TYPE_HOME }
            // A task started from inside this window (a Linux app from Dextop, a link into another
            // app) lands on the same display, over the window's own task. Once it has stayed there
            // (a trampoline finishes its own task at once), it moves to a window of its own.
            val own = tasks.firstOrNull { it.taskId == window.taskId }
            if (!autoMode && top != null && own != null && top.taskId != own.taskId && top.taskId !in adoptedTaskIds) {
                if (window.stackedTask != top.taskId) {
                    window.stackedTask = top.taskId
                    window.stackedSince = now
                } else if (now - window.stackedSince >= STACKED_SPLIT_MS) {
                    adoptedTaskIds += top.taskId
                    window.stackedTask = -1
                    createWindow(top.packageName, smartPlacement(), adoptTask = top)
                }
                top = own
            } else window.stackedTask = -1
            if (top != null) {
                window.hadTask = true
                if (window.taskId != top.taskId) {
                    window.taskId = top.taskId
                    if (autoMode) saveAutoSession()
                }
                window.emptySince = 0L
                if (top.packageName != window.packageName) {
                    window.packageName = top.packageName
                    window.icon = appRepository.icon(top.packageName)
                }
                // Book's own apps (Settings, Widgets) are activities of Dextop with icons of their own.
                if (top.packageName == service.packageName && top.component != null && window.ownComponent != top.component) {
                    window.ownComponent = top.component
                    window.icon = runCatching { service.packageManager.getActivityIcon(top.component) }.getOrNull() ?: window.icon
                }
                val label = top.label?.takeIf { it.isNotBlank() } ?: appRepository.label(top.packageName)
                if (label != window.title) {
                    window.title = label
                    window.view.titleBar.invalidate()
                }
            } else if (window.hadTask) {
                if (window.emptySince == 0L) window.emptySince = now
                if (now - window.emptySince > EMPTY_CLOSE_MS) { closeWindowNow(window); mutated = true }
            } else if (now - window.createdAt > LAUNCH_TIMEOUT_MS) {
                // The launch went elsewhere (task already alive on another
                // display); pull it into this window, or give up.
                adoptRunningTask(window)
                mutated = true
            }
        }
        strays.filter { it.taskId !in adoptedTaskIds }.forEach { task ->
            adoptedTaskIds += task.taskId
            val frame = if (task.windowingMode == TaskBridge.WINDOWING_MODE_FREEFORM && !task.bounds.isEmpty) {
                clampFrame(Rect(task.bounds.left, task.bounds.top - titleHeight, task.bounds.right, task.bounds.bottom))
            } else smartPlacement()
            createWindow(task.packageName, frame, adoptTask = task)
            mutated = true
        }
        if (mutated) {
            invalidateDesktopPanel()
            if (autoMode) autoUi?.updateTasks()
        }
    }

    private fun adoptRunningTask(window: V2Window) {
        if (window.pendingAdoption != null || window.adoptAttempted || window.displayId < 0) {
            closeWindowNow(window)
            return
        }
        window.adoptAttempted = true
        val display = window.displayId
        val pkg = window.packageName
        wmExecutor.execute {
            val manager = service.getSystemService(DisplayManager::class.java)
            val candidate = manager.displays.asSequence()
                .filter { it.displayId != display }
                .flatMap { runCatching { bridge.tasks(it.displayId) }.getOrDefault(emptyList()).asSequence() }
                .firstOrNull { it.packageName == pkg && it.activityType == TaskBridge.ACTIVITY_TYPE_STANDARD }
            val moved = candidate != null && moveTaskIntoWindow(candidate, display)
            handler.post {
                if (!moved && running) {
                    host.log("Plasma v2 could not place $pkg in window ${window.id}")
                    closeWindowNow(window)
                }
            }
        }
    }

    private fun closeWindowNow(window: V2Window) {
        if (window.closing) return
        window.closing = true
        if (window.displayId >= 0) {
            val closingDisplayId = window.displayId
            wmExecutor.execute { virtualMouseBridge.detach(closingDisplayId) }
        }
        if (gameControlWindowId == window.id) detachGameControls()
        mouseAsTouchOverrides.remove(window.id)
        if (mouseAsTouchActive) mouseAsTouchActive = false
        if (capturedInputWindowId == window.id) releaseDirectInputCapture()
        windows.remove(window)
        if (autoMode) {
            workspace.remove(window.id)
            layoutAutoWorkspace()
            autoUi?.updateTasks()
            if (workspace.primary==null) autoUi?.showHome()
        }
        if (activeId == window.id) {
            val nextTop = windows.filter { isShown(it) }.maxByOrNull { it.lastActivated }
            activeId = nextTop?.id ?: -1
            windows.forEach { it.view.refreshElevation(it.id == activeId) }
            if (nextTop != null) {
                applyWindowZOrder()
                focusWindowDisplay(nextTop)
            }
        }
        val closeDur = settings.duration(130L)
        if (closeDur <= 0L || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            removeWindowView(window)
        } else {
            window.view.pivotX = window.view.width / 2f
            window.view.pivotY = window.view.height / 2f
            window.view.animate().cancel()
            window.view.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f)
                .setDuration(closeDur)
                .setInterpolator(AospMotion.VIEW_EMPHASIZED_ACCELERATE)
                .withEndAction { removeWindowView(window) }
                .start()
        }
        updatePanelFloat()
        invalidateDesktopPanel()
    }

    private fun removeWindowView(window: V2Window) {
        if (gamingMode.activeWindowId == window.id) exitGamingMode(restoreFullscreen = false)
        if (capturedInputWindowId == window.id) releaseDirectInputCapture()
        windows.remove(window)
        windowDensity.remove(window.id)
        thumbnailCache.remove(window.id)?.second?.let { if (!it.isRecycled) it.recycle() }
        occludedDisplayWindows.remove(window.id)
        autoPanes.remove(window.id)
        windowsLayer.removeView(window.view)
        if (autoMode) { workspace.remove(window.id);layoutAutoWorkspace();autoUi?.updateTasks() }
        val display = window.display
        window.display = null
        if (display != null) {
            if (lateDisplayRelease.remove(window.id)) {
                val release: () -> Unit = { runCatching { display.attachment.release() } }
                lingeringDisplayReleases.add(release)
                handler.postDelayed({
                    if (lingeringDisplayReleases.remove(release)) {
                        runCatching { wmExecutor.execute { release() } }
                    }
                }, CLOSED_TASK_DISPLAY_LINGER_MS)
            } else runCatching { wmExecutor.execute { runCatching { display.attachment.release() } } }
        }
        updateOccludedDisplays()
        invalidateDesktopPanel()
    }

    /**
     * Windows whose tasks were just asked to close: their display outlives them briefly. A task
     * is gone from the task list at once but its activity takes up to a second to be destroyed;
     * a display removed before that hands the dying activity to the phone's display, where the
     * system plays its close transition across every display and the desktop flickers (HyperOS).
     */
    private val lateDisplayRelease = HashSet<Int>()
    private val lingeringDisplayReleases = ArrayList<() -> Unit>()
    // endregion

    // region input
    /**
     * Shows the keyboard on the application display itself, so it is drawn
     * inside the window like on a tablet.  The default for a display without
     * system decorations is the phone screen, which Dextop covers.
     */
    private fun showImeInside(appDisplay: Int) {
        val type = Class.forName("android.view.IWindowManager")
        // The input method cannot add its window to a private display (only Dextop may), so it
        // never started and swallowed the keys (HyperOS: no typing in apps). It shows on the
        // phone instead and serves the app from there.
        val policy = if (privateAppDisplays) DISPLAY_IME_POLICY_FALLBACK_DISPLAY else DISPLAY_IME_POLICY_LOCAL
        val imeOk = runCatching {
            type.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, policy)
            true
        }.recoverCatching {
            type.getMethod("setShouldShowIme", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, true)
            true
        }.onFailure { host.log("Plasma v2 IME policy binder failed display=$appDisplay: ${it.message}") }.getOrDefault(false)
        if (!imeOk) {
            host.privilegedExecute("wm", "set-display-ime-policy", "-d", appDisplay.toString(), if (privateAppDisplays) "fallback" else "local")
        }
        // A public display may otherwise get the launcher's secondary home behind its app.
        if (!privateAppDisplays) runCatching {
            type.getMethod("setShouldShowSystemDecors", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, false)
        }.onFailure { host.log("Plasma v2 decorations off failed display=$appDisplay: ${it.message}") }
    }

    /**
     * The phone panel's highest rate for its current resolution when the
     * maximum-refresh-rate option is on; null keeps the 60 Hz default.
     */
    @Volatile private var cachedWindowVdm: Any? = null
    @Volatile private var cachedRefreshRate: Float? = null
    @Volatile private var refreshRateChecked = false

    override fun targetRefreshRate(): Float = applicationDisplayRefreshRate() ?: 0f

    private fun applicationDisplayRefreshRate(): Float? {
        if (refreshRateChecked) return cachedRefreshRate
        val panel = service.getSystemService(DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val rate = panel?.let {
            val mode = it.mode
            chooseMirrorRefreshRate(
                it.supportedModes
                    .filter { m -> m.physicalWidth == mode.physicalWidth && m.physicalHeight == mode.physicalHeight }
                    .map { m -> m.refreshRate }
            )
        }
        cachedRefreshRate = rate
        refreshRateChecked = true
        return rate
    }

    private fun taskKey(window: V2Window): String = window.packageName

    override fun openNotification(item: DextopNotification) {
        dismissPopup()
        val intent = item.contentIntent ?: DextopNotificationListener.contentIntent(item.key)
        val existingWin = if (item.owner.isNotEmpty()) {
            windows.firstOrNull { !it.closing && it.packageName == item.owner && it.displayId > 0 }
        } else null
        if (existingWin != null) {
            activate(existingWin)
            if (intent != null) {
                runCatching {
                    val opts = android.app.ActivityOptions.makeBasic().apply {
                        launchDisplayId = existingWin.displayId
                        if (android.os.Build.VERSION.SDK_INT >= 34) {
                            setPendingIntentBackgroundActivityStartMode(
                                android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                            )
                        }
                    }.toBundle()
                    intent.send(service, 0, null, null, null, null, opts)
                }
            }
            return
        }
        if (item.owner.isNotEmpty()) {
            launch(item.owner)
            return
        }
        if (intent != null) {
            runCatching {
                val opts = android.app.ActivityOptions.makeBasic().apply {
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                    }
                }.toBundle()
                intent.send(service, 0, null, null, null, null, opts)
            }.onFailure { runCatching { intent.send() } }
        }
    }

    override fun dismissNotification(item: DextopNotification) {
        if (item.linux) NotificationCenter.remove(item.key)
        else DextopNotificationListener.cancel(item.key)
    }

    @Volatile private var capturedInputWindowId = -1
    private var capturedCursorX = 0f
    private var capturedCursorY = 0f
    private var capturedButtons = 0
    private var lastAutoFocusEditableAt = 0L
    private var lastAutoFocusEditableDisplay = -1

    @Volatile private var gameControlWindowId = -1
    private val mouseAsTouchOverrides = HashMap<Int, Boolean>()
    private var mouseAsTouchDownTime = 0L
    private var mouseAsTouchActive = false
    private var gameKeymapProfile: GameKeymapProfile? = null
    private var gameOverlayView: GameOverlayView? = null
    private var gameKeyHintsView: GameKeyHintsView? = null
    private var gameCaptureSquare: View? = null

    private fun defaultMouseAsTouch(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg.isEmpty()) return false
        // Keep native mouse for browsers and native Android/system/productivity apps
        if (pkg.startsWith("com.android.") || pkg.startsWith("com.samsung.") ||
            pkg.startsWith("com.sec.") || pkg.startsWith("com.termux") ||
            pkg.startsWith("com.google.android.apps.docs") ||
            pkg.startsWith("com.google.android.gm") ||
            pkg.startsWith("com.google.android.calendar") ||
            pkg.startsWith("com.microsoft.office") ||
            pkg.contains("chrome") || pkg.contains("firefox") || pkg.contains("fenix") ||
            pkg.contains("brave") || pkg.contains("edge") || pkg.contains("opera") ||
            pkg.contains("vivaldi") || pkg.contains("sbrowser") || pkg.contains("kiwi") ||
            pkg.contains("duckduckgo") || pkg.contains("browser") || pkg.contains("webview")
        ) {
            return false
        }
        return true
    }

    private fun isMouseAsTouchEnabled(window: V2Window): Boolean =
        mouseAsTouchOverrides[window.id] ?: defaultMouseAsTouch(window.packageName)
    private var gameCapture: GameCaptureEngine? = null
    private var resumeGameCaptureAfterPopup: Boolean = false
    private var lastContentMouseX: Float = Float.NaN
    private var lastContentMouseY: Float = Float.NaN

    private fun pauseGameCaptureForMenu() {
        if (gameControlWindowId >= 0 && gameCapture?.captureArmed == true && gameOverlayView?.editMode != true) {
            resumeGameCaptureAfterPopup = true
            gameCapture?.setMouseLocked(false)
        }
    }

    private fun resumeGameCaptureAfterMenuIfNeeded() {
        if (resumeGameCaptureAfterPopup && popup == null && !overviewActive &&
            gameControlWindowId >= 0 && gameOverlayView?.editMode != true
        ) {
            resumeGameCaptureAfterPopup = false
            gameCapture?.setMouseLocked(true)
        }
    }

    private fun createPointerCaptureSquare(window: V2Window): View {
        val sizePx = dp(28)
        val strokePx = dp(2).toFloat()
        val accent = palette.accent
        return object : View(displayContext) {
            private val sqStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                color = PlasmaTheme.withAlpha(accent, 0xCC)
            }
            private val sqFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = PlasmaTheme.withAlpha(accent, 0x24)
            }
            private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accent
            }

            override fun onDraw(canvas: Canvas) {
                val pad = strokePx
                canvas.drawRoundRect(pad, pad, width - pad, height - pad, dp(6).toFloat(), dp(6).toFloat(), sqFill)
                canvas.drawRoundRect(pad, pad, width - pad, height - pad, dp(6).toFloat(), dp(6).toFloat(), sqStroke)
                canvas.drawCircle(width * 0.5f, height * 0.5f, dp(2).toFloat(), dotPaint)
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            pointerIcon = android.view.PointerIcon.getSystemIcon(
                displayContext,
                android.view.PointerIcon.TYPE_NULL,
            )
            setOnCapturedPointerListener { _, ev ->
                if (gameControlWindowId != window.id) return@setOnCapturedPointerListener false
                gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
                gameCapture?.handleMouse(ev, isCaptured = true) == true
            }
            setOnHoverListener { _, ev ->
                if (gameControlWindowId == window.id && ev.isFromSource(InputDevice.SOURCE_MOUSE)) {
                    gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
                    gameCapture?.handleMouse(ev, isCaptured = false) == true
                } else false
            }
            setOnGenericMotionListener { _, ev ->
                if (gameControlWindowId == window.id && ev.isFromSource(InputDevice.SOURCE_MOUSE)) {
                    gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
                    gameCapture?.handleMouse(ev, isCaptured = false) == true
                } else false
            }
            setOnTouchListener { _, ev ->
                if (gameControlWindowId == window.id && ev.isFromSource(InputDevice.SOURCE_MOUSE)) {
                    gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
                    gameCapture?.handleMouse(ev, isCaptured = false) == true
                } else false
            }
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
        }
    }

    private fun positionCaptureSquare(window: V2Window, square: View) {
        val frameW = window.view.contentFrame.width.takeIf { it > 0 } ?: window.frame.width()
        val frameH = window.view.contentFrame.height.takeIf { it > 0 } ?: window.frame.height()
        val sizePx = dp(28)
        val cx = (if (lastContentMouseX.isNaN()) frameW * 0.5f else lastContentMouseX)
            .coerceIn(sizePx * 0.5f, (frameW - sizePx * 0.5f).coerceAtLeast(sizePx * 0.5f))
        val cy = (if (lastContentMouseY.isNaN()) frameH * 0.5f else lastContentMouseY)
            .coerceIn(sizePx * 0.5f, (frameH - sizePx * 0.5f).coerceAtLeast(sizePx * 0.5f))
        square.x = cx - sizePx * 0.5f
        square.y = cy - sizePx * 0.5f
    }

    private fun setGameCapture(window: V2Window, enabled: Boolean, openEditor: Boolean = false) {
        if (!enabled) {
            detachGameControls()
            return
        }
        val sameWindow = gameControlWindowId == window.id
        if (!sameWindow) detachGameControls()
        releaseDirectInputCapture()
        activate(window)

        val profile = (if (sameWindow) gameKeymapProfile else null)
            ?: GameKeymapStore.load(service, window.packageName)
        gameKeymapProfile = profile
        gameControlWindowId = window.id

        val overlay = gameOverlayView ?: GameOverlayView(
            context = displayContext,
            darkTheme = palette.dark,
            onSaveProfile = { saved ->
                gameKeymapProfile = saved
                GameKeymapStore.save(service, saved)
                gameCapture?.configure(saved, window.displayWidth, window.displayHeight)
                gameKeyHintsView?.update(saved, visible = true)
            },
            onCloseEditor = {
                gameOverlayView?.visibility = View.GONE
                gameKeyHintsView?.update(gameKeymapProfile, visible = true)
                if (gameControlWindowId == window.id) {
                    gameCapture?.setMouseLocked(true)
                }
            },
            onShieldMouseEvent = { ev ->
                gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
                gameCapture?.handleMouse(ev, isCaptured = false) == true
            },
        ).also {
            gameOverlayView = it
            it.visibility = View.GONE
            window.view.contentFrame.addView(it, FrameLayout.LayoutParams(-1, -1))
        }

        val hintsView = gameKeyHintsView ?: GameKeyHintsView(
            context = displayContext,
            darkTheme = palette.dark,
        ).also {
            gameKeyHintsView = it
            window.view.contentFrame.addView(it, FrameLayout.LayoutParams(-1, -1))
        }

        val square = gameCaptureSquare ?: createPointerCaptureSquare(window).also {
            gameCaptureSquare = it
            it.visibility = View.GONE
            window.view.contentFrame.addView(it)
        }

        fun syncPointerLock(locked: Boolean) {
            host.setHostPointerCapture(locked)
            if (locked) {
                // No full-window overlay in play mode: spawn only the pointer-sized capture square
                // right under the mouse pointer to lock & track movement + LMB/RMB.
                overlay.visibility = View.GONE
                hintsView.update(gameKeymapProfile, visible = true)
                hintsView.bringToFront()
                positionCaptureSquare(window, square)
                square.visibility = View.VISIBLE
                square.bringToFront()
                square.requestFocus()
                runCatching { square.requestPointerCapture() }
                window.view.content.pointerIcon = android.view.PointerIcon.getSystemIcon(
                    displayContext,
                    android.view.PointerIcon.TYPE_NULL,
                )
            } else {
                runCatching { square.releasePointerCapture() }
                square.visibility = View.GONE
                hintsView.update(gameKeymapProfile, visible = !overlay.editMode)
                window.view.content.pointerIcon = android.view.PointerIcon.getSystemIcon(
                    displayContext,
                    android.view.PointerIcon.TYPE_ARROW,
                )
            }
            gameKeymapProfile?.let { p -> overlay.updateState(p, active = true, locked = locked) }
        }

        val engine = gameCapture ?: GameCaptureEngine(
            injectTouch = { ev ->
                val target = window.displayId
                // Zero-hop inline async injection: sub-millisecond key-to-touch latency.
                if (target >= 0) injectTouchDirect(ev, target)
                else ev.recycle()
            },
            handler = handler,
            onCaptureLockChanged = { locked -> handler.post { syncPointerLock(locked) } },
        ).also { gameCapture = it }
        engine.configure(profile, window.displayWidth, window.displayHeight)

        if (openEditor) {
            engine.setMouseLocked(false)
            square.visibility = View.GONE
            hintsView.update(profile, visible = false)
            overlay.visibility = View.VISIBLE
            overlay.bringToFront()
            overlay.updateState(profile, active = true, locked = false)
            overlay.setEditMode(true)
        } else {
            overlay.setEditMode(false)
            overlay.visibility = View.GONE
            hintsView.update(profile, visible = true)
            engine.setMouseLocked(true)
            syncPointerLock(true)
        }
        host.log("Game capture enabled editor=$openEditor window=${window.id} pkg=${window.packageName}")
    }

    private fun toggleMouseAsTouch(window: V2Window) {
        val next = !isMouseAsTouchEnabled(window)
        mouseAsTouchOverrides[window.id] = next
        mouseAsTouchActive = false
        host.log("Mouse as touch ${if (next) "enabled" else "disabled"} for window ${window.id}")
    }

    private fun detachGameControls() {
        val prevId = gameControlWindowId
        resumeGameCaptureAfterPopup = false
        gameCapture?.releaseAll()
        gameCapture = null
        gameCaptureSquare?.let { sq ->
            runCatching { sq.releasePointerCapture() }
            (sq.parent as? android.view.ViewGroup)?.removeView(sq)
        }
        gameCaptureSquare = null
        gameKeyHintsView?.let { hv ->
            (hv.parent as? android.view.ViewGroup)?.removeView(hv)
        }
        gameKeyHintsView = null
        gameOverlayView?.let { v ->
            (v.parent as? android.view.ViewGroup)?.removeView(v)
        }
        gameOverlayView = null
        gameControlWindowId = -1
        gameKeymapProfile = null
        if (prevId >= 0) {
            host.setHostPointerCapture(false)
            windows.firstOrNull { it.id == prevId }?.let { win ->
                win.view.content.pointerIcon = android.view.PointerIcon.getSystemIcon(
                    displayContext,
                    android.view.PointerIcon.TYPE_ARROW,
                )
                runCatching { win.view.content.releasePointerCapture() }
            }
            host.log("Game capture detached from window $prevId")
        }
    }

    private fun toggleDirectInputCapture(window: V2Window) {
        if (capturedInputWindowId == window.id) {
            releaseDirectInputCapture()
            return
        }
        releaseDirectInputCapture()
        activate(window)
        capturedInputWindowId = window.id
        capturedCursorX = (window.displayWidth / 2f).coerceAtLeast(1f)
        capturedCursorY = (window.displayHeight / 2f).coerceAtLeast(1f)
        capturedButtons = 0
        window.view.content.requestFocus()
        runCatching { window.view.content.requestPointerCapture() }
        focusWindowDisplay(window)
        host.log("Direct mouse & keyboard capture enabled for window ${window.id} (Ctrl+Alt+G to release)")
    }

    private fun releaseDirectInputCapture() {
        val prevId = capturedInputWindowId
        if (prevId < 0) return
        capturedInputWindowId = -1
        capturedButtons = 0
        windows.firstOrNull { it.id == prevId }?.let { win ->
            runCatching { win.view.content.releasePointerCapture() }
        }
        host.log("Direct mouse & keyboard capture released for window $prevId")
    }

    override fun onContentFrame(window: V2Window) {}

    override fun captureLost(window: V2Window) {
        if (capturedInputWindowId == window.id) {
            capturedInputWindowId = -1
            capturedButtons = 0
        }
        // Do NOT unlock gameCapture here: Capture uses kernel EVIOCGRAB on Display 0,
        // which deliberately shifts window focus to Display 0 (causing V2WindowView
        // onWindowFocusChanged(false) -> captureLost). Only Alt / ~ / Esc / Stop unlocks it.
    }

    override fun resolvePointerIconType(x: Float, y: Float): Int {
        if (!running || autoMode) return android.view.PointerIcon.TYPE_ARROW
        if (gameControlWindowId >= 0 && gameCapture?.mouseLocked == true && gameOverlayView?.editMode != true) {
            return android.view.PointerIcon.TYPE_NULL
        }
        if (popup != null || overviewActive) return android.view.PointerIcon.TYPE_ARROW
        val ordered = windows.filter { isShown(it) }
            .sortedByDescending { windowsLayer.indexOfChild(it.view) }
        for (win in ordered) {
            val v = win.view
            val lx = x - v.x
            val ly = y - v.y
            if (lx >= 0f && ly >= 0f && lx < v.width && ly < v.height) {
                return v.pointerIconTypeAt(lx, ly)
            }
        }
        return android.view.PointerIcon.TYPE_ARROW
    }

    override fun handleRawMouseEvent(dx: Int, dy: Int, buttonCode: Int, buttonValue: Int): Boolean {
        if (gameControlWindowId < 0 || gameOverlayView?.editMode == true) return false
        val win = windows.firstOrNull { it.id == gameControlWindowId && isShown(it) } ?: return false
        gameCapture?.updateDisplaySize(win.displayWidth, win.displayHeight)
        return gameCapture?.handleRawMouse(dx, dy, buttonCode, buttonValue) == true
    }

    override fun handleHostCapturedMouse(event: MotionEvent, dx: Float, dy: Float): Boolean {
        if (gameControlWindowId < 0 || gameOverlayView?.editMode == true) return false
        val win = windows.firstOrNull { it.id == gameControlWindowId && isShown(it) } ?: return false
        gameCapture?.updateDisplaySize(win.displayWidth, win.displayHeight)
        if (dx != 0f || dy != 0f) gameCapture?.applyCrosshairDelta(dx, dy)
        if (event.actionMasked != MotionEvent.ACTION_MOVE && event.actionMasked != MotionEvent.ACTION_HOVER_MOVE) {
            gameCapture?.handleMouse(event, isCaptured = true)
        }
        return true
    }

    override fun forwardCapturedInput(window: V2Window, event: MotionEvent) {
        if (gameControlWindowId == window.id && gameOverlayView?.editMode != true) {
            gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
            if (gameCapture?.handleMouse(event, isCaptured = true) == true) return
        }
        if (capturedInputWindowId != window.id) return
        val target = window.displayId
        if (target < 0 || overviewActive) return
        val maxW = (window.displayWidth - 1).coerceAtLeast(1).toFloat()
        val maxH = (window.displayHeight - 1).coerceAtLeast(1).toFloat()
        val dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X).takeIf { it != 0f } ?: event.x
        val dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y).takeIf { it != 0f } ?: event.y
        if (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            capturedCursorX = (capturedCursorX + dx).coerceIn(0f, maxW)
            capturedCursorY = (capturedCursorY + dy).coerceIn(0f, maxH)
        }
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                capturedButtons = capturedButtons or event.actionButton
                MotionEvent.ACTION_BUTTON_PRESS
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                capturedButtons = capturedButtons and event.actionButton.inv()
                MotionEvent.ACTION_BUTTON_RELEASE
            }
            MotionEvent.ACTION_DOWN -> {
                capturedButtons = event.buttonState.takeIf { it != 0 } ?: MotionEvent.BUTTON_PRIMARY
                MotionEvent.ACTION_DOWN
            }
            MotionEvent.ACTION_UP -> {
                capturedButtons = 0
                MotionEvent.ACTION_UP
            }
            MotionEvent.ACTION_SCROLL -> MotionEvent.ACTION_SCROLL
            MotionEvent.ACTION_MOVE -> if (capturedButtons != 0) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE
            else -> event.actionMasked
        }
        val synth = motionFactory.obtainMouseEvent(
            downTime = event.downTime,
            eventTime = event.eventTime,
            action = action,
            x = capturedCursorX,
            y = capturedCursorY,
            pressure = if (capturedButtons != 0) 1f else 0f,
            metaState = event.metaState,
            buttonState = capturedButtons,
            deviceId = event.deviceId,
            flags = event.flags,
            relX = dx,
            relY = dy,
            vScroll = if (action == MotionEvent.ACTION_SCROLL) event.getAxisValue(MotionEvent.AXIS_VSCROLL) else 0f,
            hScroll = if (action == MotionEvent.ACTION_SCROLL) event.getAxisValue(MotionEvent.AXIS_HSCROLL) else 0f,
        )
        val isPress = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS
        injectAsync(synth, target, ensureFocus = isPress || focusedInputDisplayId != target)
    }

    override fun onEditableFieldFocused(targetDisplay: Int, bounds: Rect, alreadyFocused: Boolean) {
        if (!running || targetDisplay < 0 || contentPointerDown) return
        if (focusedInputDisplayId == targetDisplay) return
        val window = windows.firstOrNull { it.displayId == targetDisplay && !it.closing && !it.minimized } ?: return
        if (window.id != activeId && window.id != capturedInputWindowId) return
        val now = SystemClock.uptimeMillis()
        if (lastAutoFocusEditableDisplay == targetDisplay && now - lastAutoFocusEditableAt < 350L) return
        lastAutoFocusEditableDisplay = targetDisplay
        lastAutoFocusEditableAt = now
        // Focus the app's virtual display without injecting synthetic taps that cancel text selection handles.
        focusedInputDisplayId = targetDisplay
        focusWindowDisplay(window)
    }

    /** Makes tasks on [appDisplay] fill it instead of opening as freeform windows. */
    private fun syncDisplayOrientation(appDisplay: Int) {
        val type = Class.forName("android.view.IWindowManager")
        // Ensure opened apps receive the actual orientation of their VirtualDisplay
        // (landscape when w >= h, portrait when h > w) instead of being rotated/letterboxed.
        val ignoreOk = runCatching {
            type.getMethod("setIgnoreOrientationRequest", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, true)
            true
        }.getOrDefault(false)
        val fixedOk = runCatching {
            type.getMethod("setFixedToUserRotation", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, 2) // FIXED_TO_USER_ROTATION_ENABLED
            true
        }.getOrDefault(false)
        runCatching {
            type.getMethod("freezeDisplayRotation", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
                .invoke(windowService, appDisplay, android.view.Surface.ROTATION_0, "vdex-orientation")
        }.recoverCatching {
            type.getMethod("freezeDisplayRotation", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, android.view.Surface.ROTATION_0)
        }
        // Only spawn ordered wm shell fallback if Binder reflection failed.
        if (!ignoreOk) {
            host.privilegedExecute("wm", "set-ignore-orientation-request", "-d", appDisplay.toString(), "true")
        }
        if (!fixedOk) {
            host.privilegedExecute("wm", "fixed-to-user-rotation", "-d", appDisplay.toString(), "enabled")
        }
    }

    private fun useFullscreenWindowing(appDisplay: Int) {
        val ok = runCatching {
            Class.forName("android.view.IWindowManager")
                .getMethod("setWindowingMode", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(windowService, appDisplay, TaskBridge.WINDOWING_MODE_FULLSCREEN)
            true
        }.onFailure { host.log("Plasma v2 fullscreen windowing binder failed display=$appDisplay: ${it.message}") }.getOrDefault(false)
        if (!ok) {
            if (!host.privilegedExecute("cmd", "window", "set-display-windowing-mode", "-d", appDisplay.toString(), "1")) {
                host.privilegedExecute("wm", "set-display-windowing-mode", "-d", appDisplay.toString(), "1")
            }
        }
    }

    /**
     * An adopted task keeps the freeform mode and bounds it had on the Dextop
     * display, so it must be switched to fullscreen explicitly after the move.
     */
    private fun moveTaskIntoWindow(task: TaskSnapshot, appDisplay: Int): Boolean {
        val moved = bridge.moveTaskToDisplay(task, appDisplay)
        if (moved && fullscreenAppDisplays) {
            bridge.setWindowingMode(task, TaskBridge.WINDOWING_MODE_FULLSCREEN)
        }
        return moved
    }

    /** Gives the window's display input focus, which the IME requires to open. */
    private fun focusWindowDisplay(window: V2Window) {
        val appDisplay = window.displayId
        if (appDisplay < 0) return
        focusedInputDisplayId = appDisplay
        runCatching {
            wmExecutor.execute {
                runCatching { bridge.tasks(appDisplay).firstOrNull()?.let(bridge::focus) }
                bridge.focusDisplay(appDisplay)
            }
        }
    }

    /** Deck keys can target the editor's display without first focusing the desktop. */
    fun hostKeyboardDisplayId(): Int = windows.firstOrNull {
        it.id == activeId && !it.minimized && !it.closing
    }?.displayId?.takeIf { it >= 0 } ?: displayId

    @Volatile private var focusedInputDisplayId = -1
    @Volatile private var directFocusedWindowId = -1
    @Volatile private var lastHoverDisplayId = -1
    @Volatile private var contentPointerDown = false
    private val inputMatrix = android.graphics.Matrix()
    private val virtualMouseBridge = VirtualMouseBridge()
    private val focusedInputRelay by lazy {
        FocusedWindowInputRelay(inputService, injectMethod, setEventDisplay, motionFactory, virtualMouseBridge)
    }

    fun hasFocusedWindowCapture(): Boolean =
        directFocusedWindowId >= 0 && popup == null && !overviewActive && !peeking && bookUi?.hasWindows != true

    override fun focusedWindowDisplayId(): Int {
        if (!hasFocusedWindowCapture()) return -1
        return windows.firstOrNull { it.id == directFocusedWindowId && !it.minimized && !it.closing }?.displayId ?: -1
    }

    private fun engageWindowInputFocus(window: V2Window) {
        if (window.minimized || window.closing || window.displayId < 0) return
        if (popup != null || overviewActive || peeking || bookUi?.hasWindows == true) return
        directFocusedWindowId = window.id
        focusedInputRelay.engage(window.id, window.displayId)
        if (focusedInputDisplayId != window.displayId) {
            focusedInputDisplayId = window.displayId
            focusWindowDisplay(window)
        }
    }

    override fun releaseWindowInputFocus() {
        contentPointerDown = false
        directFocusedWindowId = -1
        focusedInputDisplayId = -1
        focusedInputRelay.release()
    }

    @Volatile private var cachedMouseDeviceId = -1
    @Volatile private var lastMouseDeviceScanAt = 0L

    private fun resolveMouseDeviceId(eventDeviceId: Int): Int {
        if (eventDeviceId > 0) return eventDeviceId
        val now = SystemClock.uptimeMillis()
        if (cachedMouseDeviceId > 0 && now - lastMouseDeviceScanAt < 5_000L) return cachedMouseDeviceId
        lastMouseDeviceScanAt = now
        val found = runCatching {
            InputDevice.getDeviceIds().firstOrNull { id ->
                id > 0 && InputDevice.getDevice(id)?.let { dev ->
                    (dev.sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                } == true
            } ?: 0
        }.getOrDefault(0)
        cachedMouseDeviceId = found
        return found
    }

    private fun obtainMouseHoverEvent(
        sourceEvent: MotionEvent,
        x: Float,
        y: Float,
        action: Int = MotionEvent.ACTION_HOVER_MOVE,
    ): MotionEvent = motionFactory.obtainMouseHover(action, x, y, sourceEvent.metaState)

    @Volatile private var mouseDownTime = 0L

    private fun obtainTouchFromMouse(action: Int, x: Float, y: Float, pointerId: Int = 0): MotionEvent {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) mouseAsTouchDownTime = now
        val downTime = if (mouseAsTouchDownTime > 0L) mouseAsTouchDownTime else now
        return motionFactory.obtainTouchEvent(downTime, now, action, x, y, pointerId)
    }

    override fun forwardInput(window: V2Window, event: MotionEvent, source: View) {
        val target = window.displayId
        if (target < 0 || source.width <= 0 || source.height <= 0 || overviewActive) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_BUTTON_PRESS -> contentPointerDown = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> contentPointerDown = false
            MotionEvent.ACTION_BUTTON_RELEASE -> if (event.buttonState == 0) contentPointerDown = false
        }
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            lastContentMouseX = event.x
            lastContentMouseY = event.y
            val edgePad = dp(4).toFloat()
            val nearEdge = event.x <= edgePad || event.x >= source.width - edgePad ||
                event.y <= edgePad || event.y >= source.height - edgePad
            val dragging = contentPointerDown || event.buttonState != 0 || mouseAsTouchActive
            if (nearEdge && !dragging) {
                releaseWindowInputFocus()
            } else if (window.id == activeId && !window.minimized) {
                engageWindowInputFocus(window)
            }
        } else if (event.actionMasked == MotionEvent.ACTION_DOWN && window.id == activeId && !window.minimized) {
            engageWindowInputFocus(window)
        }
        if (gameControlWindowId == window.id && gameOverlayView?.editMode != true &&
            event.isFromSource(InputDevice.SOURCE_MOUSE)
        ) {
            gameCapture?.updateDisplaySize(window.displayWidth, window.displayHeight)
            if (gameCapture?.handleMouse(event, isCaptured = false) == true) return
        }
        val scaleX = window.displayWidth / source.width.toFloat()
        val scaleY = window.displayHeight / source.height.toFloat()
        val action = event.actionMasked
        val altTouchPassThrough = (gameControlWindowId == window.id && gameCapture?.freeCursorForTouch == true) ||
            (gamingMode.activeWindowId == window.id && altDown)
        // Mouse as Touch (default for non-browser/non-system apps like YouTube, or while Alt/toggle-free in Capture/Gaming Mode):
        // send crisp single-tap touch presses while preserving mouse wheel scroll!
        if ((isMouseAsTouchEnabled(window) || altTouchPassThrough) && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            val tx = (event.x * scaleX).coerceIn(0f, (window.displayWidth - 1).coerceAtLeast(1).toFloat())
            val ty = (event.y * scaleY).coerceIn(0f, (window.displayHeight - 1).coerceAtLeast(1).toFloat())
            val pid = if (gameControlWindowId == window.id && gameCapture?.freeCursorForTouch == true) 9 else 0
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    mouseAsTouchActive = true
                    injectTouchDirect(obtainTouchFromMouse(MotionEvent.ACTION_DOWN, tx, ty, pid), target)
                    return
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mouseAsTouchActive) {
                        injectTouchDirect(obtainTouchFromMouse(MotionEvent.ACTION_MOVE, tx, ty, pid), target)
                        return
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mouseAsTouchActive) {
                        mouseAsTouchActive = false
                        injectTouchDirect(obtainTouchFromMouse(action, tx, ty, pid), target)
                        return
                    }
                }
                // Block mouse hover/button-press duplicates so clicks register cleanly as single touch taps
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT,
                MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> return
            }
        }
        // Zero-latency direct relay:
        // - For the focused (clicked) window: uses FocusedWindowInputRelay with clean deviceId=0
        //   SOURCE_MOUSE / TOOL_TYPE_MOUSE events so Chrome CSS :hover, tooltips, clicks, and scroll
        //   all work natively at sub-millisecond latency.
        // - For unfocused windows: still allows wheel scrolling without stealing focus.
        if (window.id == activeId && !window.minimized) {
            focusedInputRelay.relayMotion(
                event = event,
                targetDisplayId = target,
                scaleX = scaleX,
                scaleY = scaleY,
                displayWidth = window.displayWidth,
                displayHeight = window.displayHeight,
            )
            return
        }
        if (action == MotionEvent.ACTION_SCROLL && event.pointerCount > 0) {
            focusedInputRelay.relayMotion(
                event = event,
                targetDisplayId = target,
                scaleX = scaleX,
                scaleY = scaleY,
                displayWidth = window.displayWidth,
                displayHeight = window.displayHeight,
            )
            return
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE
        ) {
            focusedInputRelay.relayMotion(
                event = event,
                targetDisplayId = target,
                scaleX = scaleX,
                scaleY = scaleY,
                displayWidth = window.displayWidth,
                displayHeight = window.displayHeight,
            )
        }
    }

    private data class PendingHover(val event: MotionEvent, val target: Int)
    private val pendingHover = java.util.concurrent.atomic.AtomicReference<PendingHover?>(null)
    private val hoverDrainScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun injectTouchDirect(event: MotionEvent, target: Int) {
        try {
            setEventDisplay.invoke(event, target)
            injectMethod.invoke(inputService, event, INJECT_ASYNC)
        } catch (e: Throwable) {
            Log.w(TAG, "direct touch injection failed", e)
        } finally {
            event.recycle()
        }
    }

    private fun injectAsync(event: InputEvent, target: Int, ensureFocus: Boolean = false) {
        if (!ensureFocus && event is MotionEvent && event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            val prev = pendingHover.getAndSet(PendingHover(event, target))
            prev?.event?.recycle()
            if (hoverDrainScheduled.compareAndSet(false, true)) {
                runCatching {
                    inputExecutor.execute {
                        hoverDrainScheduled.set(false)
                        val item = pendingHover.getAndSet(null) ?: return@execute
                        runCatching {
                            setEventDisplay.invoke(item.event, item.target)
                            injectMethod.invoke(inputService, item.event, INJECT_ASYNC)
                        }.onFailure { Log.w(TAG, "hover input injection failed", it) }
                        item.event.recycle()
                    }
                }.onFailure {
                    hoverDrainScheduled.set(false)
                    pendingHover.getAndSet(null)?.event?.recycle()
                }
            }
            return
        }
        // Discard any queued stale hover so it can never interleave between ACTION_DOWN and ACTION_UP.
        pendingHover.getAndSet(null)?.event?.recycle()
        runCatching {
            inputExecutor.execute {
                runCatching {
                    setEventDisplay.invoke(event, target)
                    injectMethod.invoke(inputService, event, INJECT_ASYNC)
                }.onFailure { Log.w(TAG, "input injection failed", it) }
                if (event is MotionEvent) event.recycle()
            }
        }
    }
    // endregion

    // region geometry
    /** An extended desktop's screens (see DesktopShell.setOutputs); the first has the panel. */
    private var outputs: List<Rect> = emptyList()

    private fun primaryOutput(): Rect = outputs.firstOrNull() ?: Rect(0, 0, width, height)

    /** The screen the active window is on (new windows open there too). */
    private fun currentOutput(): Rect {
        if (outputs.isEmpty()) return Rect(0, 0, width, height)
        val frame = windows.firstOrNull { it.id == activeId && isShown(it) }?.frame ?: return primaryOutput()
        return outputOf(frame)
    }

    /** The screen at ([x], [y]); outside every screen (screens of different sizes), the nearest. */
    private fun outputAt(x: Int, y: Int): Rect {
        if (outputs.isEmpty()) return Rect(0, 0, width, height)
        return Rect(outputs.firstOrNull { it.contains(x, y) } ?: outputs.minBy { output ->
            val dx = maxOf(output.left - x, 0, x - output.right).toLong()
            val dy = maxOf(output.top - y, 0, y - output.bottom).toLong()
            dx * dx + dy * dy
        })
    }

    /** The screen [frame] is on: the one holding its centre. */
    private fun outputOf(frame: Rect): Rect = outputAt(frame.centerX(), frame.centerY())

    /** Whether another screen continues at ([x], [y]), so the pointer crosses there instead of stopping. */
    private fun onAnotherScreen(x: Int, y: Int) = outputs.any { it.contains(x, y) }

    /** Where [window] maximizes and tiles: its own screen's work area. */
    private fun workAreaFor(window: V2Window): Rect = if (autoMode) workArea() else workAreaOf(outputOf(window.frame))

    override fun setOutputs(outputs: List<Rect>) {
        this.outputs = outputs.map(::Rect)
        if (!running || autoMode) return
        bookUi?.place(primaryOutput())
        if (bookUi == null) layoutPanel()
        wallpaper.refresh()
        // Every window stays on its screen: maximized, tiled and full-screen ones fill it again.
        windows.forEach { window ->
            when {
                window.fullscreen -> setFrame(window, Rect(outputAt(window.frame.centerX(), window.frame.centerY())), resizeDisplay = true)
                window.maximized -> setFrame(window, workAreaFor(window), resizeDisplay = true)
                window.tile != TileZone.NONE -> setFrame(window, tileRect(window.tile, workAreaFor(window)), resizeDisplay = true)
                else -> setFrame(window, clampFrame(Rect(window.frame)), resizeDisplay = true)
            }
        }
        updatePanelFloat(force = true)
    }

    /** [output] less the panel (or Book's bars), which only the first screen has. */
    private fun workAreaOf(output: Rect): Rect {
        val primary = output == primaryOutput()
        return bookUi?.let {
            val top = output.top + if (primary) it.topInset else 0
            Rect(output.left, top, output.right, (output.bottom - if (primary) it.bottomInset else 0).coerceAtLeast(top + 1))
        } ?: Rect(output)
    }

    private fun workArea(): Rect = if (autoMode) {
        autoUi?.takeIf { it.width>0 && it.height>0 }?.appBounds()?.firstOrNull() ?: Rect(0,0,width,height)
    } else workAreaOf(currentOutput())

    private fun smartPlacement(): Rect {
        val area = workArea()
        if (autoMode) return area
        val w = (area.width() * .62f).roundToInt().coerceAtLeast(minOf(area.width(), dp(480)))
        val h = (area.height() * .74f).roundToInt().coerceAtLeast(minOf(area.height(), dp(360)))
        val cascade = windows.count { isShown(it) } % 6
        val step = dp(28)
        val left = (area.left + (area.width() - w) / 2 + (cascade - 2) * step).coerceIn(area.left, (area.right - w).coerceAtLeast(area.left))
        val top = (area.top + (area.height() - h) / 2 + (cascade - 2) * step).coerceIn(area.top, (area.bottom - h).coerceAtLeast(area.top))
        return Rect(left, top, left + w, top + h)
    }

    private fun clampFrame(frame: Rect): Rect {
        val area = if (autoMode) workArea() else workAreaOf(outputOf(frame))
        if (frame.width() > area.width()) frame.right = frame.left + area.width()
        if (frame.height() > area.height()) frame.bottom = frame.top + area.height()
        if (frame.top < area.top) frame.offset(0, area.top - frame.top)
        if (frame.top > area.bottom - titleHeight) frame.offset(0, area.bottom - titleHeight - frame.top)
        val keep = dp(64)
        if (frame.right < keep) frame.offset(keep - frame.right, 0)
        if (frame.left > width - keep) frame.offset(width - keep - frame.left, 0)
        return frame
    }

    private fun tileRect(zone: TileZone, a: Rect = workArea()): Rect {
        val b = WindowSnapPolicy.computeTileBounds(zone, SnapBounds(a.left, a.top, a.right, a.bottom))
        return Rect(b.left, b.top, b.right, b.bottom)
    }

    private fun isShown(window: V2Window) =
        !window.minimized && !window.closing && (window.onAllDesktops || window.desktop == currentDesktop) &&
            (!autoMode || workspace.visible(window.id))

    /** Places the window view; the application display follows when [resizeDisplay] is set. */
    private fun setFrame(window: V2Window, frame: Rect, resizeDisplay: Boolean) {
        window.frame.set(frame)
        if (autoMode) {
            window.maximized = true
            window.view.titleBar.visibility = View.GONE
        }
        val view = window.view
        val params = view.layoutParams as FrameLayout.LayoutParams
        val w = frame.width() + grip * 2
        val h = frame.height() + grip * 2
        val sizeChanged = params.width != w || params.height != h
        if (sizeChanged) {
            params.width = w
            params.height = h
            view.layoutParams = params
        }
        view.x = (frame.left - grip).toFloat()
        view.y = (frame.top - grip).toFloat()
        if (sizeChanged || resizeDisplay) view.refreshCorners()
        if (resizeDisplay) {
            // Tiled partners' corners and shadows depend on this window too.
            windows.forEach {
                it.view.refreshCorners()
                it.view.refreshElevation(it.id == activeId)
            }
        }
        if (resizeDisplay) resizeWindowDisplay(window)
    }

    private fun resizeWindowDisplay(window: V2Window) {
        val display = window.display ?: return
        val surface = window.surface ?: return
        val w = window.clientWidth().coerceAtLeast(1)
        val h = window.clientHeight(titleHeight)
        val dpi = densityFor(window)
        val previousDpi = windowDensity[window.id]
        if (w == window.displayWidth && h == window.displayHeight && dpi == previousDpi) return
        window.displayWidth = w
        window.displayHeight = h
        windowDensity[window.id] = dpi
        // The display resize keeps its density for DeX; the zoom is a WMS density override instead.
        if (previousDpi != null && previousDpi != dpi && window.displayId >= 0)
            host.privilegedExecute("wm", "density", dpi.toString(), "-d", window.displayId.toString())
        runCatching { window.view.content.surfaceTexture?.setDefaultBufferSize(w, h) }
        wmExecutor.execute { runCatching { display.resize(surface, w, h, dpi) } }
    }

    private val frameAnimators = HashMap<Int, ValueAnimator>()

    /** Animates live window content between two frames using a single layout pass + GPU transform. */
    private fun animateFrame(window: V2Window, target: Rect) {
        animateBookFrame(window, target)
    }
    // endregion

    private val bookFrameAnimators = HashMap<Int, ValueAnimator>()
    private val animatingFrames = HashSet<Int>()
    private val animateFrameFailsafes = HashMap<Int, Runnable>()
    private val minimizeEndRunnables = HashMap<Int, Runnable>()

    /**
     * Maximize, restore, and snap animation: applies the target LayoutParams once and
     * animates pure GPU x/y/scaleX/scaleY on RenderThread (zero per-frame requestLayout
     * or SurfaceTexture buffer reallocation), then resizes the VirtualDisplay when it lands.
     */
    private fun animateBookFrame(window: V2Window, target: Rect) {
        val to = Rect(target)
        val from = Rect(window.frame)
        bookFrameAnimators.remove(window.id)?.cancel()
        frameAnimators.remove(window.id)?.cancel()
        animateFrameFailsafes.remove(window.id)?.let(handler::removeCallbacks)
        val view = window.view
        view.animate().cancel()
        val duration = settings.duration(170L)
        if (duration <= 0L || from.isEmpty || to.isEmpty || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            animatingFrames.remove(window.id)
            view.scaleX = 1f
            view.scaleY = 1f
            setFrame(window, to, resizeDisplay = true)
            updateOccludedDisplays()
            updatePanelFloat()
            return
        }
        // Keep wallpaper and lower surfaces visible until the expand/restore animation finishes.
        animatingFrames.add(window.id)
        if (!gamingMode.isActive && wallpaper.visibility != View.VISIBLE) {
            wallpaper.visibility = View.VISIBLE
        }
        // Lay out once at target dimensions, then visually transform from the old rect to the new rect.
        setFrame(window, to, resizeDisplay = false)
        val toFullW = (to.width() + grip * 2).coerceAtLeast(1).toFloat()
        val toFullH = (to.height() + grip * 2).coerceAtLeast(1).toFloat()
        val fromFullW = (from.width() + grip * 2).coerceAtLeast(1).toFloat()
        val fromFullH = (from.height() + grip * 2).coerceAtLeast(1).toFloat()
        view.pivotX = 0f
        view.pivotY = 0f
        view.scaleX = (fromFullW / toFullW).coerceIn(0.15f, 4f)
        view.scaleY = (fromFullH / toFullH).coerceIn(0.15f, 4f)
        view.x = (from.left - grip).toFloat()
        view.y = (from.top - grip).toFloat()
        val finishAnim = {
            if (animatingFrames.remove(window.id)) {
                animateFrameFailsafes.remove(window.id)?.let(handler::removeCallbacks)
                view.scaleX = 1f
                view.scaleY = 1f
                if (!window.closing && !window.minimized) {
                    resizeWindowDisplay(window)
                    windows.forEach { it.view.refreshElevation(it.id == activeId) }
                    updateOccludedDisplays()
                    updatePanelFloat()
                }
            }
        }
        val failsafe = Runnable { finishAnim() }
        animateFrameFailsafes[window.id] = failsafe
        handler.postDelayed(failsafe, duration + 80L)
        view.animate()
            .x((to.left - grip).toFloat())
            .y((to.top - grip).toFloat())
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(duration)
            .setInterpolator(if (book) AospMotion.VIEW_EMPHASIZED_DECELERATE else PlasmaTheme.inOutCubic)
            .withEndAction { finishAnim() }
            .start()
    }

    // region V2WindowHost
    override fun isActive(window: V2Window) = window.id == activeId


    /** Active Android application display id, or -1 if no composited app window is focused. */
    val activeAppDisplayId: Int
        get() = windows.firstOrNull { it.id == activeId && !it.minimized && !it.closing }
            ?.displayId?.takeIf { it >= 0 } ?: -1

    private val occludedDisplayWindows = HashSet<Int>()

    /** Detaches VirtualDisplay surfaces for windows completely covered by an opaque window above them. */
    private fun updateOccludedDisplays() {
        if (autoMode || !running) return
        val visibleOrdered = windows.filter { isShown(it) }.sortedBy { windowsLayer.indexOfChild(it.view) }
        val newlyOccluded = HashSet<Int>()
        for (i in visibleOrdered.indices) {
            val lower = visibleOrdered[i]
            val covered = (i + 1 until visibleOrdered.size).any { j ->
                val upper = visibleOrdered[j]
                upper.id !in animatingFrames && upper.frame.contains(lower.frame)
            }
            if (covered) newlyOccluded += lower.id
        }
        val wallpaperCovered = !overviewActive && !peeking &&
            visibleOrdered.any { it.id !in animatingFrames && (it.fullscreen || it.maximized) }
        if (!gamingMode.isActive) {
            val wantVis = if (wallpaperCovered) View.GONE else View.VISIBLE
            if (wallpaper.visibility != wantVis) wallpaper.visibility = wantVis
        }
        visibleOrdered.forEach { win ->
            val wasOccluded = win.id in occludedDisplayWindows
            val nowOccluded = win.id in newlyOccluded
            if (nowOccluded && !wasOccluded) {
                occludedDisplayWindows += win.id
                val display = win.display ?: return@forEach
                wmExecutor.execute {
                    if (win.id in occludedDisplayWindows) display.setDestinationSurface(null)
                }
            } else if (!nowOccluded && wasOccluded) {
                occludedDisplayWindows -= win.id
                resumeVisibleDisplay(win)
            }
        }
    }

    private fun applyWindowZOrder() {
        val byId = windows.associateBy { it.id }
        val ordered = WindowZOrderPolicy.orderedIds(
            windows.map { WindowZOrderPolicy.Entry(it.id, it.alwaysOnTop, it.lastActivated) },
            activeId,
        )
        ordered.forEach { id -> byId[id]?.view?.bringToFront() }
        updateOccludedDisplays()
    }

    private fun toggleAlwaysOnTop(window: V2Window) {
        window.alwaysOnTop = !window.alwaysOnTop
        window.view.titleBar.invalidate()
        applyWindowZOrder()
        invalidateDesktopPanel()
    }

    override fun activate(window: V2Window) {
        dismissPopup()
        hideTooltip()
        if (window.minimized) {
            restoreFromMinimize(window)
            return
        }
        val sameDesktop = window.onAllDesktops || window.desktop == currentDesktop
        val alreadyFocused = activeId == window.id && focusedInputDisplayId == window.displayId && !peeking && sameDesktop && !autoMode
        if (alreadyFocused) {
            // Avoid re-invoking ATM.focusTopTask or bringToFront on every press inside an already-focused
            // window; re-focusing cancels active text selection handles (PopupWindow) mid-drag.
            return
        }
        if (!sameDesktop) switchDesktop(window.desktop)
        if (autoMode) workspace.select(window.id,pendingAutoPane ?: workspace.focusedPane)
        peeking = false
        desktopMinimizedIds.clear()
        if (window.view.visibility != View.VISIBLE || window.view.alpha < 0.99f) {
            window.view.animate().cancel()
            window.view.visibility = View.VISIBLE
            window.view.alpha = 1f
            window.view.scaleX = 1f
            window.view.scaleY = 1f
            window.view.x = (window.frame.left - grip).toFloat()
            window.view.y = (window.frame.top - grip).toFloat()
        }
        val previous = activeId
        activeId = window.id
        window.lastActivated = SystemClock.uptimeMillis()
        applyWindowZOrder()
        if (previous != window.id) {
            cancelHeldKeyRepeat()
            windows.forEach { it.view.refreshElevation(it.id == activeId) }
            focusWindowDisplay(window)
        } else if (window.displayId >= 0 && focusedInputDisplayId != window.displayId) {
            focusedInputDisplayId = window.displayId
            val appDisplay = window.displayId
            runCatching { wmExecutor.execute { bridge.focusDisplay(appDisplay) } }
        }
        updatePanelFloat()
        invalidateDesktopPanel()
        if (autoMode) { layoutAutoWorkspace();autoUi?.updateTasks() }
    }

    override fun beginMove(window: V2Window, rawX: Float, rawY: Float) {
        if (autoMode) return
        moving = window
        if (window.maximized || window.tile != TileZone.NONE) {
            val restore = window.restoreFrame ?: smartPlacement()
            val ratio = ((rawX - window.frame.left) / window.frame.width().coerceAtLeast(1)).coerceIn(0f, 1f)
            val left = (rawX - restore.width() * ratio).roundToInt()
            bookFrameAnimators.remove(window.id)?.cancel()
            window.view.animate().cancel()
            window.view.scaleX = 1f
            window.view.scaleY = 1f
            window.maximized = false
            window.tile = TileZone.NONE
            window.restoreFrame = null
            setFrame(window, Rect(left, window.frame.top, left + restore.width(), window.frame.top + restore.height()), resizeDisplay = true)
            window.view.titleBar.invalidate()
        }
        moveOffset.set(rawX - window.frame.left, rawY - window.frame.top)
        moveStartOutput = outputAt(rawX.roundToInt(), rawY.roundToInt())
        snapZone = TileZone.NONE
    }

    private var moveStartOutput: Rect? = null

    override fun move(window: V2Window, rawX: Float, rawY: Float) {
        if (moving !== window) return
        val w = window.frame.width()
        val h = window.frame.height()
        val output = outputAt(rawX.roundToInt(), rawY.roundToInt())
        val area = workAreaOf(output)
        var left = (rawX - moveOffset.x).roundToInt()
        var top = (rawY - moveOffset.y).roundToInt().coerceIn(output.top, (area.bottom - titleHeight).coerceAtLeast(output.top))
        val snap = dp(10)
        if (kotlin.math.abs(left - area.left) < snap) left = area.left
        if (kotlin.math.abs(left + w - area.right) < snap) left = area.right - w
        if (kotlin.math.abs(top + h - area.bottom) < snap) top = area.bottom - h
        window.frame.set(left, top, left + w, top + h)
        window.view.x = (left - grip).toFloat()
        window.view.y = (top - grip).toFloat()
        run {
            // Edges of the screen under the pointer; where another screen continues, the
            // pointer crosses instead and nothing snaps.
            val edge = dp(12).toFloat()
            val x = rawX.roundToInt()
            val y = rawY.roundToInt()
            val nextZone = WindowSnapPolicy.detectSnapZone(
                pointerX = rawX,
                pointerY = rawY,
                output = SnapBounds(output.left, output.top, output.right, output.bottom),
                edgeMarginPx = edge,
                blockedLeft = onAnotherScreen(output.left - 1, y),
                blockedRight = onAnotherScreen(output.right, y),
                blockedTop = onAnotherScreen(x, output.top - 1),
                blockedBottom = onAnotherScreen(x, output.bottom),
            )
            snapArea = area
            if (nextZone != snapZone) {
                snapZone = nextZone
                snapPreview.show(if (snapZone == TileZone.NONE) null else RectF(tileRect(snapZone, area)).apply { inset(dp(6).toFloat(), dp(6).toFloat()) })
            }
        }
        updateOccludedDisplays()
        updatePanelFloat()
    }

    override fun endMove(window: V2Window, rawX: Float, rawY: Float) {
        if (moving !== window) return
        moving = null
        val startOut = moveStartOutput
        moveStartOutput = null
        snapPreview.show(null)
        val zone = snapZone
        snapZone = TileZone.NONE

        // Continuous extended Plasma desktop: when moving a window onto a different screen,
        // automatically scale it proportionally so it has the same relative size on that screen.
        if (outputs.size >= 2 && startOut != null && zone == TileZone.NONE) {
            val destOut = outputAt(rawX.roundToInt(), rawY.roundToInt())
            if (destOut != startOut && startOut.width() > 0 && startOut.height() > 0) {
                val destArea = workAreaOf(destOut)
                val scaleW = destOut.width().toFloat() / startOut.width().toFloat()
                val scaleH = destOut.height().toFloat() / startOut.height().toFloat()
                if (kotlin.math.abs(scaleW - 1f) > 0.04f || kotlin.math.abs(scaleH - 1f) > 0.04f) {
                    val minW = minOf(dp(280), destArea.width())
                    val minH = minOf(dp(180) + titleHeight, destArea.height())
                    val newW = (window.frame.width() * scaleW).roundToInt().coerceIn(minW, destArea.width())
                    val newH = (window.frame.height() * scaleH).roundToInt().coerceIn(minH, destArea.height())
                    val newLeft = (rawX - newW * 0.5f).roundToInt()
                        .coerceIn(destArea.left, (destArea.right - newW).coerceAtLeast(destArea.left))
                    val newTop = (window.frame.top)
                        .coerceIn(destArea.top, (destArea.bottom - newH).coerceAtLeast(destArea.top))
                    animateFrame(window, Rect(newLeft, newTop, newLeft + newW, newTop + newH))
                    updateOccludedDisplays()
                    updatePanelFloat()
                    return
                } else {
                    resizeWindowDisplay(window)
                }
            }
        }

        if (zone != TileZone.NONE) tile(window, zone, snapArea)
        updateOccludedDisplays()
        updatePanelFloat()
    }

    private fun toAxisEdge(edge: V2Edge): ResizeAxisEdge = when (edge) {
        V2Edge.LEFT -> ResizeAxisEdge.LEFT
        V2Edge.RIGHT -> ResizeAxisEdge.RIGHT
        V2Edge.TOP -> ResizeAxisEdge.TOP
        V2Edge.BOTTOM -> ResizeAxisEdge.BOTTOM
        else -> ResizeAxisEdge.OTHER
    }

    override fun beginResize(window: V2Window, edge: V2Edge, rawX: Float, rawY: Float) {
        if (autoMode || window.fullscreen) return
        releaseWindowInputFocus()
        resizing = window
        resizeEdge = edge
        resizeStartFrame.set(window.frame)
        resizeStart.set(rawX, rawY)
        val axisEdge = toAxisEdge(edge)
        val candidates = windows.filter { it !== window && isShown(it) && !it.fullscreen }.map {
            SnapCandidate(it.id, SnapBounds(it.frame.left, it.frame.top, it.frame.right, it.frame.bottom), it.tile)
        }
        val match = WindowSnapPolicy.findDualResizePartner(
            primaryId = window.id,
            primaryBounds = SnapBounds(window.frame.left, window.frame.top, window.frame.right, window.frame.bottom),
            primaryZone = window.tile,
            edge = axisEdge,
            candidates = candidates,
            seamTolerancePx = dp(18),
        )
        val partner = match?.let { m -> windows.firstOrNull { it.id == m.id } }
        dualResizePartner = partner
        if (partner != null) {
            dualResizePartnerStartFrame.set(partner.frame)
        } else {
            window.maximized = false
            window.tile = TileZone.NONE
            window.restoreFrame = null
        }
        window.view.titleBar.invalidate()
    }

    override fun resize(window: V2Window, rawX: Float, rawY: Float) {
        if (resizing !== window) return
        val dx = (rawX - resizeStart.x).roundToInt()
        val dy = (rawY - resizeStart.y).roundToInt()
        val minW = dp(300)
        val minH = dp(180) + titleHeight
        val partner = dualResizePartner
        if (partner != null) {
            val (nextPrimary, nextPartner) = WindowSnapPolicy.computeDualResize(
                primaryStart = SnapBounds(resizeStartFrame.left, resizeStartFrame.top, resizeStartFrame.right, resizeStartFrame.bottom),
                partnerStart = SnapBounds(dualResizePartnerStartFrame.left, dualResizePartnerStartFrame.top, dualResizePartnerStartFrame.right, dualResizePartnerStartFrame.bottom),
                edge = toAxisEdge(resizeEdge),
                dx = dx,
                dy = dy,
                minW = minW,
                minH = minH,
            )
            setFrame(window, Rect(nextPrimary.left, nextPrimary.top, nextPrimary.right, nextPrimary.bottom), resizeDisplay = false)
            setFrame(partner, Rect(nextPartner.left, nextPartner.top, nextPartner.right, nextPartner.bottom), resizeDisplay = false)
        } else {
            val f = Rect(resizeStartFrame)
            when (resizeEdge) {
                V2Edge.LEFT, V2Edge.TOP_LEFT, V2Edge.BOTTOM_LEFT -> f.left = minOf(f.left + dx, f.right - minW)
                V2Edge.RIGHT, V2Edge.TOP_RIGHT, V2Edge.BOTTOM_RIGHT -> f.right = maxOf(f.right + dx, f.left + minW)
                else -> Unit
            }
            when (resizeEdge) {
                V2Edge.TOP, V2Edge.TOP_LEFT, V2Edge.TOP_RIGHT -> f.top = minOf(f.top + dy, f.bottom - minH).coerceAtLeast(0)
                V2Edge.BOTTOM, V2Edge.BOTTOM_LEFT, V2Edge.BOTTOM_RIGHT -> f.bottom = maxOf(f.bottom + dy, f.top + minH)
                else -> Unit
            }
            setFrame(window, f, resizeDisplay = false)
        }
        // Defer VirtualDisplay resize until endResize() so the app stays responsive during drag.
    }

    override fun endResize(window: V2Window) {
        if (resizing !== window) return
        val partner = dualResizePartner
        resizing = null
        dualResizePartner = null
        resizeWindowDisplay(window)
        partner?.let(::resizeWindowDisplay)
        updateOccludedDisplays()
        updatePanelFloat()
    }

    override fun toggleMaximize(window: V2Window) {
        if (autoMode) return
        if (window.maximized) {
            val target = window.restoreFrame ?: smartPlacement()
            window.maximized = false
            window.tile = TileZone.NONE
            window.restoreFrame = null
            animateFrame(window, target)
        } else {
            if (window.tile == TileZone.NONE) window.restoreFrame = Rect(window.frame)
            window.maximized = true
            window.tile = TileZone.NONE
            animateFrame(window, workAreaFor(window))
        }
        window.view.titleBar.invalidate()
        activate(window)
        if (!window.maximized) updateOccludedDisplays()
        updatePanelFloat()
    }

    fun tile(window: V2Window, zone: TileZone, area: Rect = workAreaFor(window)) {
        if (autoMode) return
        if (zone == TileZone.MAXIMIZE) {
            if (!window.maximized) {
                if (window.tile == TileZone.NONE) window.restoreFrame = Rect(window.frame)
                window.maximized = true
                window.tile = TileZone.NONE
                animateFrame(window, area)
                window.view.titleBar.invalidate()
                        activate(window)
            }
            return
        }
        if (!window.maximized && window.tile == TileZone.NONE) window.restoreFrame = Rect(window.frame)
        window.maximized = false
        window.tile = zone
        windows.forEach { it.view.refreshCorners() }
        animateFrame(window, tileRect(zone, area))
        activate(window)
    }

    /** Squash minimize: the live window shrinks into its task-manager icon. */
    override fun minimize(window: V2Window) {
        if (window.minimized) return
        window.minimized = true
        if (directFocusedWindowId == window.id || focusedInputDisplayId == window.displayId) releaseWindowInputFocus()
        bookFrameAnimators.remove(window.id)?.cancel()
        if (autoMode) { workspace.remove(window.id); layoutAutoWorkspace(); autoUi?.updateTasks() }
        // Immediately restore wallpaper, tiled partner corners, and windows underneath before shrinking away.
        updateOccludedDisplays()
        windows.forEach { it.view.refreshCorners() }
        val view = window.view
        view.animate().cancel()
        val finishMinimize = {
            if (window.minimized) {
                view.visibility = View.GONE
                view.alpha = 0f
                view.scaleX = 1f
                view.scaleY = 1f
                view.x = (window.frame.left - grip).toFloat()
                view.y = (window.frame.top - grip).toFloat()
                suspendHiddenDisplay(window)
            }
        }
        minimizeEndRunnables.remove(window.id)?.let(handler::removeCallbacks)
        // Windows 11 DWM-style minimize: fast 160ms short glide toward taskbar + 0.78 scale + fade.
        val dur = settings.duration(160L)
        if (dur <= 0L || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            finishMinimize()
        } else {
            val (targetX, targetY) = minimizeAnchor(window)
            val baseX = (window.frame.left - grip).toFloat()
            val baseY = (window.frame.top - grip).toFloat()
            val driftX = ((targetX - (baseX + view.width / 2f)) * 0.22f).coerceIn(-dp(140).toFloat(), dp(140).toFloat())
            val driftY = ((targetY - (baseY + view.height / 2f)) * 0.22f).coerceIn(dp(24).toFloat(), dp(96).toFloat())
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            val failsafe = Runnable {
                minimizeEndRunnables.remove(window.id)
                finishMinimize()
            }
            minimizeEndRunnables[window.id] = failsafe
            view.animate()
                .x(baseX + driftX)
                .y(baseY + driftY)
                .scaleX(0.78f).scaleY(0.78f).alpha(0f)
                .setDuration(dur)
                .setInterpolator(AospMotion.VIEW_EMPHASIZED_ACCELERATE)
                .withEndAction {
                    minimizeEndRunnables.remove(window.id)?.let(handler::removeCallbacks)
                    finishMinimize()
                }
                .start()
            handler.postDelayed(failsafe, dur + 40L)
        }
        if (activeId == window.id) {
            val nextTop = windows.filter { isShown(it) }.maxByOrNull { it.lastActivated }
            activeId = nextTop?.id ?: -1
            windows.forEach { it.view.refreshElevation(it.id == activeId) }
            if (nextTop != null) {
                applyWindowZOrder()
                focusWindowDisplay(nextTop)
            }
        }
        updatePanelFloat(force = true)
        invalidateDesktopPanel()
    }

    /**
     * Where [window] goes when minimized and comes from when restored: the centre of its taskbar
     * icon (Book's dock, or Plasma's task manager), in the coordinates the window moves in. The
     * taskbars report screen coordinates; the window is placed in its parent's.
     */
    private fun minimizeAnchor(window: V2Window): Pair<Float, Float> {
        val key = taskKey(window)
        val icon = if (autoMode) null else bookUi?.iconRect(key)
        val parent = window.view.parent as? View ?: root
        val origin = IntArray(2).also(parent::getLocationOnScreen)
        if (icon == null || icon.isEmpty) return parent.width / 2f to parent.height.toFloat()
        return icon.centerX() - origin[0] to icon.centerY() - origin[1]
    }

    private fun suspendHiddenDisplay(window: V2Window) {
        val display = window.display ?: return
        if (!wmExecutor.isShutdown) runCatching {
            wmExecutor.execute {
                if (!isShown(window)) display.setDestinationSurface(null)
            }
        }
    }

    private fun resumeVisibleDisplay(window: V2Window) {
        val display = window.display ?: return
        val surface = window.surface?.takeIf { it.isValid } ?: return
        if (!wmExecutor.isShutdown) runCatching {
            wmExecutor.execute {
                if (isShown(window) && surface.isValid) display.setDestinationSurface(surface)
            }
        }
    }

    private fun restoreFromMinimize(window: V2Window) {
        minimizeEndRunnables.remove(window.id)?.let(handler::removeCallbacks)
        bookFrameAnimators.remove(window.id)?.cancel()
        frameAnimators.remove(window.id)?.cancel()
        window.minimized = false
        occludedDisplayWindows.remove(window.id)
        peeking = false
        if (!window.onAllDesktops && window.desktop != currentDesktop) switchDesktop(window.desktop)
        // Unconditionally promote to top of Z-order, elevate, reattach display surface, and focus.
        activeId = window.id
        focusedInputDisplayId = -1
        window.lastActivated = SystemClock.uptimeMillis()
        resumeVisibleDisplay(window)
        val view = window.view
        view.animate().cancel()
        val targetX = (window.frame.left - grip).toFloat()
        val targetY = (window.frame.top - grip).toFloat()
        view.visibility = View.VISIBLE
        applyWindowZOrder()
        view.bringToFront()
        windows.forEach { it.view.refreshElevation(it.id == activeId) }
        cancelHeldKeyRepeat()
        focusWindowDisplay(window)
        // Windows 11 DWM-style restore: crisp 170ms upward glide + 0.88 -> 1.0 scale + fade.
        val dur = settings.duration(170L)
        if (dur <= 0L || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            view.x = targetX
            view.y = targetY
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
        } else {
            val (anchorX, _) = minimizeAnchor(window)
            val driftX = ((anchorX - (targetX + view.width / 2f)) * 0.16f).coerceIn(-dp(96).toFloat(), dp(96).toFloat())
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            view.x = targetX + driftX
            view.y = targetY + dp(36).toFloat()
            view.scaleX = 0.88f
            view.scaleY = 0.88f
            view.alpha = 0f
            view.animate()
                .x(targetX).y(targetY)
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(dur)
                .setInterpolator(AospMotion.VIEW_EMPHASIZED_DECELERATE)
                .withEndAction {
                    if (!window.minimized && !window.closing) {
                        view.x = targetX
                        view.y = targetY
                        view.scaleX = 1f
                        view.scaleY = 1f
                        view.alpha = 1f
                        updateOccludedDisplays()
                    }
                }
                .start()
        }
        updatePanelFloat()
        invalidateDesktopPanel()
        if (autoMode) { layoutAutoWorkspace(); autoUi?.updateTasks() }
    }

    override fun close(window: V2Window) {
        val display = window.displayId
        if (display >= 0) {
            // Not the display's home (HyperOS runs SecondaryDisplayLauncher on every public
            // display): removing that task makes the system start it again at once, in a
            // transition that also takes the desktop's and the phone's displays, and the
            // desktop flickers. It goes with the display.
            lateDisplayRelease += window.id
            wmExecutor.execute {
                runCatching {
                    bridge.tasks(display).filter { it.activityType != TaskBridge.ACTIVITY_TYPE_HOME }
                        .forEach(bridge::close)
                }
            }
        }
        closeWindowNow(window)
    }

    /** Closes [window] whose app went behind its display's home: its tasks end, the home stays the system's. */
    private fun leaveToHome(window: V2Window) {
        val display = window.displayId
        if (display >= 0) wmExecutor.execute {
            runCatching { bridge.tasks(display) }.getOrDefault(emptyList())
                .filter { it.activityType != TaskBridge.ACTIVITY_TYPE_HOME }
                .forEach { task -> runCatching { bridge.close(task) } }
        }
        closeWindowNow(window)
    }

    override fun doubleClickTitlebarAction(): String =
        if (book) BookStore.string(service, BookStore.DOUBLE_CLICK_TITLEBAR, "maximize") else "maximize"

    override fun focusFollowsMouse(): Boolean = false

    override fun inactiveWindowOpacity(): Float =
        if (book) BookStore.intVal(service, BookStore.INACTIVE_WINDOW_OPACITY, 100).coerceIn(60, 100) / 100f else 1f

    override fun toggleFullscreen(window: V2Window) {
        if (autoMode) return
        if (window.fullscreen) {
            if (gamingMode.activeWindowId == window.id) {
                exitGamingMode(restoreFullscreen = true)
                return
            }
            window.fullscreen = false
            val target = when {
                window.maximized -> workAreaFor(window)
                window.tile != TileZone.NONE -> tileRect(window.tile, workAreaFor(window))
                else -> window.restoreFrame ?: smartPlacement()
            }
            if (!window.maximized && window.tile == TileZone.NONE) window.restoreFrame = null
            window.view.refreshDecorations()
            animateFrame(window, target)
        } else {
            if (!window.maximized && window.tile == TileZone.NONE) window.restoreFrame = Rect(window.frame)
            window.fullscreen = true
            window.view.refreshDecorations()
            val output = outputAt(window.frame.centerX(), window.frame.centerY())
            animateFrame(window, Rect(output))
        }
        window.view.refreshCorners()
        window.view.titleBar.invalidate()
        activate(window)
        updateOccludedDisplays()
        updateOccludedDisplays()
        updatePanelFloat()
    }

    private fun showSnapSubmenu(window: V2Window, rawX: Float, rawY: Float) {
        val items = listOf(
            MenuItem("Snap layout", header = true),
            MenuItem(t("nativePlasmaTileLeft"), Glyph.TILE, checked = window.tile == TileZone.LEFT) { tile(window, TileZone.LEFT) },
            MenuItem(t("nativePlasmaTileRight"), Glyph.TILE, checked = window.tile == TileZone.RIGHT) { tile(window, TileZone.RIGHT) },
            MenuItem("Top half", Glyph.TILE, checked = window.tile == TileZone.TOP) { tile(window, TileZone.TOP) },
            MenuItem("Bottom half", Glyph.TILE, checked = window.tile == TileZone.BOTTOM) { tile(window, TileZone.BOTTOM) },
            MenuItem("Top-left quadrant", Glyph.TILE, checked = window.tile == TileZone.TOP_LEFT, separatorBefore = true) { tile(window, TileZone.TOP_LEFT) },
            MenuItem("Top-right quadrant", Glyph.TILE, checked = window.tile == TileZone.TOP_RIGHT) { tile(window, TileZone.TOP_RIGHT) },
            MenuItem("Bottom-left quadrant", Glyph.TILE, checked = window.tile == TileZone.BOTTOM_LEFT) { tile(window, TileZone.BOTTOM_LEFT) },
            MenuItem("Bottom-right quadrant", Glyph.TILE, checked = window.tile == TileZone.BOTTOM_RIGHT) { tile(window, TileZone.BOTTOM_RIGHT) },
            MenuItem("Left 2/3", Glyph.TILE, checked = window.tile == TileZone.LEFT_TWO_THIRDS, separatorBefore = true) { tile(window, TileZone.LEFT_TWO_THIRDS) },
            MenuItem("Right 1/3", Glyph.TILE, checked = window.tile == TileZone.RIGHT_ONE_THIRD) { tile(window, TileZone.RIGHT_ONE_THIRD) },
            MenuItem("Center large", Glyph.TILE, checked = window.tile == TileZone.CENTER_LARGE) { tile(window, TileZone.CENTER_LARGE) },
        )
        showMenu(items, rawX, rawY, kind = "snap_submenu")
    }

    private fun showMoveToDesktopMenu(window: V2Window, rawX: Float, rawY: Float) {
        val items = ArrayList<MenuItem>()
        items += MenuItem("Move to desktop", header = true)
        for (index in 0 until desktopCount()) {
            items += MenuItem(
                "Desktop ${index + 1}",
                Glyph.DESKTOP,
                checked = !window.onAllDesktops && window.desktop == index,
            ) { moveWindowToDesktop(window, index) }
        }
        items += MenuItem(
            t("nativePlasmaAllDesktops"),
            Glyph.PIN,
            checked = window.onAllDesktops,
            separatorBefore = true,
        ) {
            window.onAllDesktops = !window.onAllDesktops
            if (!window.onAllDesktops) window.desktop = currentDesktop
        }
        showMenu(items, rawX, rawY, kind = "desktop_submenu")
    }

    fun toggleGamingMode(window: V2Window) {
        if (autoMode) return
        if (gamingMode.activeWindowId == window.id) {
            exitGamingMode(restoreFullscreen = true)
            return
        }
        if (gamingMode.isActive) exitGamingMode(restoreFullscreen = true)
        dismissPopupImmediately()
        hideTooltip()
        activate(window)
        // Free desktop RAM/GPU immediately: recycle thumbnails & wallpaper, hide Book UI & all other windows.
        thumbnailCache.values.forEach { (_, bmp) -> if (bmp != null && !bmp.isRecycled) bmp.recycle() }
        thumbnailCache.clear()
        wallpaper.refresh()
        wallpaper.visibility = View.GONE
        bookUi?.setGamingModeSuspended(true)
        handler.removeCallbacks(trayTicker)
        windows.forEach { other ->
            if (other.id != window.id) {
                other.view.visibility = View.GONE
                val display = other.display
                if (display != null) {
                    occludedDisplayWindows += other.id
                    wmExecutor.execute { display.setDestinationSurface(null) }
                }
            }
        }
        if (!window.fullscreen) toggleFullscreen(window)
        val disableAnim = BookStore.flag(service, BookStore.GAMING_DISABLE_ANIMATIONS, true)
        val clearRam = BookStore.flag(service, BookStore.GAMING_CLEAR_RAM, true)
        val boostClocks = BookStore.flag(service, BookStore.GAMING_BOOST_CLOCKS, true)
        val autoCapture = BookStore.flag(service, BookStore.GAMING_AUTO_CAPTURE, false)
        gamingMode.enter(
            windowId = window.id,
            packageName = window.packageName,
            disableAnimations = disableAnim,
            clearRam = clearRam,
            boostClocks = boostClocks,
        )
        if (autoCapture && capturedInputWindowId != window.id) {
            gamingAutoCaptured = true
            toggleDirectInputCapture(window)
        }
        host.log("Gaming Mode enabled for window ${window.id} (${window.packageName})")
    }

    private fun exitGamingMode(restoreFullscreen: Boolean = true) {
        val targetId = gamingMode.activeWindowId
        if (targetId < 0) return
        gamingMode.exit()
        if (gamingAutoCaptured) {
            gamingAutoCaptured = false
            releaseDirectInputCapture()
        }
        wallpaper.visibility = View.VISIBLE
        wallpaper.invalidate()
        bookUi?.setGamingModeSuspended(false)
        windows.forEach { win ->
            if (isShown(win)) win.view.visibility = View.VISIBLE
        }
        if (restoreFullscreen) {
            windows.firstOrNull { it.id == targetId }?.let { win ->
                if (win.fullscreen) {
                    win.fullscreen = false
                    val target = when {
                        win.maximized -> workAreaFor(win)
                        win.tile != TileZone.NONE -> tileRect(win.tile, workAreaFor(win))
                        else -> win.restoreFrame ?: smartPlacement()
                    }
                    if (!win.maximized && win.tile == TileZone.NONE) win.restoreFrame = null
                    win.view.refreshDecorations()
                    animateFrame(win, target)
                    win.view.refreshCorners()
                    win.view.titleBar.invalidate()
                }
            }
        }
        updateOccludedDisplays()
        updatePanelFloat(force = true)
        invalidateDesktopPanel()
        handler.removeCallbacks(trayTicker)
        handler.postDelayed(trayTicker, 30_000L)
        host.log("Gaming Mode exited; desktop UI and system animations restored")
    }

    override fun showWindowMenu(window: V2Window, rawX: Float, rawY: Float) {
        val items = ArrayList<MenuItem>()
        items += MenuItem(window.title, header = true)
        items += MenuItem(
            if (window.alwaysOnTop) "Unpin from top" else "Pin on top",
            Glyph.PIN,
            checked = window.alwaysOnTop,
        ) { toggleAlwaysOnTop(window) }
        items += MenuItem(
            if (window.fullscreen) "Exit fullscreen" else "Force fullscreen",
            Glyph.MAXIMIZE,
            checked = window.fullscreen,
        ) { toggleFullscreen(window) }
        val inGamingMode = gamingMode.activeWindowId == window.id
        val isCaptureActive = gameControlWindowId == window.id
        val isMouseTouch = isMouseAsTouchEnabled(window)
        val anyGamingActive = inGamingMode || isCaptureActive || isMouseTouch
        val gamesSub = listOf(
            MenuItem("Games", header = true),
            MenuItem(
                if (inGamingMode) "Exit Gaming Mode" else "Gaming Mode",
                Glyph.GAMEPAD,
                checked = inGamingMode,
            ) { toggleGamingMode(window) },
            MenuItem(
                if (isCaptureActive) "Stop Capture" else "Capture",
                Glyph.DESKTOP,
                checked = isCaptureActive,
                separatorBefore = true,
            ) { setGameCapture(window, !isCaptureActive) },
            MenuItem("Edit Overlay", Glyph.TILE) { setGameCapture(window, enabled = true, openEditor = true) },
            MenuItem(
                if (isMouseTouch) "Mouse as Touch (ON)" else "Mouse as Touch",
                Glyph.DESKTOP,
                checked = isMouseTouch,
                separatorBefore = true,
            ) { toggleMouseAsTouch(window) },
        )
        items += MenuItem(
            "Games  ▸",
            Glyph.GAMEPAD,
            checked = anyGamingActive,
            separatorBefore = true,
            submenu = gamesSub,
        )
        items += MenuItem(t("nativePlasmaMinimize"), Glyph.MINIMIZE, separatorBefore = true) { minimize(window) }
        items += MenuItem(if (window.maximized) t("nativePlasmaRestore") else t("nativePlasmaMaximize"), Glyph.MAXIMIZE) { toggleMaximize(window) }
        val snapSub = listOf(
            MenuItem("Snap layout", header = true),
            MenuItem(t("nativePlasmaTileLeft"), Glyph.TILE, checked = window.tile == TileZone.LEFT) { tile(window, TileZone.LEFT) },
            MenuItem(t("nativePlasmaTileRight"), Glyph.TILE, checked = window.tile == TileZone.RIGHT) { tile(window, TileZone.RIGHT) },
            MenuItem("Top half", Glyph.TILE, checked = window.tile == TileZone.TOP) { tile(window, TileZone.TOP) },
            MenuItem("Bottom half", Glyph.TILE, checked = window.tile == TileZone.BOTTOM) { tile(window, TileZone.BOTTOM) },
            MenuItem("Top-left quadrant", Glyph.TILE, checked = window.tile == TileZone.TOP_LEFT, separatorBefore = true) { tile(window, TileZone.TOP_LEFT) },
            MenuItem("Top-right quadrant", Glyph.TILE, checked = window.tile == TileZone.TOP_RIGHT) { tile(window, TileZone.TOP_RIGHT) },
            MenuItem("Bottom-left quadrant", Glyph.TILE, checked = window.tile == TileZone.BOTTOM_LEFT) { tile(window, TileZone.BOTTOM_LEFT) },
            MenuItem("Bottom-right quadrant", Glyph.TILE, checked = window.tile == TileZone.BOTTOM_RIGHT) { tile(window, TileZone.BOTTOM_RIGHT) },
            MenuItem("Left 2/3", Glyph.TILE, checked = window.tile == TileZone.LEFT_TWO_THIRDS, separatorBefore = true) { tile(window, TileZone.LEFT_TWO_THIRDS) },
            MenuItem("Right 1/3", Glyph.TILE, checked = window.tile == TileZone.RIGHT_ONE_THIRD) { tile(window, TileZone.RIGHT_ONE_THIRD) },
            MenuItem("Center large", Glyph.TILE, checked = window.tile == TileZone.CENTER_LARGE) { tile(window, TileZone.CENTER_LARGE) },
        )
        items += MenuItem("Snap layout  ▸", Glyph.TILE, submenu = snapSub)
        if (desktopCount() > 1) {
            val desktopSub = ArrayList<MenuItem>().apply {
                add(MenuItem("Move to desktop", header = true))
                for (index in 0 until desktopCount()) {
                    add(
                        MenuItem(
                            "Desktop ${index + 1}",
                            Glyph.DESKTOP,
                            checked = !window.onAllDesktops && window.desktop == index,
                        ) { moveWindowToDesktop(window, index) },
                    )
                }
                add(
                    MenuItem(
                        t("nativePlasmaAllDesktops"),
                        Glyph.PIN,
                        checked = window.onAllDesktops,
                        separatorBefore = true,
                    ) {
                        window.onAllDesktops = !window.onAllDesktops
                        if (!window.onAllDesktops) window.desktop = currentDesktop
                    },
                )
            }
            items += MenuItem("Move to desktop  ▸", Glyph.DESKTOP, separatorBefore = true, submenu = desktopSub)
        }
        items += MenuItem(t("nativePlasmaClose"), Glyph.CLOSE, separatorBefore = true) { close(window) }
        val titleBottom = (window.frame.top + dp(38) - 10).toFloat().coerceAtLeast(0f)
        showMenu(items, rawX, titleBottom, kind = "window_menu", above = false, attachedTop = true)
    }

    private fun showGamesSubmenu(window: V2Window, rawX: Float, rawY: Float) {
        val inGamingMode = gamingMode.activeWindowId == window.id
        val isCaptureActive = gameControlWindowId == window.id
        val isMouseTouch = isMouseAsTouchEnabled(window)
        val items = listOf(
            MenuItem("Games", header = true),
            MenuItem(
                if (inGamingMode) "Exit Gaming Mode" else "Gaming Mode",
                Glyph.TILE,
                checked = inGamingMode,
            ) { toggleGamingMode(window) },
            MenuItem(
                if (isCaptureActive) "Stop Capture" else "Capture",
                Glyph.DESKTOP,
                checked = isCaptureActive,
                separatorBefore = true,
            ) { setGameCapture(window, !isCaptureActive) },
            MenuItem(
                "Edit Overlay",
                Glyph.TILE,
            ) { setGameCapture(window, enabled = true, openEditor = true) },
            MenuItem(
                if (isMouseTouch) "Mouse as Touch (ON)" else "Mouse as Touch",
                Glyph.DESKTOP,
                checked = isMouseTouch,
                separatorBefore = true,
            ) { toggleMouseAsTouch(window) },
        )
        showMenu(items, rawX, rawY, kind = "games_submenu")
    }
    // endregion

    // region virtual desktops
    override fun currentDesktop(): Int = currentDesktop
    override fun desktopCount(): Int = settings.virtualDesktops

    /** Plasma "Slide": both desktops' live windows slide past each other. */
    fun switchDesktop(index: Int, animate: Boolean = true) {
        if (index == currentDesktop || index !in 0 until desktopCount()) return
        val previous = currentDesktop
        val direction = if (index > currentDesktop) 1 else -1
        val leaving = windows.filter { !it.onAllDesktops && it.desktop == currentDesktop && !it.minimized }
        val arriving = windows.filter { !it.onAllDesktops && it.desktop == index && !it.minimized }
        currentDesktop = index
        peeking = false
        val duration = if (animate) settings.duration(PlasmaTheme.VERY_LONG_MS - 50) else 0L
        val distance = width.toFloat() * direction
        leaving.forEach { window ->
            val view = window.view
            view.animate().cancel()
            view.translationY = 0f
            view.animate().withLayer().translationX(-distance).setDuration(duration).setInterpolator(PlasmaTheme.inOutCubic)
                .withEndAction {
                    if (!isShown(window)) {
                        view.visibility = View.INVISIBLE
                        view.translationX = 0f
                        view.translationY = 0f
                    }
                }.start()
        }
        arriving.forEach { window ->
            resumeVisibleDisplay(window)
            val view = window.view
            view.animate().cancel()
            // Restore exact saved window coordinates so switching back never drifts.
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.width = window.frame.width()
                lp.height = window.frame.height()
                lp.leftMargin = window.frame.left
                lp.topMargin = window.frame.top
                view.layoutParams = lp
            }
            view.visibility = View.VISIBLE
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationY = 0f
            view.translationX = distance
            view.animate().withLayer().translationX(0f).setDuration(duration).setInterpolator(PlasmaTheme.inOutCubic)
                .withEndAction {
                    view.translationX = 0f
                    view.translationY = 0f
                }.start()
        }
        activeId = arriving.maxByOrNull { it.lastActivated }?.id ?: windows.firstOrNull { it.onAllDesktops && !it.minimized }?.id ?: -1
        arriving.maxByOrNull { it.lastActivated }?.view?.bringToFront()
        windows.forEach { it.view.refreshElevation(it.id == activeId) }
        if (animate && duration > 0L && !autoMode) {
            wallpaper.visibility = View.VISIBLE
            wallpaper.slideTransition(direction, duration) { updatePanelFloat() }
        } else {
            updatePanelFloat()
        }
        invalidateDesktopPanel()
        bookUi?.showDesktopSwitchPill(currentDesktop + 1, desktopCount(), previous + 1)
    }

    private fun moveWindowToDesktop(window: V2Window, desktop: Int) {
        window.onAllDesktops = false
        if (window.desktop == desktop) return
        window.desktop = desktop
        if (desktop != currentDesktop) {
            window.view.animate().withLayer().alpha(0f).setDuration(settings.duration(PlasmaTheme.LONG_MS))
                .withEndAction {
                    if (!isShown(window)) {
                        window.view.visibility = View.INVISIBLE
                        suspendHiddenDisplay(window)
                    }
                    window.view.alpha = 1f
                }.start()
            if (activeId == window.id) activeId = -1
        }
        invalidateDesktopPanel()
    }

    private fun togglePeek() {
        peeking = false
        val shown = windows.filter { isShown(it) }.sortedBy { it.lastActivated }
        if (shown.isNotEmpty()) {
            val savedIds = shown.map { it.id }
            shown.forEach { minimize(it) }
            desktopMinimizedIds.clear()
            desktopMinimizedIds.addAll(savedIds)
            if (activeId != -1) {
                activeId = -1
                releaseWindowInputFocus()
            }
        } else {
            val toRestore = desktopMinimizedIds
                .mapNotNull { id -> windows.firstOrNull { it.id == id && it.minimized && !it.closing } }
                .ifEmpty {
                    listOfNotNull(
                        windows.filter { it.minimized && !it.closing && (it.onAllDesktops || it.desktop == currentDesktop) }
                            .maxByOrNull { it.lastActivated }
                    )
                }
            desktopMinimizedIds.clear()
            toRestore.forEach { restoreFromMinimize(it) }
        }
        updateOccludedDisplays()
        updatePanelFloat()
        invalidateDesktopPanel()
    }
    // endregion

    // region overview (live window grid)
    fun toggleOverview() {
        if (overviewActive) exitOverview(null) else enterOverview()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun enterOverview() {
        dismissPopup()
        hideTooltip()
        val shown = windows.filter { isShown(it) }.sortedBy { it.id }
        overviewActive = true
        updateShellFocus()
        overviewTargets.clear()
        val output = currentOutput()
        overviewChrome.layoutParams = FrameLayout.LayoutParams(output.width(), output.height()).apply {
            leftMargin = output.left
            topMargin = output.top
        }
        val top = output.top + dp(170).toFloat()
        val area = RectF(output.left + dp(48).toFloat(), top,
            output.right - dp(48).toFloat(), output.bottom - dp(70).toFloat())
        if (shown.isNotEmpty()) {
            val columns = ceil(sqrt(shown.size * area.width() / area.height().toDouble())).toInt().coerceIn(1, shown.size)
            val rows = ceil(shown.size / columns.toDouble()).toInt()
            val cellW = area.width() / columns
            val cellH = area.height() / rows
            shown.forEachIndexed { index, window ->
                val row = index / columns
                val inRow = if (row == rows - 1) shown.size - row * columns else columns
                val column = index % columns
                val offset = (columns - inRow) * cellW / 2f
                val slot = RectF(area.left + offset + column * cellW, area.top + row * cellH,
                    area.left + offset + (column + 1) * cellW, area.top + (row + 1) * cellH)
                slot.inset(dp(18).toFloat(), dp(16).toFloat())
                slot.bottom -= dp(26)
                val scale = minOf(slot.width() / window.frame.width(), slot.height() / window.frame.height(), 1f)
                val w = window.frame.width() * scale
                val h = window.frame.height() * scale
                overviewTargets[window.id] = RectF(slot.centerX() - w / 2f, slot.centerY() - h / 2f, slot.centerX() + w / 2f, slot.centerY() + h / 2f)
            }
        }
        val duration = settings.duration(PlasmaTheme.VERY_LONG_MS)
        dim.visibility = View.VISIBLE
        dim.animate().alpha(1f).setDuration(duration).start()
        windows.forEach { window ->
            val target = overviewTargets[window.id]
            val view = window.view
            if (target == null) {
                if (!window.minimized && isShown(window)) view.animate().alpha(0f).setDuration(duration).start()
                return@forEach
            }
            view.pivotX = grip.toFloat()
            view.pivotY = grip.toFloat()
            val scale = target.width() / window.frame.width()
            view.animate().x(target.left - grip).y(target.top - grip).scaleX(scale).scaleY(scale)
                .setDuration(duration).setInterpolator(PlasmaTheme.inOutCubic).start()
        }
        buildOverviewChrome()
        overviewChrome.visibility = View.VISIBLE
        overviewChrome.alpha = 0f
        overviewChrome.animate().alpha(1f).setDuration(duration).start()
        overviewChrome.bringToFront()
        popupLayer.bringToFront()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverviewChrome() {
        overviewChrome.removeAllViews()
        val strip = DesktopStripView(displayContext)
        overviewChrome.addView(strip, FrameLayout.LayoutParams(-1, dp(118)))
        val search = PlasmaSearchField(displayContext, palette, t("nativePlasmaOverviewSearch"))
        overviewSearch = search
        overviewChrome.addView(search, FrameLayout.LayoutParams(dp(420), dp(38), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = dp(122)
        })
        val results = verticalLayout(displayContext).apply {
            background = roundedBackground(palette.popup, dp(8).toFloat(), palette.frameOutline, 1)
            visibility = View.GONE
        }
        overviewChrome.addView(results, FrameLayout.LayoutParams(dp(480), -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = dp(166)
        })
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                results.removeAllViews()
                PlasmaSearch.calculate(query)?.let { answer ->
                    results.addView(PlasmaRow(displayContext, palette, GlyphDrawable(Glyph.TILE, palette.accent), answer,
                        subtitle = t("nativePlasmaCalculatorCopy"), heightDp = 40f) { copyToClipboard(answer); exitOverview(null) })
                }
                PlasmaSearch.apps(this@CompositedWindowShell, query).take(6).forEach { app ->
                    results.addView(PlasmaRow(displayContext, palette, app.icon, app.label, subtitle = t("nativePlasmaApplication"),
                        heightDp = 38f, iconDp = 26f) { exitOverview { launch(app.packageName) } })
                }
                results.visibility = if (query.isNotBlank() && results.childCount > 0) View.VISIBLE else View.GONE
            }
        })
        // Transparent catcher: windows are hit-tested against their grid slots.
        val catcher = object : View(displayContext) {}
        catcher.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val hit = windows.firstOrNull {
                    overviewTargets[it.id]?.contains(event.x + overviewChrome.left, event.y + overviewChrome.top) == true
                }
                if (hit != null) exitOverview { activate(hit) }
                else if (event.y > dp(170)) exitOverview(null)
            }
            true
        }
        overviewChrome.addView(catcher, 0, FrameLayout.LayoutParams(-1, -1))
    }

    private fun exitOverview(after: (() -> Unit)?) {
        if (!overviewActive) {
            after?.invoke()
            return
        }
        overviewActive = false
        updateShellFocus()
        val duration = settings.duration(PlasmaTheme.VERY_LONG_MS - 80)
        dim.animate().alpha(0f).setDuration(duration).withEndAction { dim.visibility = View.GONE }.start()
        overviewChrome.animate().alpha(0f).setDuration(duration).withEndAction {
            overviewChrome.visibility = View.GONE
            overviewChrome.removeAllViews()
            overviewSearch = null
        }.start()
        windows.forEach { window ->
            val view = window.view
            if (window.minimized || !isShown(window)) return@forEach
            view.animate().x((window.frame.left - grip).toFloat()).y((window.frame.top - grip).toFloat())
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(duration).setInterpolator(PlasmaTheme.inOutCubic).start()
        }
        handler.postDelayed({ after?.invoke() }, duration / 2)
    }

    private inner class DesktopStripView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = PlasmaTheme.sans }
        private val rects = ArrayList<RectF>()

        override fun onDraw(canvas: Canvas) {
            rects.clear()
            val density = resources.displayMetrics.density
            val h = 72 * density
            val w = h * this@CompositedWindowShell.width / this@CompositedWindowShell.height
            val total = desktopCount() * (w + 12 * density) - 12 * density
            var x = width / 2f - total / 2f
            for (index in 0 until desktopCount()) {
                val r = RectF(x, 16 * density, x + w, 16 * density + h)
                rects += r
                val current = index == currentDesktop
                paint.style = Paint.Style.FILL
                paint.color = if (current) PlasmaTheme.withAlpha(palette.accent, 0x55) else 0x66000000
                canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
                val sx = r.width() / this@CompositedWindowShell.width
                val sy = r.height() / this@CompositedWindowShell.height
                windows.filter { !it.minimized && (it.onAllDesktops || it.desktop == index) }.forEach { window ->
                    paint.color = PlasmaTheme.withAlpha(palette.windowBackground, 0xDD)
                    canvas.drawRect(r.left + window.frame.left * sx, r.top + window.frame.top * sy,
                        r.left + window.frame.right * sx, r.top + window.frame.bottom * sy, paint)
                }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (current) 2 * density else 1f
                paint.color = if (current) palette.accent else 0x66FFFFFF
                canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
                text.textSize = 11.5f * density
                text.color = 0xFFFCFCFC.toInt()
                canvas.drawText(t("nativePlasmaDesktopN").format(index + 1), r.centerX(), r.bottom + 15 * density, text)
                x += w + 12 * density
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val index = rects.indexOfFirst { it.contains(event.x, event.y) }
                if (index >= 0) {
                    exitOverview(null)
                    switchDesktop(index)
                }
            }
            return true
        }
    }
    // endregion

    // region panel host
    private fun layoutPanel() = Unit

    private fun updatePanelFloat(force: Boolean = false) {
        if (!running || autoMode) return
        bookUi?.let { ui ->
            val primary = primaryOutput()
            val primaryWindows = windows.filter {
                isShown(it) && primary.contains(it.frame.centerX(), it.frame.centerY())
            }
            val hasFullscreen = primaryWindows.any { it.fullscreen }
            val hasMaximized = primaryWindows.any { it.maximized }
            val hasLeftSplit = primaryWindows.any {
                it.tile == TileZone.LEFT || it.tile == TileZone.TOP_LEFT || it.tile == TileZone.BOTTOM_LEFT ||
                    it.tile == TileZone.LEFT_TWO_THIRDS || it.tile == TileZone.LEFT_ONE_THIRD
            }
            val hasRightSplit = primaryWindows.any {
                it.tile == TileZone.RIGHT || it.tile == TileZone.TOP_RIGHT || it.tile == TileZone.BOTTOM_RIGHT ||
                    it.tile == TileZone.RIGHT_ONE_THIRD || it.tile == TileZone.RIGHT_TWO_THIRDS
            }
            ui.setDockExpanded(hasMaximized || (hasLeftSplit && hasRightSplit))
            ui.setVisible(!hasFullscreen)
        }
    }

    override fun panelEntries(): List<PanelTask> {
        windows.forEach { it.syncModel(it.id == activeId) }
        val pinned = pinnedList()
        val shown = windows.filter { !it.closing && (it.onAllDesktops || it.desktop == currentDesktop) }
        val byPackage = shown.groupBy(::taskKey)
        val order = LinkedHashSet<String>()
        order += pinned
        windows.sortedBy { it.id }.forEach { val key = taskKey(it); if (byPackage.containsKey(key)) order += key }
        return order.map { pkg ->
            val group = byPackage[pkg].orEmpty()
            // Book's own apps show their window's name and icon rather than Vdex's.
            val own = if (pkg == service.packageName) group.maxByOrNull { it.lastActivated } else null
            PanelTask(pkg, own?.title ?: appRepository.label(pkg),
                own?.icon ?: appRepository.icon(pkg),
                group.map { it.model }, pkg in pinned,
                group.any { it.id == activeId && !it.minimized })
        }
    }

    private fun windowFor(model: ManagedWindow) = windows.firstOrNull { it.model === model }

    override fun pagerWindows(desktop: Int): List<Pair<Rect, Boolean>> =
        windows.filter { !it.minimized && !it.closing && (it.onAllDesktops || it.desktop == desktop) }
            .sortedBy { it.lastActivated }.map { Rect(it.frame) to (it.id == activeId) }

    override fun displaySize(): Pair<Int, Int> = width to height
    override fun tray(): TrayState = trayState

    override fun onLauncherClicked(anchor: RectF) {
        if (recentlyDismissed("kickoff")) return
        toggleKickoff()
    }

    override fun onTaskClicked(entry: PanelTask, anchor: RectF) {
        hideTooltip()
        val group = entry.windows.mapNotNull(::windowFor)
        when {
            group.isEmpty() -> launch(entry.packageName)
            group.size == 1 -> {
                val window = group.first()
                if (window.id == activeId && !window.minimized) minimize(window) else activate(window)
            }
            else -> {
                if (recentlyDismissed("group:${entry.packageName}")) return
                showMenu(listOf(MenuItem(entry.label, header = true)) + group.map { window ->
                    MenuItem(window.title, if (window.minimized) Glyph.MINIMIZE else Glyph.WINDOW, checked = window.id == activeId) { activate(window) }
                }, anchor.left, anchor.top, kind = "group:${entry.packageName}", above = true)
            }
        }
    }

    override fun onTaskMiddleClicked(entry: PanelTask) = launch(entry.packageName, newInstance = true)

    override fun onTaskContextMenu(entry: PanelTask, anchor: RectF) {
        hideTooltip()
        val group = entry.windows.mapNotNull(::windowFor)
        val items = ArrayList<MenuItem>()
        items += MenuItem(entry.label, header = true)
        group.forEach { window -> items += MenuItem(window.title, Glyph.WINDOW, checked = window.id == activeId) { activate(window) } }
        items += MenuItem(t("nativePlasmaNewInstance"), Glyph.PLUS, separatorBefore = group.isNotEmpty()) { launch(entry.packageName, newInstance = true) }
        items += MenuItem(if (entry.pinned) t("nativePlasmaUnpinFromTaskManager") else t("nativePlasmaPinToTaskManager"), Glyph.PIN) {
            setPinned(entry.packageName, !entry.pinned)
        }
        if (group.size == 1 && desktopCount() > 1) {
            val window = group.first()
            for (index in 0 until desktopCount()) {
                items += MenuItem(t("nativePlasmaMoveToDesktopN").format(index + 1), Glyph.DESKTOP,
                    checked = window.desktop == index) { moveWindowToDesktop(window, index) }
            }
        }
        if (group.isNotEmpty()) {
            items += MenuItem(if (group.size > 1) t("nativePlasmaCloseAll") else t("nativePlasmaClose"), Glyph.CLOSE,
                separatorBefore = true) { group.forEach(::close) }
        }
        showMenu(items, anchor.left, anchor.top, above = true)
    }

    private val thumbnailCache = LinkedHashMap<Int, Pair<Long, android.graphics.Bitmap?>>(8, 0.75f, true)
    private val THUMBNAIL_CACHE_TTL_MS = 1_200L
    private val MAX_THUMBNAIL_CACHE = 6

    private fun captureWindowThumbnail(window: V2Window): android.graphics.Bitmap? {
        val now = SystemClock.uptimeMillis()
        thumbnailCache[window.id]?.let { (ts, bmp) ->
            if (now - ts < THUMBNAIL_CACHE_TTL_MS && (bmp == null || !bmp.isRecycled)) return bmp
        }
        val content = window.view.content
        val captured = if (content.isAvailable && content.width > 0 && content.height > 0) {
            runCatching { content.getBitmap((content.width / 4).coerceAtLeast(1), (content.height / 4).coerceAtLeast(1)) }.getOrNull()
        } else null
        thumbnailCache.put(window.id, now to captured)?.second?.let { old ->
            if (old !== captured && !old.isRecycled) old.recycle()
        }
        while (thumbnailCache.size > MAX_THUMBNAIL_CACHE) {
            val eldest = thumbnailCache.entries.iterator().next()
            eldest.value.second?.let { if (!it.isRecycled) it.recycle() }
            thumbnailCache.remove(eldest.key)
        }
        return captured
    }

    override fun onTaskHover(entry: PanelTask?, anchor: RectF?) = Unit

    override fun taskWindowPreviews(packageName: String): List<Pair<ManagedWindow, android.graphics.Bitmap?>> {
        return windows.filter { !it.closing && it.packageName == packageName }
            .sortedByDescending { it.lastActivated }
            .map { w ->
                w.syncModel(w.id == activeId)
                w.model to captureWindowThumbnail(w)
            }
    }

    override fun onPreviewWindowClicked(window: ManagedWindow) {
        windowFor(window)?.let(::activate)
    }

    override fun onPreviewWindowClosed(window: ManagedWindow) {
        windowFor(window)?.let(::close)
    }

    override fun onDesktopClicked(index: Int) = switchDesktop(index)

    override fun onDesktopScroll(delta: Int) {
        val next = currentDesktop + delta
        if (next in 0 until desktopCount()) switchDesktop(next)
    }

    override fun onTrayClicked(item: TrayItem, anchor: RectF) {
        val kind = when (item) {
            TrayItem.NOTIFICATIONS -> "notifications"
            TrayItem.VOLUME -> "sound"
            TrayItem.NETWORK, TrayItem.CELLULAR -> "internet"
            else -> "quick"
        }
        openBookPanel(kind, anchor)
    }

    override fun onClockClicked(anchor: RectF) {
        openBookPanel("clock", anchor)
    }

    override fun onShowDesktopClicked() = togglePeek()

    override fun onPanelContextMenu(rawX: Float, rawY: Float) {
        showMenu(listOf(
            MenuItem(t("nativePlasmaPanel"), header = true),
            MenuItem(if (settings.floatingPanel) t("nativePlasmaDocked") else t("nativePlasmaFloating"), Glyph.DESKTOP) {
                applySettings(settings.copy(floatingPanel = !settings.floatingPanel))
            },
            MenuItem(t("nativePlasmaConfigureDesktop"), Glyph.SETTINGS) { openDesktopSettings() },
            MenuItem(t("nativePlasmaLeave"), Glyph.LOGOUT, separatorBefore = true) { leave(LeaveAction.SHOW_DIALOG) },
        ), rawX, rawY, above = true)
    }

    private var cellularType: String? = null
    private var cellularTypePending = false
    private var cellularTypeCheckedAt = 0L

    override fun reloadIconPack() {
        appRepository.refresh {
            windows.forEach { w ->
                w.icon = appRepository.icon(w.packageName) ?: w.icon
                w.view.titleBar.invalidate()
            }
            bookUi?.refresh()
            invalidateDesktopPanel()
        }
    }

    override fun refreshTray() {
        if (!cellularTypePending && SystemClock.uptimeMillis() - cellularTypeCheckedAt > 5000L) {
            cellularTypePending = true
            systemExecutor.execute {
                val type = runCatching { systemControls.cellularNetworkType() }.getOrNull()
                handler.post {
                    cellularTypePending = false
                    cellularTypeCheckedAt = SystemClock.uptimeMillis()
                    cellularType = type
                    if (running) refreshTray()
                }
            }
        }
        // Network and power take many Binder calls (and may run a privileged command): read them
        // off the main thread, one read at a time; changes arriving meanwhile get one more read.
        if (trayReading) trayReadAgain = true else {
            trayReading = true
            systemExecutor.execute {
                val network = runCatching { systemControls.networkStatus() }.getOrNull()
                val power = runCatching { systemControls.powerStatus() }.getOrNull()
                handler.post {
                    trayReading = false
                    trayNetwork = network
                    trayPower = power
                    if (!running) return@post
                    applyTray()
                    if (trayReadAgain) {
                        trayReadAgain = false
                        refreshTray()
                    }
                }
            }
        }
        // Volume is cheap and should follow the keys at once; the rest shows the last read.
        applyTray()
    }

    private var trayReading = false
    private var trayReadAgain = false
    private var trayNetwork: PlasmaSystemControls.NetworkStatus? = null
    private var trayPower: PlasmaSystemControls.PowerStatus? = null

    private fun applyTray() {
        val audio = service.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val network = trayNetwork
        val power = trayPower
        val (networkGlyph, networkLevel) = when {
            network == null -> Glyph.NETWORK to 1f
            network.airplaneMode && network.transport == PlasmaSystemControls.Transport.NONE -> Glyph.AIRPLANE to 1f
            network.transport == PlasmaSystemControls.Transport.WIFI -> Glyph.WIFI to (network.wifiLevel ?: 1f)
            // With a SIM the antenna has its own tray icon; this one then shows the Wi-Fi state.
            network.transport == PlasmaSystemControls.Transport.CELLULAR && network.simPresent ->
                (if (network.wifiEnabled) Glyph.WIFI else Glyph.WIFI_OFF) to 0f
            network.transport == PlasmaSystemControls.Transport.CELLULAR -> Glyph.CELLULAR to (network.cellularLevel ?: 1f)
            network.transport == PlasmaSystemControls.Transport.ETHERNET -> Glyph.ETHERNET to 1f
            network.transport == PlasmaSystemControls.Transport.OTHER -> Glyph.NETWORK to 1f
            network.wifiEnabled -> Glyph.WIFI to 0f
            else -> Glyph.WIFI_OFF to 1f
        }
        trayState = TrayState(
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat(),
            muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
            battery = power?.level ?: 1f,
            charging = power?.charging == true,
            networkConnected = network == null || network.transport != PlasmaSystemControls.Transport.NONE,
            networkGlyph = networkGlyph,
            networkLevel = networkLevel,
            batterySaver = power?.batterySaver == true,
            cellularVisible = network?.simPresent == true && !network.airplaneMode,
            cellularLevel = network?.cellularLevel ?: 0f,
            cellularNoService = network?.cellularLevel == null,
            cellularType = cellularType.takeIf { settings.trayNetworkType },
            wifiConnected = network?.transport == PlasmaSystemControls.Transport.WIFI,
            batteryPercentVisible = settings.trayBatteryPercent,
        )
        invalidateDesktopPanel()
        if (autoMode) autoUi?.updateTray(trayState)
    }

    private fun registerTrayReceiver() {
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction("android.net.conn.CONNECTIVITY_CHANGE")
            addAction(android.net.wifi.WifiManager.RSSI_CHANGED_ACTION)
            addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction("android.intent.action.SERVICE_STATE")
            addAction("android.intent.action.ANY_DATA_STATE")
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(AudioManager.ACTION_HEADSET_PLUG)
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                service.registerReceiver(trayReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                service.registerReceiver(trayReceiver, filter)
            }
        }.onFailure { host.log("Plasma v2 tray receiver failed: ${it.message}") }
    }
    // endregion

    // region popups (children of the compositor, never extra windows)
    private fun recentlyDismissed(kind: String) =
        popupDismissedKind == kind && SystemClock.uptimeMillis() - popupDismissedAt < 300L

    @SuppressLint("ClickableViewAccessibility")
    private fun showPopup(kind: String, content: View, bounds: Rect, fromBelow: Boolean = true) {
        releaseWindowInputFocus()
        pauseGameCaptureForMenu()
        if (autoMode) popupLayer.bringToFront()
        dismissPopupImmediately()
        hideTooltip()
        val scrim = View(displayContext)
        scrim.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) dismissPopup()
            // Return false so clicking another menu/titlebar/taskbar button works in a single click!
            false
        }
        scrim.setOnHoverListener { _, _ -> false }
        scrim.setOnGenericMotionListener { _, _ -> false }
        popupLayer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        // Book's popups are Material 3 surfaces: extra-large corners.
        val frame = PlasmaPopupFrame(displayContext, palette, if (book) 28f else 8f, onOutside = { dismissPopup() })
        frame.addView(content, FrameLayout.LayoutParams(-1, -1))
        popupLayer.addView(frame, FrameLayout.LayoutParams(bounds.width(), bounds.height()).apply {
            leftMargin = bounds.left
            topMargin = bounds.top
        })
        popupLayer.bringToFront()
        popup = frame
        popupKind = kind
        focusedInputDisplayId = -1
        updateShellFocus()
        frame.alpha = 0f
        frame.translationY = if (fromBelow) dp(12).toFloat() else -dp(12).toFloat()
        frame.animate().alpha(1f).translationY(0f).setDuration(settings.duration(PlasmaTheme.LONG_MS))
            .setInterpolator(PlasmaTheme.outCubic).start()
    }

    private fun showAnchoredPopup(kind: String, content: View, anchor: RectF, popupWidth: Int, fixedHeight: Int? = null) {
        if (autoMode) {
            val area = autoUi?.visibleBounds() ?: Rect(0,0,width,height)
            val w = popupWidth.coerceAtMost((area.width()-dp(12)).coerceAtLeast(1))
            val maxHeight = (area.height()-dp(12)).coerceAtLeast(1)
            val scroll = android.widget.ScrollView(displayContext).apply { addView(content) }
            scroll.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight,View.MeasureSpec.AT_MOST))
            val h = scroll.measuredHeight.coerceIn(1,maxHeight)
            val left = area.left+(area.width()-w)/2
            val top = area.top+(area.height()-h)/2
            showPopup(kind,scroll,Rect(left,top,left+w,top+h))
            return
        }
        val h = fixedHeight ?: run {
            content.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
            content.measuredHeight
        }
        val panelTop = chromeBottom()
        val left = (anchor.centerX() - popupWidth / 2f).roundToInt().coerceIn(dp(6), width - popupWidth - dp(6))
        val below = bookUi != null && anchor.centerY() < height / 2f
        val top = if (below) (anchor.bottom.roundToInt() + dp(6)).coerceAtMost((height - h - dp(6)).coerceAtLeast(dp(6)))
            else (panelTop - h - dp(6)).coerceAtLeast(dp(6))
        showPopup(kind, content, Rect(left, top, left + popupWidth, top + h))
    }

    private var subPopup: View? = null
    private var subScrim: View? = null

    private fun dismissSubPopup() {
        val view = subPopup
        subPopup = null
        subScrim?.let(popupLayer::removeView)
        subScrim = null
        if (view != null) {
            val dur = settings.duration(120L)
            if (dur > 0L && settings.performanceMode.expressiveMotion) {
                view.animate().cancel()
                view.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f)
                    .setDuration(dur)
                    .setInterpolator(M3ExpressiveMotion.emphasizedAccelerate)
                    .withEndAction { popupLayer.removeView(view) }
                    .start()
            } else {
                popupLayer.removeView(view)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBookSubMenu(content: View, left: Int?, right: Int?, top: Int?, bottom: Int?) {
        dismissSubPopup()
        val scrim = View(displayContext).apply {
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) dismissSubPopup()
                // Return false so clicking the next dropdown/menu works in ONE single click!
                false
            }
            setOnHoverListener { _, _ -> false }
            setOnGenericMotionListener { _, _ -> false }
        }
        subScrim = scrim
        subPopup = content
        popupLayer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        popupLayer.addView(content, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = (if (top != null) Gravity.TOP else Gravity.BOTTOM) or when {
                left != null -> Gravity.START
                right != null -> Gravity.END
                else -> Gravity.CENTER_HORIZONTAL
            }
            leftMargin = left ?: 0
            rightMargin = right ?: 0
            topMargin = top ?: 0
            bottomMargin = bottom ?: 0
        })
        popupLayer.bringToFront()
        val dur = settings.duration(180L)
        if (dur > 0L && settings.performanceMode.expressiveMotion) {
            content.alpha = 0f
            content.scaleX = 0.94f
            content.scaleY = 0.94f
            content.translationY = if (top != null) -dp(8).toFloat() else dp(8).toFloat()
            content.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(dur)
                .setInterpolator(M3ExpressiveMotion.emphasizedDecelerate)
                .start()
        }
    }

    fun showMenu(
        items: List<MenuItem>,
        rawX: Float,
        rawY: Float,
        kind: String = "menu",
        above: Boolean = false,
        attachedTop: Boolean = false,
    ) {
        bookUi?.let { ui ->
            val keepParent = popup != null && popupKind == "kickoff" && kind == "menu"
            val shadow = ui.panelShadowPx
            val x = rawX.roundToInt()
            val y = rawY.roundToInt()
            // Opens away from the nearer screen edges; flip submenu left whenever right space is tight and left has room.
            val toLeft = x > width - dp(340)
            val parentRight = if (toLeft) x else x + dp(260)
            val parentLeft = if (toLeft) (x - dp(260)).coerceAtLeast(0) else x
            val openSubmenuLeft = toLeft || ((width - parentRight) < dp(260) && parentLeft >= dp(220))
            val view = ui.menuView(
                items = items,
                attachedTop = attachedTop,
                openSubmenuLeft = openSubmenuLeft,
            ) { if (keepParent) dismissSubPopup() else dismissPopup() }
            val upward = !attachedTop && (above || y > height - dp(420))
            val left = if (toLeft) null else (x - shadow).coerceAtLeast(0)
            val right = if (toLeft) (width - x - shadow).coerceAtLeast(0) else null
            val top = when {
                upward -> null
                attachedTop -> y.coerceAtLeast(0)
                else -> (y - shadow).coerceAtLeast(0)
            }
            val bottom = if (upward) (if (above) height - chromeBottom() + dp(6) else height - y) - shadow else null
            if (keepParent) {
                showBookSubMenu(view, left, right, top, bottom)
            } else {
                showBookPopup(kind, view, left, right, top, bottom)
            }
            return
        }
    }

    override fun showMenu(items: List<MenuItem>, rawX: Float, rawY: Float) = showMenu(items, rawX, rawY, "menu", false)

    override fun dismissPopup() {
        dismissSubPopup()
        val frame = popup ?: return
        val scrim = popupScrim
        val wasTop = popupIsTopAttached
        val wasBottom = popupIsBottomAttached
        popupDismissedKind = popupKind
        popupDismissedAt = SystemClock.uptimeMillis()
        popup = null
        popupScrim = null
        popupKind = null
        popupIsTopAttached = false
        popupIsBottomAttached = false
        bookUi?.launcherOpen = false
        bookUi?.openPanel = null
        // Defer focus flag flip until after the current touch/click event finishes dispatching
        // so clicking another taskbar/menu/window target works on the very first click.
        handler.post { if (running) updateShellFocus() }
        resumeGameCaptureAfterMenuIfNeeded()
        // Remove only the old scrim immediately so clicks and newly opening menus are never blocked.
        scrim?.let(popupLayer::removeView)
        val dur = settings.duration(if (wasTop || wasBottom) 190L else 150L)
        if (dur > 0L && settings.performanceMode.expressiveMotion) {
            val animTarget = (frame as? android.view.ViewGroup)?.getChildAt(0) ?: frame
            animTarget.animate().cancel()
            when {
                wasBottom -> {
                    val h = animTarget.height.takeIf { it > 0 }?.toFloat() ?: dp(480).toFloat()
                    animTarget.animate()
                        .translationY(h)
                        .setDuration(dur)
                        .setInterpolator(M3ExpressiveMotion.emphasizedAccelerate)
                        .withEndAction { popupLayer.removeView(frame) }
                        .start()
                }
                wasTop -> {
                    val h = animTarget.height.takeIf { it > 0 }?.toFloat() ?: dp(320).toFloat()
                    animTarget.animate()
                        .translationY(-h)
                        .setDuration(dur)
                        .setInterpolator(M3ExpressiveMotion.emphasizedAccelerate)
                        .withEndAction { popupLayer.removeView(frame) }
                        .start()
                }
                else -> {
                    animTarget.animate()
                        .alpha(0f).scaleX(0.94f).scaleY(0.94f)
                        .setDuration(dur)
                        .setInterpolator(M3ExpressiveMotion.emphasizedAccelerate)
                        .withEndAction { popupLayer.removeView(frame) }
                        .start()
                }
            }
        } else {
            popupLayer.removeView(frame)
        }
    }

    private fun dismissPopupImmediately() {
        subPopup = null
        subScrim = null
        popupLayer.removeAllViews()
        popup = null
        popupScrim = null
        popupKind = null
        popupIsTopAttached = false
        popupIsBottomAttached = false
        bookUi?.launcherOpen = false
        bookUi?.openPanel = null
        updateShellFocus()
    }

    /**
     * With [passiveShellFocus], the overlay is focusable only while a Plasma
     * text field (popup, overview search or leave screen) is open. Otherwise
     * touches would move focus off the application display and close its
     * keyboard; shortcuts still arrive through the accessibility service.
     */
    private fun updateShellFocus() {
        if (!passiveShellFocus || !::root.isInitialized) return
        val focusable = popup != null || overviewActive || bookFocus
        if (focusable == shellFocusable) return
        shellFocusable = focusable
        layer.show(root, Rect(0, 0, width, height), focusable = focusable, title = shellTitle, opaque = true)
        if (focusable) {
            focusedInputDisplayId = -1
            inputExecutor.execute { runCatching { bridge.focusDisplay(displayId) } }
        } else {
            windows.firstOrNull { it.id == activeId && !it.minimized }?.let(::focusWindowDisplay)
        }
    }

    fun toggleKickoff() {
        if (popupKind == "kickoff") {
            dismissPopup()
            return
        }
        if (recentlyDismissed("kickoff")) return
        bookUi?.let { ui ->
            // Book's launcher opens above the taskbar, aligned with the All Apps button.
            val output = primaryOutput()
            val anchor = ui.launcherRect() ?: RectF(output.centerX().toFloat(), (output.bottom - dp(60)).toFloat(),
                output.centerX().toFloat(), (output.bottom - dp(60)).toFloat())
            val dockTop = ui.dockTopPx() ?: anchor.top.roundToInt()
            val maxHeight = minOf(dp(800), (dockTop - output.top - ui.topInset).coerceAtLeast(dp(320))) + ui.panelShadowPx
            ui.launcherQuery = ""
            val view = ui.launcherView(maxHeight)
            showBookPopup("kickoff", view, output.left, null, null, (height - dockTop).coerceAtLeast(0),
                width = output.width())
            ui.launcherOpen = true
            focusedInputDisplayId = -1
            updateShellFocus()
            return
        }
    }

    /**
     * Book's panels and launcher: Compose surfaces that size themselves, pinned by one horizontal
     * and one vertical edge (in root pixels; null leaves that edge free).
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun showBookPopup(
        kind: String,
        content: View,
        left: Int?,
        right: Int?,
        top: Int?,
        bottom: Int?,
        centerX: Int? = null,
        width: Int? = null,
    ) {
        // Animate any open popup out in reverse rather than snapping it out of existence.
        dismissPopup()
        hideTooltip()
        // Any Book popup (App Menu, QS Panel, Snap, etc.) immediately takes focus and pauses Game Capture.
        pauseGameCaptureForMenu()
        focusedInputDisplayId = -1
        if (!wmExecutor.isShutdown) runCatching { wmExecutor.execute { runCatching { bridge.focusDisplay(displayId) } } }

        val isTopAttached = kind == "window_menu"
        val isBottomAttached = top == null && !isTopAttached
        val wrapper = FrameLayout(displayContext).apply {
            clipChildren = true
            clipToPadding = true
            addView(content, FrameLayout.LayoutParams(width ?: -2, -2))
        }

        val scrim = View(displayContext)
        scrim.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) dismissPopup()
            // Return false so clicking another menu/titlebar/taskbar button works in a single click!
            false
        }
        scrim.setOnHoverListener { _, _ -> false }
        scrim.setOnGenericMotionListener { _, _ -> false }
        popupLayer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        popupLayer.addView(wrapper, FrameLayout.LayoutParams(width ?: -2, -2).apply {
            gravity = (if (top != null) Gravity.TOP else Gravity.BOTTOM) or when {
                left != null -> Gravity.START
                right != null -> Gravity.END
                else -> Gravity.CENTER_HORIZONTAL
            }
            // Centred on [centerX]: the layer centres it, the margins shift it to that screen.
            val shift = centerX?.let { (it - this@CompositedWindowShell.width / 2) * 2 } ?: 0
            leftMargin = left ?: shift.coerceAtLeast(0)
            rightMargin = right ?: (-shift).coerceAtLeast(0)
            topMargin = top ?: 0
            bottomMargin = bottom ?: 0
        })
        popupLayer.bringToFront()
        popup = wrapper
        popupScrim = scrim
        popupKind = kind
        popupIsTopAttached = isTopAttached
        popupIsBottomAttached = isBottomAttached
        updateShellFocus()
        val dur = settings.duration(180L)
        if (dur > 0L && settings.performanceMode.expressiveMotion) {
            if (top == null || kind == "window_menu") {
                // Taskbar & titlebar menus run a single GPU-clipped slideFromBehind in Compose
                // (no duplicate ViewPropertyAnimator pass, keeping 90 fps locked).
                content.alpha = 1f
                content.scaleX = 1f
                content.scaleY = 1f
                content.translationY = 0f
            } else {
                content.alpha = 0f
                content.scaleX = 0.94f
                content.scaleY = 0.94f
                content.translationY = -dp(10).toFloat()
                content.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(dur)
                    .setInterpolator(M3ExpressiveMotion.emphasizedDecelerate)
                    .start()
            }
        }
    }

    override fun openBookPanel(kind: String, anchor: RectF) {
        focusedInputDisplayId = -1
        val ui = bookUi ?: return
        if (popupKind == kind) { dismissPopup(); return }
        if (recentlyDismissed(kind)) return
        refreshTray()
        val view = ui.panelView(kind) ?: return
        val shadow = ui.panelShadowPx
        val topGap = dp(6)
        val output = outputAt(anchor.centerX().roundToInt(), anchor.centerY().roundToInt())
        val inBottomHalf = anchor.centerY() > output.centerY()
        val dockTop = ui.dockTopPx() ?: anchor.top.roundToInt()
        val flushBottom = (height - dockTop).coerceAtLeast(0)
        val fromLeft = if (inBottomHalf) {
            anchor.centerX() < output.centerX()
        } else {
            kind == "clock" || (kind == "notifications" && anchor.centerX() < output.centerX())
        }
        when (kind) {
            "taskbar" -> showBookPopup(kind, view, (anchor.centerX() - dp(180)).roundToInt().coerceIn(output.left, output.right - dp(360)),
                null, null, flushBottom)
            else -> showBookPopup(kind, view,
                if (fromLeft) (anchor.left.roundToInt() - shadow).coerceAtLeast(output.left) else null,
                if (fromLeft) null else (width - anchor.right.roundToInt() - shadow).coerceAtLeast(width - output.right),
                if (inBottomHalf) null else anchor.bottom.roundToInt() + topGap - shadow,
                if (inBottomHalf) flushBottom else null)
        }
    }

    // region Book host
    override val controls: PlasmaSystemControls get() = systemControls
    override fun background(work: () -> Unit) {
        if (!systemExecutor.isShutdown) runCatching { systemExecutor.execute { runCatching(work).onFailure { host.log("Book: ${it.message}") } } }
    }
    override fun closePanel() = dismissPopup()
    override fun showActionPill(symbol: String, label: String, isError: Boolean) {
        bookUi?.showActionPill(symbol, label, isError)
    }
    override fun settings(): PlasmaSettings = settings
    /** One of Book's own windows is open and takes the keyboard. */
    private var bookFocus = false

    override fun setBookFocus(wanted: Boolean) {
        if (bookFocus == wanted) return
        bookFocus = wanted
        // passiveShellFocus decides in updateShellFocus; elsewhere the overlay is always focusable.
        updateShellFocus()
    }

    /** Grants notification-listener access via Shizuku so Book's notification panel receives Android notifications. */
    override fun grantNotificationAccess() = systemExecutor.execute {
        val comp = DextopNotificationListener.component(service).flattenToString()
        runCatching {
            host.privilegedCommand("cmd", "notification", "allow_listener", comp)
            DextopNotificationListener.requestRebindIfNeeded(service)
            host.log("Book notification listener granted ($comp)")
        }.onFailure { error ->
            host.log("Book notification listener allow_listener failed: ${error.message}")
            runCatching {
                val current = Settings.Secure.getString(service.contentResolver, "enabled_notification_listeners").orEmpty()
                if (comp !in current.split(':')) {
                    val next = if (current.isBlank()) comp else "$current:$comp"
                    host.privilegedCommand("settings", "put", "secure", "enabled_notification_listeners", next)
                }
                DextopNotificationListener.requestRebindIfNeeded(service)
            }
        }
    }

    /** Dextop may bind app widgets: granted as the privileged shell (some builds lack `cmd appwidget`). */
    override fun grantWidgetBinding() = systemExecutor.execute {
        runCatching {
            val widgets = host.privilegedService("appwidget", "com.android.internal.appwidget.IAppWidgetService")
            widgets.javaClass.methods.first { it.name == "setBindAppWidgetPermission" && it.parameterTypes.size == 3 }
                .invoke(widgets, service.packageName, android.os.Process.myUserHandle().hashCode(), true)
            host.log("Book widget binding granted")
        }.onFailure { error ->
            host.log("Book widget binding grant failed: ${error.message}")
            runCatching { host.privilegedCommand("cmd", "appwidget", "grantbind", "--package", service.packageName, "--user", "0") }
        }
    }

    override fun log(message: String) = host.log("Book: $message")

    override fun appInfo(packageName: String) = openAppInfo(packageName)
    override fun primaryArea(): Rect = Rect(primaryOutput())
    override fun notifications(): List<DextopNotification> = NotificationCenter.all()

    override fun dockCovered(): Boolean {
        val output = primaryOutput()
        val strip = output.bottom - dp(64)
        return windows.any { isShown(it) && it.frame.bottom > strip && Rect.intersects(it.frame, output) }
    }

    override fun openSystemSettings(intent: Intent) {
        dismissPopup()
        launchIntentInWindow(intent)
    }

    override fun openBookSettings(page: String?) {
        dismissPopup()
        val intent = Intent(service, moe.n4tsu.dextop.VdexComposeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (page != null) putExtra("initial_page", page)
        }
        launchIntentInWindow(intent)
    }

    override fun openWidgetGallery() {
        dismissPopup()
        bookUi?.openWindow("widgets")
    }

    /** Book: the snap layouts under the maximize button. */
    override fun showSnapMenu(window: V2Window, anchor: RectF) {
        val ui = bookUi ?: return
        val tiled = window.tile != TileZone.NONE
        val view = ui.snapView(window.maximized, tiled,
            onMaximize = { dismissPopup(); if (!window.maximized) toggleMaximize(window) },
            onRestore = {
                dismissPopup()
                when {
                    window.fullscreen -> toggleFullscreen(window)
                    window.maximized -> toggleMaximize(window)
                    tiled -> {
                        window.tile = TileZone.NONE
                        animateFrame(window, window.restoreFrame ?: smartPlacement())
                        window.restoreFrame = null
                        window.view.titleBar.invalidate()
                    }
                }
            },
            onTile = { zone ->
                dismissPopup()
                if (window.fullscreen) toggleFullscreen(window)
                tile(window, zone)
                window.view.titleBar.invalidate()
            })
        val shadow = ui.panelShadowPx
        showBookPopup("snap", view, null, (width - anchor.right.roundToInt() - shadow).coerceAtLeast(0), anchor.bottom.roundToInt() + dp(4) - shadow, null)
    }

    /** The taskbar started or stopped hiding: maximized and tiled windows take the new work area. */
    private fun relayoutBookInsets() {
        windows.forEach { window ->
            when {
                window.fullscreen -> setFrame(window, Rect(outputAt(window.frame.centerX(), window.frame.centerY())), resizeDisplay = true)
                window.maximized -> setFrame(window, workAreaFor(window), resizeDisplay = true)
                window.tile != TileZone.NONE -> setFrame(window, tileRect(window.tile, workAreaFor(window)), resizeDisplay = true)
            }
        }
        invalidateDesktopPanel()
    }
    // endregion

    fun showKRunner() = toggleKickoff()

    override fun openDesktopSettings() = openBookSettings()

    override fun applySettings(next: PlasmaSettings) {
        next.save(service)
        reloadSettings()
    }

    private fun hideTooltip() = Unit
    // endregion

    // region launcher host
    override fun apps(): List<PlasmaApp> = appRepository.apps
    override fun favorites(): List<String> = csv("favorites")
    override fun recent(): List<String> = csv("recent")
    override fun isFavorite(packageName: String) = packageName in favorites()
    override fun pinnedApps(): List<PanelTask> = panelEntries().filter { it.pinned }
    override fun isPinned(packageName: String) = packageName in pinnedList()
    private fun pinnedList() = csv("pinned")
    private fun csv(key: String): List<String> = prefs.getString(key, "").orEmpty().split(',').filter { it.isNotBlank() }

    private fun editCsv(key: String, transform: (MutableList<String>) -> Unit) {
        val list = csv(key).toMutableList()
        transform(list)
        prefs.edit().putString(key, list.joinToString(",")).apply()
    }

    override fun setFavorite(packageName: String, favorite: Boolean) =
        editCsv("favorites") { list -> list.remove(packageName); if (favorite) list += packageName }

    override fun setPinned(packageName: String, pinned: Boolean) {
        editCsv("pinned") { list -> list.remove(packageName); if (pinned) list += packageName }
        invalidateDesktopPanel()
    }

    /** Captures all open windows and their exact geometry/flags before screen sleep/lock. */
    fun captureSessionState(): SavedDesktopState {
        val snapshot = windows.filter { !it.closing && it.packageName.isNotBlank() }.map { w ->
            SavedWindowState(
                packageName = w.packageName,
                frameLeft = w.frame.left,
                frameTop = w.frame.top,
                frameRight = w.frame.right,
                frameBottom = w.frame.bottom,
                restoreLeft = w.restoreFrame?.left,
                restoreTop = w.restoreFrame?.top,
                restoreRight = w.restoreFrame?.right,
                restoreBottom = w.restoreFrame?.bottom,
                maximized = w.maximized,
                fullscreen = w.fullscreen,
                minimized = w.minimized,
                alwaysOnTop = w.alwaysOnTop,
                onAllDesktops = w.onAllDesktops,
                desktop = w.desktop,
                tile = w.tile,
                lastActivated = w.lastActivated,
                active = w.id == activeId,
            )
        }
        return SavedDesktopState(currentDesktop = currentDesktop, windows = snapshot)
    }

    /** Restores windows to their exact pre-sleep positions, snap zones, desktops, and focus. */
    fun restoreSessionState(state: SavedDesktopState) {
        if (!running || autoMode || state.windows.isEmpty()) return
        currentDesktop = state.currentDesktop.coerceIn(0, (desktopCount() - 1).coerceAtLeast(0))
        var activeRestored: V2Window? = null
        state.windows.sortedBy { it.lastActivated }.forEach { saved ->
            if (service.packageManager.getLaunchIntentForPackage(saved.packageName) == null) return@forEach
            val frame = clampFrame(Rect(saved.frameLeft, saved.frameTop, saved.frameRight, saved.frameBottom))
            createWindow(saved.packageName, frame)
            val created = windows.lastOrNull { it.packageName == saved.packageName } ?: return@forEach
            created.maximized = saved.maximized
            created.tile = saved.tile
            created.alwaysOnTop = saved.alwaysOnTop
            created.onAllDesktops = saved.onAllDesktops
            created.desktop = saved.desktop.coerceIn(0, (desktopCount() - 1).coerceAtLeast(0))
            created.lastActivated = saved.lastActivated
            if (saved.restoreLeft != null && saved.restoreTop != null && saved.restoreRight != null && saved.restoreBottom != null) {
                created.restoreFrame = Rect(saved.restoreLeft, saved.restoreTop, saved.restoreRight, saved.restoreBottom)
            }
            if (saved.fullscreen) {
                created.fullscreen = true
                created.view.titleBar.visibility = View.GONE
            }
            setFrame(created, frame, resizeDisplay = true)
            if (saved.minimized || !isShown(created)) {
                created.minimized = saved.minimized
                created.view.visibility = View.INVISIBLE
                suspendHiddenDisplay(created)
            }
            created.view.titleBar.invalidate()
            if (saved.active && !saved.minimized) activeRestored = created
        }
        applyWindowZOrder()
        activeRestored?.let(::activate)
        updatePanelFloat()
        invalidateDesktopPanel()
    }

    override fun launch(packageName: String) = launch(packageName, newInstance = false)

    fun launch(packageName: String, newInstance: Boolean) {
        if (autoMode) autoUi?.hidePage()
        dismissPopup()
        editCsv("recent") { list -> list.remove(packageName); list.add(0, packageName); while (list.size > 12) list.removeAt(list.lastIndex) }
        if (!newInstance) {
            windows.filter { it.packageName == packageName && !it.closing }.maxByOrNull { it.lastActivated }?.let {
                activate(it)
                return
            }
        }
        if (service.packageManager.getLaunchIntentForPackage(packageName) == null) return
        createWindow(packageName, smartPlacement())
    }

    /** Opens a settings screen (or any intent) in a new composited window. */
    private fun launchIntentInWindow(intent: Intent) {
        val component = intent.resolveActivity(service.packageManager) ?: return
        createWindow(component.packageName, smartPlacement(), intent = intent)
        if (autoMode) autoUi?.hidePage()
    }

    override fun openAppInfo(packageName: String) {
        dismissPopup()
        launchIntentInWindow(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun copyToClipboard(text: String) {
        runCatching { service.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dextop", text)) }
        bookUi?.showClipboardToast(text)
    }

    override fun leave(action: LeaveAction) {
        dismissPopup()
        when (action) {
            LeaveAction.SHOW_DIALOG -> showLeaveScreen()
            LeaveAction.SLEEP, LeaveAction.LOCK -> host.privilegedExecute("input", "keyevent", "KEYCODE_SLEEP")
            LeaveAction.RESTART -> host.restartShell()
            LeaveAction.SHUTDOWN -> host.stopSession()
            LeaveAction.LOGOUT -> host.switchToSystemWindowManager()
        }
    }

    private fun showLeaveScreen() {
        val output = primaryOutput()
        openBookPanel("power", RectF(output.right - dp(48).toFloat(), output.top.toFloat(), output.right.toFloat(), output.top + dp(48).toFloat()))
    }
    // endregion

    // region switcher & keyboard
    private fun switcherCandidates() = windows.filter { !it.closing && (it.onAllDesktops || it.desktop == currentDesktop) }
        .sortedByDescending { it.lastActivated }

    private fun showSwitcher(reverse: Boolean) {
        // Always pull focus onto the Plasma desktop display when opening Alt+Tab from any app display.
        dismissPopupImmediately()
        pauseGameCaptureForMenu()
        focusedInputDisplayId = -1
        updateShellFocus()
        if (!wmExecutor.isShutdown) runCatching { wmExecutor.execute { runCatching { bridge.focusDisplay(displayId) } } }

        val candidates = switcherCandidates()
        if (candidates.isEmpty()) return
        switcherRequested = true
        candidates.forEach { it.syncModel(it.id == activeId) }
        val thumbnails = candidates.associate { window ->
            window.id to captureWindowThumbnail(window)
        }
        val view: TaskSwitcher = bookUi?.switcher(
            candidates.map { it.model },
            candidates.map { thumbnails[it.id] },
            onCommit = { chosen ->
                switcherRequested = false
                switcher?.let { root.removeView(it.view) }
                switcher = null
                windowFor(chosen)?.let(::activate)
            },
        ) ?: return
        if (reverse) view.index = candidates.lastIndex
        else if (activeId == -1 || candidates.firstOrNull()?.minimized == true) view.index = 0
        switcher = view
        val (w, h) = view.desiredSize((width * .9f).roundToInt())
        root.addView(view.view, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        view.view.bringToFront()
        view.view.alpha = 0f
        view.view.scaleX = .96f
        view.view.scaleY = .96f
        view.view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(settings.duration(PlasmaTheme.SHORT_MS))
            .setInterpolator(BOOK_DECELERATE).start()
    }

    private fun commitSwitcher() {
        switcherRequested = false
        val view = switcher ?: run {
            val candidates = switcherCandidates()
            val pick = if (activeId == -1 || candidates.firstOrNull()?.minimized == true) {
                candidates.firstOrNull()
            } else {
                candidates.getOrNull(1) ?: candidates.firstOrNull()
            }
            pick?.let(::activate)
            return
        }
        switcher = null
        root.removeView(view.view)
        view.selectedWindow()?.let(::windowFor)?.let(::activate)
    }

    private fun triggerHotCorner() {
        val now = SystemClock.uptimeMillis()
        if (autoMode || !settings.hotCorner || now - lastHotCornerAt < 900L || moving != null) return
        lastHotCornerAt = now
        toggleOverview()
    }

    /** Typing goes to Dextop's own text fields when one is open. */
    private fun shellTextInputActive(): Boolean =
        (overviewActive && overviewSearch != null) || popupKind == "settings"

    /**
     * Keys Plasma sent on to an application display. The accessibility key filter sees injected
     * keys again; taking those as new typing re-injected them forever and nothing reached the
     * app. Recognised here, they go on to their display.
     */
    private val injectedKeysLock = Any()
    private val injectedKeys = object : LinkedHashMap<Long, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Boolean>?): Boolean = size > 512
    }

    private var heldKeyTemplate: KeyEvent? = null
    private var heldKeyDisplayId: Int = -1

    private val keyRepeater = HardwareKeyRepeater(
        initialDelayMs = android.view.ViewConfiguration.getKeyRepeatTimeout().toLong().coerceAtLeast(150L),
        repeatIntervalMs = android.view.ViewConfiguration.getKeyRepeatDelay().toLong().coerceAtLeast(25L),
        schedule = { delayMs, action -> handler.postDelayed(action, delayMs) },
        cancelScheduled = { action -> handler.removeCallbacks(action) },
        onRepeat = { _, nextRepeatCount -> dispatchHeldKeyRepeat(nextRepeatCount) },
    )

    private fun cancelHeldKeyRepeat() {
        keyRepeater.cancel()
        heldKeyTemplate = null
        heldKeyDisplayId = -1
    }

    private fun dispatchHeldKeyRepeat(nextRepeatCount: Int) {
        if (!running) { cancelHeldKeyRepeat(); return }
        val template = heldKeyTemplate ?: run { cancelHeldKeyRepeat(); return }
        val repeated = KeyEvent.changeTimeRepeat(template, SystemClock.uptimeMillis(), nextRepeatCount, template.flags)
        val target = heldKeyDisplayId
        val activeDisplay = windows.firstOrNull { it.id == activeId && !it.minimized }?.displayId ?: -1
        if (target >= 0 && target == activeDisplay) injectKey(repeated, target)
        else cancelHeldKeyRepeat()
    }

    private fun keySignature(event: KeyEvent): Long =
        (event.eventTime shl 24) xor (event.repeatCount.toLong() shl 16) xor (event.downTime shl 8) xor (event.keyCode.toLong() shl 2) xor event.action.toLong()

    private fun injectKey(event: KeyEvent, target: Int) {
        val resolvedSource = if (event.source == 0) InputDevice.SOURCE_KEYBOARD else event.source
        val copy = KeyEvent(
            event.downTime,
            event.eventTime,
            event.action,
            event.keyCode,
            event.repeatCount,
            event.metaState,
            event.deviceId,
            event.scanCode,
            event.flags,
            resolvedSource,
        )
        synchronized(injectedKeysLock) { injectedKeys[keySignature(copy)] = true }
        injectAsync(copy, target, ensureFocus = focusedInputDisplayId != target)
    }

    override fun handleKey(event: KeyEvent): Boolean {
        if (!running) return false
        val isOwnInjected = synchronized(injectedKeysLock) { injectedKeys.remove(keySignature(event)) != null }
        if (isOwnInjected) return false
        if (event.action == KeyEvent.ACTION_UP) {
            keyRepeater.onKeyUp(event.keyCode)
            if (heldKeyTemplate?.keyCode == event.keyCode) {
                heldKeyTemplate = null
                heldKeyDisplayId = -1
                    }
        }
        if (PlasmaVolumeKeys.handle(service, event)) {
            if (event.action == KeyEvent.ACTION_DOWN) onVolumeChanged()
            return true
        }
        if (gameControlWindowId >= 0) {
            val gameWin = windows.firstOrNull { it.id == gameControlWindowId && isShown(it) }
            if (gameWin != null && gameWin.displayId >= 0) {
                val overlay = gameOverlayView
                if (overlay != null && overlay.editMode) {
                    if (overlay.dispatchKeyEvent(event)) return true
                }
                val down = event.action == KeyEvent.ACTION_DOWN
                if (down && event.isCtrlPressed && event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_G) {
                    detachGameControls()
                    return true
                }
                gameCapture?.updateDisplaySize(gameWin.displayWidth, gameWin.displayHeight)
                if (gameCapture?.handleKey(event.keyCode, event.action, event.repeatCount) == true) return true
            } else {
                detachGameControls()
            }
        }
        if (capturedInputWindowId >= 0) {
            val captured = windows.firstOrNull { it.id == capturedInputWindowId && isShown(it) }
            if (captured != null && captured.displayId >= 0) {
                val down = event.action == KeyEvent.ACTION_DOWN
                if (down && event.isCtrlPressed && event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_G) {
                    releaseDirectInputCapture()
                    return true
                }
                if (runCatching { getEventDisplay.invoke(event) as Int }.getOrNull() == captured.displayId) return false
                injectKey(event, captured.displayId)
                return true
            } else {
                releaseDirectInputCapture()
            }
        }
        if (autoMode) {
            if (event.keyCode == KeyEvent.KEYCODE_META_LEFT || event.keyCode == KeyEvent.KEYCODE_META_RIGHT) {
                if (event.action == KeyEvent.ACTION_UP) showHome()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.action == KeyEvent.ACTION_DOWN && popup != null) {
                dismissPopup()
                return true
            }
            if (popup != null) return false
            if (autoUi?.pageDiagnostic != "none") return false
            val target = windows.firstOrNull { it.id == activeId && isShown(it) }?.displayId ?: return false
            if (target < 0) return false
            injectKey(event, target)
            return true
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        val code = event.keyCode
        if (!down && swallowedKeys.remove(code)) return true
        when (code) {
            KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> {
                if (down) {
                    pauseGameCaptureForMenu()
                    if (event.repeatCount == 0) { metaDown = true; metaCombo = false }
                } else {
                    val open = metaDown && !metaCombo
                    metaDown = false
                    if (switcher != null || switcherRequested) commitSwitcher() else if (open) toggleKickoff()
                }
                return true
            }
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> {
                altDown = down
                if (!down && (switcher != null || switcherRequested)) commitSwitcher()
            }
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> ctrlDown = down
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> shiftDown = down
        }
        if (down) {
            val meta = metaDown || event.isMetaPressed
            val alt = altDown || event.isAltPressed
            val ctrl = ctrlDown || event.isCtrlPressed
            val shift = shiftDown || event.isShiftPressed
            if (meta) metaCombo = true
            val active = windows.firstOrNull { it.id == activeId }
            // Every key combination goes to the active window, Linux or Android,
            // exactly as typed. Plasma only reacts to the Meta (Dextop) key.
            val handled = when {
                meta && !alt && code == KeyEvent.KEYCODE_TAB -> {
                    val count = desktopCount().coerceAtLeast(1)
                    if (count > 1) {
                        val next = (currentDesktop + if (shift) count - 1 else 1) % count
                        switchDesktop(next)
                    } else {
                        toggleOverview()
                    }
                    true
                }
                alt && !meta && code == KeyEvent.KEYCODE_TAB -> {
                    val view = switcher
                    if (view == null) {
                        if (!switcherRequested) showSwitcher(shift)
                    } else {
                        val count = switcherCandidates().size.coerceAtLeast(1)
                        view.index = (view.index + if (shift) count - 1 else 1) % count
                    }
                    true
                }
                switcher != null && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) -> {
                    commitSwitcher()
                    true
                }
                code == KeyEvent.KEYCODE_F11 && !alt && !ctrl && !meta -> { active?.let(::toggleFullscreen); true }
                ctrl && shift && code == KeyEvent.KEYCODE_G -> { active?.let(::toggleGamingMode); true }
                alt && code == KeyEvent.KEYCODE_F4 -> {
                    if (bookUi?.closeActiveBookWindow() != true) active?.let(::close)
                    true
                }
                code == KeyEvent.KEYCODE_ESCAPE && bookUi?.isScreenshotSnipActive() == true -> {
                    bookUi?.dismissScreenshotSnip()
                    true
                }
                code == KeyEvent.KEYCODE_SYSRQ || (meta && shift && code == KeyEvent.KEYCODE_S) -> {
                    systemExecutor.execute {
                        val bmp = runCatching { systemControls.captureDisplayBitmap(displayId) }.getOrNull()
                        if (bmp != null) {
                            handler.post {
                                bookUi?.startScreenshotSnip(bmp) { crop ->
                                    systemExecutor.execute {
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
                    true
                }
                meta && code == KeyEvent.KEYCODE_SPACE -> { showKRunner(); true }
                meta && (code == KeyEvent.KEYCODE_W || code == KeyEvent.KEYCODE_G) -> { toggleOverview(); true }
                meta && (code == KeyEvent.KEYCODE_D || code == KeyEvent.KEYCODE_M) -> { togglePeek(); true }
                meta && code == KeyEvent.KEYCODE_L -> {
                    systemExecutor.execute { runCatching { systemControls.lockScreen() } }
                    true
                }
                meta && code == KeyEvent.KEYCODE_I -> { openBookSettings(null); true }
                meta && code == KeyEvent.KEYCODE_A -> { openBookPanel("quick", RectF()); true }
                meta && code == KeyEvent.KEYCODE_E -> {
                    val filesPkg = listOf(
                        "com.google.android.apps.nbu.files",
                        "com.sec.android.app.myfiles",
                        "com.android.documentsui",
                    ).firstOrNull { runCatching { service.packageManager.getLaunchIntentForPackage(it) != null }.getOrDefault(false) }
                    if (filesPkg != null) launch(filesPkg)
                    true
                }
                meta && code == KeyEvent.KEYCODE_PAGE_UP -> { active?.let(::toggleMaximize); true }
                meta && code == KeyEvent.KEYCODE_PAGE_DOWN -> { active?.let(::minimize); true }
                meta && ctrl && code == KeyEvent.KEYCODE_DPAD_LEFT -> { onDesktopScroll(-1); true }
                meta && ctrl && code == KeyEvent.KEYCODE_DPAD_RIGHT -> { onDesktopScroll(1); true }
                meta && code == KeyEvent.KEYCODE_DPAD_LEFT -> { active?.let { tile(it, TileZone.LEFT) }; true }
                meta && code == KeyEvent.KEYCODE_DPAD_RIGHT -> { active?.let { tile(it, TileZone.RIGHT) }; true }
                meta && code == KeyEvent.KEYCODE_DPAD_UP -> {
                    active?.let { if (!it.maximized) toggleMaximize(it) }
                    true
                }
                meta && code == KeyEvent.KEYCODE_DPAD_DOWN -> {
                    active?.let {
                        when {
                            it.fullscreen -> toggleFullscreen(it)
                            it.maximized || it.tile != TileZone.NONE -> toggleMaximize(it)
                            else -> minimize(it)
                        }
                    }
                    true
                }
                meta && code in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    panelEntries().getOrNull(code - KeyEvent.KEYCODE_1)?.let { onTaskClicked(it, bookUi?.iconRect(it.packageName) ?: RectF()) }
                    true
                }
                code == KeyEvent.KEYCODE_ESCAPE && overviewActive -> { exitOverview(null); true }
                code == KeyEvent.KEYCODE_ESCAPE && switcher != null -> { switcher?.let { root.removeView(it.view) }; switcher = null; switcherRequested = false; true }
                code == KeyEvent.KEYCODE_ESCAPE && popup != null && !shellTextInputActive() -> { dismissPopup(); true }
                else -> false
            }
            if (handled) {
                swallowedKeys += code
                return true
            }
        }
        if (shellTextInputActive() || popup != null) {
            val ui = bookUi
            if (ui != null && ui.launcherOpen && popupKind == "kickoff") {
                if (down) {
                    when (code) {
                        KeyEvent.KEYCODE_ESCAPE -> { dismissPopup(); return true }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { ui.submitLauncherQuery(); return true }
                        KeyEvent.KEYCODE_DEL -> { ui.backspaceLauncherText(); return true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { ui.moveLauncherSelection(1, 0); return true }
                        KeyEvent.KEYCODE_DPAD_UP -> { ui.moveLauncherSelection(-1, 0); return true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> { ui.moveLauncherSelection(0, -1); return true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { ui.moveLauncherSelection(0, 1); return true }
                        else -> {
                            val ch = event.unicodeChar
                            if (ch >= 32 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                                ui.appendLauncherText(String(Character.toChars(ch)))
                                return true
                            }
                        }
                    }
                }
                return false
            }
            // Kickoff/KRunner may not hold focus yet; type into their field.
            val field = overviewSearch
            if (field != null && down && !field.isFocused && event.unicodeChar > 0 && !event.isCtrlPressed && !event.isMetaPressed) {
                field.requestFocus()
                field.append(String(Character.toChars(event.unicodeChar)))
                return true
            }
            return false
        }
        // Everything else belongs to the active application window.
        val target = windows.firstOrNull { it.id == activeId && !it.minimized }?.displayId ?: return false
        if (target < 0) return false
        // Keys already addressed to the active application must reach its IME/input
        // unchanged; reinjecting them duplicates input and can move display focus.
        if (runCatching { getEventDisplay.invoke(event) as Int }.getOrNull() == target) return false
        injectKey(event, target)
        if (down) {
            if (event.repeatCount > 0) {
                // Hardware keyboard is generating its own repeats; disable software repeater to prevent double keys.
                cancelHeldKeyRepeat()
            } else {
                heldKeyTemplate = KeyEvent(event)
                heldKeyDisplayId = target
                keyRepeater.onKeyDown(event.keyCode, event.repeatCount)
            }
        }
        return true
    }
    // endregion

    private val wallpaperChangedObserver: () -> Unit = {
        handler.post {
            if (running && !autoMode) {
                wallpaper.refresh()
            }
        }
    }

    /** Plasma wallpaper; also the desktop click/right-click target. */
    private inner class WallpaperView(context: Context) : View(context) {
        /** Cached snapshot matched to the view's current display size. */
        private var currentSnapshot: PlasmaWallpaperProvider.WallpaperSnapshot? = null
        private var requestedW = 0
        private var requestedH = 0
        private val detector = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { dismissPopup(); return true }
            override fun onLongPress(e: MotionEvent) = showDesktopMenu(e.rawX, e.rawY)
        })

        private var systemLoading = false

        fun refresh() {
            currentSnapshot = null
            requestedW = 0
            requestedH = 0
            systemLoading = false
            invalidate()
        }

        private fun picture(w: Int, h: Int): Bitmap? {
            val snap = currentSnapshot
            if (snap != null && !snap.bitmap.isRecycled && snap.width == w && snap.height == h) {
                return snap.bitmap
            }
            val cached = PlasmaWallpaperProvider.peekCached(w, h)
            if (cached != null) {
                currentSnapshot = cached
                return cached.bitmap
            }
            if (!systemLoading || requestedW != w || requestedH != h) {
                loadSystemWallpaper(w, h)
            }
            return snap?.takeIf { !it.bitmap.isRecycled }?.bitmap
        }

        private fun loadSystemWallpaper(w: Int, h: Int) {
            systemLoading = true
            requestedW = w
            requestedH = h
            PlasmaWallpaperProvider.loadAsync(
                context = service,
                targetWidth = w,
                targetHeight = h,
                privilegedService = host::privilegedService,
            ) { loaded ->
                this@CompositedWindowShell.handler.post {
                    if (!running) return@post
                    systemLoading = false
                    currentSnapshot = loaded
                    invalidate()
                }
            }
        }

        private val singleOutput = Rect()
        private var slideDirection = 0
        private var slideProgress = 0f
        private var slideAnimator: android.animation.ValueAnimator? = null
        private val seamPaint = android.graphics.Paint().apply { color = 0x55000000 }
        private var dragActive = false
        private var dragDown = false
        private var touchSwipeActive = false
        private var dragStartX = 0f
        private var dragStartY = 0f
        private var dragCurX = 0f
        private var dragCurY = 0f
        private val dragRect = android.graphics.RectF()
        private val dragFillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
        private val dragStrokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        private val dragSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(6f)

        /** Windows-style horizontal wallpaper slide when switching virtual desktops. */
        fun slideTransition(direction: Int, durationMs: Long, onEnd: () -> Unit = {}) {
            slideAnimator?.cancel()
            if (direction == 0 || durationMs <= 0L) {
                slideDirection = 0
                slideProgress = 0f
                invalidate()
                onEnd()
                return
            }
            slideDirection = direction
            slideProgress = 0f
            slideAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = PlasmaTheme.inOutCubic
                addUpdateListener { anim ->
                    slideProgress = anim.animatedValue as Float
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (slideAnimator === animation) {
                            slideAnimator = null
                            slideDirection = 0
                            slideProgress = 0f
                            invalidate()
                            onEnd()
                        }
                    }
                })
                start()
            }
        }

        private fun drawOutputWallpaper(canvas: Canvas, output: Rect) {
            val w = output.width().coerceAtLeast(1)
            val h = output.height().coerceAtLeast(1)
            val bmp = picture(w, h) ?: return
            if (slideDirection == 0 || slideProgress <= 0f || slideProgress >= 1f) {
                canvas.drawBitmap(bmp, output.left.toFloat(), output.top.toFloat(), null)
                return
            }
            val shift = -slideDirection * w * slideProgress
            canvas.save()
            canvas.clipRect(output)
            canvas.drawBitmap(bmp, output.left + shift, output.top.toFloat(), null)
            canvas.drawBitmap(bmp, output.left + shift + slideDirection * w, output.top.toFloat(), null)
            val seamX = if (slideDirection > 0) output.left + shift + w else output.left + shift
            val seamHalf = 3f * resources.displayMetrics.density
            canvas.drawRect(seamX - seamHalf, output.top.toFloat(), seamX + seamHalf, output.bottom.toFloat(), seamPaint)
            canvas.restore()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(if (settings.wallpaper == "system") 0xFF101418.toInt() else 0xFF000000.toInt())
            if (outputs.isEmpty()) {
                singleOutput.set(0, 0, width, height)
                drawOutputWallpaper(canvas, singleOutput)
            } else {
                outputs.forEach { output -> drawOutputWallpaper(canvas, output) }
            }
            if (dragActive) {
                val accent = palette.accent
                val rgb = accent and 0x00FFFFFF
                dragFillPaint.color = (0x33 shl 24) or rgb
                dragStrokePaint.color = (0xDD shl 24) or rgb
                dragStrokePaint.strokeWidth = 1.5f * resources.displayMetrics.density
                dragRect.set(
                    minOf(dragStartX, dragCurX),
                    minOf(dragStartY, dragCurY),
                    maxOf(dragStartX, dragCurX),
                    maxOf(dragStartY, dragCurY),
                )
                val radius = 4f * resources.displayMetrics.density
                canvas.drawRoundRect(dragRect, radius, radius, dragFillPaint)
                canvas.drawRoundRect(dragRect, radius, radius, dragStrokePaint)
            }
        }

        /** A right-click gesture: its release must not reach the tap detector (which closed the menu). */
        private var secondaryGesture = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                secondaryGesture = true
                dragActive = false
                dragDown = false
                invalidate()
                showDesktopMenu(event.rawX, event.rawY)
                return true
            }
            if (secondaryGesture) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) secondaryGesture = false
                return true
            }
            val isTouch = event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDown = true
                    dragActive = false
                    touchSwipeActive = false
                    dragStartX = event.x
                    dragStartY = event.y
                    dragCurX = event.x
                    dragCurY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragDown) {
                        dragCurX = event.x
                        dragCurY = event.y
                        val dx = dragCurX - dragStartX
                        val dy = dragCurY - dragStartY
                        if (isTouch) {
                            // Touch on desktop: swipe horizontally to switch virtual desktops instead of mouse marquee.
                            if (!touchSwipeActive && kotlin.math.abs(dx) > dragSlopPx && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f) {
                                touchSwipeActive = true
                                dismissPopup()
                                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                                detector.onTouchEvent(cancel)
                                cancel.recycle()
                            }
                            if (touchSwipeActive) return true
                        } else {
                            if (!dragActive && (kotlin.math.abs(dx) > dragSlopPx || kotlin.math.abs(dy) > dragSlopPx)) {
                                dragActive = true
                                dismissPopup()
                                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                                detector.onTouchEvent(cancel)
                                cancel.recycle()
                            }
                            if (dragActive) {
                                invalidate()
                                return true
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (touchSwipeActive) {
                        val dx = event.x - dragStartX
                        val threshold = 64f * resources.displayMetrics.density
                        touchSwipeActive = false
                        dragDown = false
                        if (event.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(dx) >= threshold) {
                            onDesktopScroll(if (dx < 0f) 1 else -1)
                        }
                        return true
                    }
                    if (dragActive) {
                        dragActive = false
                        dragDown = false
                        invalidate()
                        return true
                    }
                    dragDown = false
                }
            }
            return detector.onTouchEvent(event)
        }
    }

    private fun showDesktopMenu(rawX: Float, rawY: Float) {
        if (book) {
            val icons = BookStore.flag(service, BookStore.DESKTOP_ICONS, true)
            showMenu(listOfNotNull(
                MenuItem(tr("uiAddWidgets"), Glyph.PLUS) { openWidgetGallery() },
                MenuItem(tr("uiWallpaperStyle"), Glyph.WALLPAPER) { openBookSettings("style") },
                MenuItem(if (icons) tr("uiHideDesktopIcons") else tr("uiShowDesktopIcons87d001c7"),
                    Glyph.DESKTOP) { BookStore.setFlag(service, BookStore.DESKTOP_ICONS, !icons) },
                MenuItem(tr("uiOverview"), Glyph.OVERVIEW, separatorBefore = true) { toggleOverview() },
                MenuItem(tr("uiDextopBookSettings"), Glyph.SETTINGS) { openBookSettings(null) },
            ), rawX, rawY)
            return
        }
        showMenu(listOf(
            MenuItem(t("nativePlasmaDesktop"), header = true),
            MenuItem(t("nativePlasmaOverview"), Glyph.OVERVIEW) { toggleOverview() },
            MenuItem(t("nativePlasmaRunCommand"), Glyph.SEARCH) { showKRunner() },
            MenuItem(if (peeking) t("nativePlasmaStopPeeking") else t("nativePlasmaPeekAtDesktop"), Glyph.SHOW_DESKTOP) { togglePeek() },
            MenuItem(t("nativePlasmaConfigureDesktop"), Glyph.WALLPAPER, separatorBefore = true) { openDesktopSettings() },
            MenuItem(t("nativePlasmaLeave"), Glyph.LOGOUT, separatorBefore = true) { leave(LeaveAction.SHOW_DIALOG) },
        ), rawX, rawY)
    }

    /** KWin quick-tile outline shown while dragging a window to a screen edge. */
    private class SnapPreviewView(context: Context, private val paletteProvider: () -> PlasmaPalette) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var target: RectF? = null
        private val current = RectF()
        private var animator: ValueAnimator? = null
        private var alphaValue = 0f
        private val density = resources.displayMetrics.density

        fun show(next: RectF?) {
            if (next == target || (next != null && target != null && next == target)) return
            val from = RectF(current)
            val fromAlpha = alphaValue
            target = next
            animator?.cancel()
            if (next != null && fromAlpha == 0f) from.set(next.centerX(), next.centerY(), next.centerX(), next.centerY())
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200L
                interpolator = PlasmaTheme.outCubic
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val to = next ?: from
                    current.set(from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
                        from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t)
                    alphaValue = fromAlpha + ((if (next == null) 0f else 1f) - fromAlpha) * t
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (alphaValue <= 0f) return
            val palette = paletteProvider()
            paint.style = Paint.Style.FILL
            paint.color = PlasmaTheme.withAlpha(palette.accent, (0x40 * alphaValue).toInt())
            canvas.drawRoundRect(current, 8 * density, 8 * density, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * density
            paint.color = PlasmaTheme.withAlpha(palette.accent, (0xDD * alphaValue).toInt())
            canvas.drawRoundRect(current, 8 * density, 8 * density, paint)
        }
    }
}
