@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.plasma

import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import moe.n4tsu.dextop.InlineStrings
import moe.n4tsu.dextop.localText

/** Book's translated text, looked up by catalog key. */
internal fun tr(key: String) = localText(key)

/** [tr] with {0}, {1}… filled in. */
internal fun trf(key: String, vararg args: Any?) = InlineStrings.format(localText(key), *args)

/** A Material Symbol (Rounded) by name, drawn from the paths in [MaterialSymbols]. */
@Composable
internal fun Sym(name: String, tint: Color, size: Dp = 24.dp, filled: Boolean = false, modifier: Modifier = Modifier) {
    val path = remember(name, filled) { GlyphPainter.symbolPath(name, filled) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier.size(size)) {
        val p = path ?: return@Canvas
        paint.color = tint.toArgb()
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.scale(this.size.width / 24f, this.size.height / 24f)
            native.drawPath(p, paint)
            native.restore()
        }
    }
}

/**
 * Horizontal AOSP Android 17 capsule battery with right terminal nub, animated fill,
 * low-battery tint, and a centered charging bolt with crisp contrast cutout.
 */
@Composable
internal fun AospHorizontalBattery(
    level: Float,
    charging: Boolean,
    tint: Color,
    height: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = level.coerceIn(0f, 1f)
    val animLevel by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(
            dampingRatio = M3ExpressiveMotion.DEFAULT_EFFECTS_DAMPING,
            stiffness = M3ExpressiveMotion.DEFAULT_EFFECTS_STIFFNESS,
        ),
        label = "aosp-horiz-battery",
    )
    val errorColor = MaterialTheme.colorScheme.error
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainer
    val chargeGreen = Color(0xFF34A853)
    val fillColor = when {
        charging -> chargeGreen
        clamped <= 0.15f -> errorColor
        else -> tint
    }
    val frameColor = when {
        charging -> tint.copy(alpha = 0.85f)
        clamped <= 0.15f -> errorColor
        else -> tint
    }
    val width = height * 1.95f
    Canvas(modifier.size(width = width, height = height)) {
        val w = size.width
        val h = size.height
        val strokeW = (h * 0.115f).coerceAtLeast(1.2.dp.toPx())
        val nubW = (h * 0.16f).coerceAtLeast(1.8.dp.toPx())
        val nubGap = (h * 0.08f).coerceAtLeast(1.dp.toPx())
        val bodyW = (w - nubW - nubGap).coerceAtLeast(1f)
        val bodyRadius = h * 0.30f

        // Translucent track inside capsule
        drawRoundRect(
            color = frameColor.copy(alpha = 0.22f),
            topLeft = Offset(strokeW * 0.5f, strokeW * 0.5f),
            size = Size(bodyW - strokeW, h - strokeW),
            cornerRadius = CornerRadius(bodyRadius, bodyRadius),
        )

        // Smooth level fill inset inside the outer stroke
        val inset = strokeW * 1.35f
        val innerW = (bodyW - inset * 2f).coerceAtLeast(0f)
        val innerH = (h - inset * 2f).coerceAtLeast(0f)
        val fillW = (innerW * animLevel).coerceAtLeast(if (animLevel > 0.01f) innerH * 0.35f else 0f)
        if (fillW > 0.5f && innerH > 0.5f) {
            val innerR = (bodyRadius - inset * 0.7f).coerceAtLeast(1.5f)
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(inset, inset),
                size = Size(fillW.coerceAtMost(innerW), innerH),
                cornerRadius = CornerRadius(innerR, innerR),
            )
        }

        // Crisp outer capsule border
        drawRoundRect(
            color = frameColor,
            topLeft = Offset(strokeW * 0.5f, strokeW * 0.5f),
            size = Size(bodyW - strokeW, h - strokeW),
            cornerRadius = CornerRadius(bodyRadius, bodyRadius),
            style = Stroke(width = strokeW),
        )

        // Right terminal nub
        val nubH = h * 0.42f
        val nubTop = (h - nubH) / 2f
        drawRoundRect(
            color = frameColor.copy(alpha = 0.85f),
            topLeft = Offset(bodyW + nubGap, nubTop),
            size = Size(nubW, nubH),
            cornerRadius = CornerRadius(nubW * 0.65f, nubW * 0.65f),
        )

        // Neat centered charging bolt with subtle outline halo for readability over any fill level
        if (charging) {
            val cx = bodyW * 0.5f
            val cy = h * 0.5f
            val bh = h * 0.76f
            val bw = bh * 0.58f
            val bolt = Path().apply {
                moveTo(cx + bw * 0.14f, cy - bh * 0.50f)
                lineTo(cx - bw * 0.44f, cy + bh * 0.06f)
                lineTo(cx - bw * 0.02f, cy + bh * 0.06f)
                lineTo(cx - bw * 0.14f, cy + bh * 0.50f)
                lineTo(cx + bw * 0.44f, cy - bh * 0.06f)
                lineTo(cx + bw * 0.02f, cy - bh * 0.06f)
                close()
            }
            drawPath(
                path = bolt,
                color = surfaceColor.copy(alpha = 0.85f),
                style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Round),
            )
            drawPath(path = bolt, color = Color.White)
        }
    }
}

/**
 * Draws a continuous hairline border along the left, top-left arc, top, top-right arc, and right
 * edges ONLY, leaving the bottom edge open so ta/**
 * Pure GPU RenderThread slide-from-behind reveal: clips to bounds and translates on the GPU
 * from completely out of view behind the taskbar ([fromBottom] = true) or behind the titlebar
 * ([fromBottom] = false) into view with zero Compose relayout or recomposition overhead.
 */
internal fun Modifier.slideFromBehind(
    progress: () -> Float,
    fromBottom: Boolean = true,
): Modifier = this.clipToBounds().graphicsLayer {
    val t = progress().coerceIn(0f, 1f)
    translationY = if (fromBottom) (1f - t) * size.height else -(1f - t) * size.height
}

h = bolt, color = Color.White)
        }
    }
}

/**
 * Draws a continuous hairline border along the left, top-left arc, top, top-right arc, and right
 * edges ONLY, leaving the bottom edge open so taskbar-attached menus merge into the taskbar.
 */

/**
 * Morphing vertical border-growth reveal: clips and expands height from 0 -> full height directly
 * out of the attached taskbar edge ([fromBottom] = true) or titlebar edge ([fromBottom] = false)
 * so menus physically emerge from the bar outline instead of floating in.
 */
internal fun Modifier.borderGrowReveal(
    progress: Float,
    fromBottom: Boolean = true,
): Modifier = this.clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val t = progress.coerceIn(0f, 1f)
    val visibleH = (placeable.height * t).roundToInt().coerceAtLeast(1)
    layout(placeable.width, visibleH) {
        val y = if (fromBottom) 0 else visibleH - placeable.height
        placeable.placeRelative(0, y)
    }
}

internal fun Modifier.dockAttachedBorder(
    topCornerRadius: Dp,
    borderColor: Color,
    strokeWidth: Dp = 1.dp,
): Modifier = this.drawWithContent {
    drawContent()
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val r = topCornerRadius.toPx().coerceAtMost(minOf(size.width / 2f, size.height))
    val path = Path().apply {
        moveTo(half, size.height)
        lineTo(half, r + half)
        arcTo(
            rect = Rect(half, half, r * 2f - half, r * 2f - half),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
        lineTo(size.width - r - half, half)
        arcTo(
            rect = Rect(size.width - r * 2f + half, half, size.width - half, r * 2f - half),
            startAngleDegrees = 270f,
            sweepAngleDegrees = 90f,
            forceMoveTo = false,
        )
        lineTo(size.width - half, size.height)
    }
    drawPath(path = path, color = borderColor, style = Stroke(width = sw))
}

/**
 * Draws a continuous hairline border along the left, bottom-left arc, bottom, bottom-right arc,
 * and right edges ONLY, leaving the top edge open so titlebar menus merge into the titlebar.
 */
internal fun Modifier.titlebarAttachedBorder(
    bottomCornerRadius: Dp,
    borderColor: Color,
    strokeWidth: Dp = 1.dp,
): Modifier = this.drawWithContent {
    drawContent()
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val r = bottomCornerRadius.toPx().coerceAtMost(minOf(size.width / 2f, size.height))
    val path = Path().apply {
        moveTo(half, 0f)
        lineTo(half, size.height - r - half)
        arcTo(
            rect = Rect(half, size.height - r * 2f + half, r * 2f - half, size.height - half),
            startAngleDegrees = 180f,
            sweepAngleDegrees = -90f,
            forceMoveTo = false,
        )
        lineTo(size.width - r - half, size.height - half)
        arcTo(
            rect = Rect(size.width - r * 2f + half, size.height - r * 2f + half, size.width - half, size.height - half),
            startAngleDegrees = 90f,
            sweepAngleDegrees = -90f,
            forceMoveTo = false,
        )
        lineTo(size.width - half, 0f)
    }
    drawPath(path = path, color = borderColor, style = Stroke(width = sw))
}

/**
 * Draws a continuous hairline border around the outer 3 edges of a side-attached submenu, leaving
 * the edge touching the parent menu open so the submenu grows out of the parent menu's side.
 */
internal fun Modifier.sideAttachedBorder(
    cornerRadius: Dp,
    borderColor: Color,
    attachRight: Boolean = false,
    strokeWidth: Dp = 1.dp,
): Modifier = this.drawWithContent {
    drawContent()
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val r = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height / 2f))
    val path = Path().apply {
        if (!attachRight) {
            // Attached on the left edge -> open left, draw top, top-right, right, bottom-right, bottom
            moveTo(0f, half)
            lineTo(size.width - r - half, half)
            arcTo(
                rect = Rect(size.width - r * 2f + half, half, size.width - half, r * 2f - half),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            lineTo(size.width - half, size.height - r - half)
            arcTo(
                rect = Rect(size.width - r * 2f + half, size.height - r * 2f + half, size.width - half, size.height - half),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            lineTo(0f, size.height - half)
        } else {
            // Attached on the right edge -> open right, draw top, top-left, left, bottom-left, bottom
            moveTo(size.width, half)
            lineTo(r + half, half)
            arcTo(
                rect = Rect(half, half, r * 2f - half, r * 2f - half),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
            lineTo(half, size.height - r - half)
            arcTo(
                rect = Rect(half, size.height - r * 2f + half, r * 2f - half, size.height - half),
                startAngleDegrees = 180f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
            lineTo(size.width, size.height - half)
        }
    }
    drawPath(path = path, color = borderColor, style = Stroke(width = sw))
}

/** A Material Symbol on a tinted circle, as a Drawable (desktop files and folders). */
internal class SymbolDrawable(private val name: String, private val tint: Int, private val container: Int) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val rect = android.graphics.RectF()
    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        paint.color = container
        rect.set(b)
        canvas.drawRoundRect(rect, b.width() * .28f, b.height() * .28f, paint)
        val path = GlyphPainter.symbolPath(name, true) ?: return
        val size = b.width() * .62f
        canvas.save()
        canvas.translate(b.exactCenterX() - size / 2f, b.exactCenterY() - size / 2f)
        canvas.scale(size / 24f, size / 24f)
        paint.color = tint
        canvas.drawPath(path, paint)
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** An app icon (or any drawable). */
@Composable
internal fun DrawableIcon(drawable: Drawable?, size: Dp, alpha: Int = 255, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val d = drawable ?: return@Canvas
        drawIntoCanvas { canvas ->
            // Previews keep their proportions, centred; icons are square anyway.
            val iw = d.intrinsicWidth
            val ih = d.intrinsicHeight
            val w = this.size.width
            val h = this.size.height
            if (iw > 0 && ih > 0 && iw != ih) {
                val scale = minOf(w / iw, h / ih)
                val dw = iw * scale
                val dh = ih * scale
                d.setBounds(((w - dw) / 2).toInt(), ((h - dh) / 2).toInt(), ((w + dw) / 2).toInt(), ((h + dh) / 2).toInt())
            } else d.setBounds(0, 0, w.toInt(), h.toInt())
            d.alpha = alpha
            d.draw(canvas.nativeCanvas)
            d.alpha = 255
        }
    }
}

/** Screen bounds of a composable (the compositor works in display coordinates). */
@Composable
internal fun Modifier.onScreen(update: (RectF) -> Unit): Modifier {
    val view = LocalView.current
    val screen = remember { IntArray(2) }
    val window = remember { IntArray(2) }
    return this.onGloballyPositioned { coordinates ->
        view.getLocationOnScreen(screen)
        view.getLocationInWindow(window)
        val b = coordinates.boundsInWindow()
        update(RectF(b.left + screen[0] - window[0], b.top + screen[1] - window[1],
            b.right + screen[0] - window[0], b.bottom + screen[1] - window[1]))
    }
}

/** Right and middle mouse buttons and hover, which plain clicks do not report. */
internal fun Modifier.pointerButtons(
    onSecondary: (() -> Unit)? = null,
    onTertiary: (() -> Unit)? = null,
    onHover: ((Boolean) -> Unit)? = null,
) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
                // Only a button with a handler takes the press; others reach the content.
                PointerEventType.Press -> when {
                    event.buttons.isSecondaryPressed && onSecondary != null -> { event.changes.forEach { it.consume() }; onSecondary() }
                    event.buttons.isTertiaryPressed && onTertiary != null -> { event.changes.forEach { it.consume() }; onTertiary() }
                }
                PointerEventType.Enter -> onHover?.invoke(true)
                PointerEventType.Exit -> onHover?.invoke(false)
            }
        }
    }
}

/** A round icon button: tonal while [selected], plain otherwise. */
@Composable
internal fun BookIconButton(
    symbol: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    selected: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    container: Color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
) {
    var hovered by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (hovered && !selected) colors.onSurface.copy(alpha = .08f) else container)
            .pointerButtons(onHover = { hovered = it })
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Sym(symbol, if (selected) colors.onPrimary else tint, size * .55f, filled = selected) }
}

/**
 * The large pill slider of Book's quick settings: a thick track whose filled part carries the
 * icon. Changes are reported while dragging; [onCommit] once more when the finger lifts.
 */
@Composable
internal fun BookSlider(
    value: Float,
    symbol: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onCommit: (Float) -> Unit = onChange,
) {
    val colors = MaterialTheme.colorScheme
    var local by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    val rawShown = (if (dragging) local else value).coerceIn(0f, 1f)
    // AOSP Android 17 QPR2 BrightnessSlider smooth value tracking & thumb/track dimensions.
    val shown by androidx.compose.animation.core.animateFloatAsState(
        targetValue = rawShown,
        animationSpec = if (dragging) androidx.compose.animation.core.snap()
        else androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 700f),
        label = "aosp-slider-value",
    )
    val handleW by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (dragging) 6.dp else 4.dp,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.65f, stiffness = 800f),
        label = "aosp-slider-thumb-w",
    )
    var widthPx by remember { mutableFloatStateOf(1f) }
    val latestChange by androidx.compose.runtime.rememberUpdatedState(onChange)
    val latestCommit by androidx.compose.runtime.rememberUpdatedState(onCommit)
    BoxWithConstraints(
        modifier.height(52.dp)
            .onGloballyPositioned { widthPx = it.size.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    dragging = true
                    local = (down.position.x / widthPx).coerceIn(0f, 1f)
                    latestChange(local)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        local = (change.position.x / widthPx).coerceIn(0f, 1f)
                        latestChange(local)
                    }
                    dragging = false
                    latestCommit(local)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val gap = 6.dp
        val trackH = 40.dp
        val usable = (maxWidth - handleW - gap * 2).coerceAtLeast(0.dp)
        val fillW = (usable * shown).coerceIn(0.dp, usable)
        val inactiveW = (usable - fillW).coerceAtLeast(0.dp)
        val showIconInActive = inactiveW < 40.dp
        val activeIconAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (showIconInActive) 1f else 0f,
            animationSpec = if (showIconInActive) {
                androidx.compose.animation.core.tween(durationMillis = 100, delayMillis = 33)
            } else {
                androidx.compose.animation.core.tween(durationMillis = 50)
            },
            label = "aosp-slider-active-icon-alpha",
        )
        val inactiveIconAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (showIconInActive) 0f else 1f,
            animationSpec = if (!showIconInActive) {
                androidx.compose.animation.core.tween(durationMillis = 100, delayMillis = 33)
            } else {
                androidx.compose.animation.core.tween(durationMillis = 50)
            },
            label = "aosp-slider-inactive-icon-alpha",
        )
        Row(
            Modifier.fillMaxWidth().height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (fillW > 1.dp) {
                Box(
                    Modifier.width(fillW).height(trackH)
                        .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 2.dp, bottomEnd = 2.dp))
                        .background(colors.primary),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (activeIconAlpha > 0.01f && fillW >= 34.dp) {
                        Box(Modifier.padding(end = 10.dp).alpha(activeIconAlpha)) {
                            Sym(symbol, colors.onPrimary, 20.dp, filled = true)
                        }
                    }
                }
            }
            Box(
                Modifier.width(handleW).height(52.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
            )
            if (inactiveW > 1.dp) {
                Box(
                    Modifier.width(inactiveW).height(trackH)
                        .clip(RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 12.dp, bottomEnd = 12.dp))
                        .background(colors.surfaceContainerHighest),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (inactiveIconAlpha > 0.01f && inactiveW >= 34.dp) {
                        Box(Modifier.padding(end = 10.dp).alpha(inactiveIconAlpha)) {
                            Sym(symbol, colors.onSurfaceVariant, 20.dp, filled = true)
                        }
                    }
                }
            }
        }
    }
}

/** One row of a settings list: icon, title and summary, and an optional trailing control. */
@Composable
internal fun BookListItem(
    title: String,
    summary: String? = null,
    symbol: String? = null,
    shape: Shape = RoundedCornerShape(4.dp),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var hovered by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (hovered && onClick != null && enabled) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
            .pointerButtons(onHover = { hovered = it })
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = if (summary == null) 18.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (symbol != null) Sym(symbol, if (enabled) colors.onSurfaceVariant else colors.outline, 22.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                color = if (enabled) colors.onSurface else colors.outline, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
    }
}

/** A grouped list: the first and last rows carry the group's large corners. */
@Composable
internal fun BookGroup(title: String? = null, rows: List<@Composable (Shape) -> Unit>) {
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        rows.forEachIndexed { index, row ->
            val top = if (index == 0) 24.dp else 4.dp
            val bottom = if (index == rows.lastIndex) 24.dp else 4.dp
            row(RoundedCornerShape(top, top, bottom, bottom))
        }
    }
}

/** A list row with a switch at its end; the whole row toggles. */
@Composable
internal fun BookSwitchItem(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    shape: Shape,
    summary: String? = null,
    symbol: String? = null,
    enabled: Boolean = true,
) = BookListItem(title, summary, symbol, shape, enabled, onClick = { onChange(!checked) }) {
    val colors = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = if (enabled) onChange else null,
        enabled = enabled,
        thumbContent = {
            Sym(
                if (checked) "check" else "close",
                if (checked) colors.primary else colors.surfaceContainerHighest,
                14.dp,
            )
        },
    )
}

/** A small label over the wallpaper (desktop icons, widget captions). */
@Composable
internal fun WallpaperText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.copy(
            color = Color.White,
            lineHeight = 14.sp,
            shadow = androidx.compose.ui.graphics.Shadow(Color(0xB0000000), androidx.compose.ui.geometry.Offset(0f, 1f), 6f),
        ),
        maxLines = 2,
        softWrap = true,
        overflow = TextOverflow.Ellipsis,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )
}

/**
 * A floating surface takes every pointer event inside it, background included: nothing under
 * a panel, menu or Book window reacts to a click, scroll or hover on it.
 */
internal fun Modifier.blockPointer() = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            event.changes.forEach { if (!it.isConsumed) it.consume() }
        }
    }
}
