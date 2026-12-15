package moe.n4tsu.dextop.plasma

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

internal fun t(key: String): String = moe.n4tsu.dextop.NativeStrings.text(key)

/** Rounded popup container with outline and outside-tap / Escape dismissal. */
@SuppressLint("ViewConstructor")
internal class PlasmaPopupFrame(
    context: Context,
    private val palette: PlasmaPalette,
    private val radiusDp: Float = 8f,
    var onOutside: (() -> Unit)? = null,
) : FrameLayout(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val box = RectF()

    init {
        setWillNotDraw(false)
        clipToOutline = false
    }

    override fun onDraw(canvas: Canvas) {
        val radius = radiusDp * resources.displayMetrics.density
        box.set(.5f, .5f, width - .5f, height - .5f)
        fill.color = palette.popup
        canvas.drawRoundRect(box, radius, radius, fill)
        stroke.color = palette.frameOutline
        canvas.drawRoundRect(box, radius, radius, stroke)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutside?.invoke()
            return true
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.action == KeyEvent.ACTION_UP) {
            onOutside?.invoke()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

/** List row used by the overview search results. */
@SuppressLint("ViewConstructor")
internal class PlasmaRow(
    context: Context,
    private val palette: PlasmaPalette,
    var icon: Drawable?,
    var text: String,
    var subtitle: String? = null,
    private val heightDp: Float = 34f,
    private val iconDp: Float = 22f,
    var checked: Boolean? = null,
    var trailing: String? = null,
    private val onRightClick: ((Float, Float) -> Unit)? = null,
    var onHoverSelect: (() -> Unit)? = null,
    private val onClick: () -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PlasmaTheme.sans }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private var hover = 0f
    private var animator: ValueAnimator? = null
    var highlighted = false
        set(value) { field = value; invalidate() }
    private val box = RectF()
    private val checkGlyph = GlyphDrawable(Glyph.CHECK, palette.accent, 2f)
    var enabledRow = true

    init {
        isFocusable = true
        setOnHoverListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> { animateTo(1f); onHoverSelect?.invoke() }
                MotionEvent.ACTION_HOVER_EXIT -> animateTo(0f)
            }
            false
        }
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(hover, target).apply {
            duration = PlasmaTheme.SHORT_MS
            addUpdateListener { hover = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            ((if (subtitle != null) heightDp + 12f else heightDp) * density).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val active = maxOf(hover, if (highlighted) 1f else 0f)
        box.set(density * 2, density, width - density * 2, height - density)
        if (active > 0f && enabledRow) {
            backgroundPaint.color = PlasmaTheme.withAlpha(palette.accent, (0x33 * active).toInt())
            canvas.drawRoundRect(box, density * 4, density * 4, backgroundPaint)
            strokePaint.color = PlasmaTheme.withAlpha(palette.accent, (0xAA * active).toInt())
            canvas.drawRoundRect(box, density * 4, density * 4, strokePaint)
        }
        var x = density * 10
        checked?.let { isChecked ->
            if (isChecked) {
                checkGlyph.setBounds(x.toInt(), (height / 2f - 8 * density).toInt(), (x + 16 * density).toInt(), (height / 2f + 8 * density).toInt())
                checkGlyph.draw(canvas)
            }
            x += density * 22
        }
        icon?.let {
            val size = iconDp * density
            box.set(x, height / 2f - size / 2f, x + size, height / 2f + size / 2f)
            canvas.drawIcon(it, box, if (enabledRow) 255 else 110)
            x += size + density * 10
        }
        textPaint.textSize = 13.5f * density
        textPaint.color = if (enabledRow) palette.text else palette.disabledText
        val trailingWidth = trailing?.let { textPaint.measureText(it) + density * 20 } ?: 0f
        val available = width - x - density * 10 - trailingWidth
        val title = TextUtilsCompat.ellipsize(text, textPaint, available)
        if (subtitle == null) {
            canvas.drawText(title, x, height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        } else {
            canvas.drawText(title, x, height / 2f - density * 2, textPaint)
            textPaint.textSize = 11.5f * density
            textPaint.color = palette.inactiveText
            canvas.drawText(TextUtilsCompat.ellipsize(subtitle!!, textPaint, available), x, height / 2f + density * 13, textPaint)
        }
        trailing?.let {
            textPaint.textSize = 12f * density
            textPaint.color = palette.inactiveText
            canvas.drawText(it, width - textPaint.measureText(it) - density * 12, height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        }
    }

    private var secondaryGesture = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!enabledRow) return true
        if (secondaryGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) secondaryGesture = false
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                    secondaryGesture = onRightClick != null
                    onRightClick?.invoke(event.rawX, event.rawY)
                    return true
                }
                highlighted = true
            }
            MotionEvent.ACTION_UP -> {
                highlighted = false
                if (event.x in 0f..width.toFloat() && event.y in 0f..height.toFloat()) {
                    if (event.eventTime - event.downTime > 600 && onRightClick != null) onRightClick.invoke(event.rawX, event.rawY)
                    else onClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> highlighted = false
        }
        return true
    }

    fun activate() = onClick()
}

internal object TextUtilsCompat {
    fun ellipsize(text: String, paint: Paint, width: Float): String {
        if (width <= 0f) return ""
        if (paint.measureText(text) <= width) return text
        var end = text.length
        val dots = paint.measureText("…")
        while (end > 0 && paint.measureText(text, 0, end) + dots > width) end--
        return text.substring(0, end) + "…"
    }

    fun wrapTwoLines(text: String, paint: Paint, width: Float): List<String> {
        if (paint.measureText(text) <= width) return listOf(text)
        var split = text.length
        while (split > 0 && paint.measureText(text, 0, split) > width) split--
        val space = text.lastIndexOf(' ', split).takeIf { it > 0 } ?: split
        return listOf(text.substring(0, space).trim(), ellipsize(text.substring(space).trim(), paint, width))
    }
}

/** Overview search field with rounded outline and accent focus ring. */
@SuppressLint("ViewConstructor")
internal class PlasmaSearchField(
    context: Context,
    private val palette: PlasmaPalette,
    hint: String,
) : EditText(context) {
    private val density = resources.displayMetrics.density
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyph = GlyphDrawable(Glyph.SEARCH, palette.inactiveText, 1.7f)
    private val box = RectF()

    init {
        background = null
        this.hint = hint
        setHintTextColor(palette.inactiveText)
        setTextColor(palette.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = PlasmaTheme.sans
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        gravity = Gravity.CENTER_VERTICAL
        setPadding((34 * density).toInt(), 0, (10 * density).toInt(), 0)
        highlightColor = PlasmaTheme.withAlpha(palette.accent, 0x66)
    }

    override fun onDraw(canvas: Canvas) {
        box.set(.5f, .5f, width - .5f, height - .5f)
        box.offset(scrollX.toFloat(), 0f)
        frame.color = palette.viewBackground
        canvas.drawRoundRect(box, density * 4, density * 4, frame)
        outline.strokeWidth = if (isFocused) density * 1.5f else 1f
        outline.color = if (isFocused) palette.accent else palette.separator
        canvas.drawRoundRect(box, density * 4, density * 4, outline)
        val size = (16 * density).toInt()
        val left = scrollX + (10 * density).toInt()
        glyph.setBounds(left, height / 2 - size / 2, left + size, height / 2 + size / 2)
        glyph.draw(canvas)
        super.onDraw(canvas)
    }
}

internal fun verticalLayout(context: Context) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
internal fun horizontalLayout(context: Context) = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}
