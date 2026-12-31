package moe.n4tsu.dextop.plasma.root

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import moe.n4tsu.dextop.plasma.PlasmaWallpaperLayer

private val TopBarPillShape = RoundedCornerShape(14.dp)
private val DockContainerShape = RoundedCornerShape(24.dp)
private val DockItemShape = RoundedCornerShape(16.dp)
private val SheetShape = RoundedCornerShape(26.dp)
private val SearchBarShape = RoundedCornerShape(18.dp)

@Composable
internal fun rememberRootPlasmaTokens(dark: Boolean): RootPlasmaTokens {
    val ctx = LocalContext.current
    return remember(ctx, dark) { RootPlasmaTheme.tokens(ctx, dark) }
}

@Composable
internal fun rememberRootAdaptiveMetrics(): RootAdaptiveMetrics {
    val cfg = LocalConfiguration.current
    return remember(cfg.screenWidthDp, cfg.screenHeightDp) {
        RootPlasmaTheme.adaptiveMetrics(cfg.screenWidthDp, cfg.screenHeightDp)
    }
}

@Composable
internal fun RootPlasmaTopBar(
    state: RootPlasmaTopBarState,
    tokens: RootPlasmaTokens,
    onToggleLauncher: () -> Unit,
    onToggleNotifications: () -> Unit,
    onToggleQs: () -> Unit,
    onTogglePowerMenu: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .graphicsLayer {}
            .background(tokens.barBg)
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
                    .background(tokens.chipActiveBg)
                    .plasmaUnifiedPointer(
                        key = "topbar_plasma",
                        cursor = PointerIcon.Hand,
                        onPrimaryClick = onToggleLauncher,
                    )
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Plasma",
                    color = tokens.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            if (!compact) {
                Text(
                    text = state.activeTitle,
                    color = tokens.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            }
        }

        // Center clock + notification count + AOSP privacy indicators
        Row(
            modifier = Modifier
                .clip(TopBarPillShape)
                .background(if (state.notificationCount > 0) tokens.chipBg else Color.Transparent)
                .plasmaUnifiedPointer(
                    key = "topbar_clock_notifs",
                    cursor = PointerIcon.Hand,
                    onPrimaryClick = onToggleNotifications,
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = state.clockText,
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (state.notificationCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tokens.accent)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = state.notificationCount.toString(),
                        color = tokens.onAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (!state.micBlocked || !state.cameraBlocked) {
                // Subtle privacy status dot when privacy sensors are monitored
                if (state.micBlocked || state.cameraBlocked) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(tokens.privacyGreen),
                    )
                }
            }
        }

        // Right status capsule (QS trigger) + quick Power pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(TopBarPillShape)
                    .background(tokens.chipBg)
                    .plasmaUnifiedPointer(
                        key = "topbar_qs",
                        cursor = PointerIcon.Hand,
                        onPrimaryClick = onToggleQs,
                    )
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (state.openWindowCount > 0) {
                    Text(
                        text = "${state.openWindowCount}w",
                        color = tokens.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (state.dndActive) {
                    Text(
                        text = "DND",
                        color = tokens.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (state.bluetoothOn) {
                    Text(
                        text = "BT",
                        color = tokens.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                Text(
                    text = if (state.airplaneOn) "Airplane" else if (state.wifiConnected) "Wi-Fi" else "Off",
                    color = tokens.textPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
                Text(
                    text = if (state.charging) "${state.batteryPct}%+" else "${state.batteryPct}%",
                    color = tokens.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            Box(
                modifier = Modifier
                    .clip(TopBarPillShape)
                    .background(tokens.chipBg)
                    .plasmaUnifiedPointer(
                        key = "topbar_power",
                        cursor = PointerIcon.Hand,
                        onPrimaryClick = onTogglePowerMenu,
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Vector power glyph avoids missing-font tofu across OEM ROMs; geometry cached per size.
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .drawWithCache {
                            val strokePx = 1.8.dp.toPx()
                            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                            val inset = 1.5.dp.toPx()
                            val arcTopLeft = Offset(inset, inset)
                            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                            val lineStart = Offset(size.width / 2f, 0.5.dp.toPx())
                            val lineEnd = Offset(size.width / 2f, size.height * 0.48f)
                            val glyphColor = tokens.textPrimary
                            onDrawBehind {
                                drawArc(
                                    color = glyphColor,
                                    startAngle = -55f,
                                    sweepAngle = 290f,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = stroke,
                                )
                                drawLine(
                                    color = glyphColor,
                                    start = lineStart,
                                    end = lineEnd,
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round,
                                )
                            }
                        },
                )
            }
        }
    }
}

@Composable
internal fun RootPlasmaDock(
    items: List<RootPlasmaAppEntry>,
    launcherOpen: Boolean,
    interaction: RootPlasmaInteractionState,
    tokens: RootPlasmaTokens,
    onToggleLauncher: () -> Unit,
    onShowDesktop: () -> Unit = {},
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
                .graphicsLayer {}
                .clip(DockContainerShape)
                .background(tokens.dockBg)
                .border(1.dp, tokens.border, DockContainerShape)
                .horizontalScroll(scrollState)
                .plasmaUnifiedPointer(
                    key = "dock_scroll_container",
                    cursor = PointerIcon.Default,
                    onScroll = { dx, dy ->
                        val deltaPx = ((if (dx != 0f) dx else dy) * 72f).toInt()
                        if (deltaPx != 0) {
                            scope.launch {
                                scrollState.scrollTo((scrollState.value + deltaPx).coerceIn(0, scrollState.maxValue))
                            }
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
                tokens = tokens,
                scaleProvider = { if (interaction.hoveredDockIndex == -2) 1.06f else 1f },
                onHoverChanged = { hovered ->
                    interaction.hoveredDockIndex =
                        if (hovered) -2 else if (interaction.hoveredDockIndex == -2) -1 else interaction.hoveredDockIndex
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
                            interaction.hoveredDockIndex =
                                if (hovered) index else if (interaction.hoveredDockIndex == index) -1 else interaction.hoveredDockIndex
                        }
                    }
                    val scaleFn = remember(index, interaction) {
                        { if (interaction.hoveredDockIndex == index) 1.08f else 1f }
                    }
                    DockButton(
                        idKey = entry.packageName,
                        badge = entry.label,
                        active = entry.focused,
                        running = entry.runningTaskId >= 0,
                        tokens = tokens,
                        scaleProvider = scaleFn,
                        onHoverChanged = onHoverEntry,
                        onPrimaryClick = onClickEntry,
                        onContextMenu = onMenuEntry,
                        onMiddleClick = onMiddleEntry,
                    )
                }
            }

            DockButton(
                idKey = "__show_desktop__",
                badge = "Desk",
                active = false,
                running = false,
                tokens = tokens,
                scaleProvider = { if (interaction.hoveredDockIndex == -3) 1.06f else 1f },
                onHoverChanged = { hovered ->
                    interaction.hoveredDockIndex =
                        if (hovered) -3 else if (interaction.hoveredDockIndex == -3) -1 else interaction.hoveredDockIndex
                },
                onPrimaryClick = onShowDesktop,
                onContextMenu = onShowDesktop,
                onMiddleClick = {},
            )
        }
    }
}

@Composable
private fun DockButton(
    idKey: String,
    badge: String,
    active: Boolean,
    running: Boolean,
    tokens: RootPlasmaTokens,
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
            .background(if (active) tokens.chipActiveBg else tokens.chipBg)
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
            color = tokens.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 88.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(width = if (active) 16.dp else 6.dp, height = 3.dp)
                .clip(CircleShape)
                .background(
                    when {
                        active -> tokens.accent
                        running -> tokens.textSecondary
                        else -> Color.Transparent
                    }
                ),
        )
    }
}

@Composable
internal fun RootPlasmaLauncherSheet(
    apps: List<RootPlasmaAppEntry>,
    query: String,
    runningOnly: Boolean,
    tokens: RootPlasmaTokens,
    metrics: RootAdaptiveMetrics,
    onQueryChange: (String) -> Unit,
    onFilterChange: (Boolean) -> Unit,
    onLaunch: (RootPlasmaAppEntry) -> Unit,
    onPinToggle: (RootPlasmaAppEntry) -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filtered = remember(apps, query, runningOnly) {
        val q = query.trim().lowercase()
        apps.filter { app ->
            (!runningOnly || app.runningTaskId >= 0) &&
                (q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.scrim)
            .plasmaUnifiedPointer(
                key = "launcher_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .padding(bottom = metrics.dockHeight + 10.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = metrics.launcherMaxWidth)
                .fillMaxWidth()
                .height(metrics.launcherHeight)
                .graphicsLayer {}
                .clip(SheetShape)
                .background(tokens.sheetBg)
                .border(1.dp, tokens.border, SheetShape)
                .plasmaUnifiedPointer(
                    key = "launcher_body",
                    cursor = PointerIcon.Default,
                    onPrimaryClick = {},
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(SearchBarShape)
                        .background(tokens.cardBg)
                        .border(1.dp, tokens.border, SearchBarShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search ${apps.size} applications…",
                            color = tokens.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = tokens.textPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(tokens.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { filtered.firstOrNull()?.let(onLaunch) },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                FilterPill(
                    idKey = "filter_all",
                    label = "All",
                    selected = !runningOnly,
                    tokens = tokens,
                    onClick = { onFilterChange(false) },
                )
                FilterPill(
                    idKey = "filter_running",
                    label = "Running",
                    selected = runningOnly,
                    tokens = tokens,
                    onClick = { onFilterChange(true) },
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(metrics.launcherColumns),
                contentPadding = PaddingValues(2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items = filtered, key = { it.packageName }) { app ->
                    val onLaunchApp = remember(app, onLaunch) { { onLaunch(app) } }
                    val onPinApp = remember(app, onPinToggle) { { _: Float, _: Float -> onPinToggle(app) } }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 50.dp)
                            .clip(DockItemShape)
                            .background(if (app.runningTaskId >= 0) tokens.cardActiveBg else tokens.cardBg)
                            .plasmaUnifiedPointer(
                                key = "launcher_${app.packageName}",
                                cursor = PointerIcon.Hand,
                                onPrimaryClick = onLaunchApp,
                                onContextMenu = onPinApp,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = app.label,
                            color = tokens.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterPill(
    idKey: String,
    label: String,
    selected: Boolean,
    tokens: RootPlasmaTokens,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(SearchBarShape)
            .background(if (selected) tokens.chipActiveBg else tokens.cardBg)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = tokens.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
internal fun RootPlasmaContextMenuSheet(
    menu: RootPlasmaContextMenuState,
    tokens: RootPlasmaTokens,
    onDismiss: () -> Unit,
    onOpenOrFocus: () -> Unit,
    onTogglePin: () -> Unit = {},
    onSnapLeft: () -> Unit,
    onSnapRight: () -> Unit,
    onCloseTask: () -> Unit,
    onOpenLauncher: () -> Unit,
    onOpenPowerMenu: () -> Unit = {},
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.scrim)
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
                .width(264.dp)
                .clip(SheetShape)
                .background(tokens.sheetBg)
                .border(1.dp, tokens.border, SheetShape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = menu.title,
                color = tokens.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (menu.packageName != null) {
                ContextMenuRow(
                    label = if (menu.taskId >= 0) "Focus window" else "Open app",
                    tokens = tokens,
                    onClick = onOpenOrFocus,
                )
                ContextMenuRow(
                    label = if (menu.pinned) "Unpin from dock" else "Pin to dock",
                    tokens = tokens,
                    onClick = onTogglePin,
                )
                if (menu.taskId >= 0) {
                    ContextMenuRow(label = "Snap left half", tokens = tokens, onClick = onSnapLeft)
                    ContextMenuRow(label = "Snap right half", tokens = tokens, onClick = onSnapRight)
                    ContextMenuRow(label = "Close window", destructive = true, tokens = tokens, onClick = onCloseTask)
                }
            } else {
                ContextMenuRow(label = "Applications", tokens = tokens, onClick = onOpenLauncher)
                ContextMenuRow(label = "Power & Session", tokens = tokens, onClick = onOpenPowerMenu)
                ContextMenuRow(label = "Exit Plasma", destructive = true, tokens = tokens, onClick = onExitSession)
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    label: String,
    tokens: RootPlasmaTokens,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(DockItemShape)
            .background(if (destructive) tokens.destructiveBg else tokens.cardBg)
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
            color = if (destructive) tokens.destructiveText else tokens.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Full-bleed Root Plasma desktop host surface combining native wallpaper with all AOSP
 * SystemUI replacement surfaces (Top Bar, Dock, Launcher, QS, Notifications, Power Menu, OSD).
 */
@Composable
internal fun RootPlasmaDesktopHost(
    state: RootPlasmaShellState,
    interaction: RootPlasmaInteractionState,
    showChrome: Boolean,
    onToggleLauncher: () -> Unit,
    onToggleNotifications: () -> Unit = {},
    onToggleQs: () -> Unit,
    onTogglePowerMenu: () -> Unit = {},
    onShowDesktop: () -> Unit = {},
    onAppClick: (RootPlasmaAppEntry) -> Unit,
    onAppContextMenu: (RootPlasmaAppEntry) -> Unit = {},
    onAppMiddleClick: (RootPlasmaAppEntry) -> Unit = {},
    onDesktopContextMenu: (x: Float, y: Float) -> Unit = { _, _ -> },
    onContextMenuAction: (action: String) -> Unit = {},
    onLauncherQueryChange: (String) -> Unit = {},
    onLauncherFilterChange: (Boolean) -> Unit = {},
    onLaunchApp: (RootPlasmaAppEntry) -> Unit,
    onPinToggle: (RootPlasmaAppEntry) -> Unit = {},
    onToggleQsTile: (RootQsTileState) -> Unit = {},
    onBrightnessChange: (Float) -> Unit = {},
    onVolumeChange: (stream: Int, level: Float) -> Unit = { _, _ -> },
    onMediaKey: (Int) -> Unit = {},
    onScreenshot: () -> Unit = {},
    onToggleRecord: () -> Unit = {},
    onDismissNotification: (String) -> Unit = {},
    onClearAllNotifications: () -> Unit = {},
    onDismissHeadsUp: () -> Unit = {},
    onLockScreen: () -> Unit = {},
    onReboot: (recovery: Boolean) -> Unit = {},
    onDismissOverlays: () -> Unit,
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = rememberRootPlasmaTokens(state.darkTheme)
    val metrics = rememberRootAdaptiveMetrics()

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
            dimAlpha = if (state.darkTheme) 0.08f else 0.03f,
            modifier = Modifier.fillMaxSize(),
        )

        if (showChrome) {
            RootPlasmaTopBar(
                state = state.topBar,
                tokens = tokens,
                onToggleLauncher = onToggleLauncher,
                onToggleNotifications = onToggleNotifications,
                onToggleQs = onToggleQs,
                onTogglePowerMenu = onTogglePowerMenu,
                compact = metrics.compact,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            RootPlasmaDock(
                items = state.dockApps,
                launcherOpen = state.launcherOpen,
                interaction = interaction,
                tokens = tokens,
                onToggleLauncher = onToggleLauncher,
                onShowDesktop = onShowDesktop,
                onAppClick = onAppClick,
                onAppContextMenu = onAppContextMenu,
                onAppMiddleClick = onAppMiddleClick,
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            state.headsUp?.let { hu ->
                RootHeadsUpPill(
                    headsUp = hu,
                    tokens = tokens,
                    onDismiss = onDismissHeadsUp,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }

            if (state.volumeOsd.visible) {
                RootVolumeOsdPill(
                    osd = state.volumeOsd,
                    tokens = tokens,
                    onChange = { lvl -> onVolumeChange(android.media.AudioManager.STREAM_MUSIC, lvl) },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }

            val menu = state.contextMenu
            if (menu != null) {
                RootPlasmaContextMenuSheet(
                    menu = menu,
                    tokens = tokens,
                    onDismiss = onDismissOverlays,
                    onOpenOrFocus = { onContextMenuAction("open") },
                    onTogglePin = { onContextMenuAction("pin") },
                    onSnapLeft = { onContextMenuAction("snap_left") },
                    onSnapRight = { onContextMenuAction("snap_right") },
                    onCloseTask = { onContextMenuAction("close") },
                    onOpenLauncher = onToggleLauncher,
                    onOpenPowerMenu = onTogglePowerMenu,
                    onExitSession = onExitSession,
                )
            } else {
                when (state.activePanel) {
                    RootPlasmaPanel.NONE -> Unit
                    RootPlasmaPanel.LAUNCHER -> RootPlasmaLauncherSheet(
                        apps = state.allApps,
                        query = state.launcherQuery,
                        runningOnly = state.launcherFilterRunningOnly,
                        tokens = tokens,
                        metrics = metrics,
                        onQueryChange = onLauncherQueryChange,
                        onFilterChange = onLauncherFilterChange,
                        onLaunch = onLaunchApp,
                        onPinToggle = onPinToggle,
                        onDismiss = onDismissOverlays,
                    )
                    RootPlasmaPanel.QUICK_SETTINGS -> RootPlasmaQsPanel(
                        topBar = state.topBar,
                        qs = state.qs,
                        tokens = tokens,
                        metrics = metrics,
                        onToggleTile = onToggleQsTile,
                        onBrightnessChange = onBrightnessChange,
                        onVolumeChange = onVolumeChange,
                        onMediaKey = onMediaKey,
                        onScreenshot = onScreenshot,
                        onToggleRecord = onToggleRecord,
                        onOpenPowerMenu = onTogglePowerMenu,
                        onExitSession = onExitSession,
                        onDismiss = onDismissOverlays,
                    )
                    RootPlasmaPanel.NOTIFICATIONS -> RootNotificationPanel(
                        notifications = state.notifications,
                        tokens = tokens,
                        metrics = metrics,
                        onDismissItem = onDismissNotification,
                        onClearAll = onClearAllNotifications,
                        onDismissPanel = onDismissOverlays,
                    )
                    RootPlasmaPanel.POWER_MENU -> RootPowerMenuSheet(
                        tokens = tokens,
                        metrics = metrics,
                        onSoftExit = onExitSession,
                        onLockScreen = onLockScreen,
                        onScreenshot = onScreenshot,
                        onReboot = onReboot,
                        onDismiss = onDismissOverlays,
                    )
                }
            }
        }
    }
}
