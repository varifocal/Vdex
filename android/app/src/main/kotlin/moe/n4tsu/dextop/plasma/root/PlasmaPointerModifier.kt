package moe.n4tsu.dextop.plasma.root

import android.os.SystemClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tool-type-aware Compose pointer modifier driven by [PlasmaInputRouter].
 *
 * Implemented as a [ModifierNodeElement] so recompositions update callback references in place
 * without `Modifier.composed` sub-compositions or cancelling active drags and long-presses.
 */
internal fun Modifier.plasmaUnifiedPointer(
    key: Any = Unit,
    cursor: PointerIcon = PointerIcon.Hand,
    onHoverChanged: ((Boolean) -> Unit)? = null,
    onPrimaryClick: (() -> Unit)? = null,
    onContextMenu: ((x: Float, y: Float) -> Unit)? = null,
    onMiddleClick: (() -> Unit)? = null,
    onScroll: ((dx: Float, dy: Float) -> Unit)? = null,
): Modifier = this
    .pointerHoverIcon(cursor)
    .then(
        PlasmaUnifiedPointerElement(
            key = key,
            onHoverChanged = onHoverChanged,
            onPrimaryClick = onPrimaryClick,
            onContextMenu = onContextMenu,
            onMiddleClick = onMiddleClick,
            onScroll = onScroll,
        )
    )

private class PlasmaUnifiedPointerElement(
    private val key: Any,
    private val onHoverChanged: ((Boolean) -> Unit)?,
    private val onPrimaryClick: (() -> Unit)?,
    private val onContextMenu: ((x: Float, y: Float) -> Unit)?,
    private val onMiddleClick: (() -> Unit)?,
    private val onScroll: ((dx: Float, dy: Float) -> Unit)?,
) : ModifierNodeElement<PlasmaUnifiedPointerNode>() {

    override fun create(): PlasmaUnifiedPointerNode = PlasmaUnifiedPointerNode(
        key = key,
        onHoverChanged = onHoverChanged,
        onPrimaryClick = onPrimaryClick,
        onContextMenu = onContextMenu,
        onMiddleClick = onMiddleClick,
        onScroll = onScroll,
    )

    override fun update(node: PlasmaUnifiedPointerNode) {
        node.updateCallbacks(
            newKey = key,
            onHoverChanged = onHoverChanged,
            onPrimaryClick = onPrimaryClick,
            onContextMenu = onContextMenu,
            onMiddleClick = onMiddleClick,
            onScroll = onScroll,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "plasmaUnifiedPointer"
        properties["key"] = key
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PlasmaUnifiedPointerElement) return false
        return key == other.key &&
            onHoverChanged === other.onHoverChanged &&
            onPrimaryClick === other.onPrimaryClick &&
            onContextMenu === other.onContextMenu &&
            onMiddleClick === other.onMiddleClick &&
            onScroll === other.onScroll
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + (onHoverChanged?.hashCode() ?: 0)
        result = 31 * result + (onPrimaryClick?.hashCode() ?: 0)
        result = 31 * result + (onContextMenu?.hashCode() ?: 0)
        result = 31 * result + (onMiddleClick?.hashCode() ?: 0)
        result = 31 * result + (onScroll?.hashCode() ?: 0)
        return result
    }
}

private class PlasmaUnifiedPointerNode(
    private var key: Any,
    private var onHoverChanged: ((Boolean) -> Unit)?,
    private var onPrimaryClick: (() -> Unit)?,
    private var onContextMenu: ((x: Float, y: Float) -> Unit)?,
    private var onMiddleClick: (() -> Unit)?,
    private var onScroll: ((dx: Float, dy: Float) -> Unit)?,
) : DelegatingNode() {

    private var router = PlasmaInputRouter()

    private val pointerNode = delegate(
        SuspendingPointerInputModifierNode {
            coroutineScope {
                var longPressJob: Job? = null
                var activePointerId = -1L
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes
                        if (changes.isEmpty()) continue
                        val target = if (activePointerId != -1L) {
                            changes.firstOrNull { it.id.value == activePointerId } ?: continue
                        } else {
                            changes[0]
                        }
                        val tool = when (target.type) {
                            PointerType.Mouse -> PlasmaInputRouter.TOOL_MOUSE
                            PointerType.Stylus, PointerType.Eraser -> PlasmaInputRouter.TOOL_STYLUS
                            else -> PlasmaInputRouter.TOOL_TOUCH
                        }

                        when (event.type) {
                            PointerEventType.Enter -> {
                                if (router.onHoverEnter(tool, target.position.x, target.position.y) ==
                                    PlasmaInputRouter.RESULT_HOVER_ENTER
                                ) {
                                    onHoverChanged?.invoke(true)
                                }
                            }

                            PointerEventType.Exit -> {
                                if (router.onHoverExit(tool) == PlasmaInputRouter.RESULT_HOVER_EXIT) {
                                    onHoverChanged?.invoke(false)
                                }
                            }

                            PointerEventType.Scroll -> {
                                val delta = target.scrollDelta
                                val scrollCb = onScroll
                                if (scrollCb != null &&
                                    router.onScroll(tool, delta.x, delta.y) == PlasmaInputRouter.RESULT_SCROLL
                                ) {
                                    target.consume()
                                    scrollCb.invoke(delta.x, delta.y)
                                }
                            }

                            PointerEventType.Press -> {
                                if (activePointerId != -1L) continue
                                activePointerId = target.id.value
                                longPressJob?.cancel()
                                val button = when {
                                    event.buttons.isSecondaryPressed -> PlasmaInputRouter.BUTTON_SECONDARY
                                    event.buttons.isTertiaryPressed -> PlasmaInputRouter.BUTTON_TERTIARY
                                    else -> PlasmaInputRouter.BUTTON_PRIMARY
                                }
                                val r = router.onDown(
                                    pointerId = target.id.value.toInt(),
                                    tool = tool,
                                    button = button,
                                    x = target.position.x,
                                    y = target.position.y,
                                    timeMs = target.uptimeMillis,
                                )
                                if (router.hoverClearedByTouch) {
                                    onHoverChanged?.invoke(false)
                                }
                                when (r) {
                                    PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                        target.consume()
                                        activePointerId = -1L
                                        onContextMenu?.invoke(target.position.x, target.position.y)
                                    }

                                    PlasmaInputRouter.RESULT_MIDDLE_CLICK -> {
                                        target.consume()
                                        activePointerId = -1L
                                        onMiddleClick?.invoke()
                                    }

                                    else -> {
                                        if (tool == PlasmaInputRouter.TOOL_TOUCH && onContextMenu != null) {
                                            val downX = target.position.x
                                            val downY = target.position.y
                                            longPressJob = launch {
                                                delay(455L)
                                                if (router.checkTouchLongPress(SystemClock.uptimeMillis()) ==
                                                    PlasmaInputRouter.RESULT_CONTEXT_MENU
                                                ) {
                                                    activePointerId = -1L
                                                    onContextMenu?.invoke(downX, downY)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            PointerEventType.Move -> {
                                if (router.pressed) {
                                    val r = router.onMove(
                                        pointerId = target.id.value.toInt(),
                                        x = target.position.x,
                                        y = target.position.y,
                                        timeMs = target.uptimeMillis,
                                    )
                                    if (r == PlasmaInputRouter.RESULT_DRAG_START ||
                                        r == PlasmaInputRouter.RESULT_CONTEXT_MENU
                                    ) {
                                        longPressJob?.cancel()
                                    }
                                    if (r == PlasmaInputRouter.RESULT_CONTEXT_MENU) {
                                        target.consume()
                                        activePointerId = -1L
                                        onContextMenu?.invoke(target.position.x, target.position.y)
                                    }
                                } else if (tool != PlasmaInputRouter.TOOL_TOUCH) {
                                    if (router.onHoverMove(tool, target.position.x, target.position.y) ==
                                        PlasmaInputRouter.RESULT_HOVER_ENTER
                                    ) {
                                        onHoverChanged?.invoke(true)
                                    }
                                }
                            }

                            PointerEventType.Release -> {
                                longPressJob?.cancel()
                                val r = router.onUp(
                                    pointerId = target.id.value.toInt(),
                                    x = target.position.x,
                                    y = target.position.y,
                                    timeMs = target.uptimeMillis,
                                )
                                activePointerId = -1L
                                when (r) {
                                    PlasmaInputRouter.RESULT_PRIMARY_CLICK -> {
                                        target.consume()
                                        onPrimaryClick?.invoke()
                                    }

                                    PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                        target.consume()
                                        onContextMenu?.invoke(target.position.x, target.position.y)
                                    }
                                }
                            }

                            else -> {
                                longPressJob?.cancel()
                                activePointerId = -1L
                                router.onCancel()
                            }
                        }
                    }
                }
            }
        }
    )

    fun updateCallbacks(
        newKey: Any,
        onHoverChanged: ((Boolean) -> Unit)?,
        onPrimaryClick: (() -> Unit)?,
        onContextMenu: ((x: Float, y: Float) -> Unit)?,
        onMiddleClick: (() -> Unit)?,
        onScroll: ((dx: Float, dy: Float) -> Unit)?,
    ) {
        this.onHoverChanged = onHoverChanged
        this.onPrimaryClick = onPrimaryClick
        this.onContextMenu = onContextMenu
        this.onMiddleClick = onMiddleClick
        this.onScroll = onScroll
        if (this.key != newKey) {
            this.key = newKey
            this.router = PlasmaInputRouter()
            pointerNode.resetPointerInputHandler()
        }
    }
}
