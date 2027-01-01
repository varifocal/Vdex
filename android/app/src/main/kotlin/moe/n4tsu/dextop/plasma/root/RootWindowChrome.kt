package moe.n4tsu.dextop.plasma.root

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.Sym

private val FocusedTitleBg = Color(0xEB1B212D)
private val UnfocusedTitleBg = Color(0xD6141820)
private val TitleBorder = Color(0x33FFFFFF)
private val TitleText = Color(0xFFF2F4F8)
private val TitleTextMuted = Color(0xFFA0A9BA)
private val ControlPillBg = Color(0x1EFFFFFF)
private val ClosePillBg = Color(0x44F28B82)
private val SnapPreviewFill = Color(0x338AB4F8)
private val SnapPreviewStroke = Color(0xCC8AB4F8)

private val TitleBarShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
private val ControlPillShape = RoundedCornerShape(8.dp)
private val SnapBoxShape = RoundedCornerShape(16.dp)

/**
 * Floating Plasma window titlebar pinned directly over a freeform task's top edge.
 *
 * Uses [PlasmaInputRouter] so touch drag, mouse instant drag, double-tap/right-click
 * context menu, and minimize/maximize/close controls behave predictably across input devices.
 */
@Composable
internal fun RootWindowTitlebar(
    window: RootPlasmaWindow,
    onFocus: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (dx: Int, dy: Int) -> Unit,
    onDragEnd: () -> Unit,
    onContextMenu: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val curFocus by rememberUpdatedState(onFocus)
    val curDragStart by rememberUpdatedState(onDragStart)
    val curDragDelta by rememberUpdatedState(onDragDelta)
    val curDragEnd by rememberUpdatedState(onDragEnd)
    val curContext by rememberUpdatedState(onContextMenu)
    val router = remember(window.taskId) { PlasmaInputRouter() }
    val hostView = LocalView.current
    val screenLoc = remember { IntArray(2) }
    val titleBg by animateColorAsState(
        targetValue = if (window.focused) FocusedTitleBg else UnfocusedTitleBg,
        animationSpec = AospMotion.effectsFast(),
        label = "title_bg",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(TitleBarShape)
            .background(titleBg)
            .border(1.dp, TitleBorder, TitleBarShape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerHoverIcon(PointerIcon.Default)
                .pointerInput(window.taskId) {
                    awaitPointerEventScope {
                        var activePointerId = -1L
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
                            // Refresh window origin on every Press/Move/Release because moving the
                            // overlay window under the pointer shifts window-local target.position.
                            if (event.type == PointerEventType.Press ||
                                event.type == PointerEventType.Move ||
                                event.type == PointerEventType.Release
                            ) {
                                hostView.getLocationOnScreen(screenLoc)
                            }
                            val screenX = screenLoc[0] + target.position.x
                            val screenY = screenLoc[1] + target.position.y
                            when (event.type) {
                                PointerEventType.Press -> {
                                    if (activePointerId != -1L) continue
                                    activePointerId = target.id.value
                                    val btn = if (event.buttons.isSecondaryPressed) {
                                        PlasmaInputRouter.BUTTON_SECONDARY
                                    } else {
                                        PlasmaInputRouter.BUTTON_PRIMARY
                                    }
                                    val res = router.onDown(
                                        target.id.value.toInt(),
                                        tool,
                                        btn,
                                        screenX,
                                        screenY,
                                        target.uptimeMillis,
                                    )
                                    if (res == PlasmaInputRouter.RESULT_CONTEXT_MENU) {
                                        target.consume()
                                        activePointerId = -1L
                                        curContext()
                                    }
                                }

                                PointerEventType.Move -> {
                                    if (router.pressed) {
                                        val res = router.onMove(
                                            target.id.value.toInt(),
                                            screenX,
                                            screenY,
                                            target.uptimeMillis,
                                        )
                                        when (res) {
                                            PlasmaInputRouter.RESULT_DRAG_START -> {
                                                target.consume()
                                                curDragStart()
                                                curDragDelta(router.deltaX.toInt(), router.deltaY.toInt())
                                            }
                                            PlasmaInputRouter.RESULT_DRAG_MOVE -> {
                                                target.consume()
                                                curDragDelta(router.deltaX.toInt(), router.deltaY.toInt())
                                            }
                                            PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                                target.consume()
                                                activePointerId = -1L
                                                curContext()
                                            }
                                        }
                                    }
                                }

                                PointerEventType.Release -> {
                                    val res = router.onUp(
                                        target.id.value.toInt(),
                                        screenX,
                                        screenY,
                                        target.uptimeMillis,
                                    )
                                    activePointerId = -1L
                                    when (res) {
                                        PlasmaInputRouter.RESULT_PRIMARY_CLICK -> {
                                            target.consume()
                                            curFocus()
                                        }
                                        PlasmaInputRouter.RESULT_DRAG_END -> {
                                            target.consume()
                                            curDragEnd()
                                        }
                                        PlasmaInputRouter.RESULT_CONTEXT_MENU -> {
                                            target.consume()
                                            curContext()
                                        }
                                    }
                                }

                                PointerEventType.Enter,
                                PointerEventType.Exit,
                                PointerEventType.Scroll -> Unit

                                else -> {
                                    activePointerId = -1L
                                    if (router.dragging) {
                                        router.onCancel()
                                        curDragEnd()
                                    } else {
                                        router.onCancel()
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = window.label,
                color = if (window.focused) TitleText else TitleTextMuted,
                fontSize = 12.sp,
                fontWeight = if (window.focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TitleControlChip(
                idKey = "min_${window.taskId}",
                symbolName = "minimize",
                description = "Minimize ${window.label}",
                destructive = false,
                onClick = onMinimize,
            )
            TitleControlChip(
                idKey = "max_${window.taskId}",
                symbolName = if (window.maximized) "filter_none" else "crop_square",
                description = if (window.maximized) "Restore ${window.label}" else "Maximize ${window.label}",
                destructive = false,
                onClick = onToggleMaximize,
            )
            TitleControlChip(
                idKey = "close_${window.taskId}",
                symbolName = "close",
                description = "Close ${window.label}",
                destructive = true,
                onClick = onClose,
            )
        }
    }
}

@Composable
private fun TitleControlChip(
    idKey: String,
    symbolName: String,
    description: String,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .widthIn(min = 38.dp)
            .height(28.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .clip(ControlPillShape)
            .background(if (destructive) ClosePillBg else ControlPillBg)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Sym(
            name = symbolName,
            tint = TitleText,
            size = 14.dp,
        )
    }
}

/** Translucent rounded snap preview box shown while dragging a window to a display edge. */
@Composable
internal fun RootSnapPreviewBox(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(4.dp)
            .clip(SnapBoxShape)
            .background(SnapPreviewFill)
            .border(2.dp, SnapPreviewStroke, SnapBoxShape),
    )
}
