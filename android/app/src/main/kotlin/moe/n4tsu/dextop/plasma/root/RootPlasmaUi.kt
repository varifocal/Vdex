package moe.n4tsu.dextop.plasma.root

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                    .clickable(onClick = onToggleLauncher)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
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
                .clickable(onClick = onToggleQs)
                .padding(horizontal = 10.dp, vertical = 4.dp),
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
    modifier: Modifier = Modifier,
) {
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
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DockButton(
                badge = "Apps",
                active = launcherOpen,
                running = false,
                scaleProvider = { 1f },
                onClick = onToggleLauncher,
            )

            items.forEachIndexed { index, entry ->
                key(entry.packageName) {
                    val onClickEntry = remember(entry) { { onAppClick(entry) } }
                    val scaleFn = remember(index, interaction) {
                        { if (interaction.hoveredDockIndex == index) 1.08f else 1f }
                    }
                    DockButton(
                        badge = remember(entry.label) { entry.label.take(8) },
                        active = entry.focused,
                        running = entry.runningTaskId >= 0,
                        scaleProvider = scaleFn,
                        onClick = onClickEntry,
                    )
                }
            }
        }
    }
}

@Composable
private fun DockButton(
    badge: String,
    active: Boolean,
    running: Boolean,
    scaleProvider: () -> Float,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .graphicsLayer {
                val s = scaleProvider()
                scaleX = s
                scaleY = s
            }
            .clip(DockItemShape)
            .background(if (active) ActiveChipBgColor else ChipBgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = badge,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            .clickable(onClick = onDismiss),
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
                                .clip(DockItemShape)
                                .background(ChipBgColor)
                                .clickable { onLaunch(app) }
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
            .clickable(onClick = onDismiss),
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
                            .clip(DockItemShape)
                            .background(Color(0x44F28B82))
                            .clickable(onClick = onExitSession)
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
    onLaunchApp: (RootPlasmaAppEntry) -> Unit,
    onDismissOverlays: () -> Unit,
    onExitSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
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
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            if (state.launcherOpen) {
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
