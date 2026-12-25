package moe.n4tsu.dextop.plasma

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import android.view.PointerIcon
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import moe.n4tsu.dextop.OwnedVirtualDisplay

internal enum class V2Edge { LEFT, RIGHT, TOP, BOTTOM, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** Keep a frame's mouse stream on its owner instead of hit-testing it again. */
internal open class V2WindowInputRoot(
    context: Context,
    private val capturedWindow: (MotionEvent) -> V2WindowView?,
) : FrameLayout(context) {
    private var controllerPointerUnbuffered = false
    private fun prepareControllerPointer(event: MotionEvent) {
        if (controllerPointerUnbuffered || android.os.Build.VERSION.SDK_INT < 30) return
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return
        val device = event.device ?: return
        // DualShock/compatible pads publish one combined gamepad + pointer.
        // Avoid waiting for the UI frame to deliver their touchpad motion.
        if (!device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
            !device.supportsSource(InputDevice.SOURCE_TOUCHPAD)) return
        requestUnbufferedDispatch(InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_TOUCHPAD)
        controllerPointerUnbuffered = true
    }
    private fun capturedFrameEvent(event: MotionEvent): Boolean {
        val target = capturedWindow(event) ?: return false
        val copy = MotionEvent.obtain(event)
        try {
            copy.offsetLocation(-target.x, -target.y)
            target.dispatchGenericMotionEvent(copy)
        } finally {
            copy.recycle()
        }
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        prepareControllerPointer(event)
        return capturedFrameEvent(event) || super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        prepareControllerPointer(event)
        return capturedFrameEvent(event) || super.dispatchHoverEvent(event)
    }
}

/** Window-manager callbacks from one composited window. */
internal interface V2WindowHost {
    fun onContentFrame(window: V2Window) {}
    val palette: PlasmaPalette
    fun isActive(window: V2Window): Boolean
    fun activate(window: V2Window)
    fun beginMove(window: V2Window, rawX: Float, rawY: Float)
    fun move(window: V2Window, rawX: Float, rawY: Float)
    fun endMove(window: V2Window, rawX: Float, rawY: Float)
    fun beginResize(window: V2Window, edge: V2Edge, rawX: Float, rawY: Float)
    fun resize(window: V2Window, rawX: Float, rawY: Float)
    fun endResize(window: V2Window)
    fun toggleMaximize(window: V2Window)
    fun toggleFullscreen(window: V2Window) {}
    fun minimize(window: V2Window)
    fun close(window: V2Window)
    fun showWindowMenu(window: V2Window, rawX: Float, rawY: Float)
    fun onSurfaceReady(window: V2Window, surface: Surface, width: Int, height: Int)
    fun onSurfaceDestroyed(window: V2Window)
    fun captureLost(window: V2Window)
    fun forwardCapturedInput(window: V2Window, event: MotionEvent)
    fun forwardInput(window: V2Window, event: MotionEvent, source: View)
    fun releaseWindowInputFocus() {}
    /** Dextop Auto draws its panes flat, without the desktop window shadow. */
    val windowShadows: Boolean get() = true
    /** Corner radius of the window outline in pixels, or a negative value for the desktop default. */
    fun windowCornerRadius(): Float = -1f
    /** [window]'s corner radius: Book draws maximized and tiled windows square. */
    fun windowCornerRadius(window: V2Window): Float = windowCornerRadius()
    /** Book: the snap layouts offered from the maximize button, under [anchor] (screen pixels). */
    fun showSnapMenu(window: V2Window, anchor: RectF) {}
    /** Book: maximized and tiled windows lie flat, without a shadow over their neighbours. */
    fun flatWindow(window: V2Window): Boolean = false
    /** Book: each corner's radius (top left, top right, bottom right, bottom left), or null for [windowCornerRadius]. */
    fun windowCorners(window: V2Window): FloatArray? = null
    /** Android application windows get a Back button (Linux windows have their own controls). */
    fun hasBackButton(window: V2Window): Boolean = false
    fun goBack(window: V2Window) {}
    /** Dextop Book: Material 3 title bars (tonal circular buttons, title at the start). */
    val bookStyle: Boolean get() = false
    fun doubleClickTitlebarAction(): String = "maximize"
    fun focusFollowsMouse(): Boolean = false
    fun inactiveWindowOpacity(): Float = 1f
    fun targetRefreshRate(): Float = 0f
}

/**
 * One application window of the Plasma v2 compositor.
 *
 * The application runs alone on its own virtual display; that display
 * renders into [content], a TextureView inside Dextop's own window.  The
 * frame, title bar, shadow and every animation are therefore ordinary
 * views of Dextop's process and move at full frame rate.
 */
internal class V2Window(
    val id: Int,
    var packageName: String,
    context: Context,
    host: V2WindowHost,
    titleHeight: Int,
    val grip: Int,
) {
    /** Outer frame (title bar + client) in Dextop display pixels. */
    val frame = Rect()
    var restoreFrame: Rect? = null
    var maximized = false
    var tile = TileZone.NONE
    var minimized = false
    var desktop = 0
    var onAllDesktops = false
    var alwaysOnTop = false
    var fullscreen = false
    var lastActivated = SystemClock.uptimeMillis()
    var title: String = ""
    var icon: android.graphics.drawable.Drawable? = null
    var closing = false

    var display: OwnedVirtualDisplay? = null
    var displayId = -1
    var displayWidth = 0
    var displayHeight = 0
    var surface: Surface? = null
    var hadTask = false
    /** Task currently shown on this window's display, or -1. */
    var taskId = -1
    var emptySince = 0L
    val createdAt = SystemClock.uptimeMillis()
    /** Task to pull onto this window's display once it exists (adopted strays). */
    var pendingAdoption: TaskSnapshot? = null
    /** Intent to start instead of the package's launcher activity (settings screens). */
    var launchIntent: android.content.Intent? = null
    /** The Dextop activity shown (Book's Settings or Widgets), whose icon the window uses. */
    var ownComponent: android.content.ComponentName? = null
    /** Another task seen over this window's own on its display, and since when (uptime). */
    var stackedTask = -1
    var stackedSince = 0L
    var adoptAttempted = false

    fun decorationHeight(titleHeight: Int) = if (fullscreen) 0 else titleHeight

    val view = V2WindowView(context, host, this, titleHeight, grip)

    /** Model shared with the panel, tooltips and the Alt+Tab switcher. */
    val model = ManagedWindow(
        TaskSnapshot(id, packageName, null, null, Rect(), 1, 1, true, false, null, 0, -1),
    )

    fun syncModel(active: Boolean) {
        model.task = model.task.copy(packageName = packageName, label = title, bounds = Rect(frame), focused = active, displayId = displayId)
        model.frame.set(frame)
        model.minimized = minimized
        model.desktop = desktop
        model.onAllDesktops = onAllDesktops
        model.lastActivated = lastActivated
        model.label = title
        model.icon = icon
        model.maximized = maximized
    }

    fun clientWidth() = frame.width()
    fun clientHeight(titleHeight: Int) = (frame.height() - decorationHeight(titleHeight)).coerceAtLeast(1)
}

/** Breeze window: shadowed rounded chrome with a title bar above the app surface. */
@SuppressLint("ViewConstructor")
internal class V2WindowView(
    context: Context,
    private val host: V2WindowHost,
    private val window: V2Window,
    private val titleHeight: Int,
    private val grip: Int,
) : FrameLayout(context) {
    val chrome = LinearLayout(context)
    val titleBar = V2TitleBar(context, host, window)
    val content = object : TextureView(context) {
        override fun onPointerCaptureChange(hasCapture: Boolean) {
            super.onPointerCaptureChange(hasCapture)
            if (!hasCapture) host.captureLost(window)
        }
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus) { releasePointerCapture(); host.captureLost(window) }
        }
    }
    /** Holds [content] inside the clipped window chrome. */
    val contentFrame = FrameLayout(context)

    private var resizing = false
    /** Mouse button/hover events are a separate stream from Android touch. */
    var capturesFramePointer = false
        private set
    private var framePointerDevice = -1
    fun ownsFramePointer(event: MotionEvent) = capturesFramePointer && framePointerDevice == event.deviceId &&
        event.isFromSource(InputDevice.SOURCE_MOUSE)
    private val density = resources.displayMetrics.density

    init {
        clipChildren = false
        clipToPadding = false
        setPadding(grip, grip, grip, grip)
        chrome.orientation = LinearLayout.VERTICAL
        chrome.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val corners = shownCorners
                if (corners != null && corners.any { it != corners[0] }) {
                    // Different corners (a split window keeps its inner ones round): a path outline.
                    cornerPath.reset()
                    cornerRadii8[0] = corners[0]; cornerRadii8[1] = corners[0]
                    cornerRadii8[2] = corners[1]; cornerRadii8[3] = corners[1]
                    cornerRadii8[4] = corners[2]; cornerRadii8[5] = corners[2]
                    cornerRadii8[6] = corners[3]; cornerRadii8[7] = corners[3]
                    cornerPath.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), cornerRadii8, android.graphics.Path.Direction.CW)
                    outline.setPath(cornerPath)
                    return
                }
                val radius = corners?.get(0) ?: host.windowCornerRadius(window)
                outline.setRoundRect(0, 0, view.width, view.height, if (radius >= 0f) radius else 6 * density)
            }
        }
        chrome.clipToOutline = true
        chrome.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) v.invalidateOutline()
        }
        chrome.setBackgroundColor(host.palette.windowBackground)
        contentFrame.setBackgroundColor(host.palette.windowBackground)
        chrome.addView(titleBar, LinearLayout.LayoutParams(-1, titleHeight))
        contentFrame.addView(content, LayoutParams(-1, -1))
        chrome.addView(contentFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(chrome, LayoutParams(-1, -1))
        content.isOpaque = true
        content.isFocusable = true
        content.isFocusableInTouchMode = true
        content.setOnCapturedPointerListener { _, event -> host.forwardCapturedInput(window, event); true }
        content.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                if (width > 0 && height > 0) texture.setDefaultBufferSize(width, height)
                val surface = Surface(texture)
                val rate = host.targetRefreshRate()
                if (rate > 0f && android.os.Build.VERSION.SDK_INT >= 30) {
                    runCatching {
                        if (android.os.Build.VERSION.SDK_INT >= 31) {
                            surface.setFrameRate(
                                rate,
                                Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                                Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                            )
                        } else {
                            surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                        }
                    }
                }
                window.surface = surface
                host.onSurfaceReady(window, surface, width, height)
            }

            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                if (width > 0 && height > 0) texture.setDefaultBufferSize(width, height)
            }

            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                host.onSurfaceDestroyed(window)
                window.surface?.release()
                window.surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                // Normal frames require zero main-thread wakeups.
            }
        }
        content.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) host.activate(window)
            host.forwardInput(window, event, view)
            true
        }
        content.setOnGenericMotionListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) host.activate(window)
            host.forwardInput(window, event, view)
            true
        }
        content.setOnHoverListener { view, event ->
            host.forwardInput(window, event, view)
            true
        }
        refreshElevation(active = true)
    }

    /** The corners follow the window's state (square while maximized or tiled in Book). */
    private val cornerPath = android.graphics.Path()

    /** The corner radii drawn now, animated towards the host's; null without per-corner radii. */
    private var shownCorners: FloatArray? = null
    private var cornerTarget: FloatArray? = null
    private var cornerAnimator: ValueAnimator? = null
    private val cornerScratch = FloatArray(4)
    private val cornerRadii8 = FloatArray(8)

    private fun syncClipToOutline() {
        val hasRadius = when {
            window.fullscreen || window.maximized -> false
            shownCorners != null -> shownCorners?.any { it > 0.5f } == true
            else -> {
                val r = host.windowCornerRadius(window)
                r < 0f || r > 0.5f
            }
        }
        if (chrome.clipToOutline != hasRadius) chrome.clipToOutline = hasRadius
    }

    /** The corners follow the window's state; a change rounds or sharpens them smoothly. */
    fun refreshCorners() {
        val target = host.windowCorners(window)
        if (target == null) { shownCorners = null; syncClipToOutline(); chrome.invalidateOutline(); return }
        val current = shownCorners
        if (current == null) { shownCorners = target.copyOf(); cornerTarget = target; syncClipToOutline(); chrome.invalidateOutline(); return }
        if (cornerTarget?.contentEquals(target) == true) { syncClipToOutline(); chrome.invalidateOutline(); return }
        cornerTarget = target
        val from = current.copyOf()
        cornerAnimator?.cancel()
        cornerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                for (i in 0 until 4) cornerScratch[i] = from[i] + (target[i] - from[i]) * t
                shownCorners = cornerScratch
                syncClipToOutline()
                chrome.invalidateOutline()
            }
            start()
        }
    }

    private var shadowActive: Boolean? = null
    private var shadowFlat: Boolean? = null

    fun refreshElevation(active: Boolean) {
        titleBar.onActiveChanged(active)
        val targetAlpha = if (active) 1f else host.inactiveWindowOpacity().coerceIn(0.6f, 1f)
        if (kotlin.math.abs(chrome.alpha - targetAlpha) > 0.01f) {
            chrome.animate().alpha(targetAlpha).setDuration(140L).start()
        }
        chrome.elevation = 0f
        chrome.translationZ = 0f
        shadowActive = active
        shadowFlat = true
        titleBar.invalidate()
    }

    private var fullscreenBarRevealed = false
    private var fullscreenRevealPending = false
    private val fullscreenRevealRunnable = Runnable {
        fullscreenRevealPending = false
        if (!window.fullscreen || fullscreenBarRevealed) return@Runnable
        fullscreenBarRevealed = true
        titleBar.visibility = View.VISIBLE
        titleBar.translationY = -titleHeight.toFloat()
        titleBar.animate().cancel()
        titleBar.animate().translationY(0f).setDuration(220L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f))
            .start()
        titleBar.invalidate()
    }
    private val fullscreenHideRunnable = Runnable {
        if (!window.fullscreen || !fullscreenBarRevealed) return@Runnable
        fullscreenBarRevealed = false
        titleBar.animate().cancel()
        titleBar.animate().translationY(-titleHeight.toFloat()).setDuration(180L)
            .withEndAction {
                if (window.fullscreen && !fullscreenBarRevealed) {
                    titleBar.visibility = View.GONE
                    titleBar.translationY = 0f
                }
            }
            .start()
    }

    private var fullscreenRevealDownY = -1f

    private fun handleFullscreenTopEdgeHover(event: MotionEvent) {
        if (!window.fullscreen) return
        val action = event.actionMasked
        val y = event.y
        if (action == MotionEvent.ACTION_HOVER_EXIT) {
            removeCallbacks(fullscreenRevealRunnable)
            fullscreenRevealPending = false
            if (fullscreenBarRevealed) {
                removeCallbacks(fullscreenHideRunnable)
                postDelayed(fullscreenHideRunnable, 400L)
            }
            return
        }
        if (action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_MOVE) {
            if (!fullscreenBarRevealed) {
                if (y <= grip + 8 * density) {
                    if (!fullscreenRevealPending) {
                        fullscreenRevealPending = true
                        postDelayed(fullscreenRevealRunnable, 2_000L)
                    }
                } else if (fullscreenRevealPending && y > grip + 18 * density) {
                    removeCallbacks(fullscreenRevealRunnable)
                    fullscreenRevealPending = false
                }
            } else {
                if (y <= grip + titleHeight + 12 * density) {
                    removeCallbacks(fullscreenHideRunnable)
                } else {
                    removeCallbacks(fullscreenHideRunnable)
                    postDelayed(fullscreenHideRunnable, 400L)
                }
            }
        }
    }

    private fun handleFullscreenTopEdgeTouch(event: MotionEvent) {
        if (!window.fullscreen) {
            fullscreenRevealDownY = -1f
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!fullscreenBarRevealed && event.y <= grip + 12 * density) {
                    fullscreenRevealDownY = event.y
                } else {
                    fullscreenRevealDownY = -1f
                    if (fullscreenBarRevealed && event.y > grip + titleHeight + 12 * density) {
                        removeCallbacks(fullscreenHideRunnable)
                        postDelayed(fullscreenHideRunnable, 250L)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (fullscreenRevealDownY >= 0f && !fullscreenBarRevealed &&
                    event.y - fullscreenRevealDownY > 18 * density
                ) {
                    fullscreenRevealDownY = -1f
                    removeCallbacks(fullscreenRevealRunnable)
                    fullscreenRevealPending = false
                    fullscreenRevealRunnable.run()
                    removeCallbacks(fullscreenHideRunnable)
                    postDelayed(fullscreenHideRunnable, 3_500L)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fullscreenRevealDownY = -1f
            }
        }
    }

    fun refreshDecorations() {
        removeCallbacks(fullscreenRevealRunnable)
        removeCallbacks(fullscreenHideRunnable)
        fullscreenRevealPending = false
        fullscreenBarRevealed = false
        titleBar.animate().cancel()
        titleBar.translationY = 0f
        content.isOpaque = true
        titleBar.visibility = if (window.fullscreen) View.GONE else View.VISIBLE
        syncClipToOutline()
        val bg = if (window.fullscreen) android.graphics.Color.BLACK else host.palette.windowBackground
        chrome.setBackgroundColor(bg)
        contentFrame.setBackgroundColor(bg)
        requestLayout()
        invalidate()
    }

    private fun edgeAt(x: Float, y: Float): V2Edge? {
        if (window.fullscreen) return null
        val w = width.toFloat()
        val h = height.toFloat()
        val corner = grip + 14 * density
        val left = x < grip
        val right = x > w - grip
        val top = y < grip
        val bottom = y > h - grip
        return when {
            (left && y < corner) || (top && x < corner) -> V2Edge.TOP_LEFT
            (right && y < corner) || (top && x > w - corner) -> V2Edge.TOP_RIGHT
            (left && y > h - corner) || (bottom && x < corner) -> V2Edge.BOTTOM_LEFT
            (right && y > h - corner) || (bottom && x > w - corner) -> V2Edge.BOTTOM_RIGHT
            left -> V2Edge.LEFT
            right -> V2Edge.RIGHT
            top -> V2Edge.TOP
            bottom -> V2Edge.BOTTOM
            else -> null
        }
    }

    private fun isFramePoint(x: Float, y: Float): Boolean =
        edgeAt(x, y) != null ||
            ((!window.fullscreen || fullscreenBarRevealed) && y >= grip && y < grip + titleHeight)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (window.minimized) return false
        handleFullscreenTopEdgeTouch(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            capturesFramePointer = isFramePoint(event.x, event.y)
            framePointerDevice = event.deviceId
        }
        super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            capturesFramePointer = false
        }
        // Empty chrome/padding is still part of the front window. Returning
        // false lets ViewGroup deliver the same event to a window underneath.
        return true
    }

    private fun frameMouseEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        if (capturesFramePointer && !ownsFramePointer(event)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> if (event.actionButton == MotionEvent.BUTTON_PRIMARY &&
                isFramePoint(event.x, event.y)) {
                // A normal mouse also sends ACTION_DOWN; do not start twice.
                if (!capturesFramePointer) frameMouseAsTouch(event, MotionEvent.ACTION_DOWN)
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> if (capturesFramePointer) {
                // Relayed mice may omit buttonState on motion. Only an
                // explicit up/release/cancel ends the owned gesture.
                frameMouseAsTouch(event, MotionEvent.ACTION_MOVE)
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> if (capturesFramePointer && event.actionButton == MotionEvent.BUTTON_PRIMARY) {
                frameMouseAsTouch(event, MotionEvent.ACTION_UP)
                return true
            }
            MotionEvent.ACTION_CANCEL -> if (capturesFramePointer) {
                frameMouseAsTouch(event, MotionEvent.ACTION_CANCEL)
                return true
            }
        }
        return capturesFramePointer
    }

    private fun frameMouseAsTouch(event: MotionEvent, action: Int) {
        val copy = MotionEvent.obtain(event)
        try {
            copy.action = action
            dispatchTouchEvent(copy)
        } finally {
            copy.recycle()
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (window.minimized) return false
        if (frameMouseEvent(event)) return true
        super.dispatchGenericMotionEvent(event)
        return true
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (window.minimized) return false
        val onFrame = isFramePoint(event.x, event.y)
        val exitedBounds = event.actionMasked == MotionEvent.ACTION_HOVER_EXIT &&
            event.buttonState == 0 &&
            (event.x <= grip || event.x >= width - grip || event.y <= grip + titleHeight || event.y >= height - grip)
        if (onFrame || exitedBounds) {
            host.releaseWindowInputFocus()
        }
        handleFullscreenTopEdgeHover(event)
        if (frameMouseEvent(event)) return true
        super.dispatchHoverEvent(event)
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        event.actionMasked == MotionEvent.ACTION_DOWN && edgeAt(event.x, event.y) != null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val edge = edgeAt(event.x, event.y) ?: return true
                host.activate(window)
                resizing = true
                host.beginResize(window, edge, event.rawX, event.rawY)
            }
            MotionEvent.ACTION_MOVE -> if (resizing) host.resize(window, event.rawX, event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (resizing) host.endResize(window)
                resizing = false
            }
        }
        return true
    }

    internal fun pointerIconTypeAt(localX: Float, localY: Float): Int = when (edgeAt(localX, localY)) {
        V2Edge.LEFT, V2Edge.RIGHT -> PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
        V2Edge.TOP, V2Edge.BOTTOM -> PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
        V2Edge.TOP_LEFT, V2Edge.BOTTOM_RIGHT -> PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
        V2Edge.TOP_RIGHT, V2Edge.BOTTOM_LEFT -> PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
        null -> PointerIcon.TYPE_ARROW
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? {
        return PointerIcon.getSystemIcon(context, pointerIconTypeAt(event.getX(pointerIndex), event.getY(pointerIndex)))
    }
}

/** Breeze title bar drawn inside Dextop's own window. */
@SuppressLint("ViewConstructor")
internal class V2TitleBar(
    context: Context,
    private val host: V2WindowHost,
    private val window: V2Window,
) : View(context) {
    private enum class Button { BACK, MINIMIZE, MAXIMIZE, CLOSE }

    private val buttonsWithBack = Button.entries
    private val buttonsWithoutBack = Button.entries.filter { it != Button.BACK }
    /** The buttons this window shows: Back only for Android applications. */
    private val buttons get() = if (host.hasBackButton(window)) buttonsWithBack else buttonsWithoutBack

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val background = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PlasmaTheme.sans; textAlign = Paint.Align.CENTER }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint().apply { strokeWidth = 1f }
    private val glyphs = mapOf(
        Button.MINIMIZE to GlyphDrawable(Glyph.MINIMIZE, 0, 1.5f),
        Button.MAXIMIZE to GlyphDrawable(Glyph.MAXIMIZE, 0, 1.5f),
        Button.CLOSE to GlyphDrawable(Glyph.CLOSE, 0, 1.5f),
        Button.BACK to GlyphDrawable(Glyph.BACK, 0, 1.5f),
    )
    private val restoreGlyph = GlyphDrawable(Glyph.RESTORE, 0, 1.4f)
    private var hovered: Button? = null
    private var pressed: Button? = null
    private val hoverProgress = HashMap<Button, Float>()
    private var hoverAnimator: ValueAnimator? = null
    private var activeFraction = 1f
    private var lastActive: Boolean? = null
    private var activeAnimator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var lastClickAt = 0L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val rect = RectF()
    private val hitRect = RectF()
    private val hoverStart = FloatArray(Button.entries.size)
    private val path = Path()

    init {
        setOnHoverListener { _, event ->
            val next = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else buttonAt(event.x, event.y)
            if (next != hovered) {
                hovered = next
                animateHover()
                removeCallbacks(snapMenu)
                if (next == Button.MAXIMIZE && host.bookStyle && !window.fullscreen) postDelayed(snapMenu, 450L)
            }
            true
        }
    }

    /** Book: resting on (or holding) the maximize button offers the snap layouts. */
    private val snapMenu = Runnable {
        val r = buttonRect(Button.MAXIMIZE)
        val origin = IntArray(2).also(::getLocationOnScreen)
        pressed = null
        invalidate()
        host.showSnapMenu(window, RectF(origin[0] + r.left, origin[1] + r.top, origin[0] + r.right, origin[1] + r.bottom))
    }

    private fun fillButtonRect(button: Button, out: RectF): RectF {
        val book = host.bookStyle
        val size = dp(if (book) 32f else 20f)
        val gap = dp(if (book) 4f else 6f)
        val index = when (button) { Button.CLOSE -> 0; Button.MAXIMIZE -> 1; Button.MINIMIZE -> 2; Button.BACK -> 3 }
        val cx = width - dp(if (book) 10f else 7f) - size / 2f - index * (size + gap)
        val cy = height / 2f
        out.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        return out
    }

    private fun buttonRect(button: Button): RectF = fillButtonRect(button, RectF())

    private fun buttonAt(x: Float, y: Float): Button? = buttons.firstOrNull { button ->
        fillButtonRect(button, hitRect).apply { inset(-dp(2f), -dp(8f)) }.contains(x, y)
    }

    private fun animateHover() {
        hoverAnimator?.cancel()
        Button.entries.forEach { button -> hoverStart[button.ordinal] = hoverProgress[button] ?: 0f }
        hoverAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PlasmaTheme.SHORT_MS
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                Button.entries.forEach { button ->
                    val from = hoverStart[button.ordinal]
                    hoverProgress[button] = from + ((if (button == hovered) 1f else 0f) - from) * t
                }
                invalidate()
            }
            start()
        }
    }

    fun onActiveChanged(active: Boolean) {
        if (lastActive == null) {
            lastActive = active
            activeFraction = if (active) 1f else 0f
            return
        }
        if (lastActive == active) return
        lastActive = active
        activeAnimator?.cancel()
        activeAnimator = ValueAnimator.ofFloat(activeFraction, if (active) 1f else 0f).apply {
            duration = PlasmaTheme.LONG_MS
            interpolator = PlasmaTheme.outCubic
            addUpdateListener { activeFraction = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val palette = host.palette
        val active = host.isActive(window)
        if (lastActive == null) {
            lastActive = active
            activeFraction = if (active) 1f else 0f
        }
        val w = width.toFloat()
        val h = height.toFloat()
        if (host.bookStyle) {
            drawBook(canvas, palette, active, w, h)
            return
        }
        background.color = PlasmaTheme.blend(palette.headerInactive, palette.headerActive, activeFraction)
        canvas.drawRect(0f, 0f, w, h, background)
        line.color = PlasmaTheme.withAlpha(palette.text, 0x18)
        canvas.drawLine(0f, h - .5f, w, h - .5f, line)
        val iconSize = dp(16f)
        rect.set(dp(8f), (h - iconSize) / 2f, dp(8f) + iconSize, (h + iconSize) / 2f)
        canvas.drawIcon(window.icon, rect, if (active) 255 else 170)
        titlePaint.textSize = dp(13f)
        titlePaint.color = PlasmaTheme.blend(palette.inactiveText, palette.text, activeFraction)
        val leftLimit = dp(32f)
        val rightLimit = w - dp(buttons.size * 26f + 10f)
        val title = TextUtilsCompat.ellipsize(window.title, titlePaint, (rightLimit - leftLimit).coerceAtLeast(0f))
        val half = titlePaint.measureText(title) / 2f
        val x = (w / 2f).coerceIn(leftLimit + half, (rightLimit - half).coerceAtLeast(leftLimit + half))
        canvas.drawText(title, x, h / 2f - (titlePaint.descent() + titlePaint.ascent()) / 2f, titlePaint)
        buttons.forEach { button ->
            val r = buttonRect(button)
            val hover = hoverProgress[button] ?: 0f
            val isPressed = pressed == button
            val glyph = if (button == Button.MAXIMIZE && window.maximized) restoreGlyph else glyphs.getValue(button)
            val baseColor = PlasmaTheme.blend(palette.inactiveText, palette.text, activeFraction)
            if (button == Button.CLOSE) {
                buttonPaint.color = PlasmaTheme.withAlpha(palette.negative, ((if (isPressed) 1f else hover) * 255).toInt())
                glyph.color = PlasmaTheme.blend(baseColor, 0xFFFFFFFF.toInt(), if (isPressed) 1f else hover)
            } else {
                buttonPaint.color = PlasmaTheme.withAlpha(palette.text, ((if (isPressed) .38f else hover * .2f) * 255).toInt())
                glyph.color = baseColor
            }
            canvas.drawOval(r, buttonPaint)
            glyph.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            glyph.draw(canvas)
        }
        path.reset()
    }

    /** Material 3: one tonal surface with the window, title at the start, tonal circular buttons. */
    private val chevron = GlyphDrawable(Glyph.CHEVRON_DOWN, 0, 1.6f, true)
    private val bookGlyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val restoreStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeJoin = Paint.Join.ROUND
    }

    /** Android's "restore" glyph on the 24-unit grid: a window with another behind it. */
    private fun drawRestore(canvas: Canvas) {
        restoreStroke.color = bookGlyph.color
        rect.set(5f, 8.5f, 15.5f, 19f)
        canvas.drawRoundRect(rect, 1.6f, 1.6f, restoreStroke)
        path.reset()
        path.moveTo(8.5f, 8.5f)
        path.lineTo(8.5f, 6.6f)
        path.quadTo(8.5f, 5f, 10.1f, 5f)
        path.lineTo(17.4f, 5f)
        path.quadTo(19f, 5f, 19f, 6.6f)
        path.lineTo(19f, 13.9f)
        path.quadTo(19f, 15.5f, 17.4f, 15.5f)
        path.lineTo(15.5f, 15.5f)
        canvas.drawPath(path, restoreStroke)
    }
    /** Right edge of Book's icon, name and chevron, which open the window menu. */
    private var menuRight = 0f

    private fun drawBook(canvas: Canvas, palette: PlasmaPalette, active: Boolean, w: Float, h: Float) {
        background.color = PlasmaTheme.blend(palette.headerInactive, palette.headerActive, activeFraction)
        canvas.drawRect(0f, 0f, w, h, background)
        val iconSize = dp(20f)
        val contentStart = dp(12f)
        rect.set(contentStart, (h - iconSize) / 2f, contentStart + iconSize, (h + iconSize) / 2f)
        canvas.drawIcon(window.icon, rect, if (active) 255 else 170)
        titlePaint.textAlign = Paint.Align.LEFT
        titlePaint.typeface = PlasmaTheme.sansMedium
        titlePaint.textSize = dp(14f)
        titlePaint.color = PlasmaTheme.blend(palette.inactiveText, palette.text, activeFraction)
        val left = contentStart + iconSize + dp(10f)
        val right = buttonRect(buttons.first()).left - dp(28f)
        val title = TextUtilsCompat.ellipsize(window.title, titlePaint, (right - left).coerceAtLeast(0f))
        canvas.drawText(title, left, h / 2f - (titlePaint.descent() + titlePaint.ascent()) / 2f, titlePaint)
        // The name and its chevron open the window menu, as on a Pixel laptop.
        val chevronLeft = left + titlePaint.measureText(title) + dp(4f)
        val chevronSize = dp(18f)
        chevron.color = titlePaint.color
        chevron.setBounds(chevronLeft.toInt(), ((h - chevronSize) / 2f).toInt(), (chevronLeft + chevronSize).toInt(), ((h + chevronSize) / 2f).toInt())
        chevron.draw(canvas)
        menuRight = chevronLeft + chevronSize + dp(4f)
        if (window.alwaysOnTop) {
            val pinLeft = menuRight + dp(2f)
            val pinSize = dp(15f)
            bookGlyph.color = palette.accent
            canvas.save()
            canvas.translate(pinLeft, (h - pinSize) / 2f)
            canvas.scale(pinSize / 24f, pinSize / 24f)
            GlyphPainter.symbolPath("keep", true)?.let { canvas.drawPath(it, bookGlyph) }
            canvas.restore()
            menuRight = pinLeft + pinSize + dp(4f)
        }
        titlePaint.textAlign = Paint.Align.CENTER
        titlePaint.typeface = PlasmaTheme.sans
        buttons.forEach { button ->
            val r = buttonRect(button)
            val hover = hoverProgress[button] ?: 0f
            val isPressed = pressed == button
            // As in Android's desktop windowing: plain outline glyphs, a soft circle under the pointer.
            buttonPaint.color = PlasmaTheme.withAlpha(palette.text, ((if (isPressed) .2f else hover * .12f) * 255).toInt())
            canvas.drawOval(r, buttonPaint)
            bookGlyph.color = PlasmaTheme.blend(palette.inactiveText, palette.text, activeFraction)
            val tiled = window.maximized || window.tile != TileZone.NONE
            val name = when (button) {
                Button.BACK -> "arrow_back"
                Button.MINIMIZE -> "remove"
                Button.MAXIMIZE -> when {
                    window.fullscreen -> "fullscreen_exit"
                    tiled -> null
                    else -> "crop_square"
                }
                Button.CLOSE -> "close"
            }
            val size = r.width() * .6f
            canvas.save()
            canvas.translate(r.centerX() - size / 2f, r.centerY() - size / 2f)
            canvas.scale(size / 24f, size / 24f)
            val symbolPath = name?.let { GlyphPainter.symbolPath(it, false) }
            if (symbolPath != null) canvas.drawPath(symbolPath, bookGlyph)
            else drawRestore(canvas)
            canvas.restore()
        }
    }

    /** The release of a right-click belongs to the window menu, not to a title-bar button. */
    private var secondaryGesture = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (secondaryGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) secondaryGesture = false
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                    host.activate(window)
                    secondaryGesture = true
                    host.showWindowMenu(window, event.rawX, event.rawY)
                    return true
                }
                if (event.isButtonPressed(MotionEvent.BUTTON_TERTIARY)) {
                    host.minimize(window)
                    return true
                }
                pressed = buttonAt(event.x, event.y)
                if (pressed != Button.MINIMIZE && pressed != Button.CLOSE) {
                    host.activate(window)
                }
                if (pressed == Button.MAXIMIZE && host.bookStyle && !window.fullscreen) postDelayed(snapMenu, ViewConfiguration.getLongPressTimeout().toLong())
                downX = event.rawX
                downY = event.rawY
                dragging = false
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val activeBtn = pressed
                if (activeBtn != null) {
                    val stillInside = fillButtonRect(activeBtn, hitRect).apply { inset(-dp(6f), -dp(8f)) }.contains(event.x, event.y)
                    if (!stillInside) {
                        removeCallbacks(snapMenu)
                        pressed = null
                        invalidate()
                    }
                    return true
                }
                if (!dragging && (kotlin.math.abs(event.rawX - downX) > slop || kotlin.math.abs(event.rawY - downY) > slop)) {
                    dragging = true
                    host.beginMove(window, downX, downY)
                }
                if (dragging) host.move(window, event.rawX, event.rawY)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(snapMenu)
                val button = pressed
                pressed = null
                invalidate()
                val releasedOnButton = button != null &&
                    fillButtonRect(button, hitRect).apply { inset(-dp(6f), -dp(8f)) }.contains(event.x, event.y)
                when {
                    releasedOnButton -> when (button) {
                        Button.BACK -> host.goBack(window)
                        Button.MINIMIZE -> host.minimize(window)
                        Button.MAXIMIZE -> if (window.fullscreen) host.toggleFullscreen(window) else host.toggleMaximize(window)
                        Button.CLOSE -> host.close(window)
                    }
                    dragging -> host.endMove(window, event.rawX, event.rawY)
                    event.x < (if (host.bookStyle) menuRight else dp(30f)) -> host.showWindowMenu(window, event.rawX, event.rawY)
                    event.eventTime - lastClickAt < ViewConfiguration.getDoubleTapTimeout() -> {
                        when (host.doubleClickTitlebarAction()) {
                            "minimize" -> host.minimize(window)
                            "fullscreen" -> host.toggleFullscreen(window)
                            "none" -> Unit
                            else -> host.toggleMaximize(window)
                        }
                        lastClickAt = 0L
                    }
                    else -> lastClickAt = event.eventTime
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(snapMenu)
                if (dragging) host.endMove(window, event.rawX, event.rawY)
                pressed = null
                dragging = false
                invalidate()
            }
        }
        return true
    }
}
