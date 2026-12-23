package moe.n4tsu.dextop.plasma

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import kotlin.math.hypot

/**
 * Material 3 Expressive overlay drawn over a game window's contentFrame:
 * - **Play mode (locked)**: full-window blocking shield + centered crosshair reticle.
 *   Consumes 100% of mouse/touch events so nothing leaks through to the game underneath.
 * - **Play mode (Alt held / unlocked)**: completely pass-through so direct touch works immediately.
 * - **Edit mode**: spacious, mobile-friendly Material 3 Expressive 2-row floating editor card
 *   with large touch targets, contextual selected-node controls, Gacha Stick toggle, Sensitivity
 *   controls, and clean draggable nodes over the live game.
 */
@SuppressLint("ViewConstructor")
internal class GameOverlayView(
    context: Context,
    darkTheme: Boolean = true,
    private val onSaveProfile: (GameKeymapProfile) -> Unit,
    private val onCloseEditor: () -> Unit,
    private val onShieldMouseEvent: (MotionEvent) -> Boolean = { false },
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun dpi(v: Float) = (v * density).toInt()

    private val scheme = BookTheme.scheme(context, darkTheme)
    private val colSurface = scheme.surfaceContainerHigh.toArgb()
    private val colSurfaceLow = scheme.surfaceContainer.toArgb()
    private val colOnSurface = scheme.onSurface.toArgb()
    private val colOnSurfaceVar = scheme.onSurfaceVariant.toArgb()
    private val colPrimary = scheme.primary.toArgb()
    private val colOnPrimary = scheme.onPrimary.toArgb()
    private val colPrimaryCont = scheme.primaryContainer.toArgb()
    private val colOnPrimaryCont = scheme.onPrimaryContainer.toArgb()
    private val colSecondaryCont = scheme.secondaryContainer.toArgb()
    private val colOnSecondaryCont = scheme.onSecondaryContainer.toArgb()
    private val colTertiaryCont = scheme.tertiaryContainer.toArgb()
    private val colOnTertiaryCont = scheme.onTertiaryContainer.toArgb()
    private val colErrorCont = scheme.errorContainer.toArgb()
    private val colOnErrorCont = scheme.onErrorContainer.toArgb()
    private val colOutline = scheme.outlineVariant.toArgb()

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private var profile: GameKeymapProfile = GameKeymapProfile("")
    private var captureActive: Boolean = false
    private var locked: Boolean = false
    var editMode: Boolean = false
        private set

    private var selectedNodeId: Int = -1
    private var draggingNodeId: Int = -1
    private var awaitingKeyForNodeId: Int = -1
    private var nextNodeId: Int = 100
    private var captureAnchorX: Float = Float.NaN
    private var captureAnchorY: Float = Float.NaN

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        pathEffect = DashPathEffect(floatArrayOf(dp(8f), dp(6f)), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colOnSurface
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val pillRect = RectF()

    private val editorCard: LinearLayout
    private val presetsRow: LinearLayout
    private val presetsButton: TextView
    private val gachaButton: TextView
    private val hintsButton: TextView
    private val sensValueView: TextView
    private val sensSlider: android.widget.SeekBar
    private val selectedLabelView: TextView
    private val sizeMinusBtn: TextView
    private val sizePlusBtn: TextView
    private val deleteBtn: TextView
    private val bindBanner: TextView
    private var presetsOpen: Boolean = false
    private val presetSlots = listOf("Preset 1", "Preset 2", "Preset 3", "Preset 4")
    private val presetSlotLoadButtons = ArrayList<TextView>()

    init {
        setWillNotDraw(false)
        isFocusable = true
        isFocusableInTouchMode = true

        editorCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpi(14f), dpi(12f), dpi(14f), dpi(12f))
            background = GradientDrawable().apply {
                setColor(withAlpha(colSurface, 0xF5))
                cornerRadius = dp(28f)
                setStroke(dpi(1.2f), withAlpha(colOutline, 0xCC))
            }
            visibility = View.GONE
        }

        fun pillButton(
            text: String,
            bg: Int = colSecondaryCont,
            fg: Int = colOnSecondaryCont,
            endMarginDp: Float = 8f,
            horizPadDp: Float = 14f,
            minWidthDp: Float = 0f,
            onClick: () -> Unit,
        ): TextView = TextView(context).apply {
            this.text = text
            setTextColor(fg)
            textSize = 13f
            maxLines = 1
            isSingleLine = true
            gravity = Gravity.CENTER
            minHeight = dpi(38f)
            if (minWidthDp > 0f) minWidth = dpi(minWidthDp)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpi(horizPadDp), dpi(8f), dpi(horizPadDp), dpi(8f))
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(19f)
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dpi(endMarginDp)
            }
        }

        // Row 1: Primary actions — spacious, never clipped or squished
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        gachaButton = pillButton("Gacha: ON", colTertiaryCont, colOnTertiaryCont) {
            profile = profile.copy(gachaDragJoystick = !profile.gachaDragJoystick)
            refreshEditorControls(animate = true)
        }
        hintsButton = pillButton("Hints: ON", colSecondaryCont, colOnSecondaryCont) {
            profile = profile.copy(showKeyHints = !profile.showKeyHints)
            refreshEditorControls(animate = true)
        }
        presetsButton = pillButton("Presets", colSurfaceLow, colOnSurface) {
            presetsOpen = !presetsOpen
            refreshEditorControls(animate = true)
        }
        topRow.addView(pillButton("+ Key", colPrimaryCont, colOnPrimaryCont) { addKeyNode() })
        topRow.addView(gachaButton)
        topRow.addView(hintsButton)
        topRow.addView(presetsButton)
        topRow.addView(pillButton("Reset", colSurfaceLow, colOnSurfaceVar) { resetNodes() })
        topRow.addView(
            pillButton("✓ Done", colPrimary, colOnPrimary, endMarginDp = 0f, horizPadDp = 18f, minWidthDp = 82f) {
                onSaveProfile(profile)
                setEditMode(false)
                onCloseEditor()
            }
        )

        // Row 2: Mouse sensitivity slider + stepper + selected node controls
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpi(10f)
            }
        }
        selectedLabelView = TextView(context).apply {
            text = "Tap a control to edit"
            setTextColor(colOnSurfaceVar)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpi(4f), 0, dpi(8f), 0)
        }
        sizeMinusBtn = pillButton("−", colSurfaceLow, colOnSurface, endMarginDp = 6f, horizPadDp = 12f) {
            resizeSelected(-0.015f)
        }
        sizePlusBtn = pillButton("+", colSurfaceLow, colOnSurface, endMarginDp = 8f, horizPadDp = 12f) {
            resizeSelected(0.015f)
        }
        deleteBtn = pillButton("Remove", colErrorCont, colOnErrorCont, endMarginDp = 10f, horizPadDp = 12f) {
            deleteSelected()
        }

        val sensTitle = TextView(context).apply {
            text = "Mouse Sens"
            setTextColor(colOnSurfaceVar)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpi(4f), 0, dpi(6f), 0)
        }
        sensValueView = TextView(context).apply {
            setTextColor(colOnSurface)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpi(4f), 0, dpi(6f), 0)
            minWidth = dpi(44f)
            gravity = Gravity.CENTER
        }
        sensSlider = android.widget.SeekBar(context).apply {
            max = 375 // 0.25x .. 4.00x (0.01x increments)
            layoutParams = LinearLayout.LayoutParams(dpi(110f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dpi(4f)
            }
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val next = ((progress + 25) / 100f).coerceIn(0.25f, 4.0f)
                    profile = profile.copy(aimSensitivity = next)
                    sensValueView.text = "%.2fx".format(next)
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        bottomRow.addView(selectedLabelView)
        bottomRow.addView(sizeMinusBtn)
        bottomRow.addView(sizePlusBtn)
        bottomRow.addView(deleteBtn)
        bottomRow.addView(sensTitle)
        bottomRow.addView(pillButton("−", colSurfaceLow, colOnSurface, endMarginDp = 4f, horizPadDp = 11f) {
            adjustSensitivity(-0.10f)
        })
        bottomRow.addView(sensSlider)
        bottomRow.addView(sensValueView)
        bottomRow.addView(pillButton("+", colSurfaceLow, colOnSurface, endMarginDp = 0f, horizPadDp = 11f) {
            adjustSensitivity(0.10f)
        })

        // Row 3: Expandable Presets tray (save & load overlay layouts in 1 tap)
        presetsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpi(10f)
            }
        }
        presetSlots.forEachIndexed { idx, slotName ->
            val slotBox = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpi(8f), dpi(4f), dpi(6f), dpi(4f))
                background = GradientDrawable().apply {
                    setColor(colSurfaceLow)
                    cornerRadius = dp(16f)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx < presetSlots.lastIndex) marginEnd = dpi(8f)
                }
            }
            val loadBtn = pillButton(slotName, colSecondaryCont, colOnSecondaryCont, endMarginDp = 4f, horizPadDp = 10f) {
                val loaded = GameKeymapStore.loadPreset(context, slotName, profile.packageName)
                if (loaded != null) {
                    profile = loaded
                    selectedNodeId = -1
                    nextNodeId = (profile.nodes.maxOfOrNull { it.id } ?: 10) + 1
                    refreshEditorControls()
                    invalidate()
                    showStatusBanner("Loaded $slotName")
                } else {
                    showStatusBanner("$slotName is empty — tap Save first")
                }
            }
            val saveBtn = pillButton("Save", colPrimaryCont, colOnPrimaryCont, endMarginDp = 0f, horizPadDp = 10f) {
                GameKeymapStore.savePreset(context, slotName, profile)
                refreshEditorControls()
                showStatusBanner("Saved layout to $slotName")
            }
            presetSlotLoadButtons += loadBtn
            slotBox.addView(loadBtn)
            slotBox.addView(saveBtn)
            presetsRow.addView(slotBox)
        }

        editorCard.addView(topRow)
        editorCard.addView(bottomRow)
        editorCard.addView(presetsRow)

        addView(
            editorCard,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dpi(14f)
            },
        )

        // Bottom banner shown when waiting for a keyboard key press to rebind a button
        bindBanner = TextView(context).apply {
            setTextColor(colOnTertiaryCont)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dpi(18f), dpi(10f), dpi(18f), dpi(10f))
            background = GradientDrawable().apply {
                setColor(colTertiaryCont)
                cornerRadius = dp(20f)
            }
            visibility = View.GONE
        }
        addView(
            bindBanner,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dpi(20f)
            },
        )
    }

    private fun showStatusBanner(msg: String) {
        bindBanner.text = msg
        bindBanner.visibility = View.VISIBLE
        removeCallbacks(hideBannerRunnable)
        postDelayed(hideBannerRunnable, 1800L)
    }

    private val hideBannerRunnable = Runnable {
        if (awaitingKeyForNodeId < 0) bindBanner.visibility = View.GONE
    }

    private fun refreshEditorControls(animate: Boolean = false) {
        if (animate && isAttachedToWindow) {
            android.transition.TransitionManager.beginDelayedTransition(
                editorCard,
                android.transition.AutoTransition().apply {
                    duration = 220L
                    interpolator = M3ExpressiveMotion.emphasizedDecelerate
                },
            )
        }
        val gachaOn = profile.gachaDragJoystick
        gachaButton.text = if (gachaOn) "Gacha: ON" else "Gacha: OFF"
        (gachaButton.background as? GradientDrawable)?.setColor(if (gachaOn) colTertiaryCont else colSurfaceLow)
        gachaButton.setTextColor(if (gachaOn) colOnTertiaryCont else colOnSurfaceVar)

        val hintsOn = profile.showKeyHints
        hintsButton.text = if (hintsOn) "Hints: ON" else "Hints: OFF"
        (hintsButton.background as? GradientDrawable)?.setColor(if (hintsOn) colSecondaryCont else colSurfaceLow)
        hintsButton.setTextColor(if (hintsOn) colOnSecondaryCont else colOnSurfaceVar)

        (presetsButton.background as? GradientDrawable)?.setColor(if (presetsOpen) colSecondaryCont else colSurfaceLow)
        presetsButton.setTextColor(if (presetsOpen) colOnSecondaryCont else colOnSurface)
        presetsRow.visibility = if (presetsOpen) View.VISIBLE else View.GONE
        presetSlots.forEachIndexed { idx, slotName ->
            val btn = presetSlotLoadButtons.getOrNull(idx) ?: return@forEachIndexed
            val saved = GameKeymapStore.hasPreset(context, slotName)
            btn.text = if (saved) "● $slotName" else slotName
            (btn.background as? GradientDrawable)?.setColor(if (saved) colSecondaryCont else colSurface)
            btn.setTextColor(if (saved) colOnSecondaryCont else colOnSurfaceVar)
        }

        sensValueView.text = "%.2fx".format(profile.aimSensitivity)
        sensSlider.progress = ((profile.aimSensitivity * 100f).toInt() - 25).coerceIn(0, 375)

        val selected = profile.nodes.firstOrNull { it.id == selectedNodeId }
        if (selected != null) {
            val name = when (selected.type) {
                GameNodeType.CROSSHAIR -> "Crosshair"
                GameNodeType.WASD -> "WASD"
                GameNodeType.KEY -> "Key [${selected.label}]"
            }
            selectedLabelView.text = name
            selectedLabelView.setTextColor(colOnSurface)
            sizeMinusBtn.visibility = View.VISIBLE
            sizePlusBtn.visibility = View.VISIBLE
            deleteBtn.visibility = if (selected.type == GameNodeType.KEY) View.VISIBLE else View.GONE
        } else {
            selectedLabelView.text = "Tap a control"
            selectedLabelView.setTextColor(colOnSurfaceVar)
            sizeMinusBtn.visibility = View.GONE
            sizePlusBtn.visibility = View.GONE
            deleteBtn.visibility = View.GONE
        }
        editorCard.requestLayout()
    }

    fun updateState(profile: GameKeymapProfile, active: Boolean, locked: Boolean) {
        this.profile = profile
        this.captureActive = active
        if (!locked) {
            captureAnchorX = Float.NaN
            captureAnchorY = Float.NaN
        }
        this.locked = locked
        nextNodeId = (profile.nodes.maxOfOrNull { it.id } ?: 10) + 1
        refreshEditorControls()
        // Outside Edit mode, keep GameOverlayView completely GONE so touch passes through 100% natively!
        isClickable = editMode
        pointerIcon = android.view.PointerIcon.getSystemIcon(
            context,
            android.view.PointerIcon.TYPE_ARROW,
        )
        visibility = if (editMode) View.VISIBLE else View.GONE
        if (editMode) invalidate()
    }

    fun setEditMode(enabled: Boolean) {
        editMode = enabled
        awaitingKeyForNodeId = -1
        draggingNodeId = -1
        if (!enabled) {
            selectedNodeId = -1
            presetsOpen = false
        }
        bindBanner.visibility = View.GONE
        editorCard.visibility = if (enabled) View.VISIBLE else View.GONE
        refreshEditorControls()
        isClickable = enabled
        pointerIcon = android.view.PointerIcon.getSystemIcon(
            context,
            android.view.PointerIcon.TYPE_ARROW,
        )
        visibility = if (enabled) View.VISIBLE else View.GONE
        if (enabled) requestFocus()
        invalidate()
    }

    private fun addKeyNode() {
        val id = nextNodeId++
        val node = GameKeymapNode(
            id = id,
            type = GameNodeType.KEY,
            normX = 0.5f,
            normY = 0.55f,
            radius = 0.055f,
            keyCode = KeyEvent.KEYCODE_F,
            label = "F",
        )
        profile = profile.copy(nodes = profile.nodes + node)
        selectedNodeId = id
        awaitingKeyForNodeId = id
        bindBanner.text = "Press any keyboard key to bind  ·  Esc to cancel"
        bindBanner.visibility = View.VISIBLE
        refreshEditorControls()
        requestFocus()
        invalidate()
    }

    private fun resizeSelected(delta: Float) {
        if (selectedNodeId < 0) return
        profile = profile.copy(
            nodes = profile.nodes.map { n ->
                if (n.id == selectedNodeId) n.copy(radius = (n.radius + delta).coerceIn(0.035f, 0.35f)) else n
            }
        )
        invalidate()
    }

    private fun adjustSensitivity(delta: Float) {
        profile = profile.copy(aimSensitivity = (profile.aimSensitivity + delta).coerceIn(0.25f, 4.0f))
        refreshEditorControls()
        invalidate()
    }

    private fun deleteSelected() {
        if (selectedNodeId < 0) return
        val target = profile.nodes.firstOrNull { it.id == selectedNodeId } ?: return
        if (target.type != GameNodeType.KEY) return
        profile = profile.copy(nodes = profile.nodes.filterNot { it.id == selectedNodeId })
        selectedNodeId = -1
        awaitingKeyForNodeId = -1
        bindBanner.visibility = View.GONE
        refreshEditorControls()
        invalidate()
    }

    private fun resetNodes() {
        profile = profile.copy(
            nodes = GameKeymapProfile.defaultNodes(),
            aimSensitivity = 1.15f,
            gachaDragJoystick = true,
        )
        selectedNodeId = -1
        awaitingKeyForNodeId = -1
        bindBanner.visibility = View.GONE
        refreshEditorControls()
        invalidate()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (editMode && awaitingKeyForNodeId >= 0 && event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                awaitingKeyForNodeId = -1
                bindBanner.visibility = View.GONE
                return true
            }
            val niceLabel = KeyEvent.keyCodeToString(event.keyCode)
                .removePrefix("KEYCODE_")
                .replace("SPACE", "Spc")
                .take(5)
            profile = profile.copy(
                nodes = profile.nodes.map { n ->
                    if (n.id == awaitingKeyForNodeId) n.copy(keyCode = event.keyCode, label = niceLabel) else n
                }
            )
            awaitingKeyForNodeId = -1
            bindBanner.visibility = View.GONE
            refreshEditorControls()
            invalidate()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isMouseEvent(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_MOUSE) ||
            (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)

    /**
     * Localized capture box directly under the mouse pointer (instead of blocking the full window).
     * Because kernel EVIOCGRAB locks the physical mouse in place, only a compact 88dp box around
     * the pointer's capture position is needed to catch any stray pointer events while leaving the
     * rest of the window completely open for direct touch.
     */
    private fun isInsideCaptureBox(event: MotionEvent): Boolean {
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        if (captureAnchorX.isNaN() || captureAnchorY.isNaN()) {
            captureAnchorX = event.x.coerceIn(0f, w)
            captureAnchorY = event.y.coerceIn(0f, h)
        }
        val half = dp(44f)
        return kotlin.math.abs(event.x - captureAnchorX) <= half &&
            kotlin.math.abs(event.y - captureAnchorY) <= half
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!editMode && captureActive && locked && isMouseEvent(event) && isInsideCaptureBox(event)) {
            onShieldMouseEvent(event)
            return true
        }
        return false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!editMode && captureActive && locked && isMouseEvent(event) && isInsideCaptureBox(event)) {
            onShieldMouseEvent(event)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) {
            if (captureActive && locked && isMouseEvent(event) && isInsideCaptureBox(event)) {
                onShieldMouseEvent(event)
                return true
            }
            return false
        }
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        val minDim = minOf(w, h)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = profile.nodes.lastOrNull { node ->
                    val cx = node.normX * w
                    val cy = node.normY * h
                    val r = (node.radius * minDim).coerceAtLeast(dp(32f))
                    hypot((event.x - cx).toDouble(), (event.y - cy).toDouble()) <= r
                }
                if (hit != null) {
                    selectedNodeId = hit.id
                    draggingNodeId = hit.id
                    if (hit.type == GameNodeType.KEY) {
                        awaitingKeyForNodeId = hit.id
                        bindBanner.text = "Selected [${hit.label}]  ·  Press any key to rebind or drag to move"
                        bindBanner.visibility = View.VISIBLE
                        requestFocus()
                    } else {
                        awaitingKeyForNodeId = -1
                        bindBanner.visibility = View.GONE
                    }
                    refreshEditorControls()
                    invalidate()
                } else {
                    selectedNodeId = -1
                    draggingNodeId = -1
                    awaitingKeyForNodeId = -1
                    bindBanner.visibility = View.GONE
                    refreshEditorControls()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingNodeId >= 0) {
                    val nx = (event.x / w).coerceIn(0.03f, 0.97f)
                    val ny = (event.y / h).coerceIn(0.04f, 0.96f)
                    profile = profile.copy(
                        nodes = profile.nodes.map { n ->
                            if (n.id == draggingNodeId) n.copy(normX = nx, normY = ny) else n
                        }
                    )
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingNodeId = -1
                return true
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        val minDim = minOf(w, h)

        if (editMode) {
            canvas.drawColor(0x66000000)
            profile.nodes.forEach { node ->
                val cx = node.normX * w
                val cy = node.normY * h
                val r = (node.radius * minDim).coerceAtLeast(dp(30f))
                val selected = node.id == selectedNodeId
                when (node.type) {
                    GameNodeType.CROSSHAIR -> {
                        fillPaint.color = withAlpha(colPrimaryCont, if (selected) 0x42 else 0x26)
                        canvas.drawCircle(cx, cy, r, fillPaint)
                        dashedPaint.color = withAlpha(colPrimary, if (selected) 0xFF else 0xCC)
                        canvas.drawCircle(cx, cy, r, dashedPaint)
                        strokePaint.color = colPrimary
                        strokePaint.strokeWidth = dp(2.2f)
                        val cross = dp(14f)
                        canvas.drawLine(cx - cross, cy, cx + cross, cy, strokePaint)
                        canvas.drawLine(cx, cy - cross, cx, cy + cross, strokePaint)
                        textPaint.color = colOnSurface
                        textPaint.textSize = dp(13f)
                        canvas.drawText("CROSSHAIR", cx, cy + dp(32f), textPaint)
                    }
                    GameNodeType.WASD -> {
                        fillPaint.color = withAlpha(if (selected) colPrimaryCont else colSurface, 0xD6)
                        canvas.drawCircle(cx, cy, r, fillPaint)
                        strokePaint.color = if (selected) colPrimary else withAlpha(colOutline, 0xDD)
                        strokePaint.strokeWidth = if (selected) dp(3f) else dp(1.8f)
                        canvas.drawCircle(cx, cy, r, strokePaint)
                        fillPaint.color = withAlpha(colPrimary, 0x66)
                        canvas.drawCircle(cx, cy, r * 0.22f, fillPaint)
                        textPaint.color = if (selected) colOnPrimaryCont else colOnSurface
                        textPaint.textSize = dp(14f)
                        val off = r * 0.62f
                        canvas.drawText("W", cx, cy - off + dp(5f), textPaint)
                        canvas.drawText("S", cx, cy + off + dp(5f), textPaint)
                        canvas.drawText("A", cx - off, cy + dp(5f), textPaint)
                        canvas.drawText("D", cx + off, cy + dp(5f), textPaint)
                    }
                    GameNodeType.KEY -> {
                        val (bg, fg) = if (selected) colPrimary to colOnPrimary else colSurface to colOnSurface
                        fillPaint.color = withAlpha(bg, 0xE6)
                        canvas.drawCircle(cx, cy, r, fillPaint)
                        strokePaint.color = if (selected) colOnPrimary else withAlpha(colOutline, 0xCC)
                        strokePaint.strokeWidth = if (selected) dp(2.8f) else dp(1.5f)
                        canvas.drawCircle(cx, cy, r, strokePaint)
                        textPaint.color = fg
                        textPaint.textSize = dp(13.5f)
                        canvas.drawText(node.label.ifEmpty { "KEY" }, cx, cy + dp(5f), textPaint)
                    }
                }
            }
            return
        }

        // Play Mode: Material 3 tonal pill HUD + center crosshair when locked
        if (captureActive) {
            if (locked) {
                val crossNode = profile.nodes.firstOrNull { it.type == GameNodeType.CROSSHAIR }
                val cx = (crossNode?.normX ?: 0.5f) * w
                val cy = (crossNode?.normY ?: 0.5f) * h
                strokePaint.color = withAlpha(colOnSurface, 0xD9)
                strokePaint.strokeWidth = dp(1.6f)
                val gap = dp(4f)
                val arm = dp(9f)
                canvas.drawLine(cx - arm, cy, cx - gap, cy, strokePaint)
                canvas.drawLine(cx + gap, cy, cx + arm, cy, strokePaint)
                canvas.drawLine(cx, cy - arm, cx, cy - gap, strokePaint)
                canvas.drawLine(cx, cy + gap, cx, cy + arm, strokePaint)
                fillPaint.color = colPrimary
                canvas.drawCircle(cx, cy, dp(2f), fillPaint)
            }
            val badge = if (locked) "Capture Active  ·  Hold Alt for touch  ·  ~ to unlock" else "Touch Cursor  ·  Release Alt or ~ to lock"
            textPaint.textSize = dp(11.5f)
            val tw = textPaint.measureText(badge)
            val pw = tw + dp(24f)
            val ph = dp(28f)
            val left = (w - pw) * 0.5f
            val top = dp(10f)
            pillRect.set(left, top, left + pw, top + ph)
            fillPaint.color = withAlpha(if (locked) colPrimaryCont else colSurfaceLow, 0xDE)
            canvas.drawRoundRect(pillRect, ph * 0.5f, ph * 0.5f, fillPaint)
            strokePaint.color = withAlpha(if (locked) colPrimary else colOutline, 0x99)
            strokePaint.strokeWidth = dp(1f)
            canvas.drawRoundRect(pillRect, ph * 0.5f, ph * 0.5f, strokePaint)
            textPaint.color = if (locked) colOnPrimaryCont else colOnSurfaceVar
            canvas.drawText(badge, w * 0.5f, top + ph * 0.67f, textPaint)
        }
    }
}

/**
 * 100% non-interactive key-hint overlay shown in play mode when [GameKeymapProfile.showKeyHints]
 * is enabled. Draws ONLY mapped [GameNodeType.KEY] letters as compact translucent circles/pills
 * that dynamically adapt their width to label length (e.g. circle for "E", pill for "Space"),
 * while never consuming any touch, hover, or mouse event.
 */
@SuppressLint("ViewConstructor")
internal class GameKeyHintsView(
    context: Context,
    darkTheme: Boolean = true,
) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val scheme = BookTheme.scheme(context, darkTheme)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = (scheme.surfaceContainerHigh.toArgb() and 0x00FFFFFF) or (0xBF shl 24)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = (scheme.outlineVariant.toArgb() and 0x00FFFFFF) or (0xCC shl 24)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = scheme.onSurface.toArgb()
        textAlign = Paint.Align.CENTER
        textSize = dp(11f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val pillRect = RectF()
    private var keyNodes: List<GameKeymapNode> = emptyList()

    init {
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
    override fun onHoverEvent(event: MotionEvent?): Boolean = false
    override fun onGenericMotionEvent(event: MotionEvent?): Boolean = false

    fun update(profile: GameKeymapProfile?, visible: Boolean) {
        keyNodes = if (visible && profile != null && profile.showKeyHints) {
            profile.nodes.filter { it.type == GameNodeType.KEY }
        } else {
            emptyList()
        }
        visibility = if (keyNodes.isNotEmpty()) VISIBLE else GONE
        if (keyNodes.isNotEmpty()) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (keyNodes.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        val minDiam = dp(24f)
        val horizPad = dp(12f)
        val radius = minDiam * 0.5f
        val textOffsetY = (textPaint.descent() + textPaint.ascent()) * 0.5f

        for (node in keyNodes) {
            val label = node.label.ifEmpty { "KEY" }
            val tw = textPaint.measureText(label)
            val pillW = maxOf(minDiam, tw + horizPad)
            val cx = (node.normX * w).coerceIn(pillW * 0.5f + dp(2f), (w - pillW * 0.5f - dp(2f)).coerceAtLeast(pillW * 0.5f))
            val cy = (node.normY * h).coerceIn(radius + dp(2f), (h - radius - dp(2f)).coerceAtLeast(radius))
            pillRect.set(cx - pillW * 0.5f, cy - radius, cx + pillW * 0.5f, cy + radius)
            canvas.drawRoundRect(pillRect, radius, radius, fillPaint)
            canvas.drawRoundRect(pillRect, radius, radius, strokePaint)
            canvas.drawText(label, cx, cy - textOffsetY, textPaint)
        }
    }
}
