@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package moe.n4tsu.dextop.plasma

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.SharedPreferences
import android.content.ClipDescription
import android.content.ClipboardManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.platform.LocalView
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What Book's chrome asks of the compositor beyond the panel and launcher hosts. */
internal interface BookChrome {
    /** Opens (or, when it is open, closes) one of Book's panels next to [anchor]. */
    fun openBookPanel(kind: String, anchor: RectF)
    /** The first screen, which has the bars, the taskbar and the desktop. */
    fun primaryArea(): Rect
    /** A shown window reaches into the taskbar's strip (an auto-hiding taskbar then hides). */
    fun dockCovered(): Boolean
    fun notifications(): List<DextopNotification>
    /** Book's own windows (Settings, Widgets) take the keyboard while one is open. */
    fun setBookFocus(wanted: Boolean)
    /** Lets Dextop bind app widgets (through the privileged shell). */
    fun grantWidgetBinding()
    /** Grants notification-listener access through the privileged shell. */
    fun grantNotificationAccess()
    fun log(message: String)
}

/** The Alt+Tab switcher, Plasma's or Book's. */
internal interface TaskSwitcher {
    var index: Int
    fun selectedWindow(): ManagedWindow?
    fun desiredSize(maxWidth: Int): Pair<Int, Int>
    val view: View
}

/** Something being dragged onto the desktop or the taskbar. */
internal sealed class BookDragItem {
    data class App(val app: PlasmaApp) : BookDragItem()
    data class Shortcut(val app: PlasmaApp, val from: GridSpot) : BookDragItem()
    data class Widget(val appWidgetId: Int, val from: GridSpot, val snapshot: ImageBitmap?) : BookDragItem()
    data class NewWidget(val info: AppWidgetProviderInfo, val preview: Drawable?) : BookDragItem()
}

/** Gives a composable Book's drag gesture for one item (the widget picker's previews). */
internal fun interface BookDragSource {
    fun modifier(item: BookDragItem, onTap: () -> Unit): Modifier
}

/** One of Book's own windows: Settings or the widget picker. */
private class BookWindow(val kind: String, frame: Rect) {
    var frame by mutableStateOf(frame)
    var maximized by mutableStateOf(false)
    var minimized by mutableStateOf(false)
    /** Its dock icon on screen: where it goes when minimized and comes back from. */
    var dockIcon: RectF? = null
}

private data class DragState(
    val item: BookDragItem,
    /** Pointer on screen. */
    val x: Float,
    val y: Float,
    /** Pointer position within the dragged thing (its top left is pointer minus this). */
    val grab: Offset,
)

/**
 * The Compose half of Dextop Book: the status bar, the taskbar, the desktop grid with shortcuts
 * and Android widgets, Book's own windows, and every menu and indicator. The shell calls
 * [refresh] whenever tasks or status change.
 */
internal class BookUi(
    private val context: Context,
    private val panel: PanelHost,
    private val launcher: LauncherHost,
    private val host: BookHost,
    private val chrome: BookChrome,
    displayId: Int,
) {
    private val owner = BookOwner()
    private val density = context.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private var tasks by mutableStateOf(emptyList<PanelTask>())
    private var tray by mutableStateOf(panel.tray())
    /** Bumped on every refresh: the desktop re-reads the app list (Linux apps arrive late). */
    private var appsTick by mutableIntStateOf(0)
    private var notifications by mutableStateOf(emptyList<DextopNotification>())
    private var shown by mutableStateOf(true)
    private var scheme by mutableStateOf(BookTheme.scheme(context, panel.palette.dark))
    var launcherOpen by mutableStateOf(false)
    var launcherQuery by mutableStateOf("")
    /** The panel open now (quick, notifications, clock, media), to light its status-bar button. */
    var openPanel by mutableStateOf<String?>(null)
    private var dnd by mutableStateOf(false)
    private var alwaysShowTaskbar by mutableStateOf(BookStore.flag(context, BookStore.ALWAYS_SHOW_TASKBAR, true))
    private var desktopIcons by mutableStateOf(BookStore.flag(context, BookStore.DESKTOP_ICONS, true))
    private var liveActivity by mutableStateOf(BookStore.flag(context, BookStore.LIVE_ACTIVITY, true))
    private var notificationIcons by mutableStateOf(BookStore.flag(context, BookStore.NOTIFICATION_ICONS, true))
    private var taskbarAlignment by mutableStateOf(BookStore.string(context, BookStore.TASKBAR_ALIGNMENT, "center"))
    private var trayInTaskbar by mutableStateOf(BookStore.flag(context, BookStore.TRAY_IN_TASKBAR, false))
    private var showTopBar by mutableStateOf(BookStore.flag(context, BookStore.SHOW_TOP_BAR, true))
    private var taskbarShowPinned by mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_PINNED, true))
    private var taskbarShowLabels by mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_LABELS, false))
    private var taskbarShowDesktopBtn by mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_DESKTOP_BTN, true))
    private var taskbarCompact by mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_COMPACT, false))
    private var dockFloating by mutableStateOf(BookStore.flag(context, BookStore.DOCK_FLOATING, false))
    private var dockAutoExpand by mutableStateOf(BookStore.flag(context, BookStore.DOCK_AUTO_EXPAND, true))
    private var dockExpandedState by mutableStateOf(false)
    private var dockOpacity by mutableIntStateOf(BookStore.intVal(context, BookStore.DOCK_OPACITY, 100))
    private var clockShowDate by mutableStateOf(BookStore.flag(context, BookStore.CLOCK_SHOW_DATE, true))
    private var clockShowSeconds by mutableStateOf(BookStore.flag(context, BookStore.CLOCK_SHOW_SECONDS, false))
    private var wallpaperDim by mutableIntStateOf(BookStore.intVal(context, BookStore.WALLPAPER_DIM, 0))
    private var desktopIconSize by mutableStateOf(BookStore.string(context, BookStore.DESKTOP_ICON_SIZE, "medium"))
    private var expressiveMotion by mutableStateOf(PlasmaSettings.load(context).performanceMode.expressiveMotion)
    private var shortcuts by mutableStateOf(BookStore.shortcuts(context))
    private var widgets by mutableStateOf(BookStore.widgets(context))
    private var dockRevealed by mutableStateOf(false)
    private var dockCovered by mutableStateOf(false)
    private var area by mutableStateOf(Rect(0, 0, 1, 1))
    private var drag by mutableStateOf<DragState?>(null)
    private var resizing by mutableStateOf<Int?>(null)
    /** The cells a widget being resized covers now (saved when a handle is released). */
    private var resizeSpot by mutableStateOf<GridSpot?>(null)
    /** Where a dropped item lands from (its top left on screen), to animate into its cell. */
    private val landing = HashMap<Any, IntOffset>()
    private val iconRects = HashMap<String, RectF>()
    private var launcherRect: RectF? = null
    private var dockRect = RectF()
    private var launcherBounds = RectF()
    private var launcherHeightDp by mutableIntStateOf(640)
    private val bookWindows = mutableStateListOf<BookWindow>()
    private var tooltip by mutableStateOf<Pair<String, RectF>?>(null)
    private var hoverPreview by mutableStateOf<Triple<PanelTask, RectF, List<Pair<ManagedWindow, Bitmap?>>>?>(null)
    private var hoverPreviewOverCard = false
    private var hoverPreviewTargetPkg: String? = null
    private var volume by mutableStateOf<Pair<Float, Boolean>?>(null)
    val panels = BookPanels(context, host)
    val appWidgets = BookAppWidgets(context, displayId, chrome::log)
    private val picker = BookWidgetPicker(appWidgets, add = { addWidget(it, null) }, drag = { item, onTap ->
        Modifier.bookDrag(item = { item }, onTap = onTap, onMenu = null, holdFirst = false, initialPass = false,
            grab = { local -> Offset(local.x, local.y) })
    })

    val topInset: Int get() = 0
    /** The taskbar's height, kept free for windows unless it hides on its own. */
    val bottomInset: Int get() = if (alwaysShowTaskbar) (((if (taskbarCompact) DOCK_COMPACT else DOCK).value + if (dockFloating) 10f else 0f) * density).roundToInt() else 0
    /** Height of the standalone dock overlay window in Book Native (Freeform) mode. */
    val nativeDockHeightPx: Int get() = (((if (taskbarCompact) DOCK_COMPACT else DOCK).value + if (dockFloating) 16f else 4f) * density).roundToInt()
    private val dockHeight: Int get() = (DOCK.value * density).toInt()

    private var statusBar: View? = null
    private var dockHolder: FrameLayout? = null
    private var desktop: View? = null
    private var windowLayer: View? = null
    private var revealStrip: View? = null
    private var overlay: ComposeView? = null
    private var root: FrameLayout? = null

    private val storeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> handler.post { reloadStore() } }

    fun install(root: FrameLayout, desktopIndex: Int, windowsLayerView: View) {
        this.root = root
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                place(chrome.primaryArea())
            }
        }
        BookContext.app = context.applicationContext
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        root.setViewTreeViewModelStoreOwner(owner)
        chrome.grantWidgetBinding()
        chrome.grantNotificationAccess()
        appWidgets.start()
        // Shortcuts and widgets sit on the wallpaper, under the windows.
        desktop = compose { Desktop() }.also { root.addView(it, desktopIndex, FrameLayout.LayoutParams(-1, -1)) }
        // Book's own windows sit just above the application windows.
        windowLayer = compose { BookWindows() }.also {
            root.addView(it, root.indexOfChild(windowsLayerView) + 1, FrameLayout.LayoutParams(-1, -1))
        }
        // The taskbar spans its screen; the holder is that screen's width.
        dockHolder = FrameLayout(context).also { holder ->
            holder.clipChildren = false
            holder.addView(compose { Dock() }, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
            root.addView(holder, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM or android.view.Gravity.START))
        }
        // A hidden taskbar comes back when the pointer touches the bottom edge.
        revealStrip = View(context).apply {
            setOnHoverListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) revealDock()
                false
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) revealDock()
                false
            }
        }.also { root.addView(it, FrameLayout.LayoutParams(-1, (12 * density).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.START)) }
        BookStore.listen(context, storeListener)
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            lastClipboardTimestamp = cm?.primaryClipDescription?.timestamp ?: 0L
            cm?.addPrimaryClipChangedListener(clipboardListener)
        }
        runCatching { context.getSystemService(CameraManager::class.java)?.registerAvailabilityCallback(cameraAvailabilityCallback, handler) }
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            am?.registerAudioRecordingCallback(audioRecordingCallback, handler)
            micInUse = am?.activeRecordingConfigurations?.any { Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !it.isClientSilenced } == true
            PlasmaSystemControls.addScreenRecordListener(screenRecordListener)
            PlasmaSystemControls.addActionPillListener(actionPillListener)
            screenRecording = PlasmaSystemControls.isScreenRecording()
        }
        handler.post(poll)
        refresh()
    }

    /** Installs only the bottom Book dock for Native Freeform mode (no full-screen canvas). */
    fun installNativeDock(dockRoot: FrameLayout) {
        this.root = dockRoot
        BookContext.app = context.applicationContext
        dockRoot.setViewTreeLifecycleOwner(owner)
        dockRoot.setViewTreeSavedStateRegistryOwner(owner)
        dockRoot.setViewTreeViewModelStoreOwner(owner)
        chrome.grantNotificationAccess()
        dockHolder = FrameLayout(context).also { holder ->
            holder.clipChildren = false
            holder.addView(compose { Dock() }, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
            dockRoot.addView(holder, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM or android.view.Gravity.START))
        }
        BookStore.listen(context, storeListener)
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            lastClipboardTimestamp = cm?.primaryClipDescription?.timestamp ?: 0L
            cm?.addPrimaryClipChangedListener(clipboardListener)
        }
        runCatching { context.getSystemService(CameraManager::class.java)?.registerAvailabilityCallback(cameraAvailabilityCallback, handler) }
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            am?.registerAudioRecordingCallback(audioRecordingCallback, handler)
            micInUse = am?.activeRecordingConfigurations?.any { Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !it.isClientSilenced } == true
        }
        handler.post(poll)
        refresh()
    }

    /** On an extended desktop: the bars and the taskbar belong to [output] (the first screen). */
    fun place(output: Rect) {
        area = Rect(output)
        listOfNotNull(statusBar, dockHolder, revealStrip).forEach { view ->
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.width = output.width()
                params.leftMargin = output.left
                if (view === statusBar) {
                    params.topMargin = output.top
                } else {
                    params.bottomMargin = ((root?.height ?: output.bottom) - output.bottom).coerceAtLeast(0)
                }
                view.layoutParams = params
            }
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { context.getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipboardListener) }
        runCatching { context.getSystemService(CameraManager::class.java)?.unregisterAvailabilityCallback(cameraAvailabilityCallback) }
        runCatching { context.getSystemService(AudioManager::class.java)?.unregisterAudioRecordingCallback(audioRecordingCallback) }
        PlasmaSystemControls.removeScreenRecordListener(screenRecordListener)
        PlasmaSystemControls.removeActionPillListener(actionPillListener)
        activeCameras.clear()
        cameraInUse = false
        micInUse = false
        clipboardToast = null
        BookStore.unlisten(context, storeListener)
        appWidgets.stop()
        overlay?.let { (it.parent as? FrameLayout)?.removeView(it) }
        BookLive.mediaArt?.let { if (!it.isRecycled) it.recycle() }
        BookLive.mediaArt = null
        BookLive.mediaIcon = null
        owner.destroy()
    }

    fun notifyAppsChanged() {
        appsTick++
    }

    private var seenNotificationKeys: Set<String>? = null
    private var toastNotification by mutableStateOf<DextopNotification?>(null)
    private val hideToast = Runnable { toastNotification = null }

    // Shell-originated clipboard popup (rendered by BookUi, never posted to Android NotificationManager).
    private var clipboardToast by mutableStateOf<String?>(null)
    private var lastClipboardEventMs = 0L
    private var lastClipboardTimestamp = 0L
    private val hideClipboardToast = Runnable { clipboardToast = null }

    internal fun showClipboardToast(rawPreview: String) {
        handler.post {
            val now = SystemClock.uptimeMillis()
            if (now - lastClipboardEventMs < 300L) return@post
            lastClipboardEventMs = now
            val clean = rawPreview.trim().replace(Regex("\\s+"), " ").take(48)
            handler.removeCallbacks(hideToast)
            toastNotification = null
            clipboardToast = null
            showActionPill("content_copy", if (clean.isEmpty()) "Copied to clipboard" else "Copied: $clean")
        }
    }

    private fun checkClipboardChanged(fromListener: Boolean) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val desc = runCatching { cm.primaryClipDescription }.getOrNull()
        val ts = desc?.timestamp ?: 0L
        if (!fromListener && (ts <= 0L || ts == lastClipboardTimestamp)) return
        if (ts > 0L) {
            if (ts == lastClipboardTimestamp) return
            lastClipboardTimestamp = ts
        }
        val isSensitive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            desc?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        val preview = if (isSensitive) {
            ""
        } else {
            runCatching {
                cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                    ?.coerceToText(context)?.toString() ?: ""
            }.getOrDefault("")
        }
        showClipboardToast(preview)
    }

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        handler.post { checkClipboardChanged(fromListener = true) }
    }

    // Event-driven camera/mic privacy indicators shown inside the multi-use taskbar peek button.
    private val activeCameras = mutableSetOf<String>()
    private var cameraInUse by mutableStateOf(false)
    private var micInUse by mutableStateOf(false)
    private var screenRecording by mutableStateOf(PlasmaSystemControls.isScreenRecording())
    private val screenRecordListener: () -> Unit = {
        handler.post { screenRecording = PlasmaSystemControls.isScreenRecording() }
    }
    private val actionPillListener: (PlasmaSystemControls.Companion.ActionPillEvent) -> Unit = { event ->
        handler.post { showActionPill(event.symbol, event.label, event.isError, event.isRecording) }
    }
    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            handler.post {
                activeCameras.add(cameraId)
                cameraInUse = activeCameras.isNotEmpty()
            }
        }

        override fun onCameraAvailable(cameraId: String) {
            handler.post {
                activeCameras.remove(cameraId)
                cameraInUse = activeCameras.isNotEmpty()
            }
        }
    }
    private val audioRecordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            val active = configs?.any { Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !it.isClientSilenced } == true
            handler.post { micInUse = active }
        }
    }

    fun refresh() {
        val nextTasks = panel.panelEntries()
        if (nextTasks != tasks) tasks = nextTasks
        val nextTray = panel.tray()
        if (nextTray != tray) tray = nextTray
        val nextNotifs = chrome.notifications()
        if (nextNotifs != notifications) {
            val prevSeen = seenNotificationKeys
            if (prevSeen == null) {
                seenNotificationKeys = nextNotifs.map { it.key }.toSet()
            } else {
                val incoming = nextNotifs.firstOrNull { !it.isOngoing && it.key !in prevSeen }
                seenNotificationKeys = prevSeen + nextNotifs.map { it.key }
                if (incoming != null && openPanel != "quick" && openPanel != "notifications") {
                    toastNotification = incoming
                    handler.removeCallbacks(hideToast)
                    handler.postDelayed(hideToast, 2000L)
                }
            }
            notifications = nextNotifs
        }
        val nextArea = chrome.primaryArea()
        if (nextArea != area) area = nextArea
        val nextCovered = chrome.dockCovered()
        if (nextCovered != dockCovered) dockCovered = nextCovered
        if (BookLive.battery != tray.battery) BookLive.battery = tray.battery
        if (BookLive.charging != tray.charging) BookLive.charging = tray.charging
    }

    fun recolor() {
        scheme = BookTheme.scheme(context, panel.palette.dark)
        expressiveMotion = PlasmaSettings.load(context).performanceMode.expressiveMotion
    }

    /** Hidden while a Linux app is full screen. */
    fun setDockExpanded(expanded: Boolean) {
        if (dockExpandedState != expanded) dockExpandedState = expanded
    }

    fun setVisible(value: Boolean) {
        shown = value
    }

    /** Suspends all Vdex Book UI chrome, desktop rendering, and background polling during Gaming Mode. */
    fun setGamingModeSuspended(suspended: Boolean) {
        shown = !suspended
        if (suspended) {
            handler.removeCallbacks(poll)
            statusBar?.visibility = View.GONE
            dockHolder?.visibility = View.GONE
            revealStrip?.visibility = View.GONE
            desktop?.visibility = View.GONE
            windowLayer?.visibility = View.GONE
            BookLive.mediaArt?.let { if (!it.isRecycled) it.recycle() }
            BookLive.mediaArt = null
        } else {
            val showTop = showTopBar && !trayInTaskbar
            statusBar?.visibility = if (showTop) View.VISIBLE else View.GONE
            dockHolder?.visibility = View.VISIBLE
            revealStrip?.visibility = View.VISIBLE
            desktop?.visibility = View.VISIBLE
            windowLayer?.visibility = View.VISIBLE
            handler.removeCallbacks(poll)
            handler.post(poll)
            refresh()
        }
    }

    fun iconRect(packageName: String): RectF? = iconRects[packageName]?.let(::RectF)
    fun launcherRect(): RectF? = launcherRect?.let(::RectF)
    fun dockTopPx(): Int? = if (dockRect.height() > 1f) dockRect.top.roundToInt() else null

    private fun reloadStore() {
        val wasAlways = alwaysShowTaskbar
        val wasTop = showTopBar && !trayInTaskbar
        val wasCompact = taskbarCompact
        val wasFloating = dockFloating
        alwaysShowTaskbar = BookStore.flag(context, BookStore.ALWAYS_SHOW_TASKBAR, true)
        desktopIcons = BookStore.flag(context, BookStore.DESKTOP_ICONS, true)
        liveActivity = BookStore.flag(context, BookStore.LIVE_ACTIVITY, true)
        notificationIcons = BookStore.flag(context, BookStore.NOTIFICATION_ICONS, true)
        taskbarAlignment = BookStore.string(context, BookStore.TASKBAR_ALIGNMENT, "center")
        trayInTaskbar = BookStore.flag(context, BookStore.TRAY_IN_TASKBAR, false)
        showTopBar = BookStore.flag(context, BookStore.SHOW_TOP_BAR, true)
        taskbarShowPinned = BookStore.flag(context, BookStore.TASKBAR_SHOW_PINNED, true)
        taskbarShowLabels = BookStore.flag(context, BookStore.TASKBAR_SHOW_LABELS, false)
        taskbarShowDesktopBtn = BookStore.flag(context, BookStore.TASKBAR_SHOW_DESKTOP_BTN, true)
        taskbarCompact = BookStore.flag(context, BookStore.TASKBAR_COMPACT, false)
        dockFloating = BookStore.flag(context, BookStore.DOCK_FLOATING, false)
        dockAutoExpand = BookStore.flag(context, BookStore.DOCK_AUTO_EXPAND, true)
        dockOpacity = BookStore.intVal(context, BookStore.DOCK_OPACITY, 100).coerceIn(50, 100)
        clockShowDate = BookStore.flag(context, BookStore.CLOCK_SHOW_DATE, true)
        clockShowSeconds = BookStore.flag(context, BookStore.CLOCK_SHOW_SECONDS, false)
        wallpaperDim = BookStore.intVal(context, BookStore.WALLPAPER_DIM, 0).coerceIn(0, 75)
        desktopIconSize = BookStore.string(context, BookStore.DESKTOP_ICON_SIZE, "medium")
        expressiveMotion = PlasmaSettings.load(context).performanceMode.expressiveMotion
        shortcuts = BookStore.shortcuts(context)
        widgets = BookStore.widgets(context)
        val nowTop = showTopBar && !trayInTaskbar
        statusBar?.let { bar ->
            bar.visibility = if (nowTop) View.VISIBLE else View.GONE
            if (nowTop) {
                (bar.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                    val barHeight = (TOP_BAR.value * density).roundToInt()
                    if (params.height != barHeight) {
                        params.height = barHeight
                        bar.layoutParams = params
                    }
                }
            }
        }
        if (wasAlways != alwaysShowTaskbar || wasTop != nowTop || wasCompact != taskbarCompact || wasFloating != dockFloating) {
            onInsetsChanged?.invoke()
        }
        onStyleChanged?.invoke()
    }

    /** The compositor re-lays its maximized windows when the taskbar starts or stops hiding. */
    var onInsetsChanged: (() -> Unit)? = null
    /** The compositor refreshes floating window corner radii when style preferences change. */
    var onStyleChanged: (() -> Unit)? = null

    @Volatile private var lastMediaArtKey: String? = null
    @Volatile private var pollInFlight = false

    /** Media and Do Not Disturb change without a broadcast Dextop receives; they are read every few seconds. */
    private val poll = object : Runnable {
        override fun run() {
            if (pollInFlight) {
                handler.postDelayed(this, 15_000L)
                return
            }
            pollInFlight = true
            host.background {
                try {
                    val media = runCatching { host.controls.nowPlaying() }.getOrNull()
                    val artKey = media?.let { "${it.packageName}|${it.title}|${it.artist}" }
                    val artChanged = artKey != lastMediaArtKey
                    val art = when {
                        media == null -> { lastMediaArtKey = null; null }
                        artChanged -> {
                            lastMediaArtKey = artKey
                            runCatching { mediaArt(media.packageName) }.getOrNull()
                        }
                        else -> BookLive.mediaArt
                    }
                    val artDiffers = artChanged && (art == null || BookLive.mediaArt == null || !art.sameAs(BookLive.mediaArt))
                    val silent = runCatching { host.controls.doNotDisturb() }.getOrDefault(false)
                    handler.post {
                        checkClipboardChanged(fromListener = false)
                        if (artDiffers) {
                            val prevArt = BookLive.mediaArt
                            BookLive.mediaArt = art
                            if (prevArt != null && prevArt !== art && !prevArt.isRecycled) prevArt.recycle()
                        }
                        val prev = BookLive.media
                        if (media?.packageName != prev?.packageName) {
                            BookLive.mediaIcon = media?.packageName?.let { runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull() }
                        }
                        val metaChanged = media?.packageName != prev?.packageName ||
                            media?.title != prev?.title ||
                            media?.artist != prev?.artist ||
                            media?.playing != prev?.playing ||
                            media?.outputName != prev?.outputName
                        val panelNeedsPos = openPanel == "quick" || openPanel == "media"
                        if (metaChanged || panelNeedsPos) {
                            BookLive.media = media
                        }
                        if (dnd != silent) dnd = silent
                    }
                } finally {
                    pollInFlight = false
                    val nextDelay = if (BookLive.media?.playing == true) 10_000L else 15_000L
                    handler.removeCallbacks(this)
                    handler.postDelayed(this, nextDelay)
                }
            }
        }
    }

    /**
     * The artwork of [packageName]'s media session (album art, else its art or icon). Dextop's
     * notification listener lets it read the active sessions.
     */
    private fun mediaArt(packageName: String): Bitmap? {
        val sessions = context.getSystemService(android.media.session.MediaSessionManager::class.java)
            .getActiveSessions(DextopNotificationListener.component(context))
        val controller = sessions.firstOrNull { it.packageName == packageName }
            ?: sessions.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: return null
        val metadata = controller.metadata ?: return null
        val raw = metadata.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: return null
        val maxDim = 256
        val w = raw.width
        val h = raw.height
        if (w <= maxDim && h <= maxDim) return raw
        val scale = maxDim.toFloat() / maxOf(w, h)
        val scaled = Bitmap.createScaledBitmap(raw, (w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1), true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    /** Attaches Book's lifecycle/saved-state/viewmodel owners to detached overlay hosts (e.g. Native Freeform popups). */
    fun attachLifecycle(view: View) {
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.setViewTreeViewModelStoreOwner(owner)
    }

    private fun compose(content: @Composable () -> Unit) = ComposeView(context).apply {
        attachLifecycle(this)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent { MaterialExpressiveTheme(colorScheme = scheme, typography = BookTheme.typography(), motionScheme = MotionScheme.expressive()) { content() } }
    }

    /** The topmost layer (drag ghost, tooltip, volume): kept attached and toggled VISIBLE/GONE to avoid Recomposer churn. */
    private fun showOverlay() {
        val parent = root ?: return
        handler.removeCallbacks(hideOverlayRunnable)
        val view = overlay ?: compose { Overlay() }.also { overlay = it; parent.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
        view.bringToFront()
    }

    private val hideOverlayRunnable = Runnable {
        if (drag == null && tooltip == null && hoverPreview == null && volume == null && screenshotSnip == null && actionPill == null && desktopSwitchPill == null) {
            overlay?.visibility = View.GONE
        }
    }

    private fun hideOverlaySoon() {
        handler.removeCallbacks(hideOverlayRunnable)
        handler.postDelayed(hideOverlayRunnable, 400L)
    }

    private val hideDock = Runnable { dockRevealed = false }

    private fun revealDock() {
        if (alwaysShowTaskbar || dockRevealed) return
        dockRevealed = true
    }

    // region panels, menus and indicators

    private var launcherPinned by mutableStateOf(BookStore.launcherPinned(context))
    private var launcherSelectedIndex by mutableIntStateOf(-1)
    private var launcherGridCols by mutableIntStateOf(5)

    fun appendLauncherText(text: String) {
        launcherQuery += text
        launcherSelectedIndex = -1
    }

    fun backspaceLauncherText() {
        if (launcherQuery.isNotEmpty()) {
            launcherQuery = launcherQuery.dropLast(1)
            launcherSelectedIndex = -1
        }
    }

    private fun visibleLauncherApps(): List<PlasmaApp> {
        val query = launcherQuery
        return if (query.isNotBlank()) {
            PlasmaSearch.apps(launcher, query)
        } else {
            val all = launcher.apps().sortedBy { it.label.lowercase() }
            val pinnedSet = launcherPinned.toSet()
            val pinned = launcherPinned.mapNotNull { pkg -> all.firstOrNull { it.packageName == pkg } }
            val rest = all.filterNot { it.packageName in pinnedSet }
            pinned + rest
        }
    }

    /** Total selectable items in App Menu: apps + optional Calc card + optional Search-in-Google card. */
    private fun launcherSelectableCount(): Int {
        val appsCount = visibleLauncherApps().size
        val q = launcherQuery
        if (q.isBlank()) return appsCount
        val calcExtra = if (PlasmaSearch.calculate(q) != null) 1 else 0
        val googleExtra = 1
        return appsCount + calcExtra + googleExtra
    }

    fun moveLauncherSelection(dRow: Int, dCol: Int) {
        val total = launcherSelectableCount()
        if (total <= 0) { launcherSelectedIndex = -1; return }
        val cols = launcherGridCols.coerceAtLeast(1)
        val cur = launcherSelectedIndex
        if (cur < 0) {
            launcherSelectedIndex = 0
            return
        }
        val next = when {
            dCol != 0 -> (cur + dCol).coerceIn(0, total - 1)
            dRow != 0 -> (cur + dRow * cols).coerceIn(0, total - 1)
            else -> cur
        }
        launcherSelectedIndex = next
    }

    fun openGoogleSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val url = "https://www.google.com/search?q=" + android.net.Uri.encode(trimmed)
        val chromeIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
            setPackage("com.android.chrome")
        }
        val fallbackIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
        val chosen = if (context.packageManager.resolveActivity(chromeIntent, 0) != null) chromeIntent else fallbackIntent
        launcherQuery = ""
        launcherSelectedIndex = -1
        launcher.dismissPopup()
        host.openSystemSettings(chosen)
    }

    fun submitLauncherQuery(): Boolean {
        val query = launcherQuery
        val apps = visibleLauncherApps()
        val calc = if (query.isNotBlank()) PlasmaSearch.calculate(query) else null
        val sel = launcherSelectedIndex
        if (sel >= 0) {
            if (sel < apps.size) {
                val chosen = apps[sel]
                launcherQuery = ""
                launcherSelectedIndex = -1
                launcher.dismissPopup()
                launcher.launch(chosen.packageName)
                return true
            }
            val extraIdx = sel - apps.size
            if (calc != null && extraIdx == 0) {
                launcher.copyToClipboard(calc)
                launcherQuery = ""
                launcherSelectedIndex = -1
                launcher.dismissPopup()
                return true
            }
            if (query.isNotBlank()) {
                openGoogleSearch(query)
                return true
            }
        }
        if (calc != null && apps.isEmpty()) {
            launcher.copyToClipboard(calc)
            launcherQuery = ""
            launcherSelectedIndex = -1
            launcher.dismissPopup()
            return true
        }
        val first = apps.firstOrNull()
        if (first != null) {
            launcherQuery = ""
            launcherSelectedIndex = -1
            launcher.dismissPopup()
            launcher.launch(first.packageName)
            return true
        }
        if (query.isNotBlank()) {
            openGoogleSearch(query)
            return true
        }
        return false
    }

    fun launcherView(maxHeightPx: Int): View {
        launcherHeightDp = (maxHeightPx / density).toInt().coerceAtLeast(320)
        return compose { Launcher() }
    }

    /** The content of one of Book's panels, or null for an unknown [kind]. */
    fun panelView(kind: String): View? = when (kind) {
        "quick", "notifications" -> { panels.loadQuickSettings(); compose { DockAttached { panels.QuickSettings(notifications) } } }
        "internet" -> { panels.loadQuickSettings("internet"); compose { DockAttached { panels.QuickSettings(notifications) } } }
        "power" -> { panels.loadQuickSettings("power"); compose { DockAttached { panels.QuickSettings(notifications) } } }
        "clock" -> { panels.resetCalendar(); compose { DockAttached { panels.CalendarPanel() } } }
        "media" -> compose { DockAttached { panels.MediaPanel() } }
        "taskbar" -> compose {
            DockAttached {
                panels.TaskbarMenu(
                    alwaysShow = alwaysShowTaskbar,
                    floating = dockFloating,
                    compact = taskbarCompact,
                    showLabels = taskbarShowLabels,
                    onToggleAlwaysShow = { BookStore.setFlag(context, BookStore.ALWAYS_SHOW_TASKBAR, it) },
                    onToggleFloating = { BookStore.setFlag(context, BookStore.DOCK_FLOATING, it) },
                    onToggleCompact = { BookStore.setFlag(context, BookStore.TASKBAR_COMPACT, it) },
                    onToggleLabels = { BookStore.setFlag(context, BookStore.TASKBAR_SHOW_LABELS, it) },
                    onShowDesktop = { host.closePanel(); panel.onShowDesktopClicked() },
                    onOpenSettings = { host.closePanel(); host.openBookSettings("taskbar") },
                )
            }
        }
        else -> null
    }.also { if (it != null) openPanel = kind }

    /** A context or titlebar menu in Book's style, optionally flush to the titlebar top edge. */
    fun menuView(
        items: List<MenuItem>,
        attachedTop: Boolean = false,
        openSubmenuLeft: Boolean = false,
        dismiss: () -> Unit,
    ): View = compose {
        if (attachedTop) {
            TitlebarAttached { BookMenu(items, attachedTop = true, openSubmenuLeft = openSubmenuLeft, dismiss = dismiss) }
        } else {
            Shadowed { BookMenu(items, attachedTop = false, openSubmenuLeft = openSubmenuLeft, dismiss = dismiss) }
        }
    }

    @Composable
    private fun TitlebarAttached(content: @Composable () -> Unit) =
        Box(Modifier.padding(start = PANEL_SHADOW, end = PANEL_SHADOW, top = 0.dp, bottom = PANEL_SHADOW)) { content() }

    /** The snap layouts offered from a window's maximize button. */
    fun snapView(maximized: Boolean, tiled: Boolean, onMaximize: () -> Unit, onRestore: () -> Unit,
                 onTile: (TileZone) -> Unit): View =
        compose { Shadowed { SnapMenu(maximized, tiled, onMaximize, onRestore, onTile) } }

    @Composable
    private fun Shadowed(content: @Composable () -> Unit) = Box(Modifier.padding(PANEL_SHADOW)) { content() }

    /** Side/top margin for popups while keeping the bottom edge flush with the taskbar. */
    @Composable
    private fun DockAttached(content: @Composable () -> Unit) =
        Box(Modifier.padding(start = PANEL_SHADOW, end = PANEL_SHADOW, top = PANEL_SHADOW, bottom = 0.dp)) { content() }

    val panelShadowPx: Int get() = (PANEL_SHADOW.value * density).toInt()

    fun showTooltip(text: String, anchor: RectF) {
        tooltip = text to anchor
        showOverlay()
    }

    fun hideTooltip() {
        if (tooltip == null) return
        tooltip = null
        hideOverlaySoon()
    }

    private val hideHoverPreviewRunnable = Runnable {
        if (!hoverPreviewOverCard) {
            hoverPreview = null
            hoverPreviewTargetPkg = null
            hideOverlaySoon()
        }
    }

    private var showHoverPreviewRunnable: Runnable? = null

    fun scheduleHoverPreview(entry: PanelTask, anchor: RectF) {
        handler.removeCallbacks(hideHoverPreviewRunnable)
        showHoverPreviewRunnable?.let(handler::removeCallbacks)
        if (entry.windows.isEmpty()) {
            hoverPreview = null
            hoverPreviewTargetPkg = null
            showTooltip(entry.label, anchor)
            return
        }
        hideTooltip()
        hoverPreviewTargetPkg = entry.packageName
        val task = Runnable {
            if (hoverPreviewTargetPkg != entry.packageName) return@Runnable
            val previews = runCatching { panel.taskWindowPreviews(entry.packageName) }.getOrDefault(emptyList())
                .ifEmpty { entry.windows.map { it to null } }
            if (previews.isNotEmpty()) {
                hoverPreview = Triple(entry, RectF(anchor), previews)
                showOverlay()
            }
        }
        showHoverPreviewRunnable = task
        handler.postDelayed(task, 160L)
    }

    fun cancelHoverPreview(immediate: Boolean = false) {
        showHoverPreviewRunnable?.let(handler::removeCallbacks)
        showHoverPreviewRunnable = null
        handler.removeCallbacks(hideHoverPreviewRunnable)
        if (immediate) {
            hoverPreviewOverCard = false
            hoverPreviewTargetPkg = null
            if (hoverPreview != null) {
                hoverPreview = null
                hideOverlaySoon()
            }
        } else {
            handler.postDelayed(hideHoverPreviewRunnable, 240L)
        }
    }

    private val hideVolume = Runnable { volume = null; hideOverlaySoon() }

    fun showVolume(level: Float, muted: Boolean) {
        volume = level to muted
        panels.syncVolume(if (muted) 0f else level)
        showOverlay()
        handler.removeCallbacks(hideVolume)
        handler.postDelayed(hideVolume, 1_600L)
    }

    private data class ActionPillState(
        val symbol: String,
        val label: String,
        val isError: Boolean = false,
        val isRecording: Boolean = false,
        val id: Long = SystemClock.uptimeMillis(),
    )

    private var screenshotSnip by mutableStateOf<Bitmap?>(null)
    private var screenshotOnSave: ((android.graphics.Rect?) -> Unit)? = null
    private var actionPill by mutableStateOf<ActionPillState?>(null)
    private val hideActionPill = Runnable { actionPill = null; hideOverlaySoon() }

    fun isScreenshotSnipActive(): Boolean = screenshotSnip != null

    fun dismissScreenshotSnip() {
        screenshotSnip = null
        screenshotOnSave = null
        hideOverlaySoon()
    }

    fun startScreenshotSnip(bitmap: Bitmap, onSave: (android.graphics.Rect?) -> Unit) {
        screenshotSnip = bitmap
        screenshotOnSave = onSave
        showOverlay()
    }

    fun showActionPill(
        symbol: String,
        label: String,
        isError: Boolean = false,
        isRecording: Boolean = false,
        durationMs: Long = if (isRecording) 3_000L else 2_200L,
    ) {
        actionPill = ActionPillState(symbol, label, isError, isRecording)
        showOverlay()
        handler.removeCallbacks(hideActionPill)
        handler.postDelayed(hideActionPill, durationMs)
    }

    fun showScreenshotSavedPill() {
        showActionPill("photo_camera", "Screenshot saved")
    }

    private var desktopSwitchPill by mutableStateOf<Triple<Int, Int, Int>?>(null)
    private val hideDesktopSwitchPill = Runnable { desktopSwitchPill = null; hideOverlaySoon() }

    fun showDesktopSwitchPill(current: Int, total: Int, from: Int = current) {
        desktopSwitchPill = Triple(from, current, total)
        showOverlay()
        handler.removeCallbacks(hideDesktopSwitchPill)
        handler.postDelayed(hideDesktopSwitchPill, 1_750L)
    }

    fun switcher(
        windows: List<ManagedWindow>,
        thumbnails: List<Bitmap?>,
        onCommit: (ManagedWindow) -> Unit = {},
    ): TaskSwitcher = BookSwitcher(windows, thumbnails, onCommit)

    @Composable
    internal fun BookMenu(
        items: List<MenuItem>,
        attachedTop: Boolean = false,
        openSubmenuLeft: Boolean = false,
        dismiss: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        var activeSubmenuItem by remember(items) { mutableStateOf<MenuItem?>(null) }
        val itemTopsPx = remember(items) { androidx.compose.runtime.mutableStateMapOf<MenuItem, Int>() }
        var parentHeightPx by remember { mutableStateOf(0) }
        var subHeightPx by remember { mutableStateOf(0) }
        val entrance = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(Unit) {
            entrance.animateTo(1f, tween(210, easing = AospEasings.EmphasizedDecelerate))
        }

        @Composable
        fun MenuColumn(list: List<MenuItem>, isSub: Boolean) {
            Column(Modifier.padding(vertical = 8.dp)) {
                list.forEach { item ->
                    if (item.separatorBefore) {
                        HorizontalDivider(
                            Modifier.padding(vertical = 6.dp, horizontal = 14.dp),
                            color = colors.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                    if (item.header) {
                        Text(
                            item.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        return@forEach
                    }
                    var hovered by remember(item.text) { mutableStateOf(false) }
                    val hasInlineSub = item.submenu.isNotEmpty()
                    val isSubOpen = !isSub && activeSubmenuItem === item
                    val isDestructive = item.glyph == Glyph.CLOSE
                    val isSubmenu = hasInlineSub || item.text.endsWith("▸")
                    val labelText = if (item.text.endsWith("▸")) item.text.removeSuffix("▸").trimEnd() else item.text
                    val activeHighlight = hovered || isSubOpen
                    val rowBg by androidx.compose.animation.animateColorAsState(
                        when {
                            !item.enabled -> Color.Transparent
                            activeHighlight && isDestructive -> colors.errorContainer
                            activeHighlight -> colors.secondaryContainer
                            else -> Color.Transparent
                        },
                        spring(dampingRatio = 1.0f, stiffness = 1800f),
                        label = "menu-row-bg",
                    )
                    val contentColor = when {
                        !item.enabled -> colors.outline
                        activeHighlight && isDestructive -> colors.onErrorContainer
                        isDestructive -> colors.error
                        activeHighlight -> colors.onSecondaryContainer
                        else -> colors.onSurface
                    }
                    val iconColor = when {
                        !item.enabled -> colors.outline
                        activeHighlight && isDestructive -> colors.onErrorContainer
                        isDestructive -> colors.error
                        item.checked == true -> colors.primary
                        activeHighlight -> colors.onSecondaryContainer
                        else -> colors.onSurfaceVariant
                    }
                    Row(
                        Modifier.fillMaxWidth().height(42.dp)
                            .then(
                                if (!isSub) {
                                    Modifier.onGloballyPositioned { coords ->
                                        itemTopsPx[item] = coords.positionInParent().y.roundToInt()
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(rowBg)
                            .pointerButtons(onHover = { inside ->
                                hovered = inside
                                if (inside && !isSub) {
                                    activeSubmenuItem = if (hasInlineSub) item else null
                                }
                            })
                            .clickable(enabled = item.enabled) {
                                if (hasInlineSub) {
                                    activeSubmenuItem = if (activeSubmenuItem === item) null else item
                                } else {
                                    dismiss()
                                    item.action()
                                }
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (item.glyph != null) GlyphIconCompose(item.glyph, iconColor, 1f, 19.dp) else Spacer(Modifier.size(19.dp))
                        Text(
                            labelText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (item.checked == true) {
                            Box(
                                Modifier.size(22.dp).clip(CircleShape).background(colors.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym("check", colors.onPrimaryContainer, 15.dp)
                            }
                        } else if (isSubmenu) {
                            Sym(if (openSubmenuLeft) "chevron_left" else "chevron_right", iconColor, 18.dp)
                        }
                    }
                }
            }
        }

        // Align child submenu top to hovered button using layout padding (never clips bottom items)
        // and round all 4 corners unconditionally.
        val density = androidx.compose.ui.platform.LocalDensity.current
        val subTopDp = with(density) { (activeSubmenuItem?.let { itemTopsPx[it] }?.coerceAtLeast(0) ?: 0).toDp() }
        val subShape = RoundedCornerShape(18.dp)

        @Composable
        fun SideSubmenu() {
            AnimatedVisibility(
                visible = activeSubmenuItem != null,
                modifier = Modifier.padding(top = subTopDp),
                enter = fadeIn(tween(140)) + androidx.compose.animation.expandHorizontally(
                    expandFrom = if (openSubmenuLeft) Alignment.End else Alignment.Start,
                    animationSpec = tween(200, easing = AospEasings.EmphasizedDecelerate),
                ),
                exit = fadeOut(tween(110)) + androidx.compose.animation.shrinkHorizontally(
                    shrinkTowards = if (openSubmenuLeft) Alignment.End else Alignment.Start,
                    animationSpec = tween(160, easing = AospEasings.EmphasizedAccelerate),
                ),
            ) {
                activeSubmenuItem?.let { parent ->
                    Surface(
                        Modifier.widthIn(min = 220.dp, max = 300.dp)
                            .onGloballyPositioned { subHeightPx = it.size.height }
                            .blockPointer(),
                        shape = subShape,
                        color = colors.surfaceContainer,
                        tonalElevation = 4.dp,
                        shadowElevation = 0.dp,
                    ) {
                        MenuColumn(parent.submenu, isSub = true)
                    }
                }
            }
        }

        // All 4 corners rounded, zero border lines.
        val mainShape = RoundedCornerShape(18.dp)

        Row(
            modifier = if (attachedTop) {
                Modifier.slideFromBehind(progress = { entrance.value }, fromBottom = false)
            } else {
                Modifier.graphicsLayer {
                    val t = entrance.value
                    alpha = t
                    val s = 0.94f + 0.06f * t
                    scaleX = s
                    scaleY = s
                }
            },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (openSubmenuLeft) SideSubmenu()
            Surface(
                Modifier.widthIn(min = 236.dp, max = 320.dp)
                    .onGloballyPositioned { parentHeightPx = it.size.height }
                    .blockPointer(),
                shape = mainShape,
                color = colors.surfaceContainer,
                tonalElevation = 4.dp,
                shadowElevation = 0.dp,
            ) {
                MenuColumn(items, isSub = false)
            }
            if (!openSubmenuLeft) SideSubmenu()
        }
    }

    @Composable
    internal fun SnapMenu(maximized: Boolean, tiled: Boolean, onMaximize: () -> Unit, onRestore: () -> Unit,
                 onTile: (TileZone) -> Unit) {
        val colors = MaterialTheme.colorScheme
        @Composable
        fun SnapSlot(modifier: Modifier, onClick: () -> Unit) {
            var hovered by remember { mutableStateOf(false) }
            val slotBg by androidx.compose.animation.animateColorAsState(
                if (hovered) colors.primary else colors.outline.copy(alpha = 0.65f),
                spring(dampingRatio = 1.0f, stiffness = 1800f),
                label = "snap-slot-bg",
            )
            Box(
                modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(slotBg)
                    .pointerButtons(onHover = { hovered = it })
                    .clickable(onClick = onClick)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                Modifier.blockPointer(),
                shape = RoundedCornerShape(24.dp),
                color = colors.surfaceContainer,
                tonalElevation = 4.dp,
                shadowElevation = 0.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SnapCard(if (maximized || tiled) tr("uiRestore") else tr("uiMaximize")) { hover ->
                            Box(Modifier.size(width = 112.dp, height = 66.dp).clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                                Box(Modifier.size(width = if (maximized || tiled) 74.dp else 102.dp, height = if (maximized || tiled) 42.dp else 56.dp)
                                    .clip(RoundedCornerShape(6.dp)).background(if (hover) colors.primary else colors.outline.copy(alpha = 0.65f))
                                    .clickable { if (maximized || tiled) onRestore() else onMaximize() })
                            }
                        }
                        SnapCard("50 / 50") { _ ->
                            Row(Modifier.size(width = 112.dp, height = 66.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHighest)
                                .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.LEFT) }
                                SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.RIGHT) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SnapCard("67 / 33") { _ ->
                            Row(Modifier.size(width = 112.dp, height = 66.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHighest)
                                .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                SnapSlot(Modifier.weight(2f).fillMaxHeight()) { onTile(TileZone.LEFT_TWO_THIRDS) }
                                SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.RIGHT_ONE_THIRD) }
                            }
                        }
                        SnapCard("4 Quadrants") { _ ->
                            Column(Modifier.size(width = 112.dp, height = 66.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHighest)
                                .padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.TOP_LEFT) }
                                    SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.TOP_RIGHT) }
                                }
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.BOTTOM_LEFT) }
                                    SnapSlot(Modifier.weight(1f).fillMaxHeight()) { onTile(TileZone.BOTTOM_RIGHT) }
                                }
                            }
                        }
                    }
                }
            }
            Surface(
                Modifier.blockPointer(),
                shape = CircleShape,
                color = colors.surfaceContainer,
                tonalElevation = 4.dp,
                shadowElevation = 0.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    BookIconButton("crop_square", onMaximize, selected = maximized, tint = colors.onSurface)
                    BookIconButton("splitscreen_left", { onTile(TileZone.LEFT) }, selected = tiled, tint = colors.onSurface)
                    BookIconButton("grid_view", { onTile(TileZone.TOP_LEFT) }, selected = false, tint = colors.onSurface)
                    BookIconButton("filter_none", onRestore, selected = !maximized && !tiled, tint = colors.onSurface)
                }
            }
        }
    }

    @Composable
    private fun SnapCard(label: String, preview: @Composable (Boolean) -> Unit) {
        var hovered by remember { mutableStateOf(false) }
        val colors = MaterialTheme.colorScheme
        Column(Modifier.clip(RoundedCornerShape(16.dp)).background(if (hovered) colors.surfaceContainerHigh else Color.Transparent)
            .pointerButtons(onHover = { hovered = it }).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            preview(hovered)
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, modifier = Modifier.padding(top = 8.dp))
        }
    }

    /** Tooltip, volume and the dragged item, over everything. */
    @Composable
    private fun Overlay() {
        val px = LocalDensity.current
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize()) {
            tooltip?.let { (text, anchor) ->
                var width by remember(text) { mutableIntStateOf(0) }
                Text(text, style = MaterialTheme.typography.labelLarge, color = colors.inverseOnSurface,
                    modifier = Modifier.offset { IntOffset((anchor.centerX() - width / 2f).roundToInt(), (anchor.top - with(px) { 40.dp.toPx() }).roundToInt()) }
                        .onGloballyPositioned { width = it.size.width }
                        .clip(RoundedCornerShape(8.dp)).background(colors.inverseSurface).padding(horizontal = 10.dp, vertical = 6.dp))
            }
            val activeDockH = (if (taskbarCompact) DOCK_COMPACT else DOCK) + (if (dockFloating) 10.dp else 0.dp)
            hoverPreview?.let { (entry, anchor, previews) ->
                val previewEntrance = remember(entry.packageName) { Animatable(0f) }
                LaunchedEffect(entry.packageName) {
                    previewEntrance.animateTo(1f, tween(190, easing = AospEasings.EmphasizedDecelerate))
                }
                var cardWidthPx by remember(entry.packageName, previews.size) { mutableIntStateOf(0) }
                val screenW = with(px) { context.resources.displayMetrics.widthPixels }
                val leftPx = (anchor.centerX() - cardWidthPx / 2f).roundToInt()
                    .coerceIn(with(px) { 12.dp.roundToPx() }, (screenW - cardWidthPx - with(px) { 12.dp.roundToPx() }).coerceAtLeast(12))
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = activeDockH)
                        .offset { IntOffset(leftPx, 0) }
                        .slideFromBehind(progress = { previewEntrance.value }, fromBottom = true),
                ) {
                Surface(
                    modifier = Modifier
                        .onGloballyPositioned { cardWidthPx = it.size.width }
                        .pointerButtons(onHover = { inside ->
                            hoverPreviewOverCard = inside
                            if (inside) {
                                handler.removeCallbacks(hideHoverPreviewRunnable)
                            } else {
                                cancelHoverPreview(immediate = false)
                            }
                        })
                        .blockPointer(),
                    shape = if (dockFloating) RoundedCornerShape(22.dp) else RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                    color = colors.surfaceContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        previews.take(4).forEach { (win, bmp) ->
                            var cardHovered by remember(win.taskId) { mutableStateOf(false) }
                            Column(
                                Modifier
                                    .width(204.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (cardHovered) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
                                    .border(
                                        1.dp,
                                        if ((entry.active && !win.minimized) || cardHovered) colors.primary.copy(alpha = 0.65f) else colors.outlineVariant.copy(alpha = 0.35f),
                                        RoundedCornerShape(16.dp),
                                    )
                                    .pointerButtons(onHover = { cardHovered = it })
                                    .clickable {
                                        cancelHoverPreview(immediate = true)
                                        panel.onPreviewWindowClicked(win)
                                    }
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    DrawableIcon(win.icon ?: entry.icon, 16.dp)
                                    Text(
                                        win.title.ifBlank { entry.label },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    BookIconButton(
                                        "close",
                                        onClick = {
                                            panel.onPreviewWindowClosed(win)
                                            val remaining = previews.filterNot { it.first.taskId == win.taskId }
                                            if (remaining.isEmpty()) {
                                                cancelHoverPreview(immediate = true)
                                            } else {
                                                hoverPreview = Triple(entry, anchor, remaining)
                                            }
                                        },
                                        size = 24.dp,
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(114.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.surfaceContainerLowest),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val img = remember(bmp) { bmp?.takeIf { !it.isRecycled }?.asImageBitmap() }
                                    if (img != null) {
                                        Image(
                                            bitmap = img,
                                            contentDescription = null,
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        DrawableIcon(win.icon ?: entry.icon, 44.dp)
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
            var lastVolume by remember { mutableStateOf(0f to false) }
            volume?.let { lastVolume = it }
            val volVis = remember { androidx.compose.animation.core.MutableTransitionState(false) }
            LaunchedEffect(volume != null) { volVis.targetState = volume != null }
            AnimatedVisibility(
                visibleState = volVis,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = activeDockH + (if (dockFloating) 8.dp else 0.dp)).clipToBounds(),
                enter = slideInVertically(tween(220, easing = AospEasings.EmphasizedDecelerate)) { it } + fadeIn(tween(140)),
                exit = slideOutVertically(tween(180, easing = AospEasings.EmphasizedAccelerate)) { it } + fadeOut(tween(140)),
            ) {
                val (level, muted) = volume ?: lastVolume
                val targetFrac = if (muted) 0f else level.coerceIn(0f, 1f)
                val animFrac by animateFloatAsState(
                    targetFrac,
                    spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS),
                    label = "aosp-vol-osd",
                )
                val volActivePath = remember { androidx.compose.ui.graphics.Path() }
                val volInactivePath = remember { androidx.compose.ui.graphics.Path() }
                Surface(
                    modifier = Modifier,
                    shape = if (dockFloating) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                    color = colors.surfaceContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(248.dp).height(44.dp), contentAlignment = Alignment.CenterStart) {
                            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                                val trackH = 40.dp.toPx()
                                val trackTop = (size.height - trackH) / 2f
                                val thumbW = 4.dp.toPx()
                                val thumbH = 44.dp.toPx()
                                val gap = 6.dp.toPx()
                                val outerR = 12.dp.toPx()
                                val innerR = 2.dp.toPx()
                                val cx = (thumbW / 2f) + animFrac * (size.width - thumbW)
                                val activeEnd = (cx - thumbW / 2f - gap).coerceAtLeast(0f)
                                if (activeEnd > 1f) {
                                    val rIn = innerR.coerceAtMost(activeEnd / 2f)
                                    val rOut = outerR.coerceAtMost(activeEnd / 2f)
                                    volActivePath.rewind()
                                    volActivePath.addRoundRect(
                                        androidx.compose.ui.geometry.RoundRect(
                                            left = 0f, top = trackTop, right = activeEnd, bottom = trackTop + trackH,
                                            topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(rOut, rOut),
                                            bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(rOut, rOut),
                                            topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(rIn, rIn),
                                            bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(rIn, rIn),
                                        )
                                    )
                                    drawPath(volActivePath, colors.primary)
                                }
                                val inactiveStart = (cx + thumbW / 2f + gap).coerceAtMost(size.width)
                                val inactiveW = size.width - inactiveStart
                                if (inactiveW > 1f) {
                                    val rIn = innerR.coerceAtMost(inactiveW / 2f)
                                    val rOut = outerR.coerceAtMost(inactiveW / 2f)
                                    volInactivePath.rewind()
                                    volInactivePath.addRoundRect(
                                        androidx.compose.ui.geometry.RoundRect(
                                            left = inactiveStart, top = trackTop, right = size.width, bottom = trackTop + trackH,
                                            topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(rIn, rIn),
                                            bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(rIn, rIn),
                                            topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(rOut, rOut),
                                            bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(rOut, rOut),
                                        )
                                    )
                                    drawPath(volInactivePath, colors.surfaceContainerHighest)
                                }
                                drawRoundRect(
                                    color = colors.primary,
                                    topLeft = androidx.compose.ui.geometry.Offset(cx - thumbW / 2f, (size.height - thumbH) / 2f),
                                    size = androidx.compose.ui.geometry.Size(thumbW, thumbH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbW / 2f, thumbW / 2f),
                                )
                            }
                            val volSym = when {
                                muted || level <= 0f -> "volume_off"
                                level < 0.45f -> "volume_down"
                                else -> "volume_up"
                            }
                            Box(Modifier.padding(start = 10.dp)) {
                                Sym(volSym, if (animFrac > 0.14f) colors.onPrimary else colors.onSurface, 20.dp, filled = true)
                            }
                        }
                        Text(
                            if (muted) "0%" else "${(level * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.widthIn(min = 38.dp),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
            var lastDeskState by remember { mutableStateOf(Triple(1, 1, 1)) }
            desktopSwitchPill?.let { lastDeskState = it }
            val deskVisibleNow = desktopSwitchPill != null && volume == null && actionPill == null
            val deskVis = remember { androidx.compose.animation.core.MutableTransitionState(false) }
            LaunchedEffect(deskVisibleNow) { deskVis.targetState = deskVisibleNow }
            AnimatedVisibility(
                visibleState = deskVis,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = activeDockH + (if (dockFloating) 8.dp else 0.dp)).clipToBounds(),
                enter = slideInVertically(tween(220, easing = AospEasings.EmphasizedDecelerate)) { it } + fadeIn(tween(140)),
                exit = slideOutVertically(tween(180, easing = AospEasings.EmphasizedAccelerate)) { it } + fadeOut(tween(140)),
            ) {
                val (fromDesk, targetDesk, totalDesk) = desktopSwitchPill ?: lastDeskState
                var animatedDesk by remember { mutableIntStateOf(fromDesk) }
                LaunchedEffect(targetDesk, fromDesk) {
                    if (animatedDesk != targetDesk) {
                        kotlinx.coroutines.delay(55L)
                        animatedDesk = targetDesk
                    }
                }
                Surface(
                    shape = if (dockFloating) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                    color = colors.surfaceContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Sym("desktop_windows", colors.onPrimaryContainer, 18.dp, filled = true)
                        }
                        AnimatedContent(
                            targetState = animatedDesk,
                            transitionSpec = {
                                val dir = if (targetState >= initialState) 1 else -1
                                (slideInVertically(tween(200, easing = AospEasings.EmphasizedDecelerate)) { it * dir } + fadeIn(tween(150))) togetherWith
                                    (slideOutVertically(tween(160, easing = AospEasings.EmphasizedAccelerate)) { -it * dir } + fadeOut(tween(120)))
                            },
                            label = "desk-num",
                        ) { dNum ->
                            Text(
                                "Desktop $dNum / $totalDesk",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (d in 1..totalDesk.coerceAtMost(8)) {
                                val active = d == animatedDesk
                                val dotW by animateDpAsState(
                                    targetValue = if (active) 22.dp else 7.dp,
                                    animationSpec = spring(
                                        dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                                        stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
                                    ),
                                    label = "desk-dot-w-$d",
                                )
                                val dotColor by androidx.compose.animation.animateColorAsState(
                                    targetValue = if (active) colors.primary else colors.outlineVariant,
                                    animationSpec = tween(220, easing = AospEasings.EmphasizedDecelerate),
                                    label = "desk-dot-c-$d",
                                )
                                Box(
                                    Modifier
                                        .width(dotW.coerceAtLeast(6.dp))
                                        .height(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                            }
                        }
                    }
                }
            }
            var lastActionPill by remember { mutableStateOf<ActionPillState?>(null) }
            actionPill?.let { lastActionPill = it }
            val actionVisibleNow = actionPill != null && volume == null
            val actionVis = remember { androidx.compose.animation.core.MutableTransitionState(false) }
            LaunchedEffect(actionVisibleNow) { actionVis.targetState = actionVisibleNow }
            AnimatedVisibility(
                visibleState = actionVis,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = activeDockH + (if (dockFloating) 8.dp else 0.dp)).clipToBounds(),
                enter = slideInVertically(tween(220, easing = AospEasings.EmphasizedDecelerate)) { it } + fadeIn(tween(140)),
                exit = slideOutVertically(tween(180, easing = AospEasings.EmphasizedAccelerate)) { it } + fadeOut(tween(140)),
            ) {
                val pill = actionPill ?: lastActionPill ?: ActionPillState("info", "")
                val badgeBg = when {
                    pill.isRecording -> Color(0xFFD93025)
                    pill.isError -> colors.errorContainer
                    else -> colors.primaryContainer
                }
                val badgeFg = when {
                    pill.isRecording -> Color.White
                    pill.isError -> colors.onErrorContainer
                    else -> colors.onPrimaryContainer
                }
                Surface(
                    shape = if (dockFloating) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                    color = colors.surfaceContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 0.dp,
                ) {
                    AnimatedContent(
                        targetState = pill,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                        label = "action-pill-content",
                    ) { current ->
                        Row(
                            Modifier
                                .widthIn(max = 420.dp)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(badgeBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym(current.symbol, badgeFg, 18.dp, filled = true)
                            }
                            Text(
                                current.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (current.isRecording && screenRecording) {
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(Color(0xFFD93025))
                                        .clickable {
                                            actionPill = null
                                            host.background { host.controls.stopScreenRecord() }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Stop", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
            screenshotSnip?.let { snipBmp ->
                ScreenshotSnipOverlay(
                    bitmap = snipBmp,
                    onSave = { rect ->
                        val cb = screenshotOnSave
                        dismissScreenshotSnip()
                        cb?.invoke(rect)
                    },
                    onCancel = { dismissScreenshotSnip() },
                )
            }
            drag?.let { DragLayer(it) }
        }
    }

    @Composable
    private fun ScreenshotSnipOverlay(
        bitmap: Bitmap,
        onSave: (android.graphics.Rect?) -> Unit,
        onCancel: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        val img = remember(bitmap) { bitmap.asImageBitmap() }
        var pointerPos by remember { mutableStateOf<Offset?>(null) }
        var dragStart by remember { mutableStateOf<Offset?>(null) }
        var dragEnd by remember { mutableStateOf<Offset?>(null) }
        var viewSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        var dragging by remember { mutableStateOf(false) }

        val selLeft = if (dragStart != null && dragEnd != null) minOf(dragStart!!.x, dragEnd!!.x) else 0f
        val selTop = if (dragStart != null && dragEnd != null) minOf(dragStart!!.y, dragEnd!!.y) else 0f
        val selRight = if (dragStart != null && dragEnd != null) maxOf(dragStart!!.x, dragEnd!!.x) else 0f
        val selBottom = if (dragStart != null && dragEnd != null) maxOf(dragStart!!.y, dragEnd!!.y) else 0f
        val hasSelection = (selRight - selLeft) >= 12f && (selBottom - selTop) >= 12f

        fun toBitmapRect(): android.graphics.Rect? {
            if (!hasSelection || viewSize.width <= 0 || viewSize.height <= 0) return null
            val sx = bitmap.width.toFloat() / viewSize.width.toFloat()
            val sy = bitmap.height.toFloat() / viewSize.height.toFloat()
            return android.graphics.Rect(
                (selLeft * sx).roundToInt().coerceIn(0, bitmap.width - 1),
                (selTop * sy).roundToInt().coerceIn(0, bitmap.height - 1),
                (selRight * sx).roundToInt().coerceIn(1, bitmap.width),
                (selBottom * sy).roundToInt().coerceIn(1, bitmap.height),
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewSize = it }
                .pointerInput(bitmap) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val change = ev.changes.firstOrNull() ?: continue
                            val pos = change.position
                            pointerPos = pos
                            when (ev.type) {
                                PointerEventType.Press -> {
                                    dragStart = pos
                                    dragEnd = pos
                                    dragging = true
                                    change.consume()
                                }
                                PointerEventType.Move -> {
                                    if (dragging) {
                                        dragEnd = pos
                                        change.consume()
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (dragging) {
                                        dragEnd = pos
                                        dragging = false
                                        change.consume()
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            androidx.compose.foundation.Image(
                bitmap = img,
                contentDescription = "Screenshot capture",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
            )
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val scrim = Color.Black.copy(alpha = 0.48f)
                if (hasSelection) {
                    // Dim 4 strips around the selected cutout so the selection stays crystal clear.
                    drawRect(scrim, topLeft = Offset.Zero, size = androidx.compose.ui.geometry.Size(size.width, selTop))
                    drawRect(scrim, topLeft = Offset(0f, selBottom), size = androidx.compose.ui.geometry.Size(size.width, size.height - selBottom))
                    drawRect(scrim, topLeft = Offset(0f, selTop), size = androidx.compose.ui.geometry.Size(selLeft, selBottom - selTop))
                    drawRect(scrim, topLeft = Offset(selRight, selTop), size = androidx.compose.ui.geometry.Size(size.width - selRight, selBottom - selTop))
                    // Selection border + M3 corner handles
                    val strokeW = 2.dp.toPx()
                    drawRect(
                        color = colors.primary,
                        topLeft = Offset(selLeft, selTop),
                        size = androidx.compose.ui.geometry.Size(selRight - selLeft, selBottom - selTop),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW),
                    )
                    val handleLen = 18.dp.toPx().coerceAtMost(minOf(selRight - selLeft, selBottom - selTop) / 3f)
                    val handleW = 4.dp.toPx()
                    val cap = androidx.compose.ui.graphics.StrokeCap.Round
                    // Top-left
                    drawLine(Color.White, Offset(selLeft, selTop), Offset(selLeft + handleLen, selTop), handleW, cap)
                    drawLine(Color.White, Offset(selLeft, selTop), Offset(selLeft, selTop + handleLen), handleW, cap)
                    // Top-right
                    drawLine(Color.White, Offset(selRight, selTop), Offset(selRight - handleLen, selTop), handleW, cap)
                    drawLine(Color.White, Offset(selRight, selTop), Offset(selRight, selTop + handleLen), handleW, cap)
                    // Bottom-left
                    drawLine(Color.White, Offset(selLeft, selBottom), Offset(selLeft + handleLen, selBottom), handleW, cap)
                    drawLine(Color.White, Offset(selLeft, selBottom), Offset(selLeft, selBottom - handleLen), handleW, cap)
                    // Bottom-right
                    drawLine(Color.White, Offset(selRight, selBottom), Offset(selRight - handleLen, selBottom), handleW, cap)
                    drawLine(Color.White, Offset(selRight, selBottom), Offset(selRight, selBottom - handleLen), handleW, cap)
                } else {
                    drawRect(scrim)
                }
                // Crosshair '+' cursor at pointer location
                pointerPos?.let { p ->
                    val arm = 12.dp.toPx()
                    val halo = 3.5.dp.toPx()
                    val line = 1.8.dp.toPx()
                    drawLine(Color.Black.copy(alpha = 0.65f), Offset(p.x - arm, p.y), Offset(p.x + arm, p.y), halo, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(Color.Black.copy(alpha = 0.65f), Offset(p.x, p.y - arm), Offset(p.x, p.y + arm), halo, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(Color.White, Offset(p.x - arm, p.y), Offset(p.x + arm, p.y), line, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(Color.White, Offset(p.x, p.y - arm), Offset(p.x, p.y + arm), line, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            // Top hint pill
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 20.dp),
                shape = CircleShape,
                color = colors.surfaceContainer.copy(alpha = 0.94f),
                tonalElevation = 4.dp,
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Sym("photo_camera", colors.primary, 18.dp, filled = true)
                    val dimText = if (hasSelection) {
                        val r = toBitmapRect()
                        if (r != null) "${r.width()} × ${r.height()} px · Drag to adjust or Save"
                        else "Drag to select an area · Esc to cancel"
                    } else {
                        "Drag to select an area · Esc to cancel"
                    }
                    Text(dimText, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                }
            }
            // Bottom floating action bar (Save area / Full screen / Cancel)
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).blockPointer(),
                shape = CircleShape,
                color = colors.surfaceContainer.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasSelection) {
                        Row(
                            Modifier.clip(CircleShape).background(colors.primary)
                                .clickable { onSave(toBitmapRect()) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Sym("check", colors.onPrimary, 18.dp, filled = true)
                            Text("Save area", style = MaterialTheme.typography.labelLarge, color = colors.onPrimary)
                        }
                    }
                    Row(
                        Modifier.clip(CircleShape).background(colors.secondaryContainer)
                            .clickable { onSave(null) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Sym("crop_square", colors.onSecondaryContainer, 18.dp)
                        Text("Full screen", style = MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer)
                    }
                    Row(
                        Modifier.clip(CircleShape).background(colors.surfaceContainerHighest)
                            .clickable { onCancel() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Sym("close", colors.onSurface, 18.dp)
                        Text("Cancel", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    }
                }
            }
        }
    }

    // endregion

    // region status bar

    @Composable
    private fun StatusBar() {
        if (!shown || !showTopBar || trayInTaskbar) return
        val now = rememberNow(everyMs = 60_000L)
        val timeFmt = remember(context) { DateFormat.getTimeFormat(context) }
        val datePattern = remember { DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMd") }
        // Over the wallpaper: light text with a soft shadow.
        val style = MaterialTheme.typography.labelLarge.copy(color = Color.White,
            shadow = Shadow(Color(0x80000000), Offset(0f, 1f), 4f))
        var clock = remember { RectF() }
        var bell = remember { RectF() }
        var status = remember { RectF() }
        var live = remember { RectF() }
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(CircleShape)
                    .background(if (openPanel == "clock") Color.White.copy(alpha = .18f) else Color.Transparent)
                    .onScreen { clock = it }
                    .clickable { chrome.openBookPanel("clock", clock) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(timeFmt.format(now), style = style)
                if (clockShowDate) {
                    Text(DateFormat.format(datePattern, now).toString(), style = style)
                }
            }
            val apps = notifications.distinctBy { it.owner }.take(3)
            if (notificationIcons && apps.isNotEmpty()) {
                var anchor = remember { RectF() }
                Row(Modifier.clip(CircleShape).onScreen { anchor = it }.clickable { chrome.openBookPanel("notifications", anchor) }
                    .padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    apps.forEach { item ->
                        if (item.icon != null) DrawableIcon(item.icon, 16.dp) else Sym("notifications", Color.White, 16.dp)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (screenRecording) {
                val recTick = rememberNow(everyMs = 1_000L)
                val elapsedSec = remember(recTick, screenRecording) {
                    val start = PlasmaSystemControls.screenRecordingStartedAtMs()
                    if (start > 0L) ((android.os.SystemClock.elapsedRealtime() - start) / 1000L).coerceAtLeast(0L) else 0L
                }
                val recLabel = remember(elapsedSec) {
                    String.format(Locale.US, "%d:%02d", elapsedSec / 60L, elapsedSec % 60L)
                }
                Row(
                    Modifier.padding(end = 6.dp).height(24.dp).clip(CircleShape)
                        .background(Color(0xFFD93025))
                        .clickable { host.background { host.controls.stopScreenRecord() } }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
                    Text("REC $recLabel", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
            val media = BookLive.media
            AnimatedVisibility(liveActivity && media != null, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                Row(
                    Modifier.padding(end = 6.dp).height(28.dp).widthIn(max = 240.dp).clip(CircleShape)
                        .background(Color(0xE6101418))
                        .onScreen { live = it }
                        .clickable { chrome.openBookPanel("media", live) }
                        .padding(start = 4.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(20.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                        val art = BookLive.mediaArt
                        val icon = BookLive.mediaIcon
                        when {
                            art != null -> Image(remember(art) { art.asImageBitmap() }, null, Modifier.size(20.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            icon != null -> DrawableIcon(icon, 20.dp)
                            else -> Sym(if (media?.playing == true) "music_note" else "pause", colors.onPrimary, 14.dp)
                        }
                    }
                    Text(listOfNotNull(media?.title, media?.artist).joinToString(" · "), style = MaterialTheme.typography.labelLarge,
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(if (openPanel == "notifications") Color.White.copy(alpha = .18f) else Color.Transparent)
                    .onScreen { bell = it }
                    .clickable { chrome.openBookPanel("notifications", bell) },
                contentAlignment = Alignment.Center,
            ) { Sym(if (dnd) "notifications_off" else "notifications", Color.White, 18.dp, filled = notifications.isNotEmpty()) }
            Row(
                Modifier.padding(start = 4.dp).clip(CircleShape)
                    .background(if (openPanel == "quick" || openPanel == "internet") colors.primaryContainer else Color.Transparent)
                    .onScreen { status = it }
                    .clickable { chrome.openBookPanel("quick", status) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (openPanel == "quick" || openPanel == "internet") colors.onPrimaryContainer else Color.White
                if (dnd) Sym("do_not_disturb_on", tint, 16.dp, filled = true)
                if (tray.cellularVisible) Sym(cellularSymbol(tray.cellularLevel, tray.cellularNoService), tint, 16.dp)
                Sym(networkSymbol(tray.networkGlyph, tray.networkLevel), tint, 16.dp)
                AospHorizontalBattery(tray.battery, tray.charging, tint, height = 13.dp)
                if (tray.batteryPercentVisible) Text(percentText(tray.battery),
                    style = style.copy(color = tint, shadow = if (tint == Color.White) style.shadow else null))
            }
        }
    }

    private fun cellularSymbol(level: Float, noService: Boolean): String = when {
        noService || level <= 0.05f -> "signal_cellular_off"
        level < 0.42f -> "signal_cellular_alt_1_bar"
        level < 0.72f -> "signal_cellular_alt_2_bar"
        else -> "signal_cellular_alt"
    }

    private fun networkSymbol(glyph: Glyph, level: Float): String = when (glyph) {
        Glyph.AIRPLANE -> "airplanemode_active"
        Glyph.ETHERNET -> "lan"
        Glyph.WIFI_OFF -> "wifi_off"
        Glyph.WIFI -> when {
            level <= 0.05f -> "wifi_off"
            level < 0.42f -> "wifi_1_bar"
            level < 0.72f -> "wifi_2_bar"
            else -> "wifi"
        }
        Glyph.CELLULAR -> cellularSymbol(level, false)
        else -> "wifi"
    }

    private fun batterySymbol(level: Float, charging: Boolean): String {
        val pct = (level * 100f).toInt().coerceIn(0, 100)
        return if (charging) {
            when {
                pct >= 96 -> "battery_charging_full"
                pct >= 85 -> "battery_charging_90"
                pct >= 70 -> "battery_charging_80"
                pct >= 55 -> "battery_charging_60"
                pct >= 40 -> "battery_charging_50"
                pct >= 25 -> "battery_charging_30"
                else -> "battery_charging_20"
            }
        } else {
            when {
                pct >= 96 -> "battery_full"
                pct >= 82 -> "battery_6_bar"
                pct >= 68 -> "battery_5_bar"
                pct >= 52 -> "battery_4_bar"
                pct >= 36 -> "battery_3_bar"
                pct >= 20 -> "battery_2_bar"
                pct >= 8 -> "battery_1_bar"
                else -> "battery_0_bar"
            }
        }
    }

    @Composable
    private fun GlyphIconCompose(glyph: Glyph, tint: Color, level: Float, size: Dp = 16.dp) {
        val drawable = remember(glyph) { GlyphDrawable(glyph, 0, 1.6f, true) }
        androidx.compose.foundation.Canvas(Modifier.size(size)) {
            drawable.color = tint.toArgb()
            drawable.level01 = level
            drawIntoCanvas { canvas ->
                drawable.setBounds(0, 0, this.size.width.toInt(), this.size.height.toInt())
                drawable.draw(canvas.nativeCanvas)
            }
        }
    }
    // endregion

    // region taskbar

    @Composable
    private fun Dock() {
        if (!shown) return
        val colors = MaterialTheme.colorScheme
        val dockHeight = if (taskbarCompact) DOCK_COMPACT else DOCK
        val hidden = !alwaysShowTaskbar && dockCovered && !dockRevealed && !launcherOpen && openPanel != "taskbar" && drag == null
        val dockSpec = if (expressiveMotion) {
            spring<Dp>(dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS)
        } else {
            snap()
        }
        val offset by animateDpAsState(if (hidden) dockHeight + 8.dp else 0.dp, dockSpec, label = "dock")
        var bar = RectF()
        val activeDrag = drag
        val pinTarget = activeDrag != null &&
            (activeDrag.item is BookDragItem.App || activeDrag.item is BookDragItem.Shortcut) &&
            dockRect.contains(activeDrag.x, activeDrag.y)
        val contentAlign = when (taskbarAlignment) {
            "left" -> Alignment.CenterStart
            "right" -> Alignment.CenterEnd
            else -> Alignment.Center
        }
        val dockBg = if (pinTarget) colors.primaryContainer else colors.surfaceContainer.copy(alpha = dockOpacity / 100f)
        val hasMaxBookWindow = bookWindows.any { it.maximized && !it.minimized }
        val effectivelyFloating = dockFloating && !(dockAutoExpand && (dockExpandedState || hasMaxBookWindow))
        val effectsSpec = if (expressiveMotion) {
            spring<Float>(dampingRatio = 1.0f, stiffness = 1600f)
        } else {
            snap()
        }
        val fullBarHeight = dockHeight + (if (dockFloating) 10.dp else 0.dp)
        val barHeight by animateDpAsState(if (effectivelyFloating) dockHeight else fullBarHeight, dockSpec, label = "dock-h")
        val horizPad by animateDpAsState(if (effectivelyFloating) 16.dp else 0.dp, dockSpec, label = "dock-hpad")
        val bottomPad by animateDpAsState(if (effectivelyFloating) 8.dp else 0.dp, dockSpec, label = "dock-bpad")
        val cornerRad by animateDpAsState(if (effectivelyFloating) 28.dp else 0.dp, dockSpec, label = "dock-corner")
        val hairlineAlpha by animateFloatAsState(
            if (effectivelyFloating) 0f else 0.35f,
            effectsSpec,
            label = "dock-hairline",
        )
        val dockOuterModifier = Modifier.fillMaxWidth()
            .padding(
                start = horizPad.coerceAtLeast(0.dp),
                end = horizPad.coerceAtLeast(0.dp),
                bottom = bottomPad.coerceAtLeast(0.dp),
            )
            .height(barHeight.coerceAtLeast(1.dp))
            .offset { IntOffset(0, offset.roundToPx()) }
            .clip(RoundedCornerShape(cornerRad.coerceAtLeast(0.dp)))
            .background(dockBg)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            var lastToast by remember { mutableStateOf<DextopNotification?>(null) }
            var lastClip by remember { mutableStateOf<String?>(null) }
            if (clipboardToast != null) { lastClip = clipboardToast; lastToast = null }
            else if (toastNotification != null) { lastToast = toastNotification; lastClip = null }
            val toast = toastNotification ?: lastToast
            val clip = clipboardToast ?: if (toastNotification == null) lastClip else null
            val showToast = (toastNotification != null || clipboardToast != null) && openPanel != "quick" && openPanel != "notifications"
            val toastVis = remember { androidx.compose.animation.core.MutableTransitionState(false) }
            LaunchedEffect(showToast) { toastVis.targetState = showToast }
            AnimatedVisibility(
                visibleState = toastVis,
                modifier = Modifier.clipToBounds(),
                enter = slideInVertically(tween(220, easing = AospEasings.EmphasizedDecelerate)) { it } + fadeIn(tween(140)),
                exit = slideOutVertically(tween(180, easing = AospEasings.EmphasizedAccelerate)) { it } + fadeOut(tween(140)),
            ) {
                val toastShape = if (dockFloating) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
                if (clip != null) {
                    Row(
                        modifier = Modifier
                            .padding(end = 16.dp, bottom = if (dockFloating) 8.dp else 0.dp)
                            .widthIn(min = 210.dp, max = 340.dp)
                            .clip(toastShape)
                            .background(colors.surfaceContainer)
                            .clickable {
                                handler.removeCallbacks(hideClipboardToast)
                                clipboardToast = null
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Sym("content_copy", colors.onPrimaryContainer, 18.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Copied to clipboard",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (clip.isNotBlank()) {
                                Text(
                                    clip,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else toast?.let { item ->
                    Row(
                        modifier = Modifier
                            .padding(end = 16.dp, bottom = if (dockFloating) 8.dp else 0.dp)
                            .widthIn(min = 240.dp, max = 360.dp)
                            .clip(toastShape)
                            .background(colors.surfaceContainer)
                            .clickable {
                                handler.removeCallbacks(hideToast)
                                toastNotification = null
                                host.openNotification(item)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.icon != null) DrawableIcon(item.icon, 22.dp)
                            else Sym("notifications", colors.onPrimaryContainer, 18.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.title.ifBlank { item.app },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.text.isNotBlank()) {
                                Text(
                                    item.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        Box(
            dockOuterModifier
                .onScreen { bar = it; dockRect = it }
                .pointerButtons(onHover = { inside ->
                    handler.removeCallbacks(hideDock)
                    if (!inside && dockRevealed) handler.postDelayed(hideDock, 700L)
                })
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val x = bar.left + down.position.x
                        if (currentEvent.buttons.isSecondaryPressed) {
                            chrome.openBookPanel("taskbar", RectF(x - 1, bar.top, x + 1, bar.top))
                            return@awaitEachGesture
                        }
                        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                if (c.isConsumed) return@withTimeoutOrNull false
                                if (!c.pressed) return@withTimeoutOrNull true
                                if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    return@withTimeoutOrNull false
                                }
                            }
                            @Suppress("UNREACHABLE_CODE") true
                        }
                        if (released == null) chrome.openBookPanel("taskbar", RectF(x - 1, bar.top, x + 1, bar.top))
                    }
                },
            contentAlignment = contentAlign,
        ) {
            Row(
                Modifier.padding(start = 20.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LauncherButton()
                VerticalDivider(Modifier.height(24.dp).padding(horizontal = 8.dp), color = colors.outlineVariant)
                val pinned = if (taskbarShowPinned) tasks.filter { it.pinned } else emptyList()
                val others = tasks.filter { !it.pinned || (!taskbarShowPinned && it.windows.isNotEmpty()) }
                pinned.forEach { entry -> androidx.compose.runtime.key("p:${entry.packageName}") { DockItem(entry) } }
                if (pinned.isNotEmpty() && others.isNotEmpty()) {
                    VerticalDivider(Modifier.height(24.dp).padding(horizontal = 8.dp), color = colors.outlineVariant)
                }
                others.forEach { entry -> androidx.compose.runtime.key("o:${entry.packageName}") { DockItem(entry) } }
                if (bookWindows.isNotEmpty()) {
                    if (pinned.isNotEmpty() || others.isNotEmpty()) {
                        VerticalDivider(Modifier.height(24.dp).padding(horizontal = 8.dp), color = colors.outlineVariant)
                    }
                    DockBookWindows()
                }
            }
            Row(
                Modifier.align(if (taskbarAlignment == "right") Alignment.CenterStart else Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DockSystemTray(Modifier.fillMaxHeight())
                val privacyActive = cameraInUse || micInUse
                val peekMode = when {
                    screenRecording -> "rec"
                    privacyActive -> "privacy"
                    taskbarShowDesktopBtn -> "peek"
                    else -> "none"
                }
                AnimatedVisibility(
                    visible = peekMode != "none",
                    enter = fadeIn(tween(180)) + expandHorizontally(tween(220, easing = AospEasings.EmphasizedDecelerate)),
                    exit = fadeOut(tween(150)) + shrinkHorizontally(tween(180, easing = AospEasings.EmphasizedAccelerate)),
                ) {
                    var peekHovered by remember { mutableStateOf(false) }
                    AnimatedContent(
                        targetState = peekMode,
                        transitionSpec = {
                            (fadeIn(tween(180)) + androidx.compose.animation.scaleIn(tween(200, easing = AospEasings.EmphasizedDecelerate), initialScale = 0.78f)) togetherWith
                                (fadeOut(tween(140)) + androidx.compose.animation.scaleOut(tween(160, easing = AospEasings.EmphasizedAccelerate), targetScale = 0.78f))
                        },
                        label = "dock-peek-rec",
                    ) { mode ->
                        when (mode) {
                            "rec" -> {
                                Box(
                                    Modifier.width(28.dp).fillMaxHeight().padding(vertical = 6.dp)
                                        .clip(CircleShape)
                                        .background(if (peekHovered) Color(0xFFE53935) else Color(0xFFD93025))
                                        .pointerButtons(onHover = { peekHovered = it })
                                        .clickable { host.background { host.controls.stopScreenRecord() } },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
                                }
                            }
                            "privacy" -> {
                                Row(
                                    Modifier.fillMaxHeight().padding(vertical = 6.dp)
                                        .clip(CircleShape)
                                        .background(if (peekHovered) Color(0xFF28A745) else Color(0xFF1E8E3E))
                                        .pointerButtons(onHover = { peekHovered = it })
                                        .clickable { panel.onShowDesktopClicked() }
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (cameraInUse) Sym("photo_camera", Color.White, 14.dp, filled = true)
                                    if (micInUse) Sym("mic", Color.White, 14.dp, filled = true)
                                }
                            }
                            else -> {
                                Box(
                                    Modifier.width(28.dp).fillMaxHeight().padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (peekHovered) colors.onSurface.copy(alpha = 0.14f) else Color.Transparent)
                                        .pointerButtons(onHover = { peekHovered = it })
                                        .clickable { panel.onShowDesktopClicked() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        Modifier.width(2.dp).height(20.dp).clip(CircleShape)
                                            .background(colors.outlineVariant.copy(alpha = if (peekHovered) 0.9f else 0.55f)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    @Composable
    private fun DockSystemTray(modifier: Modifier = Modifier) {
        val colors = MaterialTheme.colorScheme
        val now = rememberNow(everyMs = if (clockShowSeconds) 1_000L else 60_000L)
        val iconSize = if (taskbarCompact) 18.dp else 20.dp
        val buttonShape = RoundedCornerShape(16.dp)
        val hoverSpec = if (expressiveMotion) {
            spring<Color>(dampingRatio = 1.0f, stiffness = 1400f)
        } else {
            snap()
        }
        var status = remember { RectF() }
        var hovered by remember { mutableStateOf(false) }
        val is24h = remember(context) { DateFormat.is24HourFormat(context) }
        val locale = remember { Locale.getDefault() }
        val secondsFmt = remember(is24h, locale) {
            java.text.SimpleDateFormat(if (is24h) "HH:mm:ss" else "h:mm:ss a", locale)
        }
        val timeFmt = remember(context, is24h, locale) { DateFormat.getTimeFormat(context) }
        val datePattern = remember(locale) { DateFormat.getBestDateTimePattern(locale, "MMMd") }
        val panelOpen = openPanel == "quick" || openPanel == "internet" || openPanel == "notifications" || openPanel == "power"
        val bg by androidx.compose.animation.animateColorAsState(
            when {
                panelOpen -> colors.primaryContainer
                hovered -> colors.onSurface.copy(alpha = 0.10f)
                else -> Color.Transparent
            }, hoverSpec, label = "tray-unified-bg",
        )
        val tint = if (panelOpen) colors.onPrimaryContainer else colors.onSurface
        val hPad = if (taskbarCompact) 12.dp else 14.dp
        val timeText = if (clockShowSeconds) secondsFmt.format(now) else timeFmt.format(now)
        val dateText = DateFormat.format(datePattern, now).toString()

        Row(
            modifier
                .fillMaxHeight()
                .clip(buttonShape)
                .background(bg)
                .onScreen { status = it }
                .pointerButtons(onHover = { hovered = it })
                .clickable { chrome.openBookPanel("quick", status) }
                .padding(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (notificationIcons && notifications.isNotEmpty()) {
                Row(
                    Modifier.clip(CircleShape)
                        .background(if (panelOpen) colors.primary else colors.primaryContainer)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Sym(
                        if (dnd) "notifications_off" else "notifications",
                        if (panelOpen) colors.onPrimary else colors.onPrimaryContainer,
                        14.dp,
                        filled = true,
                    )
                    Text(
                        notifications.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (panelOpen) colors.onPrimary else colors.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (dnd) Sym("do_not_disturb_on", tint, iconSize, filled = true)
            if (tray.cellularVisible) {
                Sym(cellularSymbol(tray.cellularLevel, tray.cellularNoService), tint, iconSize)
            }
            Sym(networkSymbol(tray.networkGlyph, tray.networkLevel), tint, iconSize)
            AospHorizontalBattery(tray.battery, tray.charging, tint, height = if (taskbarCompact) 13.dp else 15.dp)
            if (tray.batteryPercentVisible) {
                Text(
                    percentText(tray.battery),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = tint,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    timeText,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = tint,
                    maxLines = 1,
                    softWrap = false,
                )
                if (clockShowDate) {
                    Text(
                        dateText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = tint.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }

    @Composable
    private fun LauncherButton() {
        val colors = MaterialTheme.colorScheme
        val shape = if (launcherOpen) MaterialShapes.Cookie9Sided.toShape() else CircleShape
        val scaleSpec = if (expressiveMotion) spring<Float>(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS) else snap()
        val scale by animateFloatAsState(if (launcherOpen) 1.08f else 1f, scaleSpec, label = "launcher")
        val spinAngle by animateFloatAsState(
            targetValue = if (launcherOpen) 45f else 0f,
            animationSpec = scaleSpec,
            label = "launcher-angle",
        )
        var anchor = remember { RectF() }
        var hovered by remember { mutableStateOf(false) }
        Box(
            Modifier.size(44.dp).scale(scale)
                .onScreen { anchor = it; launcherRect = it }
                .pointerButtons(onHover = { hovered = it })
                .clickable { panel.onLauncherClicked(anchor) },
            contentAlignment = Alignment.Center,
        ) {
            // Only the highlight shape rotates when App Menu is open; inner SVG stays upright.
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { rotationZ = spinAngle }
                    .clip(shape)
                    .background(if (launcherOpen) colors.primary else if (hovered) colors.onSurface.copy(alpha = .1f) else Color.Transparent),
            )
            val tint = if (launcherOpen) colors.onPrimary else colors.onSurface
            Box(Modifier.size(26.dp)) {
                Sym("apps", tint, 22.dp)
                Sym("search", tint, 14.dp, modifier = Modifier.align(Alignment.BottomEnd).background(
                    if (launcherOpen) colors.primary else colors.surfaceContainer, CircleShape))
            }
        }
    }

    @Composable
    private fun DockItem(entry: PanelTask) {
        val colors = MaterialTheme.colorScheme
        val running = entry.windows.isNotEmpty()
        var anchor = remember { RectF() }
        var hovered by remember { mutableStateOf(false) }
        val indicator by animateDpAsState(when {
            entry.active -> 16.dp
            running -> 6.dp
            else -> 0.dp
        }, if (expressiveMotion) MaterialTheme.motionScheme.fastSpatialSpec() else snap(), label = "indicator")
        val lift by animateFloatAsState(if (hovered) 1.08f else 1f, if (expressiveMotion) MaterialTheme.motionScheme.fastSpatialSpec() else snap(), label = "lift")
        val showLabel = taskbarShowLabels && running
        Column(Modifier.padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .then(if (showLabel) Modifier.height(44.dp).widthIn(min = 44.dp, max = 168.dp) else Modifier.size(44.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (hovered || entry.active) colors.onSurface.copy(alpha = if (entry.active) .12f else .08f) else Color.Transparent)
                    .onScreen { anchor = it; iconRects[entry.packageName] = it }
                    .pointerButtons(
                        onSecondary = { hideTooltip(); cancelHoverPreview(immediate = true); panel.onTaskContextMenu(entry, anchor) },
                        onTertiary = { cancelHoverPreview(immediate = true); panel.onTaskMiddleClicked(entry) },
                        onHover = { inside ->
                            hovered = inside
                            if (inside) {
                                if (running) scheduleHoverPreview(entry, anchor) else showTooltip(entry.label, anchor)
                            } else {
                                hideTooltip()
                                if (running) cancelHoverPreview(immediate = false)
                            }
                        },
                    )
                    .combinedClickable(
                        onLongClick = { hideTooltip(); cancelHoverPreview(immediate = true); panel.onTaskContextMenu(entry, anchor) },
                        onClick = { hideTooltip(); cancelHoverPreview(immediate = true); panel.onTaskClicked(entry, anchor) },
                    )
                    .padding(horizontal = if (showLabel) 10.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (showLabel) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DrawableIcon(entry.icon, 24.dp, 255, Modifier.scale(lift))
                        Text(
                            entry.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                    }
                } else {
                    DrawableIcon(entry.icon, 34.dp, if (running || entry.pinned) 255 else 160, Modifier.scale(lift))
                }
            }
            Box(Modifier.padding(top = 2.dp).height(3.dp).width(indicator.coerceAtLeast(0.dp)).clip(CircleShape)
                .background(if (entry.active) colors.primary else colors.onSurfaceVariant))
        }
    }
    // endregion

    // region launcher

    @Composable
    internal fun Launcher() {
        val colors = MaterialTheme.colorScheme
        val query = launcherQuery
        var expanded by remember { mutableStateOf(BookStore.flag(context, BookStore.LAUNCHER_EXPANDED, false)) }
        var filterTab by remember { mutableStateOf("all") } // "all", "pinned", "running"
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            launcherQuery = ""
            launcherSelectedIndex = -1
            launcherPinned = BookStore.launcherPinned(context)
            // Only auto-focus the search box when a hardware keyboard is attached; on touch-only
            // tablets auto-focus pops up the IME and fights with tapping apps in the grid.
            val cfg = context.resources.configuration
            val hasHardKeyboard = cfg.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS &&
                cfg.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO
            if (hasHardKeyboard) {
                runCatching { focusRequester.requestFocus() }
            }
        }
        val gridState = rememberLazyGridState()
        val calcResult = remember(query) { if (query.isNotBlank()) PlasmaSearch.calculate(query) else null }
        val allSorted = remember(appsTick) { launcher.apps().sortedBy { it.label.lowercase() } }
        val runningPkgs = remember(tasks) { tasks.filter { it.windows.isNotEmpty() }.map { it.packageName }.toSet() }
        val pinnedApps = remember(query, filterTab, launcherPinned, allSorted) {
            if (query.isNotBlank() || filterTab == "running") emptyList()
            else launcherPinned.mapNotNull { pkg -> allSorted.firstOrNull { it.packageName == pkg } }
        }
        val apps = remember(query, filterTab, appsTick, launcherPinned, allSorted, runningPkgs) {
            when {
                query.isNotBlank() -> PlasmaSearch.apps(launcher, query)
                filterTab == "pinned" -> emptyList()
                filterTab == "running" -> allSorted.filter { it.packageName in runningPkgs }
                else -> {
                    val pinnedSet = launcherPinned.toSet()
                    allSorted.filterNot { it.packageName in pinnedSet }
                }
            }
        }
        val totalVisibleApps = pinnedApps.size + apps.size
        val calcSelectableIdx = if (query.isNotBlank() && calcResult != null) totalVisibleApps else -1
        val googleSelectableIdx = if (query.isNotBlank()) totalVisibleApps + (if (calcResult != null) 1 else 0) else -1
        LaunchedEffect(launcherSelectedIndex) {
            if (launcherSelectedIndex in 0 until totalVisibleApps) {
                runCatching { gridState.animateScrollToItem(launcherSelectedIndex) }
            }
        }
        fun open(app: PlasmaApp) {
            launcher.dismissPopup()
            launcher.launch(app.packageName)
        }
        val d = drag
        val away = d != null && !launcherBounds.contains(d.x, d.y)
        val fade by animateFloatAsState(if (away) 0f else 1f, label = "launcher-fade")
        val launcherAlign = when (taskbarAlignment) {
            "left" -> Alignment.BottomStart
            "right" -> Alignment.BottomEnd
            else -> Alignment.BottomCenter
        }
        val launcherEdgePadding = when (taskbarAlignment) {
            "left" -> PaddingValues(start = 12.dp)
            "right" -> PaddingValues(end = 12.dp)
            else -> PaddingValues(0.dp)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(launcherEdgePadding), contentAlignment = launcherAlign) {
            val availableWidth = (maxWidth - PANEL_SHADOW * 2).coerceAtLeast(0.dp)
            val targetWidth = if (expanded) minOf(840.dp, availableWidth)
            else minOf(560.dp, availableWidth * .88f)
            val launcherWidth by animateDpAsState(
                targetWidth,
                MaterialTheme.motionScheme.defaultSpatialSpec(),
                label = "launcher-width",
            )
            val launcherEntrance = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                launcherEntrance.animateTo(1f, tween(220, easing = AospEasings.EmphasizedDecelerate))
            }
            Box(
                Modifier
                    .padding(start = PANEL_SHADOW, end = PANEL_SHADOW, top = PANEL_SHADOW, bottom = 0.dp)
                    .alpha(fade)
                    .slideFromBehind(progress = { launcherEntrance.value }, fromBottom = true),
            ) {
                Surface(
                    modifier = Modifier.width(launcherWidth.coerceAtLeast(0.dp))
                        .height((launcherHeightDp.dp - PANEL_SHADOW).coerceAtLeast(0.dp))
                        .blockPointer()
                        .onScreen { launcherBounds = it },
                    shape = if (dockFloating) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                    color = colors.surfaceContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        // AOSP Top Search Pill Bar + Filter Strip
                        Column(
                            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextField(
                                    value = query,
                                    onValueChange = { launcherQuery = it; launcherSelectedIndex = -1 },
                                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                                    singleLine = true,
                                    shape = CircleShape,
                                    placeholder = { Text("Search apps & web...") },
                                    leadingIcon = { Sym("search", colors.onSurfaceVariant, 22.dp) },
                                    trailingIcon = if (query.isNotEmpty()) {
                                        { BookIconButton("close", { launcherQuery = "" }, size = 32.dp, tint = colors.onSurfaceVariant) }
                                    } else null,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = { submitLauncherQuery() }),
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = colors.surfaceContainerHighest,
                                        unfocusedContainerColor = colors.surfaceContainerHighest,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent,
                                    ),
                                )
                                BookIconButton(
                                    if (expanded) "expand_more" else "expand_less",
                                    onClick = {
                                        expanded = !expanded
                                        BookStore.setFlag(context, BookStore.LAUNCHER_EXPANDED, expanded)
                                    },
                                    size = 48.dp,
                                    container = colors.surfaceContainerHighest,
                                    tint = colors.onSurface,
                                )
                            }

                            // AOSP M3E Filter Chips (All / Pinned / Running)
                            if (query.isBlank()) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    listOf(
                                        Triple("all", "apps", "All apps (${allSorted.size})"),
                                        Triple("pinned", "keep", "Pinned (${launcherPinned.size})"),
                                        Triple("running", "filter_none", "Running (${runningPkgs.size})"),
                                    ).forEach { (id, sym, label) ->
                                        val selectedTab = filterTab == id
                                        val chipBg by androidx.compose.animation.animateColorAsState(
                                            if (selectedTab) colors.primaryContainer else colors.surfaceContainerHigh,
                                            AospMotion.effectsFast(),
                                            label = "launcher-tab-bg-$id",
                                        )
                                        val chipFg by androidx.compose.animation.animateColorAsState(
                                            if (selectedTab) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                            AospMotion.effectsFast(),
                                            label = "launcher-tab-fg-$id",
                                        )
                                        Row(
                                            Modifier.clip(CircleShape)
                                                .background(chipBg)
                                                .clickable { filterTab = id; launcherSelectedIndex = -1 }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Sym(sym, chipFg, 15.dp, filled = selectedTab)
                                            Text(label, style = MaterialTheme.typography.labelMedium, color = chipFg, maxLines = 1)
                                        }
                                    }
                                }
                            }

                            // Instant KRunner-style Calculator Result Card with M3E spring reveal
                            AnimatedVisibility(
                                visible = calcResult != null,
                                enter = fadeIn(spring(dampingRatio = M3ExpressiveMotion.DEFAULT_EFFECTS_DAMPING, stiffness = M3ExpressiveMotion.DEFAULT_EFFECTS_STIFFNESS)) +
                                    androidx.compose.animation.expandVertically(spring(dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS)),
                                exit = fadeOut(spring(dampingRatio = M3ExpressiveMotion.FAST_EFFECTS_DAMPING, stiffness = M3ExpressiveMotion.FAST_EFFECTS_STIFFNESS)) +
                                    androidx.compose.animation.shrinkVertically(spring(dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS)),
                            ) {
                                calcResult?.let { result ->
                                    val calcSelected = launcherSelectedIndex == calcSelectableIdx && calcSelectableIdx >= 0
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                                            .background(colors.primaryContainer)
                                            .then(if (calcSelected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(20.dp)) else Modifier)
                                            .clickable {
                                                launcher.copyToClipboard(result)
                                                launcher.dismissPopup()
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(Modifier.size(36.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                                            Sym("calculate", colors.onPrimary, 20.dp)
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text("= $result", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
                                            Text("Click to copy result", style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer.copy(alpha = 0.78f))
                                        }
                                        Sym("content_copy", colors.onPrimaryContainer, 18.dp)
                                    }
                                }
                            }
                        }

                        // App Grid
                        if (totalVisibleApps == 0) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        Modifier.size(56.dp).clip(CircleShape).background(colors.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Sym(
                                            when {
                                                query.isNotBlank() -> "search_off"
                                                filterTab == "pinned" -> "keep"
                                                filterTab == "running" -> "filter_none"
                                                else -> "apps"
                                            },
                                            colors.onSurfaceVariant,
                                            26.dp,
                                        )
                                    }
                                    Text(
                                        when {
                                            query.isNotBlank() -> tr("uiNoMatchingApps")
                                            filterTab == "pinned" -> "No pinned apps yet"
                                            filterTab == "running" -> "No apps running"
                                            else -> tr("uiNoMatchingApps")
                                        },
                                        color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            }
                        } else {
                            launcherGridCols = ((targetWidth.value - 28f) / 100f).toInt().coerceAtLeast(1)
                            key(expanded, filterTab) {
                                LazyVerticalGrid(
                                    GridCells.Adaptive(100.dp),
                                    Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 4.dp),
                                    state = gridState,
                                ) {
                                    if (pinnedApps.isNotEmpty()) {
                                        item(key = "pinned-header", span = { GridItemSpan(maxLineSpan) }) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp, bottom = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Sym("keep", colors.primary, 14.dp, filled = true)
                                                Text("Pinned", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                            }
                                        }
                                        itemsIndexed(pinnedApps, key = { _, app -> "pin:${app.packageName}" }) { idx, app ->
                                            AppCell(app, selected = launcherSelectedIndex == idx) { open(app) }
                                        }
                                        if (apps.isNotEmpty()) {
                                            item(key = "all-header", span = { GridItemSpan(maxLineSpan) }) {
                                                Row(
                                                    Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Sym("apps", colors.onSurfaceVariant, 14.dp)
                                                    Text("All apps", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    }
                                    itemsIndexed(apps, key = { _, app -> app.packageName }) { idx, app ->
                                        val flatIdx = pinnedApps.size + idx
                                        AppCell(app, selected = launcherSelectedIndex == flatIdx) { open(app) }
                                    }
                                }
                            }
                        }

                        // Bottom "Search in Google" card whenever filtering with search
                        AnimatedVisibility(visible = query.isNotBlank()) {
                            val googleSelected = launcherSelectedIndex == googleSelectableIdx && googleSelectableIdx >= 0
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 10.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (googleSelected) colors.primaryContainer else colors.secondaryContainer)
                                    .then(if (googleSelected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(20.dp)) else Modifier)
                                    .clickable { openGoogleSearch(query) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape)
                                        .background(if (googleSelected) colors.primary else colors.onSecondaryContainer.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Sym("search", if (googleSelected) colors.onPrimary else colors.onSecondaryContainer, 20.dp)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Search \"$query\" in Google",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (googleSelected) colors.onPrimaryContainer else colors.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "Opens in browser",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = (if (googleSelected) colors.onPrimaryContainer else colors.onSecondaryContainer).copy(alpha = 0.78f),
                                    )
                                }
                                Sym("open_in_new", if (googleSelected) colors.onPrimaryContainer else colors.onSecondaryContainer, 18.dp)
                            }
                        }

                    }
                }
            }
        }
    }

    private fun appMenu(app: PlasmaApp, x: Float, y: Float) {
        val menuPinned = app.packageName in launcherPinned
        val pinned = launcher.isPinned(app.packageName)
        val onDesktop = shortcuts.any { it.packageName == app.packageName }
        launcher.showMenu(listOf(
            MenuItem(app.label, header = true),
            MenuItem(tr("uiOpen"), Glyph.OPEN_EXTERNAL) { launcher.launch(app.packageName) },
            MenuItem(if (menuPinned) "Unpin" else "Pin", Glyph.PIN, checked = menuPinned) {
                launcherPinned = BookStore.toggleLauncherPinned(context, app.packageName)
            },
            MenuItem(if (pinned) tr("uiUnpinFromTaskbar") else tr("uiPinToTaskbar"), Glyph.PIN) {
                launcher.setPinned(app.packageName, !pinned)
                refresh()
            },
            MenuItem(if (onDesktop) tr("uiRemoveFromDesktop") else tr("uiAddToDesktop"), Glyph.DESKTOP) {
                if (onDesktop) BookStore.removeShortcut(context, app.packageName) else addShortcut(app.packageName, null)
            },
            MenuItem(tr("uiAppInfo"), Glyph.INFO, separatorBefore = true) { launcher.openAppInfo(app.packageName) },
        ), x, y)
    }

    @Composable
    private fun AppCell(app: PlasmaApp, selected: Boolean = false, open: () -> Unit) {
        var hovered by remember { mutableStateOf(false) }
        val colors = MaterialTheme.colorScheme
        val dragged = (drag?.item as? BookDragItem.App)?.app?.packageName == app.packageName
        val hoverScale by animateFloatAsState(
            if (hovered || selected) 1.07f else 1f,
            if (expressiveMotion) spring(dampingRatio = 0.6f, stiffness = 900f) else snap(),
            label = "app-cell-scale",
        )
        val pinned = launcher.isPinned(app.packageName) || app.packageName in launcherPinned
        Column(
            Modifier.padding(4.dp).clip(RoundedCornerShape(20.dp))
                .background(
                    when {
                        selected -> colors.primaryContainer
                        hovered -> colors.secondaryContainer.copy(alpha = 0.55f)
                        else -> Color.Transparent
                    }
                )
                .then(if (selected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(20.dp)) else Modifier)
                .alpha(if (dragged) .35f else 1f)
                .pointerButtons(onHover = { hovered = it })
                .bookDrag(item = { BookDragItem.App(app) }, onTap = open, onMenu = { x, y -> appMenu(app, x, y) },
                    holdFirst = false, initialPass = false, grab = { appGrab() })
                .padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val iconDp = when (desktopIconSize) {
                "small" -> 42.dp
                "large" -> 60.dp
                else -> 52.dp
            }
            Box(contentAlignment = Alignment.TopEnd) {
                DrawableIcon(app.icon, iconDp, modifier = Modifier.scale(hoverScale))
                if (pinned) {
                    Box(
                        Modifier.size(18.dp).clip(CircleShape)
                            .background(colors.primaryContainer)
                            .border(1.5.dp, colors.surfaceContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Sym("keep", colors.onPrimaryContainer, 11.dp, filled = true)
                    }
                }
            }
            Text(app.label, style = MaterialTheme.typography.labelMedium, color = colors.onSurface, maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
    // endregion

    // region desktop grid

    private val cell get() = CELL.value * density
    private fun gridLeft() = area.left + GRID_MARGIN.value * density
    private fun gridTop() = area.top + topInset + 8 * density
    private fun gridColumns() = ((area.width() - 2 * GRID_MARGIN.value * density) / cell).toInt().coerceAtLeast(1)
    private fun gridRows() = ((area.bottom - dockHeight - 8 * density - gridTop()) / cell).toInt().coerceAtLeast(1)
    private fun spotOrigin(spot: GridSpot) = IntOffset((gridLeft() + spot.column * cell).roundToInt(), (gridTop() + spot.row * cell).roundToInt())

    /** The grid cell whose area holds a screen point (clamped to the grid). */
    private fun cellAt(x: Float, y: Float) = GridSpot(
        ((x - gridLeft()) / cell).toInt().coerceIn(0, gridColumns() - 1),
        ((y - gridTop()) / cell).toInt().coerceIn(0, gridRows() - 1),
    )

    /** The pointer holds an app icon at its centre, a little above the label. */
    private fun appGrab() = Offset(cell / 2f, cell * .4f)

    private fun spanOf(info: AppWidgetProviderInfo): Pair<Int, Int> {
        val cellDp = CELL.value
        val w = if (info.targetCellWidth > 0) info.targetCellWidth else ceil((info.minWidth / density + 16) / cellDp).toInt()
        val h = if (info.targetCellHeight > 0) info.targetCellHeight else ceil((info.minHeight / density + 16) / cellDp).toInt()
        return w.coerceIn(1, gridColumns()) to h.coerceIn(1, gridRows())
    }

    private fun minSpanOf(info: AppWidgetProviderInfo): Pair<Int, Int> {
        val cellDp = CELL.value
        val w = ceil(((if (info.minResizeWidth > 0) info.minResizeWidth else info.minWidth) / density + 16) / cellDp).toInt()
        val h = ceil(((if (info.minResizeHeight > 0) info.minResizeHeight else info.minHeight) / density + 16) / cellDp).toInt()
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    private fun addShortcut(packageName: String, at: GridSpot?) {
        if (!desktopIcons) BookStore.setFlag(context, BookStore.DESKTOP_ICONS, true)
        val wanted = at ?: GridSpot(gridColumns() - 1, 0)
        val spot = BookStore.freeSpot(wanted, BookStore.taken(context, packageName), gridColumns(), gridRows()) ?: return
        BookStore.placeShortcut(context, packageName, spot)
    }

    /** Binds [info] and puts it at [at] (or the first free spot); opens its configuration when it needs one. */
    fun addWidget(info: AppWidgetProviderInfo, at: GridSpot?) {
        val (columns, rows) = spanOf(info)
        val wanted = at?.copy(columns = columns, rows = rows) ?: GridSpot(0, 0, columns, rows)
        val spot = BookStore.freeSpot(wanted, BookStore.taken(context), gridColumns(), gridRows()) ?: run {
            chrome.log("no room for widget ${info.provider}")
            return
        }
        val id = appWidgets.bind(info) ?: return
        BookStore.placeWidget(context, id, spot)
        if (appWidgets.needsConfiguration(info)) appWidgets.configure(id)
    }

    private fun removeWidget(id: Int) {
        BookStore.removeWidget(context, id)
        appWidgets.delete(id)
    }

    @Composable
    private fun Desktop() {
        if (!shown) return
        // Read again with the task list: Linux applications arrive after Android's.
        val colors = MaterialTheme.colorScheme
        val apps = remember(shortcuts, appsTick) {
            launcher.apps().associateBy { it.packageName }
        }
        Box(Modifier.fillMaxSize()) {
            if (wallpaperDim > 0) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = wallpaperDim / 100f)))
            }
            // While a widget is being resized, a click anywhere else on the desktop ends it.
            if (resizing != null) Box(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { resizing = null; resizeSpot = null }
            })
            widgets.forEach { widget -> androidx.compose.runtime.key("w${widget.appWidgetId}") { DesktopWidgetItem(widget) } }
            if (desktopIcons) shortcuts.forEach { shortcut ->
                val app = apps[shortcut.packageName] ?: return@forEach
                androidx.compose.runtime.key("s${shortcut.packageName}") { DesktopIcon(app, shortcut) }
            }
        }
    }

    /** An item's position, springing to [target] (and from where it was dropped). */
    @Composable
    private fun animatedOrigin(key: Any, target: IntOffset): IntOffset {
        val anim = remember(key) { Animatable(landing.remove(key) ?: target, IntOffset.VectorConverter) }
        LaunchedEffect(target) {
            landing.remove(key)?.let { anim.snapTo(it) }
            if (expressiveMotion) anim.animateTo(target, spring(dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING, stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS)) else anim.snapTo(target)
        }
        return anim.value
    }

    @Composable
    private fun DesktopIcon(app: PlasmaApp, shortcut: DesktopShortcut) {
        var hovered by remember { mutableStateOf(false) }
        val origin = animatedOrigin(shortcut.packageName, spotOrigin(shortcut.spot))
        val dragged = (drag?.item as? BookDragItem.Shortcut)?.app?.packageName == app.packageName
        Column(
            Modifier.offset { origin }.width(CELL).heightIn(min = CELL)
                .alpha(if (dragged) 0f else 1f)
                .padding(2.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (hovered) Color.White.copy(alpha = .14f) else Color.Transparent)
                .pointerButtons(onHover = { hovered = it })
                .bookDrag(item = { BookDragItem.Shortcut(app, shortcut.spot) }, onTap = { launcher.launch(app.packageName) },
                    onMenu = { x, y -> shortcutMenu(app, x, y) }, holdFirst = false, initialPass = false, grab = { appGrab() })
                .padding(horizontal = 2.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val iconDp = when (desktopIconSize) {
                "small" -> 40.dp
                "large" -> 56.dp
                else -> 48.dp
            }
            DrawableIcon(app.icon, iconDp)
            WallpaperText(app.label)
        }
    }

    private fun shortcutMenu(app: PlasmaApp, x: Float, y: Float) {
        val pinned = launcher.isPinned(app.packageName)
        launcher.showMenu(listOf(
            MenuItem(app.label, header = true),
            MenuItem(tr("uiOpen"), Glyph.OPEN_EXTERNAL) { launcher.launch(app.packageName) },
            MenuItem(if (pinned) tr("uiUnpinFromTaskbar") else tr("uiPinToTaskbar"), Glyph.PIN) {
                launcher.setPinned(app.packageName, !pinned)
                refresh()
            },
            MenuItem(tr("uiRemoveFromDesktop"), Glyph.CLOSE) { BookStore.removeShortcut(context, app.packageName) },
            MenuItem(tr("uiAppInfo"), Glyph.INFO, separatorBefore = true) { launcher.openAppInfo(app.packageName) },
        ), x, y)
    }

    @Composable
    private fun DesktopWidgetItem(widget: DesktopWidget) {
        val view = remember(widget.appWidgetId) { appWidgets.view(widget.appWidgetId) }
        val spot = (if (resizing == widget.appWidgetId) resizeSpot else null) ?: widget.spot
        val origin = animatedOrigin(widget.appWidgetId, spotOrigin(spot))
        // The size springs from cell to cell while a handle is dragged.
        val widthDp by animateDpAsState(CELL * spot.columns, spring(dampingRatio = .85f, stiffness = Spring.StiffnessMedium), label = "w")
        val heightDp by animateDpAsState(CELL * spot.rows, spring(dampingRatio = .85f, stiffness = Spring.StiffnessMedium), label = "h")
        LaunchedEffect(spot.columns, spot.rows) {
            appWidgets.resize(widget.appWidgetId, CELL.value * spot.columns - 16, CELL.value * spot.rows - 16)
        }
        val dragged = (drag?.item as? BookDragItem.Widget)?.appWidgetId == widget.appWidgetId
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.offset { origin }.size(widthDp, heightDp).alpha(if (dragged) 0f else 1f)
                .bookDrag(item = { BookDragItem.Widget(widget.appWidgetId, widget.spot, view?.let(::snapshot)) }, onTap = null,
                    onMenu = { x, y -> widgetMenu(widget, x, y) }, holdFirst = true, initialPass = true,
                    grab = { local -> local })
                .padding(8.dp),
        ) {
            if (view != null) {
                AndroidView(factory = { (view.parent as? android.view.ViewGroup)?.removeView(view); view },
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)))
            } else {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer), contentAlignment = Alignment.Center) {
                    Text(tr("uiCanTLoadWidget"), color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }
        if (resizing == widget.appWidgetId) ResizeFrame(widget, origin, widthDp, heightDp)
    }

    /**
     * Resizing a widget: an outline with a handle in the middle of each edge. Dragging a handle
     * moves that edge cell by cell (within the widget's minimum, the grid and free cells).
     */
    @Composable
    private fun ResizeFrame(widget: DesktopWidget, origin: IntOffset, width: Dp, height: Dp) {
        val colors = MaterialTheme.colorScheme
        val info = remember(widget.appWidgetId) { appWidgets.info(widget.appWidgetId) }
        val (minW, minH) = remember(info) { info?.let(::minSpanOf) ?: (1 to 1) }
        Box(Modifier.offset { origin }.size(width, height)) {
            Box(Modifier.fillMaxSize().padding(4.dp).border(2.dp, colors.primary, RoundedCornerShape(26.dp)))
            @Composable
            fun ResizeHandle(alignment: Alignment, horizontal: Boolean, dl: Int, dt: Int, dr: Int, db: Int) {
                var moved by remember { mutableStateOf(Offset.Zero) }
                var start by remember { mutableStateOf<GridSpot?>(null) }
                Box(
                    Modifier.align(alignment).size(40.dp).pointerInput(widget.appWidgetId) {
                        detectDragGestures(
                            onDragStart = { start = resizeSpot ?: widget.spot; moved = Offset.Zero },
                            onDragEnd = {
                                resizeSpot?.let { BookStore.placeWidget(context, widget.appWidgetId, it) }
                                start = null
                            },
                        ) { change, amount ->
                            change.consume()
                            moved += amount
                            val from = start ?: return@detectDragGestures
                            val dx = (moved.x / cell).roundToInt()
                            val dy = (moved.y / cell).roundToInt()
                            var c = from.column; var r = from.row; var w = from.columns; var h = from.rows
                            if (dl != 0) { val d = dx.coerceIn(-from.column, from.columns - minW); c += d; w -= d }
                            if (dr != 0) w = (from.columns + dx).coerceIn(minW, gridColumns() - from.column)
                            if (dt != 0) { val d = dy.coerceIn(-from.row, from.rows - minH); r += d; h -= d }
                            if (db != 0) h = (from.rows + dy).coerceIn(minH, gridRows() - from.row)
                            val next = GridSpot(c, r, w, h)
                            if (BookStore.taken(context, widget.appWidgetId).none { it.overlaps(next) }) resizeSpot = next
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(if (horizontal) 36.dp else 10.dp, if (horizontal) 10.dp else 36.dp).clip(CircleShape)
                        .background(colors.primary).border(2.dp, colors.onPrimary, CircleShape))
                }
            }
            ResizeHandle(Alignment.CenterStart, false, 1, 0, 0, 0)
            ResizeHandle(Alignment.CenterEnd, false, 0, 0, 1, 0)
            ResizeHandle(Alignment.TopCenter, true, 0, 1, 0, 0)
            ResizeHandle(Alignment.BottomCenter, true, 0, 0, 0, 1)
        }
    }

    private fun snapshot(view: View): ImageBitmap? = runCatching {
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()

    private fun widgetMenu(widget: DesktopWidget, x: Float, y: Float) {
        val info = appWidgets.info(widget.appWidgetId)
        launcher.showMenu(buildList {
            add(MenuItem(info?.let(appWidgets::label) ?: tr("uiWidget"), header = true))
            add(MenuItem(tr("uiResize1184fd8a"), Glyph.FULLSCREEN_EXIT) { resizeSpot = null; resizing = widget.appWidgetId })
            if (info != null && appWidgets.canReconfigure(info)) add(MenuItem(tr("uiWidgetSettings"), Glyph.SETTINGS) {
                appWidgets.configure(widget.appWidgetId)
            })
            add(MenuItem(tr("uiAddWidgets"), Glyph.PLUS) { host.openWidgetGallery() })
            add(MenuItem(tr("uiRemove"), Glyph.CLOSE, separatorBefore = true) { removeWidget(widget.appWidgetId) })
        }, x, y)
    }
    // endregion


    // region drag and drop

    /** Where the dragged item would land now, or null (over the launcher, or no room). */
    private fun dropTarget(d: DragState): GridSpot? {
        if (d.item is BookDragItem.App && launcherOpen && launcherBounds.contains(d.x, d.y)) return null
        if ((d.item is BookDragItem.App || d.item is BookDragItem.Shortcut) && dockRect.contains(d.x, d.y)) return null
        val (columns, rows, except) = when (val item = d.item) {
            is BookDragItem.App -> Triple(1, 1, item.app.packageName)
            is BookDragItem.Shortcut -> Triple(1, 1, item.app.packageName)
            is BookDragItem.Widget -> Triple(item.from.columns, item.from.rows, item.appWidgetId)
            is BookDragItem.NewWidget -> spanOf(item.info).let { Triple(it.first, it.second, null) }
        }
        // The cell under the item's top-left corner, rounded to the nearest.
        val left = d.x - d.grab.x + cell / 2f
        val top = d.y - d.grab.y + cell / 2f
        val corner = cellAt(left, top)
        return BookStore.freeSpot(GridSpot(corner.column, corner.row, columns, rows), BookStore.taken(context, except), gridColumns(), gridRows())
    }

    private fun startDrag(item: BookDragItem, x: Float, y: Float, grab: Offset) {
        hideTooltip()
        drag = DragState(item, x, y, grab)
        showOverlay()
    }

    private fun moveDrag(x: Float, y: Float) {
        drag = drag?.copy(x = x, y = y)
    }

    private fun endDrag(x: Float, y: Float, cancel: Boolean = false) {
        val d = drag?.copy(x = x, y = y) ?: return
        drag = null
        hideOverlaySoon()
        if (cancel) return
        val target = dropTarget(d)
        val from = IntOffset((d.x - d.grab.x).roundToInt(), (d.y - d.grab.y).roundToInt())
        when (val item = d.item) {
            is BookDragItem.App -> {
                when {
                    dockRect.contains(d.x, d.y) -> { launcher.setPinned(item.app.packageName, true); refresh() }
                    target != null -> { landing[item.app.packageName] = from; addShortcut(item.app.packageName, target) }
                }
                if (target != null || dockRect.contains(d.x, d.y)) launcher.dismissPopup()
            }
            is BookDragItem.Shortcut -> when {
                dockRect.contains(d.x, d.y) -> { launcher.setPinned(item.app.packageName, true); refresh() }
                target != null -> { landing[item.app.packageName] = from; BookStore.placeShortcut(context, item.app.packageName, target) }
            }
            is BookDragItem.Widget -> if (target != null) {
                landing[item.appWidgetId] = from
                BookStore.placeWidget(context, item.appWidgetId, target)
            }
            is BookDragItem.NewWidget -> if (target != null) addWidget(item.info, target)
        }
    }

    /** The target cells and the dragged item under the pointer. */
    @Composable
    private fun DragLayer(d: DragState) {
        val colors = MaterialTheme.colorScheme
        val px = LocalDensity.current
        val target = dropTarget(d)
        if (target != null) {
            val origin = spotOrigin(target)
            val slide = remember { Animatable(origin, IntOffset.VectorConverter) }
            LaunchedEffect(origin) { slide.animateTo(origin, spring(stiffness = Spring.StiffnessMedium)) }
            Box(Modifier.offset { slide.value }.size(CELL * target.columns, CELL * target.rows).padding(4.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = .14f))
                .border(2.dp, Color.White.copy(alpha = .9f), RoundedCornerShape(18.dp)))
        }
        val lift = remember { Animatable(1f) }
        LaunchedEffect(Unit) { lift.animateTo(1.08f, spring(dampingRatio = .55f, stiffness = Spring.StiffnessMedium)) }
        val topLeft = IntOffset((d.x - d.grab.x).roundToInt(), (d.y - d.grab.y).roundToInt())
        Box(Modifier.offset { topLeft }.scale(lift.value)) {
            when (val item = d.item) {
                is BookDragItem.App, is BookDragItem.Shortcut -> {
                    val app = (item as? BookDragItem.App)?.app ?: (item as BookDragItem.Shortcut).app
                    Column(Modifier.size(CELL).padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                            DrawableIcon(app.icon, 56.dp)
                        }
                        if (dockRect.contains(d.x, d.y)) Text(tr("uiPinToTaskbar"), style = MaterialTheme.typography.labelMedium,
                            color = colors.onPrimary, modifier = Modifier.padding(top = 6.dp).clip(CircleShape).background(colors.primary)
                                .padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
                is BookDragItem.Widget -> Box(Modifier.size(CELL * item.from.columns, CELL * item.from.rows).padding(8.dp)
                    .clip(RoundedCornerShape(24.dp)).alpha(.92f)) {
                    item.snapshot?.let { Image(it, null, Modifier.fillMaxSize()) }
                }
                is BookDragItem.NewWidget -> {
                    val (columns, rows) = spanOf(item.info)
                    Box(Modifier.size(CELL * columns, CELL * rows).padding(8.dp)
                        .clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer), contentAlignment = Alignment.Center) {
                        DrawableIcon(item.preview, with(px) { (minOf(columns, rows) * CELL.value).dp } - 24.dp)
                    }
                }
            }
        }
    }

    /**
     * Book's pointer gesture for something that opens, has a menu and can be dragged. A mouse
     * drags at once and has its menu on the right button; a finger (or, with [holdFirst], any
     * pointer) holds first: the item lifts, then follows, or shows its menu if it was not moved.
     * With [initialPass] the gesture watches before the content (Android widget views), which
     * keeps its own taps.
     */
    private fun Modifier.bookDrag(
        item: () -> BookDragItem,
        onTap: (() -> Unit)?,
        onMenu: ((Float, Float) -> Unit)?,
        holdFirst: Boolean,
        initialPass: Boolean,
        grab: (Offset) -> Offset,
    ): Modifier = composed {
        val tap by rememberUpdatedState(onTap)
        val menu by rememberUpdatedState(onMenu)
        val itemOf by rememberUpdatedState(item)
        val grabOf by rememberUpdatedState(grab)
        var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        this.onGloballyPositioned { coords = it }.pointerInput(Unit) {
            val pass = if (initialPass) PointerEventPass.Initial else PointerEventPass.Main
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
                // The root of every Book layer is at the screen's origin.
                fun screen(p: Offset) = coords?.takeIf { it.isAttached }?.localToWindow(p) ?: p
                if (down.type == PointerType.Mouse && currentEvent.buttons.isSecondaryPressed) {
                    down.consume()
                    val s = screen(down.position)
                    menu?.invoke(s.x, s.y)
                    return@awaitEachGesture
                }
                val mouse = down.type == PointerType.Mouse
                // Capture consumption BEFORE parent Surface.blockPointer() runs on PointerEventPass.Final
                // and marks down consumed (which previously blocked all touch taps inside Launcher!).
                val downConsumedAtMain = down.isConsumed
                var lifted = false
                if (holdFirst || !mouse) {
                    val touchSlop = viewConfiguration.touchSlop
                    var releasedUnconsumed = false
                    var releaseChange: androidx.compose.ui.input.pointer.PointerInputChange? = null
                    val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val e = awaitPointerEvent(pass)
                            val c = e.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                            if (!c.pressed) {
                                if (!c.isConsumed) {
                                    releasedUnconsumed = true
                                    releaseChange = c
                                    return@withTimeoutOrNull true
                                }
                                return@withTimeoutOrNull false
                            }
                            if (c.isConsumed) return@withTimeoutOrNull false
                            if ((c.position - down.position).getDistance() > touchSlop) return@withTimeoutOrNull false
                        }
                        @Suppress("UNREACHABLE_CODE") false
                    }
                    when (released) {
                        true -> {
                            if (!initialPass && releasedUnconsumed && !downConsumedAtMain) {
                                releaseChange?.consume()
                                tap?.invoke()
                            }
                            return@awaitEachGesture
                        }
                        false -> return@awaitEachGesture
                        null -> {
                            lifted = true
                            val s = screen(down.position)
                            startDrag(itemOf(), s.x, s.y, grabOf(down.position))
                        }
                    }
                }
                var dragging = lifted
                var moved = false
                var last = down.position
                while (true) {
                    val e = awaitPointerEvent(pass)
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    if (mouse && !e.buttons.isPrimaryPressed) break
                    last = c.position
                    val far = (c.position - down.position).getDistance() > viewConfiguration.touchSlop
                    if (far) moved = true
                    if (!dragging && far) {
                        dragging = true
                        val s = screen(down.position)
                        startDrag(itemOf(), s.x, s.y, grabOf(down.position))
                    }
                    if (dragging) {
                        c.consume()
                        val s = screen(c.position)
                        moveDrag(s.x, s.y)
                    }
                }
                val s = screen(last)
                when {
                    lifted && !moved -> { endDrag(s.x, s.y, cancel = true); menu?.invoke(s.x, s.y) }
                    dragging -> endDrag(s.x, s.y)
                    !initialPass -> tap?.invoke()
                }
            }
        }
    }
    // endregion

    // region Book's own windows

    fun openWindow(kind: String, page: String? = null) {
        if (kind == "settings") {
            host.openBookSettings(page)
            return
        }
        bookWindows.firstOrNull { it.kind == kind }?.let { existing ->
            existing.minimized = false
            raiseWindow(existing)
            return
        }
        val work = workArea()
        val w = minOf(work.width() * .72f, 1080 * density).roundToInt()
        val h = minOf(work.height() * .82f, 720 * density).roundToInt()
        val step = (32 * density).roundToInt() * bookWindows.size
        val left = work.left + (work.width() - w) / 2 + step
        val top = work.top + (work.height() - h) / 2 + step
        bookWindows.add(BookWindow(kind, Rect(left, top, left + w, top + h)))
        updateBookFocus()
    }

    private fun workArea() = Rect(area.left, area.top + topInset, area.right, area.bottom - bottomInset)

    private fun raiseWindow(window: BookWindow) {
        if (bookWindows.lastOrNull() !== window) {
            bookWindows.remove(window)
            bookWindows.add(window)
        }
        updateBookFocus()
    }

    private fun closeWindow(window: BookWindow) {
        bookWindows.remove(window)
        updateBookFocus()
    }

    private fun minimizeWindow(window: BookWindow) {
        window.minimized = true
        updateBookFocus()
    }

    /** Book's windows take the keyboard while one of them is shown. */
    private fun updateBookFocus() = chrome.setBookFocus(bookWindows.any { !it.minimized })

    val hasWindows: Boolean get() = bookWindows.any { !it.minimized }

    fun closeActiveBookWindow(): Boolean {
        val top = bookWindows.lastOrNull { !it.minimized } ?: return false
        bookWindows.remove(top)
        updateBookFocus()
        return true
    }

    private fun windowTitle(kind: String) =
        if (kind == "settings") "Vdex Book settings" else tr("uiWidgets")

    private fun windowSymbol(kind: String) = if (kind == "settings") "settings" else "widgets"

    @Composable
    private fun BookWindows() {
        Box(Modifier.fillMaxSize()) {
            bookWindows.forEach { window -> androidx.compose.runtime.key(window.kind) { BookWindowFrame(window) } }
        }
    }

    @Composable
    private fun BookWindowFrame(window: BookWindow) {
        val colors = MaterialTheme.colorScheme
        val px = LocalDensity.current
        val work = workArea()
        // Maximizing blends the frame into the work area; dragging moves the frame directly.
        val toMax by animateFloatAsState(if (window.maximized) 1f else 0f,
            spring(dampingRatio = .9f, stiffness = Spring.StiffnessMediumLow), label = "maximize")
        val shown by animateFloatAsState(if (window.minimized) 0f else 1f,
            spring(dampingRatio = .9f, stiffness = Spring.StiffnessMedium), label = "minimize")
        val appear = remember { Animatable(0f) }
        LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = .85f, stiffness = Spring.StiffnessMediumLow)) }
        if (shown <= .01f && window.minimized) return
        val f = window.frame
        fun lerp(a: Int, b: Int) = (a + (b - a) * toMax).roundToInt()
        val left = lerp(f.left, work.left)
        val top = lerp(f.top, work.top)
        val width = lerp(f.width(), work.width())
        val height = lerp(f.height(), work.height())
        val corner = 16.dp * (1f - toMax)
        val active = bookWindows.lastOrNull() === window
        // Minimizing shrinks into its dock icon (the window's centre moves onto the icon's), and
        // restoring grows out of it again. The dock reports screen coordinates.
        val hostView = LocalView.current
        val origin = remember(hostView) { IntArray(2) }
        LaunchedEffect(hostView, area, window.minimized) { hostView.getLocationOnScreen(origin) }
        val icon = window.dockIcon
        val centerX = left + width / 2f
        val centerY = top + height / 2f
        val targetX = icon?.let { it.centerX() - origin[0] } ?: centerX
        val targetY = icon?.let { it.centerY() - origin[1] } ?: area.bottom.toFloat()
        val away = 1f - shown
        Box(
            Modifier.offset { IntOffset((left + away * (targetX - centerX)).roundToInt(), (top + away * (targetY - centerY)).roundToInt()) }
                .size(with(px) { width.toDp() }, with(px) { height.toDp() })
                .scale((.94f + .06f * appear.value) * (.08f + .92f * shown)).alpha(appear.value * shown),
        ) {
            Surface(
                Modifier.fillMaxSize().blockPointer()
                    .pointerInput(window) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); raiseWindow(window) } },
                shape = RoundedCornerShape(corner),
                color = colors.surfaceContainerLow,
                shadowElevation = 0.dp,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().height(44.dp).background(if (active) colors.surfaceContainerHigh else colors.surfaceContainer)
                            .pointerInput(window) {
                                detectTapGestures(onDoubleTap = { window.maximized = !window.maximized })
                            }
                            .pointerInput(window) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (window.maximized) {
                                            // Out of maximized: the restored frame follows the pointer.
                                            val ratio = (start.x / width).coerceIn(0f, 1f)
                                            val w = window.frame.width()
                                            val l = (left + start.x - w * ratio).roundToInt()
                                            window.frame = Rect(l, work.top, l + w, work.top + window.frame.height())
                                            window.maximized = false
                                        }
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    val r = Rect(window.frame)
                                    r.offset(amount.x.roundToInt(), amount.y.roundToInt())
                                    // The title bar stays reachable below the status bar.
                                    if (r.top < work.top) r.offsetTo(r.left, work.top)
                                    window.frame = r
                                }
                            }
                            .padding(start = 12.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                            Sym(windowSymbol(window.kind), colors.onPrimary, 16.dp, filled = true)
                        }
                        Text(windowTitle(window.kind), style = MaterialTheme.typography.titleSmall,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                        BookIconButton("remove", { minimizeWindow(window) }, size = 32.dp, tint = colors.onSurfaceVariant)
                        BookIconButton(if (window.maximized) "filter_none" else "crop_square", { window.maximized = !window.maximized },
                            size = 32.dp, tint = colors.onSurfaceVariant)
                        BookIconButton("close", { closeWindow(window) }, size = 32.dp, tint = colors.onSurfaceVariant)
                    }
                    Box(Modifier.fillMaxSize()) {
                        picker.Content()
                    }
                }
            }
            if (!window.maximized) ResizeEdges(window, work)
        }
    }

    /** Invisible grips along the edges and corners that resize the window. */
    @Composable
    private fun androidx.compose.foundation.layout.BoxScope.ResizeEdges(window: BookWindow, work: Rect) {
        val grip = 8.dp
        val minW = (480 * density).roundToInt()
        val minH = (320 * density).roundToInt()
        @Composable
        fun ResizeEdge(alignment: Alignment, modifier: Modifier, dl: Int, dt: Int, dr: Int, db: Int) {
            Box(modifier.align(alignment).pointerInput(window) {
                detectDragGestures { change, amount ->
                    change.consume()
                    val r = Rect(window.frame)
                    val dx = amount.x.roundToInt()
                    val dy = amount.y.roundToInt()
                    if (dl != 0) r.left = (r.left + dx).coerceIn(work.left, r.right - minW)
                    if (dr != 0) r.right = (r.right + dx).coerceIn(r.left + minW, work.right)
                    if (dt != 0) r.top = (r.top + dy).coerceIn(work.top, r.bottom - minH)
                    if (db != 0) r.bottom = (r.bottom + dy).coerceIn(r.top + minH, work.bottom)
                    window.frame = r
                }
            })
        }
        ResizeEdge(Alignment.CenterStart, Modifier.width(grip).fillMaxHeight().padding(vertical = 16.dp), 1, 0, 0, 0)
        ResizeEdge(Alignment.CenterEnd, Modifier.width(grip).fillMaxHeight().padding(vertical = 16.dp), 0, 0, 1, 0)
        ResizeEdge(Alignment.TopCenter, Modifier.height(grip / 2).fillMaxWidth().padding(horizontal = 16.dp), 0, 1, 0, 0)
        ResizeEdge(Alignment.BottomCenter, Modifier.height(grip).fillMaxWidth().padding(horizontal = 16.dp), 0, 0, 0, 1)
        ResizeEdge(Alignment.TopStart, Modifier.size(16.dp), 1, 1, 0, 0)
        ResizeEdge(Alignment.TopEnd, Modifier.size(16.dp), 0, 1, 1, 0)
        ResizeEdge(Alignment.BottomStart, Modifier.size(16.dp), 1, 0, 0, 1)
        ResizeEdge(Alignment.BottomEnd, Modifier.size(16.dp), 0, 0, 1, 1)
    }

    /** Book's own windows on the taskbar, after the apps. */
    @Composable
    private fun DockBookWindows() {
        val colors = MaterialTheme.colorScheme
        bookWindows.forEach { window ->
            var hovered by remember { mutableStateOf(false) }
            val active = !window.minimized && bookWindows.lastOrNull() === window
            var anchor = remember { RectF() }
            Column(Modifier.padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (hovered || active) colors.onSurface.copy(alpha = if (active) .12f else .08f) else Color.Transparent)
                        .onScreen { anchor = it; window.dockIcon = it }
                        .pointerButtons(onHover = { inside ->
                            hovered = inside
                            if (inside) showTooltip(windowTitle(window.kind), anchor) else hideTooltip()
                        })
                        .clickable {
                            hideTooltip()
                            when {
                                window.minimized -> { window.minimized = false; raiseWindow(window) }
                                active -> minimizeWindow(window)
                                else -> raiseWindow(window)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                        Sym(windowSymbol(window.kind), colors.onPrimary, 20.dp, filled = true)
                    }
                }
                Box(Modifier.padding(top = 2.dp).height(3.dp).width(if (active) 16.dp else 6.dp).clip(CircleShape)
                    .background(if (active) colors.primary else colors.onSurfaceVariant))
            }
        }
    }
    // endregion

    /** Book's Alt+Tab: the windows as cards, the chosen one outlined; click or release Alt to switch. */
    private inner class BookSwitcher(
        private val windows: List<ManagedWindow>,
        private val thumbnails: List<Bitmap?>,
        private val onCommit: (ManagedWindow) -> Unit = {},
    ) : TaskSwitcher {
        private var selected by mutableIntStateOf(if (windows.size > 1) 1 else 0)
        override var index: Int
            get() = selected
            set(value) { selected = value }
        override fun selectedWindow(): ManagedWindow? = windows.getOrNull(selected)
        override fun desiredSize(maxWidth: Int): Pair<Int, Int> {
            val card = (236 * density).roundToInt()
            return minOf(maxWidth, card * windows.size + (40 * density).roundToInt()) to (238 * density).roundToInt()
        }
        override val view: View = compose { Content() }

        @Composable
        private fun Content() {
            val colors = MaterialTheme.colorScheme
            Surface(
                Modifier.fillMaxSize(),
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainer.copy(alpha = .96f),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    windows.forEachIndexed { i, window ->
                        val on = i == selected
                        Column(Modifier.width(220.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (on) colors.secondaryContainer else Color.Transparent)
                            .border(if (on) 3.dp else 0.dp, if (on) colors.primary else Color.Transparent, RoundedCornerShape(20.dp))
                            .clickable {
                                selected = i
                                onCommit(window)
                            }
                            .padding(10.dp)) {
                            Box(Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHighest),
                                contentAlignment = Alignment.Center) {
                                val bitmap = thumbnails.getOrNull(i)
                                val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
                                if (imageBitmap != null) Image(imageBitmap, null, Modifier.fillMaxSize())
                                else DrawableIcon(window.icon, 56.dp)
                            }
                            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DrawableIcon(window.icon, 20.dp)
                                Text(window.title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private val TOP_BAR = 36.dp
        private val DOCK = 60.dp
        private val DOCK_COMPACT = 48.dp
        private val CELL = 96.dp
        private val GRID_MARGIN = 16.dp
        private val PANEL_SHADOW = 0.dp
    }
}
