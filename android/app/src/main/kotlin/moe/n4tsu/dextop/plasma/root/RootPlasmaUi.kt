package moe.n4tsu.dextop.plasma.root

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import moe.n4tsu.dextop.plasma.PlasmaWallpaperLayer

private val BarSurfaceColor = Color(0xCC11141B)
private val DockSurfaceColor = Color(0xD9151922)
private val PanelSurfaceColor = Color(0xEB161B24)
private val SurfaceBorderColor = Color(0x28FFFFFF)
private val AccentColor = Color(0xFF8AB4F8)
private val TextPrimary = Color(0xFFF2F4F8)
private val TextSecondary = Color(0xFFAAB2C2)
private val ChipBgColor = Color(0x22FFFFFF)
private val ActiveChipBgColor = Color(0x3D8AB4F8)

private val TopBarPillShape = RoundedCornerShape(14.dp)
private val DockContainerShape = RoundedCornerShape(22.dp)
private val DockItemShape = RoundedCornerShape(14.dp)
private val SheetShape = RoundedCornerShape(24.dp)

@Composable
internal fun RootPlasmaTopBar(
    state: RootPlasmaTopBarState,
    onToggleLauncher: () -> Unit,
    onToggleQs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(BarSurfaceColor)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(TopBarPillShape)
                    .background(ActiveChipBgColor)
                    .plasmaUnifiedPointer(
                        key = "topbar_plasma",
                        cursor = PointerIcon.Hand,
                        onPrimaryClick = onToggleLauncher,
                    )
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Plasma",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Text(
                text = state.activeTitle,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 260.dp),
            )
        }

        Text(
            text = state.clockText,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )

        Row(
            modifier = Modifier
                .clip(TopBarPillShape)
                .background(ChipBgColor)
                .plasmaUnifiedPointer(
                    key = "topbar_qs",
                    cursor = PointerIcon.Hand,
                    onPrimaryClick = onToggleQs,
                )
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.openWindowCount > 0) {
                Text(
                    text = "${state.openWindowCount} win",
                    color = AccentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            Text(
                text = if (state.wifiConnected) "Wi-Fi" else "Offline",
                color = TextPrimary,
                fontSize = 11.sp,
                maxLines = 1,
            )
            Text(
                text = if (state.charging) "${state.batteryPct}%+" else "${state.batteryPct}%",
                color = TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun RootPlasmaDock(
    items: List<RootPlasmaAppEntry>,
    launcherOpen: Boolean,
    interaction: RootPlasmaInteractionState,
    onToggleLauncher: () -> Unit,
    onAppClick: (RootPlasmaAppEntry) -> Unit,
    onAppContextMenu: (RootPlasmaAppEntry) -> Unit = {},
    onAppMiddleClick: (RootPlasmaAppEntry) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier
                .clip(DockContainerShape)
                .background(DockSurfaceColor)
                .border(1.dp, SurfaceBorderColor, DockContainerShape)
                .horizontalScroll(scrollState)
                .plasmaUnifiedPointer(
                    key = "dock_scroll_container",
                    cursor = PointerIcon.Default,
                    onScroll = { dx, dy ->
                        val deltaPx = ((if (dx != 0f) dx else dy) * 72f).toInt()
                        if (deltaPx != 0) {
                            scope.launch { scrollState.scrollTo((scrollState.value + deltaPx).coerceIn(0, scrollState.maxValue)) }
                        }
                    },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DockButton(
                idKey = "__apps__",
                badge = "Apps",
                active = launcherOpen,
                running = false,
                scaleProvider = { if (interaction.hoveredDockIndex == -2) 1.06f else 1f },
                onHoverChanged = { hovered ->
                    interaction.hoveredDockIndex = if (hovered) -2 else if (interaction.hoveredDockIndex == -2) -1 else interaction.hoveredDockIndex
                },
                onPrimaryClick = onToggleLauncher,
                onContextMenu = onToggleLauncher,
                onMiddleClick = {},
            )

            items.forEachIndexed { index, entry ->
                key(entry.packageName) {
                    val onClickEntry = remember(entry) { { onAppClick(entry) } }
                    val onMenuEntry = remember(entry) { { onAppContextMenu(entry) } }
                    val onMiddleEntry = remember(entry) { { onAppMiddleClick(entry) } }
                    val onHoverEntry = remember(index, interaction) {
                        { hovered: Boolean ->
                            interaction.hoveredDockIndex = if (hovered) index else if (interaction.hoveredDockIndex == index) -1 else interaction.hoveredDockIndex
                        }
                    }
                    val scaleFn = remember(index, interaction) {
                        { if (interaction.hoveredDockIndex == index) 1.08f else 1f }
                    }
                    DockButton(
                        idKey = entry.packageName,
                        badge = remember(entry.label) { entry.label.take(8) },
                        active = entry.focused,
                        running = entry.runningTaskId >= 0,
                        scaleProvider = scaleFn,
                        onHoverChanged = onHoverEntry,
                        onPrimaryClick = onClickEntry,
                        onContextMenu = onMenuEntry,
                        onMiddleClick = onMiddleEntry,
                    )
                }
            }
        }
    }
}

@Composable
private fun DockButton(
    idKey: String,
    badge: String,
    active: Boolean,
    running: Boolean,
    scaleProvider: () -> Float,
    onHoverChanged: (Boolean) -> Unit,
    onPrimaryClick: () -> Unit,
    onContextMenu: () -> Unit,
    onMiddleClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                val s = scaleProvider()
                scaleX = s
                scaleY = s
            }
            .clip(DockItemShape)
            .background(if (active) ActiveChipBgColor else ChipBgColor)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onHoverChanged = onHoverChanged,
                onPrimaryClick = onPrimaryClick,
                onContextMenu = { _, _ -> onContextMenu() },
                onMiddleClick = onMiddleClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = badge,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(width = if (active) 16.dp else 6.dp, height = 3.dp)
                .clip(CircleShape)
                .background(
                    when {
                        active -> AccentColor
                        running -> TextSecondary
                        else -> Color.Transparent
                    }
                ),
        )
    }
}

@Composable
internal fun RootPlasmaLauncherSheet(
    apps: List<RootPlasmaAppEntry>,
    onLaunch: (RootPlasmaAppEntry) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x55000000))
            .plasmaUnifiedPointer(
                key = "launcher_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 78.dp, start = 24.dp, end = 24.dp)
                .widthIn(max = 640.dp)
                .height(380.dp)
                .clip(SheetShape)
                .background(PanelSurfaceColor)
                .border(1.dp, SurfaceBorderColor, SheetShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Applications",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${apps.size} installed",
                        color = TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    contentPadding = PaddingValues(4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(items = apps, key = { it.packageName }) { app ->
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(DockItemShape)
                                .background(ChipBgColor)
                                .plasmaUnifiedPointer(
                                    key = app.packageName,
                                    cursor = PointerIcon.Hand,
                                    onPrimaryClick = { onLaunch(app) },
                                )
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = app.label,
                                color = TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RootPlasmaQsSheet(
    topBar: RootPlasmaTopBarState,
    onDismiss: () -> Unit,
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x44000000))
            .plasmaUnifiedPointer(
                key = "qs_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
            ),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 44.dp, end = 14.dp)
                .width(296.dp)
                .clip(SheetShape)
                .background(PanelSurfaceColor)
                .border(1.dp, SurfaceBorderColor, SheetShape),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Quick Settings",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${topBar.dateText}  ·  Battery ${topBar.batteryPct}%",
                    color = TextSecondary,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(DockItemShape)
                            .background(ActiveChipBgColor)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (topBar.wifiConnected) "Wi-Fi On" else "Wi-Fi Off",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(DockItemShape)
                            .background(Color(0x44F28B82))
                            .plasmaUnifiedPointer(
                                key = "qs_exit_plasma",
                                cursor = PointerIcon.Hand,
                                onPrimaryClick = onExitSession,
                            )
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Exit Plasma",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RootPlasmaContextMenuSheet(
    menu: RootPlasmaContextMenuState,
    onDismiss: () -> Unit,
    onOpenOrFocus: () -> Unit,
    onSnapLeft: () -> Unit,
    onSnapRight: () -> Unit,
    onCloseTask: () -> Unit,
    onOpenLauncher: () -> Unit,
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0x33000000))
            .plasmaUnifiedPointer(
                key = "ctx_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
                onContextMenu = { _, _ -> onDismiss() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(248.dp)
                .clip(SheetShape)
                .background(PanelSurfaceColor)
                .border(1.dp, SurfaceBorderColor, SheetShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = menu.title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (menu.packageName != null) {
                ContextMenuRow(label = if (menu.taskId >= 0) "Focus window" else "Open app", onClick = onOpenOrFocus)
                if (menu.taskId >= 0) {
                    ContextMenuRow(label = "Snap left half", onClick = onSnapLeft)
                    ContextMenuRow(label = "Snap right half", onClick = onSnapRight)
                    ContextMenuRow(label = "Close window", destructive = true, onClick = onCloseTask)
                }
            } else {
                ContextMenuRow(label = "Applications", onClick = onOpenLauncher)
                ContextMenuRow(label = "Exit Plasma", destructive = true, onClick = onExitSession)
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(DockItemShape)
            .background(if (destructive) Color(0x33F28B82) else ChipBgColor)
            .plasmaUnifiedPointer(
                key = label,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Full-bleed Root Plasma desktop host surface (wallpaper backdrop + optional chrome).
 * When hosted as the wallpaper backdrop under MirrorService overlays, `showChrome = false`
 * avoids double-drawing the Top Bar and Dock.
 */
@Composable
internal fun RootPlasmaDesktopHost(
    state: RootPlasmaShellState,
    interaction: RootPlasmaInteractionState,
    showChrome: Boolean,
    onToggleLauncher: () -> Unit,
    onToggleQs: () -> Unit,
    onAppClick: (RootPlasmaAppEntry) -> Unit,
    onAppContextMenu: (RootPlasmaAppEntry) -> Unit = {},
    onAppMiddleClick: (RootPlasmaAppEntry) -> Unit = {},
    onDesktopContextMenu: (x: Float, y: Float) -> Unit = { _, _ -> },
    onContextMenuAction: (action: String) -> Unit = {},
    onLaunchApp: (RootPlasmaAppEntry) -> Unit,
    onDismissOverlays: () -> Unit,
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .plasmaUnifiedPointer(
                key = "desktop_backdrop",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismissOverlays,
                onContextMenu = onDesktopContextMenu,
            ),
    ) {
        PlasmaWallpaperLayer(
            dimAlpha = 0.08f,
            modifier = Modifier.fillMaxSize(),
        )

        if (showChrome) {
            RootPlasmaTopBar(
                state = state.topBar,
                onToggleLauncher = onToggleLauncher,
                onToggleQs = onToggleQs,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            RootPlasmaDock(
                items = state.dockApps,
                launcherOpen = state.launcherOpen,
                interaction = interaction,
                onToggleLauncher = onToggleLauncher,
                onAppClick = onAppClick,
                onAppContextMenu = onAppContextMenu,
                onAppMiddleClick = onAppMiddleClick,
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            val menu = state.contextMenu
            if (menu != null) {
                RootPlasmaContextMenuSheet(
                    menu = menu,
                    onDismiss = onDismissOverlays,
                    onOpenOrFocus = { onContextMenuAction("open") },
                    onSnapLeft = { onContextMenuAction("snap_left") },
                    onSnapRight = { onContextMenuAction("snap_right") },
                    onCloseTask = { onContextMenuAction("close") },
                    onOpenLauncher = onToggleLauncher,
                    onExitSession = onExitSession,
                )
            } else if (state.launcherOpen) {
                RootPlasmaLauncherSheet(
                    apps = state.allApps,
                    onLaunch = onLaunchApp,
                    onDismiss = onDismissOverlays,
                )
            } else if (state.qsOpen) {
                RootPlasmaQsSheet(
                    topBar = state.topBar,
                    onDismiss = onDismissOverlays,
                    onExitSession = onExitSession,
                )
            }
        }
    }
}
