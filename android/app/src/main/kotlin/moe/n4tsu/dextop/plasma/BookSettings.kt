@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.plasma

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import moe.n4tsu.dextop.R
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A settings row, typed for [BookGroup]. */
private fun row(content: @Composable (Shape) -> Unit) = content

/** A search field in Book's pill style. */
@Composable
internal fun SearchPill(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = CircleShape,
        placeholder = { Text(placeholder) },
        leadingIcon = { Sym("search", colors.onSurfaceVariant, 22.dp) },
        trailingIcon = if (value.isNotEmpty()) ({ BookIconButton("close", { onChange("") }) }) else null,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHighest,
            unfocusedContainerColor = colors.surfaceContainerHighest,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** A navigation entry of a left pane: icon in a tonal circle, title and summary. */
@Composable
internal fun NavCard(
    symbol: String,
    title: String,
    summary: String?,
    selected: Boolean,
    badgeContainer: Color? = null,
    badgeContent: Color? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var hovered by remember { mutableStateOf(false) }
    val bgBadge = if (selected) colors.primary else (badgeContainer ?: colors.primaryContainer)
    val fgBadge = if (selected) colors.onPrimary else (badgeContent ?: colors.onPrimaryContainer)
    val rowBg by animateColorAsState(
        when {
            selected -> colors.secondaryContainer
            hovered -> colors.surfaceContainerHighest
            else -> colors.surfaceContainerHigh
        },
        spring(dampingRatio = M3ExpressiveMotion.DEFAULT_EFFECTS_DAMPING, stiffness = M3ExpressiveMotion.DEFAULT_EFFECTS_STIFFNESS),
        label = "nav-card-bg",
    )
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(rowBg)
            .pointerButtons(onHover = { hovered = it })
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leadingIcon != null) {
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                leadingIcon()
            }
        } else {
            Box(Modifier.size(42.dp).clip(CircleShape).background(bgBadge),
                contentAlignment = Alignment.Center) {
                Sym(symbol, fgBadge, 22.dp, filled = selected)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Dextop Book's settings, a window of Book itself: Book's own options (wallpaper and style,
 * taskbar, status bar, desktop, widgets, windows) by category, with a search field.
 */
internal class BookSettingsContent(
    private val context: Context,
    private val host: BookHost,
    private val widgets: BookAppWidgets,
    private val removeWidget: (Int) -> Unit,
) {
    var page by mutableStateOf("style")
    private var query by mutableStateOf("")
    private var tick by mutableIntStateOf(0)

    /** The store changed (from the desktop or here). */
    fun changed() { tick++ }

    private class Page(val id: String, val symbol: String, val title: String, val summary: String)

    private val pages get() = listOf(
        Page("style", "palette", tr("uiWallpaperStyle"), "Wallpaper, theme, display size, icons"),
        Page("taskbar", "dock_to_bottom", tr("uiTaskbar"), "Layout, tray, clock, pinned apps"),
        Page("desktop", "grid_view", tr("uiDesktop"), "Icons, icon size, shortcuts"),
        Page("widgets", "widgets", tr("uiWidgets"), tr("uiAddRemove")),
        Page("windows", "web_asset", "Windows & performance", "Corners, desktops, shortcuts"),
        Page("about", "info", "About Vdex", tr("uiVersion")),
    )

    private val searchIndex get() = listOf(
        "style" to tr("uiWallpaper"), "style" to tr("uiDarkTheme"), "style" to tr("uiDisplaySize"),
        "style" to "Icon pack", "style" to "Wallpaper dim",
        "taskbar" to tr("uiAlwaysShowTaskbar8dd4e498"), "taskbar" to tr("uiPinnedApps"),
        "taskbar" to "Taskbar alignment", "taskbar" to "Compact taskbar",
        "taskbar" to "Floating dock", "taskbar" to "Taskbar opacity",
        "taskbar" to "Window titles on taskbar", "taskbar" to "Show Desktop button",
        "taskbar" to "Top status bar", "taskbar" to "Live media pill",
        "taskbar" to tr("uiNotificationIcons"), "taskbar" to tr("uiBatteryPercentage"),
        "taskbar" to "Show date", "taskbar" to "Show seconds",
        "desktop" to tr("uiDesktopIcons"), "desktop" to tr("uiShortcuts"), "desktop" to "Icon size",
        "widgets" to tr("uiAddWidgets"),
        "windows" to "Window corners", "windows" to "Performance mode", "windows" to tr("uiHotCorner"),
        "windows" to "Titlebar buttons on left", "windows" to "Double-click titlebar",
        "windows" to "Focus follows mouse", "windows" to "Inactive window opacity",
        "windows" to "Gaming Mode", "windows" to "Disable Android system animations",
        "windows" to tr("uiVirtualDesktops"), "windows" to tr("uiAnimations"),
        "about" to tr("uiVersion"),
    )

    private val settings get() = host.settings()
    private fun apply(next: PlasmaSettings) { host.applySettings(next); tick++ }
    private fun flag(key: String, default: Boolean): Boolean { @Suppress("UNUSED_EXPRESSION") tick; return BookStore.flag(context, key, default) }
    private fun str(key: String, default: String): String { @Suppress("UNUSED_EXPRESSION") tick; return BookStore.string(context, key, default) }
    private fun intOpt(key: String, default: Int): Int { @Suppress("UNUSED_EXPRESSION") tick; return BookStore.intVal(context, key, default) }

    @Composable
    fun Content() {
        @Suppress("UNUSED_EXPRESSION") tick
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
            Column(Modifier.width(340.dp).fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp),
                )
                SearchPill(query, { query = it }, tr("uiSearchSettings"))
                Spacer(Modifier.height(4.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(pages, key = { it.id }) { p ->
                        val (badgeBg, badgeFg) = when (p.id) {
                            "style" -> colors.primaryContainer to colors.onPrimaryContainer
                            "taskbar" -> colors.secondaryContainer to colors.onSecondaryContainer
                            "desktop" -> colors.tertiaryContainer to colors.onTertiaryContainer
                            "widgets" -> colors.primaryContainer to colors.onPrimaryContainer
                            "windows" -> colors.secondaryContainer to colors.onSecondaryContainer
                            else -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                        }
                        NavCard(
                            p.symbol, p.title, p.summary,
                            selected = query.isEmpty() && page == p.id,
                            badgeContainer = badgeBg,
                            badgeContent = badgeFg,
                        ) { page = p.id; query = "" }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().padding(top = 16.dp, end = 16.dp, bottom = 16.dp)
                .clip(RoundedCornerShape(28.dp)).background(colors.surface)) {
                AnimatedContent(
                    if (query.isNotEmpty()) "search" else page,
                    transitionSpec = {
                        if (settings.animationSpeed > 0f && settings.performanceMode.expressiveMotion) {
                            AospMotion.subPageTransition()
                        } else {
                            androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        }
                    },
                    label = "page") { shown ->
                    val revision = tick
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp)) {
                        if (shown == "search") SearchResults() else {
                            Text(pages.firstOrNull { it.id == shown }?.title.orEmpty(), style = MaterialTheme.typography.headlineMedium,
                                color = colors.onSurface, modifier = Modifier.padding(bottom = 20.dp))
                            when (shown) {
                                "style" -> StylePage(revision)
                                "taskbar" -> TaskbarPage(revision)
                                "desktop" -> DesktopPage(revision)
                                "widgets" -> WidgetsPage(revision)
                                "windows" -> WindowsPage(revision)
                                else -> AboutPage()
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SearchResults() {
        val needle = query.trim().lowercase()
        val hits = searchIndex.filter { (_, name) -> name.lowercase().contains(needle) } +
            pages.filter { it.title.lowercase().contains(needle) }.map { it.id to it.title }
        Text(tr("uiSearchResults"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 20.dp))
        if (hits.isEmpty()) {
            Text(tr("uiNoMatchingSettings"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return
        }
        BookGroup(rows = hits.distinct().map { (id, name) ->
            val p = pages.first { it.id == id }
            row { shape -> BookListItem(name, p.title, p.symbol, shape, onClick = { page = id; query = "" }) }
        })
    }

    @Composable
    private fun Section(title: String) = Text(title, style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))

    @Composable
    private fun StylePage(revision: Int) {
        val colors = MaterialTheme.colorScheme
        Section(tr("uiDisplaySize"))
        val scale = remember(revision, tick) { BookStore.displayScale(context) }
        val scales = listOf(0 to tr("uiAuto"), 100 to "100%", 125 to "125%", 150 to "150%", 175 to "175%", 200 to "200%")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            scales.forEachIndexed { index, (value, label) ->
                SegmentedButton(selected = scale == value, onClick = {
                    BookStore.setDisplayScale(context, value)
                    tick++
                    moe.n4tsu.dextop.MirrorService.displayScaleChanged()
                }, shape = SegmentedButtonDefaults.itemShape(index, scales.size)) { Text(label) }
            }
        }
        Text(tr("uiHowLargeTextAndWindowsAreOnTheExternalScreenAutoFollowsTheMonitorSPhysicalSize96DpiIs100"),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, bottom = 20.dp))
        Section(tr("uiDarkTheme"))
        val options = listOf("system" to tr("uiMatchSystem"), "light" to tr("uiLight"), "dark" to tr("uiDark"))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            options.forEachIndexed { index, (value, label) ->
                SegmentedButton(selected = settings.colorScheme == value, onClick = { apply(settings.copy(colorScheme = value)) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size)) { Text(label) }
            }
        }
        Text(tr("uiColoursComeFromYourAndroidWallpaperMaterialYou"),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, bottom = 20.dp))

        Section("Wallpaper contrast")
        val dimPercent = BookStore.intVal(context, BookStore.WALLPAPER_DIM, 0)
        BookGroup(null, listOf(
            { shape -> BookChoiceRow(
                "Wallpaper dim overlay",
                "Darken bright wallpapers to improve desktop icon and text contrast",
                listOf("0" to "Off", "15" to "15%", "30" to "30%", "45" to "45%"),
                dimPercent.toString(),
                shape,
            ) { v ->
                BookStore.setInt(context, BookStore.WALLPAPER_DIM, v.toIntOrNull() ?: 0)
                tick++
            } },
        ))

        Section("App icon pack")
        var installedPacks by remember { mutableStateOf<List<IconPackInfo>>(emptyList()) }
        LaunchedEffect(Unit) {
            installedPacks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                IconPackManager.installedPacks(context)
            }
        }
        val activePack = BookStore.string(context, BookStore.ICON_PACK, "")
        val packRows = buildList<@Composable (Shape) -> Unit> {
            add { shape ->
                BookListItem(
                    "System default",
                    if (activePack.isEmpty()) "Active" else "Use original app icons",
                    "apps",
                    shape,
                    onClick = {
                        BookStore.setString(context, BookStore.ICON_PACK, "")
                        host.reloadIconPack()
                        tick++
                    },
                ) {
                    if (activePack.isEmpty()) Sym("check", colors.primary, 20.dp)
                }
            }
            installedPacks.forEach { pack ->
                add { shape ->
                    BookListItem(
                        pack.label,
                        pack.packageName,
                        "palette",
                        shape,
                        onClick = {
                            BookStore.setString(context, BookStore.ICON_PACK, pack.packageName)
                            host.reloadIconPack()
                            tick++
                        },
                    ) {
                        if (activePack == pack.packageName) Sym("check", colors.primary, 20.dp)
                    }
                }
            }
        }
        BookGroup(null, packRows)
        if (installedPacks.isEmpty()) {
            Text(
                "Install any standard Android icon pack app (Nova, ADW, or Lawnchair compatible) to customize desktop app icons.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp),
            )
        }
    }

    @Composable
    private fun TaskbarPage(revision: Int) {
        val rev = revision + tick
        val alignment = str(BookStore.TASKBAR_ALIGNMENT, "center")
        val alwaysShow = flag(BookStore.ALWAYS_SHOW_TASKBAR, true)
        val floating = flag(BookStore.DOCK_FLOATING, false)
        val autoExpand = flag(BookStore.DOCK_AUTO_EXPAND, true)
        val opacity = intOpt(BookStore.DOCK_OPACITY, 100).toString()
        val compact = flag(BookStore.TASKBAR_COMPACT, false)
        val showPinned = flag(BookStore.TASKBAR_SHOW_PINNED, true)
        val showLabels = flag(BookStore.TASKBAR_SHOW_LABELS, false)
        val showDesktopBtn = flag(BookStore.TASKBAR_SHOW_DESKTOP_BTN, true)
        val showTopBar = flag(BookStore.SHOW_TOP_BAR, true)
        val liveActivity = flag(BookStore.LIVE_ACTIVITY, true)
        val notifIcons = flag(BookStore.NOTIFICATION_ICONS, true)
        val showDate = flag(BookStore.CLOCK_SHOW_DATE, true)
        val showSeconds = flag(BookStore.CLOCK_SHOW_SECONDS, false)
        val curSettings = remember(rev) { settings }
        BookGroup(null, listOf(
            { shape -> BookSwitchItem(tr("uiAlwaysShowTaskbar8dd4e498"),
                alwaysShow, { BookStore.setFlag(context, BookStore.ALWAYS_SHOW_TASKBAR, it); tick++ },
                shape, summary = tr("uiWhenOffItHidesWhileAWindowOverlapsItAndComesBackAtTheBottomEdge"), symbol = "dock_to_bottom") },
            { shape -> BookChoiceRow("Taskbar alignment", "Position launcher and app buttons left, center, or right",
                listOf("left" to "Left", "center" to "Center", "right" to "Right"), alignment, shape) {
                BookStore.setString(context, BookStore.TASKBAR_ALIGNMENT, it); tick++
            } },
            { shape -> BookSwitchItem("Floating dock style",
                floating, { BookStore.setFlag(context, BookStore.DOCK_FLOATING, it); tick++ },
                shape, summary = "Rounded floating taskbar with bottom margin", symbol = "dock_to_bottom") },
            { shape -> BookSwitchItem("Auto-expand dock when maximized",
                autoExpand, { BookStore.setFlag(context, BookStore.DOCK_AUTO_EXPAND, it); tick++ },
                shape, summary = "Fill the full bottom width when a window is maximized or snapped side-by-side", symbol = "open_with") },
            { shape -> BookChoiceRow(
                "Taskbar surface opacity",
                "Keep solid 100% to block anything underneath, or add subtle translucency",
                listOf("100" to "Solid", "95" to "95%", "86" to "86%"),
                opacity,
                shape,
            ) { v ->
                BookStore.setInt(context, BookStore.DOCK_OPACITY, v.toIntOrNull() ?: 100)
                tick++
            } },
            { shape -> BookSwitchItem("Compact taskbar",
                compact, { BookStore.setFlag(context, BookStore.TASKBAR_COMPACT, it); tick++ },
                shape, summary = "Use a slimmer 48dp bar to free vertical workspace", symbol = "tune") },
            { shape -> BookSwitchItem("Show pinned apps",
                showPinned, { BookStore.setFlag(context, BookStore.TASKBAR_SHOW_PINNED, it); tick++ },
                shape, summary = "Display pinned shortcuts on the taskbar", symbol = "keep") },
            { shape -> BookSwitchItem("Show window titles on taskbar",
                showLabels, { BookStore.setFlag(context, BookStore.TASKBAR_SHOW_LABELS, it); tick++ },
                shape, summary = "Display app names beside running icons like Windows 10/11 & KDE Plasma", symbol = "web_asset") },
            { shape -> BookSwitchItem("Show Desktop peek button",
                showDesktopBtn, { BookStore.setFlag(context, BookStore.TASKBAR_SHOW_DESKTOP_BTN, it); tick++ },
                shape, summary = "Add a quick Show Desktop sliver at the far edge of the taskbar", symbol = "desktop_windows") },
            { shape -> BookSwitchItem("Show top status bar",
                showTopBar, { BookStore.setFlag(context, BookStore.SHOW_TOP_BAR, it); tick++ },
                shape, summary = "Display the top bar with clock and live activity", symbol = "dock_to_bottom") },
            { shape -> BookSwitchItem("Live media pill in top bar",
                liveActivity, { BookStore.setFlag(context, BookStore.LIVE_ACTIVITY, it); tick++ },
                shape, summary = "Show active media playback controls in the top status bar", symbol = "music_note") },
        ))
        Section("Tray & clock")
        BookGroup(null, listOf(
            { shape -> BookSwitchItem(tr("uiNotificationIcons"), notifIcons,
                { BookStore.setFlag(context, BookStore.NOTIFICATION_ICONS, it); tick++ }, shape,
                summary = "Show unread notification badge count in the taskbar tray", symbol = "notifications") },
            { shape -> BookSwitchItem(tr("uiBatteryPercentage"), curSettings.trayBatteryPercent,
                { apply(curSettings.copy(trayBatteryPercent = it)) }, shape, symbol = "battery_full") },
            { shape -> BookSwitchItem("Show date next to clock",
                showDate, { BookStore.setFlag(context, BookStore.CLOCK_SHOW_DATE, it); tick++ },
                shape, summary = "Display short date under the time in the taskbar tray", symbol = "calendar_month") },
            { shape -> BookSwitchItem("Show seconds in clock",
                showSeconds, { BookStore.setFlag(context, BookStore.CLOCK_SHOW_SECONDS, it); tick++ },
                shape, summary = "Show live seconds in the taskbar tray clock", symbol = "schedule") },
        ))
        Section("Quick Settings")
        BookGroup(null, listOf(
            { shape -> BookListItem("Sync Quick Settings with stock Android", "Re-detect tiles from your device's stock QS panel", "restart_alt", shape, onClick = {
                BookStore.clearCustomQsTiles(context)
                tick++
            }) },
        ))
        val pinned = host.pinnedApps()
        Section(tr("uiPinnedApps"))
        if (pinned.isEmpty()) Text(tr("uiDragAppsFromTheLauncherOntoTheTaskbarToPinThem"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp))
        else BookGroup(null, pinned.map { app ->
            row { shape -> AppRow(app.icon, app.label, shape) { BookIconButton("close", { host.setPinned(app.packageName, false); tick++ }) } }
        } + listOf(
            row { shape -> BookListItem("Clear all pinned apps", "Remove every pinned shortcut from the taskbar", "delete", shape, onClick = {
                pinned.forEach { host.setPinned(it.packageName, false) }
                tick++
            }) }
        ))
    }

    @Composable
    private fun BookChoiceRow(
        title: String,
        summary: String,
        options: List<Pair<String, String>>,
        selected: String,
        shape: Shape,
        onSelect: (String) -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, (key, label) ->
                    SegmentedButton(
                        selected = key == selected,
                        onClick = { onSelect(key) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    @Composable
    private fun AppRow(icon: android.graphics.drawable.Drawable?, label: String, shape: Shape, trailing: @Composable () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            DrawableIcon(icon, 36.dp)
            Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailing()
        }
    }

    @Composable
    private fun DesktopPage(revision: Int) {
        val rev = revision + tick
        val apps = remember(rev) { host.apps().associateBy { it.packageName } }
        val showDesktopIcons = flag(BookStore.DESKTOP_ICONS, true)
        val iconSize = str(BookStore.DESKTOP_ICON_SIZE, "medium")
        BookGroup(null, listOf(
            { shape -> BookSwitchItem(tr("uiShowDesktopIcons87d001c7"), showDesktopIcons,
                { BookStore.setFlag(context, BookStore.DESKTOP_ICONS, it); tick++ }, shape,
                summary = tr("uiDragAppsFromTheLauncherOntoTheDesktopToAddThem"),
                symbol = "grid_view") },
            { shape -> BookChoiceRow(
                "Desktop icon size",
                "Scale app shortcuts on the desktop",
                listOf("small" to "Compact", "medium" to "Standard", "large" to "Large"),
                iconSize,
                shape,
            ) { v ->
                BookStore.setString(context, BookStore.DESKTOP_ICON_SIZE, v)
                tick++
            } },
        ))
        val shortcuts = BookStore.shortcuts(context)
        Section(tr("uiShortcuts"))
        if (shortcuts.isEmpty()) Text(tr("uiNoShortcutsOnTheDesktop"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp))
        else BookGroup(null, shortcuts.map { shortcut ->
            row { shape ->
                AppRow(apps[shortcut.packageName]?.icon, apps[shortcut.packageName]?.label ?: shortcut.packageName, shape) {
                    BookIconButton("delete", { BookStore.removeShortcut(context, shortcut.packageName); tick++ })
                }
            }
        })
    }

    @Composable
    private fun WidgetsPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val placed = BookStore.widgets(context)
        BookGroup(null, buildList<@Composable (Shape) -> Unit> {
            add { shape -> BookListItem(tr("uiAddWidgets"), tr("uiPickAnAndroidAppWidget"),
                "add_circle", shape, onClick = { host.openWidgetGallery() }) }
            placed.forEach { widget ->
                val info = widgets.info(widget.appWidgetId)
                add { shape ->
                    AppRow(info?.let(widgets::appIcon), info?.let(widgets::label) ?: tr("uiUnavailableWidget"), shape) {
                        BookIconButton("delete", { removeWidget(widget.appWidgetId); tick++ })
                    }
                }
            }
        })
    }

    @Composable
    private fun WindowsPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val cornerDp = intOpt(BookStore.WINDOW_CORNER_DP, 16)
        val dblClick = str(BookStore.DOUBLE_CLICK_TITLEBAR, "maximize")
        val focusFollows = flag(BookStore.FOCUS_FOLLOWS_MOUSE, false)
        val inactiveOpacity = intOpt(BookStore.INACTIVE_WINDOW_OPACITY, 100).toString()
        BookGroup(null, listOf(
            { shape -> BookChoiceRow(
                "Window corner radius",
                "Adjust how rounded floating app windows appear",
                listOf("0" to "Sharp", "8" to "8dp", "16" to "16dp", "24" to "24dp"),
                cornerDp.toString(),
                shape,
            ) { v ->
                BookStore.setInt(context, BookStore.WINDOW_CORNER_DP, v.toIntOrNull() ?: 16)
                tick++
            } },
            { shape -> BookChoiceRow(
                "Double-click titlebar",
                "Choose what double-clicking a window titlebar does",
                listOf("maximize" to "Maximize", "minimize" to "Minimize", "fullscreen" to "Fullscreen", "none" to "None"),
                dblClick,
                shape,
            ) { v ->
                BookStore.setString(context, BookStore.DOUBLE_CLICK_TITLEBAR, v)
                tick++
            } },
            { shape -> BookSwitchItem(
                "Focus follows mouse",
                focusFollows,
                { BookStore.setFlag(context, BookStore.FOCUS_FOLLOWS_MOUSE, it); tick++ },
                shape,
                summary = "Automatically focus windows on mouse hover without clicking (KDE Plasma)",
                symbol = "open_with",
            ) },
            { shape -> BookChoiceRow(
                "Inactive window opacity",
                "Subtly dim unfocused windows so the active app stands out",
                listOf("100" to "Solid", "94" to "94%", "86" to "86%"),
                inactiveOpacity,
                shape,
            ) { v ->
                BookStore.setInt(context, BookStore.INACTIVE_WINDOW_OPACITY, v.toIntOrNull() ?: 100)
                tick++
            } },
            { shape -> BookChoiceRow(
                "Desktop performance mode",
                "Eye Candy: M3 Expressive springs · Normal: zero motion · Performance: native single-display compositing",
                listOf("eyecandy" to "Eye Candy", "normal" to "Normal", "performance" to "Performance"),
                settings.performanceMode.key,
                shape,
            ) { mode ->
                val nextMode = PlasmaPerformanceMode.fromKey(mode)
                apply(settings.copy(performanceMode = nextMode))
                moe.n4tsu.dextop.MirrorService.reloadWindowManager()
            } },
            { shape -> BookSwitchItem(tr("uiHotCorner"), remember(revision, tick) { settings.hotCorner }, { apply(settings.copy(hotCorner = it)) }, shape,
                summary = tr("uiTheTopLeftCornerOpensTheOverview"), symbol = "open_with") },
            { shape -> BookListItem(tr("uiVirtualDesktops"), trf("ui0", remember(revision, tick) { settings.virtualDesktops }), "select_all", shape) {
                BookIconButton("remove", { apply(settings.copy(virtualDesktops = (settings.virtualDesktops - 1).coerceAtLeast(1))) })
                BookIconButton("add", { apply(settings.copy(virtualDesktops = (settings.virtualDesktops + 1).coerceAtMost(6))) })
            } },
            { shape -> BookSwitchItem(tr("uiAnimations"), remember(revision, tick) { settings.animationSpeed > 0f },
                { apply(settings.copy(animationSpeed = if (it) 1f else 0f)) }, shape, symbol = "air") },
        ))
        val gamingAnim = flag(BookStore.GAMING_DISABLE_ANIMATIONS, true)
        val gamingRam = flag(BookStore.GAMING_CLEAR_RAM, true)
        val gamingBoost = flag(BookStore.GAMING_BOOST_CLOCKS, true)
        val gamingCapture = flag(BookStore.GAMING_AUTO_CAPTURE, false)
        Section("Gaming Mode")
        BookGroup(null, listOf(
            { shape -> BookSwitchItem(
                "Disable Android system animations (0×)",
                gamingAnim,
                { BookStore.setFlag(context, BookStore.GAMING_DISABLE_ANIMATIONS, it); tick++ },
                shape,
                summary = "Set window, transition, and animator scales to 0 during Gaming Mode and auto-restore on exit",
                symbol = "air",
            ) },
            { shape -> BookSwitchItem(
                "Trim background RAM",
                gamingRam,
                { BookStore.setFlag(context, BookStore.GAMING_CLEAR_RAM, it); tick++ },
                shape,
                summary = "Clear cached background apps and desktop bitmaps to maximize free RAM for the game",
                symbol = "memory",
            ) },
            { shape -> BookSwitchItem(
                "Performance clocks & Android Game Mode",
                gamingBoost,
                { BookStore.setFlag(context, BookStore.GAMING_BOOST_CLOCKS, it); tick++ },
                shape,
                summary = "Request fixed performance clocks and Android Game Mode performance profile via Shizuku",
                symbol = "bolt",
            ) },
            { shape -> BookSwitchItem(
                "Auto-capture mouse & keyboard",
                gamingCapture,
                { BookStore.setFlag(context, BookStore.GAMING_AUTO_CAPTURE, it); tick++ },
                shape,
                summary = "Pass raw mouse & keyboard straight to the game on Gaming Mode start (Ctrl+Alt+G to release)",
                symbol = "open_with",
            ) },
        ))
        Section("Keyboard shortcuts")
        BookGroup(null, listOf(
            { shape -> BookListItem("App launcher & instant search", "Super / Windows key — start typing immediately", "search", shape) },
            { shape -> BookListItem("Snap & maximize", "Super + Left/Right (snap) · Super + Up (maximize) · Super + Down (restore/minimize)", "open_with", shape) },
            { shape -> BookListItem("Force fullscreen & Gaming Mode", "F11 (Fullscreen) · Ctrl + Shift + G (Gaming Mode) — hold mouse at top 2s for titlebar", "fullscreen_exit", shape) },
            { shape -> BookListItem("Close active window", "Alt + F4 — close the focused app window", "close", shape) },
            { shape -> BookListItem("Desktop & system", "Super + D (Show Desktop) · Super + L (Lock) · Super + E (Files) · Super + I (Settings) · Super + A (Quick Settings)", "desktop_windows", shape) },
            { shape -> BookListItem("Window switcher & direct capture", "Alt + Tab (switch apps) · Ctrl + Alt + G (release direct mouse/keyboard capture)", "apps", shape) },
        ))
    }


    @Composable
    private fun AboutPage() {
        VdexAboutContent(context) { url ->
            host.closePanel()
            host.openSystemSettings(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
    }
}

/**
 * Book's widget picker, a window of Book itself: Android app widgets by app on the left, their
 * previews on the right. A widget is added with a click, or dragged straight onto the desktop.
 */
internal class BookWidgetPicker(
    private val widgets: BookAppWidgets,
    private val add: (AppWidgetProviderInfo) -> Unit,
    private val drag: BookDragSource,
) {
    private var app by mutableStateOf<String?>(null)
    private var query by mutableStateOf("")

    @Composable
    fun Content() {
        val colors = MaterialTheme.colorScheme
        val providers = remember { widgets.providers().sortedBy { widgets.appLabel(it).lowercase() } }
        val apps = remember(providers) { providers.groupBy { it.provider.packageName } }
        Row(Modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
            Column(Modifier.width(320.dp).fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchPill(query, { query = it }, tr("uiSearchWidgets"))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        NavCard("star", tr("uiAll"), trf("ui0Widgets", providers.size), app == null) { app = null }
                    }
                    items(apps.keys.toList(), key = { it }) { pkg ->
                        val first = apps.getValue(pkg).first()
                        AppNav(widgets.appIcon(first), widgets.appLabel(first), apps.getValue(pkg).size, app == pkg) { app = pkg }
                    }
                }
            }
            val shown = providers.filter { (app == null || it.provider.packageName == app) &&
                (query.isBlank() || widgets.label(it).contains(query, true) || widgets.appLabel(it).contains(query, true)) }
            Box(Modifier.weight(1f).fillMaxHeight().padding(top = 16.dp, end = 16.dp, bottom = 16.dp)
                .clip(RoundedCornerShape(24.dp)).background(colors.surface)) {
                if (shown.isEmpty()) Text(tr("uiNoWidgetsFound"), color = colors.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center))
                LazyVerticalGrid(GridCells.Adaptive(220.dp), Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shown, key = { it.provider.flattenToString() }) { info -> WidgetCard(info) }
                }
            }
        }
    }

    @Composable
    private fun AppNav(icon: android.graphics.drawable.Drawable?, label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            DrawableIcon(icon, 36.dp)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(trf("ui0Widgets", count), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun WidgetCard(info: AppWidgetProviderInfo) {
        val colors = MaterialTheme.colorScheme
        val preview = remember(info) { widgets.preview(info) }
        var hovered by remember { mutableStateOf(false) }
        Column(
            Modifier.clip(RoundedCornerShape(24.dp))
                .background(if (hovered) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
                .pointerButtons(onHover = { hovered = it })
                .then(drag.modifier(BookDragItem.NewWidget(info, preview)) { add(info) })
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                DrawableIcon(preview, 140.dp, modifier = Modifier.clip(RoundedCornerShape(16.dp)))
            }
            Text(widgets.label(info), style = MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
            Text(widgets.appLabel(info), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}


private data class VdexLicenseEntry(
    val name: String,
    val author: String,
    val license: String,
    val summary: String,
)

private val VDEX_LICENSES = listOf(
    VdexLicenseEntry(
        name = "Vdex & Vbook",
        author = "Varifocal · Co-author: n4tsu",
        license = "Open Source",
        summary = "Pure Jetpack Compose host app, AOSP SystemUI Quick Settings, SquigglyProgress, Vbook window manager, and virtual display shell.",
    ),
    VdexLicenseEntry(
        name = "AndroidX Jetpack Compose & Material 3 Expressive",
        author = "The Android Open Source Project",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0.",
    ),
    VdexLicenseEntry(
        name = "AndroidX Core, Activity & Lifecycle",
        author = "The Android Open Source Project",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. Provides AndroidX compatibility, ComponentActivity, and lifecycle observers.",
    ),
    VdexLicenseEntry(
        name = "Kotlin Standard Library & Coroutines",
        author = "JetBrains s.r.o.",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. Used for Kotlin runtime and structured concurrency.",
    ),
    VdexLicenseEntry(
        name = "Shizuku API & Provider",
        author = "RikkaApps",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. Enables non-root privileged ADB shell and system service access.",
    ),
    VdexLicenseEntry(
        name = "Material Symbols",
        author = "Google LLC",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. Vector glyph paths bundled in MaterialSymbols.kt.",
    ),
    VdexLicenseEntry(
        name = "AOSP SystemUI Reference Components",
        author = "The Android Open Source Project",
        license = "Apache License 2.0",
        summary = "Licensed under the Apache License, Version 2.0. Reference motion specs, Dual Shade layout, SquigglyProgress waveform, and TileService contracts.",
    ),
)

@Composable
private fun AuthorCreditRow(
    name: String,
    subtitle: String,
    avatarRes: Int,
    shape: Shape,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Image(
            painter = painterResource(avatarRes),
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .border(1.dp, colors.outlineVariant, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Sym("open_in_new", colors.onSurfaceVariant, 18.dp)
    }
}

@Composable
internal fun VdexAboutContent(
    context: Context,
    onOpenUrl: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pkgInfo = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }
    val versionName = pkgInfo?.versionName ?: "1.0"
    val versionCode = remember(pkgInfo) {
        if (pkgInfo == null) 0L
        else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) pkgInfo.longVersionCode
        else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
    }
    var expandedLicense by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(colors.primaryContainer)
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_launcher_monochrome),
                contentDescription = "Vdex",
                tint = colors.onPrimaryContainer,
                modifier = Modifier.size(48.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Vdex | $versionName", style = MaterialTheme.typography.headlineSmall, color = colors.onPrimaryContainer)
                Text(
                    "Vdex is a desktop shell for Android, kinda cool.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer.copy(alpha = 0.85f),
                )
                Text(
                    "build $versionCode · ${android.os.Build.MODEL}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer.copy(alpha = 0.72f),
                )
            }
        }

        BookGroup(
            title = "Meet the folks behind it",
            rows = listOf(
                { shape ->
                    AuthorCreditRow(
                        name = "Varifocal",
                        subtitle = "Lead dev · Vdex, Vbook shell and the quick shade",
                        avatarRes = R.drawable.avatar_varifocal,
                        shape = shape,
                        onClick = { onOpenUrl("https://github.com/varifocal") },
                    )
                },
                { shape ->
                    AuthorCreditRow(
                        name = "NarYuki (n4tsu)",
                        subtitle = "We wouldn't exist without their Dextop base",
                        avatarRes = R.drawable.avatar_naryuki,
                        shape = shape,
                        onClick = { onOpenUrl("https://github.com/NarYuki") },
                    )
                },
                { shape ->
                    BookListItem(
                        "Vdex on GitHub →",
                        "github.com/varifocal/Vdex",
                        "public",
                        shape,
                        onClick = { onOpenUrl("https://github.com/varifocal/Vdex") },
                    )
                },
            ),
        )

        BookGroup(
            title = "Open-source stuff",
            rows = VDEX_LICENSES.map { entry ->
                { shape ->
                    val expanded = expandedLicense == entry.name
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .clickable { expandedLicense = if (expanded) null else entry.name }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Sym("description", colors.primary, 20.dp)
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                                Text("${entry.author} · ${entry.license}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            Sym(if (expanded) "expand_less" else "expand_more", colors.onSurfaceVariant, 20.dp)
                        }
                        if (expanded) {
                            Text(
                                entry.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(start = 32.dp, top = 4.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}
