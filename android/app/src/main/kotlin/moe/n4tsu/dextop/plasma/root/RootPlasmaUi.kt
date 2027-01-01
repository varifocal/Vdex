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
import androidx.compose.foundation.layout.imePadding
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
import android.content.Context
import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.plasma.AospHorizontalBattery
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.DrawableIcon
import moe.n4tsu.dextop.plasma.PlasmaWallpaperLayer
import moe.n4tsu.dextop.plasma.Sym

private val TopBarPillShape = RoundedCornerShape(14.dp)
private val DockContainerShape = RoundedCornerShape(24.dp)
private val DockItemShape = RoundedCornerShape(16.dp)
private val SheetShape = RoundedCornerShape(26.dp)
private val SearchBarShape = RoundedCornerShape(18.dp)

internal object RootAppIconCache {
    private const val MAX_ENTRIES = 128
    private val cache = ConcurrentHashMap<String, Drawable>()
    private val missing = ConcurrentHashMap<String, Boolean>()

    fun peek(packageName: String): Drawable? = cache[packageName]

    fun prewarm(context: Context, packages: List<String>) {
        val appCtx = context.applicationContext
        for (pkg in packages) {
            if (cache.size >= MAX_ENTRIES) break
            load(appCtx, pkg)
        }
    }

    fun load(context: Context, packageName: String): Drawable? {
        cache[packageName]?.let { return it }
        if (missing.containsKey(packageName)) return null
        val drawable = runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull()
        if (drawable != null) {
            if (cache.size < MAX_ENTRIES) {
                cache[packageName] = drawable
            }
        } else if (missing.size < MAX_ENTRIES) {
            missing[packageName] = true
        }
        return drawable
    }
}

@Composable
private fun rememberAppIconDrawable(packageName: String?): Drawable? {
    if (packageName.isNullOrBlank()) return null
    val ctx = LocalContext.current
    val initial = remember(packageName) { RootAppIconCache.peek(packageName) }
    val loaded by produceState(initialValue = initial, key1 = packageName, key2 = ctx) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                RootAppIconCache.load(ctx, packageName)
            }
        }
    }
    return loaded
}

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
            .background(tokens.barBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(TopBarPillShape)
                    .background(tokens.chipActiveBg)
                    .plasmaUnifiedPointer(
                        key = "topbar_plasma",
                        cursor = PointerIcon.Hand,
                        onPrimaryClick = onToggleLauncher,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Sym(
                    name = "apps",
                    tint = tokens.accent,
                    size = 14.dp,
                )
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
            if (state.micBlocked || state.cameraBlocked) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(tokens.privacyGreen),
                )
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
                    Sym(
                        name = "do_not_disturb_on",
                        tint = tokens.accent,
                        size = 14.dp,
                        filled = true,
                    )
                }
                if (state.bluetoothOn) {
                    Sym(
                        name = "bluetooth",
                        tint = tokens.textSecondary,
                        size = 14.dp,
                    )
                }
                Sym(
                    name = when {
                        state.airplaneOn -> "airplanemode_active"
                        state.wifiConnected -> "wifi"
                        else -> "wifi_off"
                    },
                    tint = if (state.wifiConnected || state.airplaneOn) tokens.textPrimary else tokens.textSecondary,
                    size = 14.dp,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AospHorizontalBattery(
                        level = (state.batteryPct.coerceIn(0, 100)) / 100f,
                        charging = state.charging,
                        tint = tokens.textPrimary,
                        height = 11.dp,
                    )
                    Text(
                        text = "${state.batteryPct}%",
                        color = tokens.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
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
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Sym(
                    name = "power_settings_new",
                    tint = tokens.textPrimary,
                    size = 15.dp,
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
            val isAppsHovered = remember(interaction) { { interaction.hoveredDockIndex == -2 } }
            val onAppsHover = remember(interaction) {
                { hovered: Boolean ->
                    interaction.hoveredDockIndex =
                        if (hovered) -2 else if (interaction.hoveredDockIndex == -2) -1 else interaction.hoveredDockIndex
                }
            }
            DockButton(
                idKey = "__apps__",
                badge = "Apps",
                symbolName = "apps",
                packageName = null,
                active = launcherOpen,
                running = false,
                hoveredProvider = isAppsHovered,
                tokens = tokens,
                onHoverChanged = onAppsHover,
                onPrimaryClick = onToggleLauncher,
                onContextMenu = onToggleLauncher,
                onMiddleClick = {},
            )

            items.forEachIndexed { index, entry ->
                key(entry.packageName) {
                    val onClickEntry = remember(entry, onAppClick) { { onAppClick(entry) } }
                    val onMenuEntry = remember(entry, onAppContextMenu) { { onAppContextMenu(entry) } }
                    val onMiddleEntry = remember(entry, onAppMiddleClick) { { onAppMiddleClick(entry) } }
                    val isEntryHovered = remember(index, interaction) { { interaction.hoveredDockIndex == index } }
                    val onHoverEntry = remember(index, interaction) {
                        { hovered: Boolean ->
                            interaction.hoveredDockIndex =
                                if (hovered) index else if (interaction.hoveredDockIndex == index) -1 else interaction.hoveredDockIndex
                        }
                    }
                    DockButton(
                        idKey = entry.packageName,
                        badge = entry.label,
                        symbolName = null,
                        packageName = entry.packageName,
                        active = entry.focused,
                        running = entry.runningTaskId >= 0,
                        hoveredProvider = isEntryHovered,
                        tokens = tokens,
                        onHoverChanged = onHoverEntry,
                        onPrimaryClick = onClickEntry,
                        onContextMenu = onMenuEntry,
                        onMiddleClick = onMiddleEntry,
                    )
                }
            }

            val isDeskHovered = remember(interaction) { { interaction.hoveredDockIndex == -3 } }
            val onDeskHover = remember(interaction) {
                { hovered: Boolean ->
                    interaction.hoveredDockIndex =
                        if (hovered) -3 else if (interaction.hoveredDockIndex == -3) -1 else interaction.hoveredDockIndex
                }
            }
            DockButton(
                idKey = "__show_desktop__",
                badge = "Desk",
                symbolName = "desktop_windows",
                packageName = null,
                active = false,
                running = false,
                hoveredProvider = isDeskHovered,
                tokens = tokens,
                onHoverChanged = onDeskHover,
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
    symbolName: String?,
    packageName: String?,
    active: Boolean,
    running: Boolean,
    hoveredProvider: () -> Boolean,
    tokens: RootPlasmaTokens,
    onHoverChanged: (Boolean) -> Unit,
    onPrimaryClick: () -> Unit,
    onContextMenu: () -> Unit,
    onMiddleClick: () -> Unit,
) {
    val iconDrawable = rememberAppIconDrawable(packageName)
    val hovered by remember(hoveredProvider) { derivedStateOf(hoveredProvider) }
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.12f else 1f,
        animationSpec = AospMotion.spatialFast(),
        label = "dock_scale",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            active -> tokens.chipActiveBg
            hovered -> tokens.cardActiveBg
            else -> tokens.chipBg
        },
        animationSpec = AospMotion.effectsFast(),
        label = "dock_bg",
    )
    val indicatorWidth by animateDpAsState(
        targetValue = when {
            active -> 18.dp
            running -> 6.dp
            else -> 0.dp
        },
        animationSpec = AospMotion.spatialFast(),
        label = "dock_indicator",
    )

    Column(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(DockItemShape)
            .background(bgColor)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onHoverChanged = onHoverChanged,
                onPrimaryClick = onPrimaryClick,
                onContextMenu = { _, _ -> onContextMenu() },
                onMiddleClick = onMiddleClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when {
                symbolName != null -> Sym(
                    name = symbolName,
                    tint = if (active) tokens.accent else tokens.textPrimary,
                    size = 18.dp,
                    filled = active,
                )
                iconDrawable != null -> DrawableIcon(
                    drawable = iconDrawable,
                    size = 24.dp,
                )
                else -> Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(tokens.cardActiveBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badge.firstOrNull()?.uppercase() ?: "?",
                        color = tokens.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // Keep dock width stable on mouse hover (scale-only GPU feedback avoids neighbor shift loops).
            if (symbolName != null || active) {
                Text(
                    text = badge,
                    color = tokens.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 84.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(width = indicatorWidth, height = 3.dp)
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
                (q.isEmpty() || app.searchKey.contains(q))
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
                .imePadding()
                .padding(bottom = metrics.dockHeight + 10.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = metrics.launcherMaxWidth)
                .fillMaxWidth()
                .height(metrics.launcherHeight)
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
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(SearchBarShape)
                        .background(tokens.cardBg)
                        .border(1.dp, tokens.border, SearchBarShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Sym(
                        name = "search",
                        tint = tokens.textSecondary,
                        size = 16.dp,
                    )
                    Box(
                        modifier = Modifier.weight(1f),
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
                items(items = filtered, key = { it.packageName }, contentType = { "app_tile" }) { app ->
                    val onLaunchApp = remember(app, onLaunch) { { onLaunch(app) } }
                    val onPinApp = remember(app, onPinToggle) { { _: Float, _: Float -> onPinToggle(app) } }
                    val iconDrawable = rememberAppIconDrawable(app.packageName)
                    Row(
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .clip(DockItemShape)
                            .background(if (app.runningTaskId >= 0) tokens.cardActiveBg else tokens.cardBg)
                            .plasmaUnifiedPointer(
                                key = "launcher_${app.packageName}",
                                cursor = PointerIcon.Hand,
                                onPrimaryClick = onLaunchApp,
                                onContextMenu = onPinApp,
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (iconDrawable != null) {
                            DrawableIcon(
                                drawable = iconDrawable,
                                size = 28.dp,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(tokens.chipActiveBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = app.label.firstOrNull()?.uppercase() ?: "?",
                                    color = tokens.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Text(
                            text = app.label,
                            color = tokens.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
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
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 44.dp),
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
