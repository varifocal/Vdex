package moe.n4tsu.dextop.plasma.root

import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tool-type-aware Compose pointer modifier driven by [PlasmaInputRouter].
 *
 * Keeps the `pointerInput` coroutine anchored strictly to [key] via `rememberUpdatedState`
 * so parent recompositions never cancel an active drag or long-press and hot move events
 * allocate zero objects.
 */
internal fun Modifier.plasmaUnifiedPointer(
    key: Any = Unit,
    cursor: PointerIcon = PointerIcon.Hand,
    onHoverChanged: ((Boolean) -> Unit)? = null,
    onPrimaryClick: (() -> Unit)? = null,
    onContextMenu: ((x: Float, y: Float) -> Unit)? = null,
    onMiddleClick: (() -> Unit)? = null,
    onScroll: ((dx: Float, dy: Float) -> Unit)? = null,
): Modifier = composed {
    val router = remember(key) { PlasmaInputRouter() }
    val curHover by rememberUpdatedState(onHoverChanged)
    val curPrimary by rememberUpdatedState(onPrimaryClick)
    val curContext by rememberUpdatedState(onContextMenu)
    val curMiddle by rememberUpdatedState(onMiddleClick)
    val curScroll by rememberUpdatedState(onScroll)

    this
        .pointerHoverIcon(cursor)
        .pointerInput(key) {
            coroutineScope {
                var longPressJob: Job? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes
                        if (changes.isEmpty()) continue
                        val first = changes[0]
                        val tool = when (first.type) {
                            PointerType.Mouse -> PlasmaInputRouter.TOOL_MOUSE
                            PointerType.Stylus, PointerType.Eraser -> PlasmaInputRouter.TOOL_STYLUS
                            else -> PlasmaInputRouter.TOOL_TOUCH
                        }

                        when (event.type) {
                            PointerEventType.Enter -> {
                                if (router.onHoverEnter(tool, first.position.x, first.position.y) ==
                                    PlasmaInputRouter.RESULT_HOVER_ENTER
                                ) {
                                    curHover?.invoke(true)
                                }
                            }

                            PointerEventType.Exit -> {
                                if (router.onHoverExit(tool) == PlasmaInputRouter.RESULT_HOVER_EXIT) {
                                    curHover?.invoke(false)
                                }
                            }

                            PointerEventType.Scroll -> {
                                val delta = first.scrollDelta
                                if (router.onScroll(tool, delta.x, delta.y) == PlasmaInputRouter.RESULT_SCROLL) {
                                    curScroll?.invoke(delta.x, delta.y)
                                }
                            }

                            PointerEventType.Press -> {
                                longPressJob?.cancel()
                                val button = when {
                                    event.buttons.isSecondaryPressed -> PlasmaInputRouter.BUTTON_SECONDARY
                                    event.buttons.isTertiaryPressed -> PlasmaInputRouter.BUTTON_TERTIARY
                                    else -> PlasmaInputRouter.BUTTON_PRIMARY
                                }
                                val r = router.onDown(
                                    pointerId = first.id.value.toInt(),
                                    tool = tool,
                                    button = button,
                                    x = first.position.x,
                                    y = first.position.y,
                                    timeMs = first.uptimeMillis,
                                )
                                if (router.hoverClearedByTouch) {
                                    curHover?.invoke(false)
                                }
                                when (r) {
                                    PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                        first.consume()
                                        curContext?.invoke(first.position.x, first.position.y)
                                    }

                                    PlasmaInputRouter.RESULT_MIDDLE_CLICK -> {
                                        first.consume()
                                        curMiddle?.invoke()
                                    }

                                    else -> {
                                        if (tool == PlasmaInputRouter.TOOL_TOUCH && curContext != null) {
                                            val downX = first.position.x
                                            val downY = first.position.y
                                            val targetAt = first.uptimeMillis + 455L
                                            longPressJob = launch {
                                                delay(455L)
                                                if (router.checkTouchLongPress(targetAt) ==
                                                    PlasmaInputRouter.RESULT_CONTEXT_MENU
                                                ) {
                                                    curContext?.invoke(downX, downY)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            PointerEventType.Move -> {
                                if (router.pressed) {
                                    val r = router.onMove(
                                        pointerId = first.id.value.toInt(),
                                        x = first.position.x,
                                        y = first.position.y,
                                        timeMs = first.uptimeMillis,
                                    )
                                    if (r == PlasmaInputRouter.RESULT_DRAG_START ||
                                        r == PlasmaInputRouter.RESULT_CONTEXT_MENU
                                    ) {
                                        longPressJob?.cancel()
                                    }
                                    if (r == PlasmaInputRouter.RESULT_CONTEXT_MENU) {
                                        first.consume()
                                        curContext?.invoke(first.position.x, first.position.y)
                                    }
                                } else if (tool != PlasmaInputRouter.TOOL_TOUCH) {
                                    if (router.onHoverMove(tool, first.position.x, first.position.y) ==
                                        PlasmaInputRouter.RESULT_HOVER_ENTER
                                    ) {
                                        curHover?.invoke(true)
                                    }
                                }
                            }

                            PointerEventType.Release -> {
                                longPressJob?.cancel()
                                val r = router.onUp(
                                    pointerId = first.id.value.toInt(),
                                    x = first.position.x,
                                    y = first.position.y,
                                    timeMs = first.uptimeMillis,
                                )
                                when (r) {
                                    PlasmaInputRouter.RESULT_PRIMARY_CLICK -> {
                                        first.consume()
                                        curPrimary?.invoke()
                                    }

                                    PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                        first.consume()
                                        curContext?.invoke(first.position.x, first.position.y)
                                    }
                                }
                            }

                            else -> {
                                longPressJob?.cancel()
                                router.onCancel()
                            }
                        }
                    }
                }
            }
        }
}
