package moe.n4tsu.dextop.plasma.root

import android.media.AudioManager
import android.view.KeyEvent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.Sym

private val PanelOuterShape = RoundedCornerShape(26.dp)
private val TilePillShape = RoundedCornerShape(20.dp)
private val SmallPillShape = RoundedCornerShape(14.dp)
private val CardShape = RoundedCornerShape(18.dp)

/**
 * Full root-wired Material 3 Expressive Quick Settings panel.
 */
@Composable
internal fun RootPlasmaQsPanel(
    topBar: RootPlasmaTopBarState,
    qs: RootQsState,
    tokens: RootPlasmaTokens,
    metrics: RootAdaptiveMetrics,
    onToggleTile: (RootQsTileState) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onVolumeChange: (stream: Int, level: Float) -> Unit,
    onMediaKey: (Int) -> Unit,
    onScreenshot: () -> Unit,
    onToggleRecord: () -> Unit,
    onOpenPowerMenu: () -> Unit,
    onExitSession: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAllStreams by remember { mutableStateOf(false) }
    val corePairs = remember(qs.tiles) { qs.tiles.chunked(2) }
    val oemPairs = remember(qs.oemTiles) { qs.oemTiles.chunked(2) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.scrim)
            .plasmaUnifiedPointer(
                key = "qs_panel_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
            ),
        contentAlignment = Alignment.TopEnd,
    ) {
        LazyColumn(
            modifier = Modifier
                .padding(top = metrics.topBarHeight + 8.dp, end = 12.dp, bottom = metrics.dockHeight + 8.dp)
                .width(metrics.qsWidth)
                .clip(PanelOuterShape)
                .background(tokens.sheetBg)
                .border(1.dp, tokens.border, PanelOuterShape)
                .plasmaUnifiedPointer(
                    key = "qs_panel_body",
                    cursor = PointerIcon.Default,
                    onPrimaryClick = {},
                ),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "qs_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Quick Settings",
                            color = tokens.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${topBar.dateText}  ·  ${topBar.batteryPct}%${if (topBar.charging) " charging" else ""}",
                            color = tokens.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QsActionChip(
                            idKey = "qs_power_btn",
                            label = "Power",
                            tokens = tokens,
                            onClick = onOpenPowerMenu,
                        )
                        QsActionChip(
                            idKey = "qs_exit_btn",
                            label = "Exit",
                            destructive = true,
                            tokens = tokens,
                            onClick = onExitSession,
                        )
                    }
                }
            }

            item(key = "qs_sliders") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CardShape)
                        .background(tokens.cardBg)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    QsSliderRow("Bright", qs.brightness, tokens, onBrightnessChange)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        QsSliderRow(
                            label = "Media",
                            value = qs.mediaVolume,
                            tokens = tokens,
                            onValueChange = { onVolumeChange(AudioManager.STREAM_MUSIC, it) },
                            modifier = Modifier.weight(1f),
                        )
                        QsActionChip(
                            idKey = "qs_more_audio",
                            label = if (showAllStreams) "Less" else "More",
                            tokens = tokens,
                            onClick = { showAllStreams = !showAllStreams },
                        )
                    }
                    if (showAllStreams) {
                        QsSliderRow(
                            label = "Ring",
                            value = qs.ringVolume,
                            tokens = tokens,
                            onValueChange = { onVolumeChange(AudioManager.STREAM_RING, it) },
                        )
                        QsSliderRow(
                            label = "Alarm",
                            value = qs.alarmVolume,
                            tokens = tokens,
                            onValueChange = { onVolumeChange(AudioManager.STREAM_ALARM, it) },
                        )
                    }
                }
            }

            if (qs.mediaTitle != null) {
                item(key = "qs_media") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CardShape)
                            .background(tokens.cardBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = qs.mediaTitle,
                                color = tokens.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!qs.mediaArtist.isNullOrBlank()) {
                                Text(
                                    text = qs.mediaArtist,
                                    color = tokens.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            QsActionChip("media_prev", "Prev", tokens) { onMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                            QsActionChip("media_pp", if (qs.mediaPlaying) "Pause" else "Play", tokens) {
                                onMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                            }
                            QsActionChip("media_next", "Next", tokens) { onMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
                        }
                    }
                }
            }

            items(items = corePairs, key = { pair -> "core_${pair[0].id}" }) { pair ->
                QsTilePairRow(pair = pair, tokens = tokens, onToggleTile = onToggleTile)
            }

            if (oemPairs.isNotEmpty()) {
                item(key = "qs_oem_header") {
                    Text(
                        text = "Device Tiles",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 2.dp, start = 4.dp),
                    )
                }
                items(items = oemPairs, key = { pair -> "oem_${pair[0].id}" }) { pair ->
                    QsTilePairRow(pair = pair, tokens = tokens, onToggleTile = onToggleTile)
                }
            }

            item(key = "qs_footer") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(SmallPillShape)
                            .background(tokens.cardBg)
                            .plasmaUnifiedPointer(
                                key = "qs_screenshot",
                                cursor = PointerIcon.Hand,
                                onPrimaryClick = onScreenshot,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Screenshot",
                            color = tokens.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(SmallPillShape)
                            .background(if (qs.screenRecording) tokens.destructiveBg else tokens.cardBg)
                            .plasmaUnifiedPointer(
                                key = "qs_record",
                                cursor = PointerIcon.Hand,
                                onPrimaryClick = onToggleRecord,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (qs.screenRecording) "Stop Rec" else "Screen Record",
                            color = if (qs.screenRecording) tokens.destructiveText else tokens.textPrimary,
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
private fun QsTilePairRow(
    pair: List<RootQsTileState>,
    tokens: RootPlasmaTokens,
    onToggleTile: (RootQsTileState) -> Unit,
) {
    val left = pair[0]
    val right = pair.getOrNull(1)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val onLeft = remember(left, onToggleTile) { { onToggleTile(left) } }
        QsTilePill(
            tile = left,
            tokens = tokens,
            onClick = onLeft,
            modifier = Modifier.weight(1f),
        )
        if (right != null) {
            val onRight = remember(right, onToggleTile) { { onToggleTile(right) } }
            QsTilePill(
                tile = right,
                tokens = tokens,
                onClick = onRight,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

private fun qsTileSymbol(id: String, active: Boolean): String = when (id) {
    "wifi" -> if (active) "wifi" else "wifi_off"
    "bluetooth" -> "bluetooth"
    "mobile_data" -> "signal_cellular_alt"
    "hotspot" -> "wifi_tethering"
    "airplane" -> "airplanemode_active"
    "dnd" -> "do_not_disturb_on"
    "location" -> "location_on"
    "nfc" -> "devices"
    "battery_saver" -> "battery_saver"
    "dark_theme" -> "dark_mode"
    "night_light" -> "nightlight"
    "extra_dim" -> "contrast"
    "auto_rotate" -> "screen_rotation"
    "auto_sync" -> "restart_alt"
    "torch" -> "bolt"
    "mic_privacy" -> if (active) "mic" else "mic_off"
    "camera_privacy" -> "videocam"
    else -> "tune"
}

@Composable
private fun QsTilePill(
    tile: RootQsTileState,
    tokens: RootPlasmaTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (tile.active) tokens.cardActiveBg else tokens.cardBg,
        animationSpec = AospMotion.effectsFast(),
        label = "qs_tile_bg",
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (tile.active) 24.dp else 14.dp,
        animationSpec = AospMotion.spatialFast(),
        label = "qs_tile_radius",
    )
    val tileShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val iconTint = if (tile.active) tokens.accent else tokens.textSecondary
    Row(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(tileShape)
            .background(bg)
            .border(1.dp, tokens.border.copy(alpha = if (tile.active) 0.8f else 0.35f), tileShape)
            .plasmaUnifiedPointer(
                key = tile.id,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Sym(
            name = qsTileSymbol(tile.id, tile.active),
            tint = iconTint,
            size = 18.dp,
            filled = tile.active,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tile.label,
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (tile.subtitle.isNotBlank()) {
                Text(
                    text = tile.subtitle,
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun QsSliderRow(
    label: String,
    value: Float,
    tokens: RootPlasmaTokens,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var localVal by remember(value) { mutableStateOf(value) }
    val lastDispatchMs = remember { longArrayOf(0L) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = tokens.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(46.dp),
            maxLines = 1,
        )
        Slider(
            value = localVal,
            onValueChange = { next ->
                localVal = next
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDispatchMs[0] >= 75L) {
                    lastDispatchMs[0] = now
                    onValueChange(next)
                }
            },
            onValueChangeFinished = {
                lastDispatchMs[0] = android.os.SystemClock.uptimeMillis()
                onValueChange(localVal)
            },
            colors = SliderDefaults.colors(
                thumbColor = tokens.accent,
                activeTrackColor = tokens.accent,
                inactiveTrackColor = tokens.chipBg,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${(localVal * 100f).roundToInt()}%",
            color = tokens.textPrimary,
            fontSize = 11.sp,
            modifier = Modifier.width(34.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun QsActionChip(
    idKey: String,
    label: String,
    tokens: RootPlasmaTokens,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(SmallPillShape)
            .background(if (destructive) tokens.destructiveBg else tokens.chipBg)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (destructive) tokens.destructiveText else tokens.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * Notification Center sheet anchored below the Top Bar clock pill.
 */
@Composable
internal fun RootNotificationPanel(
    notifications: List<RootNotificationItem>,
    tokens: RootPlasmaTokens,
    metrics: RootAdaptiveMetrics,
    onDismissItem: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissPanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.scrim)
            .plasmaUnifiedPointer(
                key = "notif_panel_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismissPanel,
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .padding(top = metrics.topBarHeight + 8.dp, bottom = metrics.dockHeight + 8.dp)
                .width(metrics.notifWidth)
                .heightIn(min = 200.dp, max = 460.dp)
                .clip(PanelOuterShape)
                .background(tokens.sheetBg)
                .border(1.dp, tokens.border, PanelOuterShape)
                .plasmaUnifiedPointer(
                    key = "notif_panel_body",
                    cursor = PointerIcon.Default,
                    onPrimaryClick = {},
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Notifications (${notifications.size})",
                    color = tokens.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (notifications.any { it.clearable }) {
                    QsActionChip(
                        idKey = "notif_clear_all",
                        label = "Clear all",
                        tokens = tokens,
                        onClick = onClearAll,
                    )
                }
            }

            if (notifications.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .clip(CardShape)
                        .background(tokens.cardBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No notifications",
                        color = tokens.textSecondary,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(items = notifications, key = { it.key }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CardShape)
                                .background(tokens.cardBg)
                                .padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = item.appName,
                                        color = tokens.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = item.timeText,
                                        color = tokens.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    text = item.title,
                                    color = tokens.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.text.isNotBlank()) {
                                    Text(
                                        text = item.text,
                                        color = tokens.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (item.clearable) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(tokens.chipBg)
                                        .plasmaUnifiedPointer(
                                            key = "dismiss_${item.key}",
                                            cursor = PointerIcon.Hand,
                                            onPrimaryClick = { onDismissItem(item.key) },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Sym(
                                        name = "close",
                                        tint = tokens.textPrimary,
                                        size = 15.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Subtle top-center heads-up notification pill. */
@Composable
internal fun RootHeadsUpPill(
    headsUp: RootHeadsUpState,
    tokens: RootPlasmaTokens,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .widthIn(min = 240.dp, max = 420.dp)
            .clip(TilePillShape)
            .background(tokens.sheetBg)
            .border(1.dp, tokens.border, TilePillShape)
            .plasmaUnifiedPointer(
                key = "headsup_${headsUp.key}",
                cursor = PointerIcon.Hand,
                onPrimaryClick = onDismiss,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Sym(
            name = "notifications",
            tint = tokens.accent,
            size = 16.dp,
            filled = true,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${headsUp.appName}  ·  ${headsUp.title}",
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (headsUp.text.isNotBlank()) {
                Text(
                    text = headsUp.text,
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Compact hardware volume OSD pill. */
@Composable
internal fun RootVolumeOsdPill(
    osd: RootVolumeOsdState,
    tokens: RootPlasmaTokens,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!osd.visible) return
    var localLevel by remember(osd.level) { mutableStateOf(osd.level) }
    val lastDispatchMs = remember { longArrayOf(0L) }
    Row(
        modifier = modifier
            .padding(end = 16.dp)
            .width(240.dp)
            .clip(TilePillShape)
            .background(tokens.sheetBg)
            .border(1.dp, tokens.border, TilePillShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (osd.muted) "Muted" else osd.streamLabel,
            color = tokens.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(46.dp),
        )
        Slider(
            value = localLevel,
            onValueChange = { next ->
                localLevel = next
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDispatchMs[0] >= 75L) {
                    lastDispatchMs[0] = now
                    onChange(next)
                }
            },
            onValueChangeFinished = {
                lastDispatchMs[0] = android.os.SystemClock.uptimeMillis()
                onChange(localLevel)
            },
            colors = SliderDefaults.colors(
                thumbColor = tokens.accent,
                activeTrackColor = tokens.accent,
                inactiveTrackColor = tokens.chipBg,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${(localLevel * 100f).roundToInt()}%",
            color = tokens.textSecondary,
            fontSize = 11.sp,
            modifier = Modifier.width(34.dp),
        )
    }
}

/**
 * AOSP-style Power Menu with 2-step confirmation for Reboot / Recovery and instant Soft-Exit.
 */
@Composable
internal fun RootPowerMenuSheet(
    tokens: RootPlasmaTokens,
    metrics: RootAdaptiveMetrics,
    onSoftExit: () -> Unit,
    onLockScreen: () -> Unit,
    onScreenshot: () -> Unit,
    onReboot: (recovery: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var armedAction by remember { mutableStateOf<String?>(null) }

    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.scrim)
            .plasmaUnifiedPointer(
                key = "power_menu_scrim",
                cursor = PointerIcon.Default,
                onPrimaryClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(top = metrics.topBarHeight + 8.dp, bottom = metrics.dockHeight + 12.dp)
                .width(metrics.powerWidth)
                .clip(PanelOuterShape)
                .background(tokens.sheetBg)
                .border(1.dp, tokens.border, PanelOuterShape)
                .plasmaUnifiedPointer(
                    key = "power_menu_body",
                    cursor = PointerIcon.Default,
                    onPrimaryClick = {},
                )
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Power & Session",
                color = tokens.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Emergency exit: press Power + VolUp + VolDown 3 times",
                color = tokens.textSecondary,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.height(4.dp))

            PowerMenuRow(
                idKey = "pwr_soft_exit",
                title = "Soft-exit Plasma to Stock UI",
                subtitle = "Restore SystemUI and end desktop session",
                tokens = tokens,
                accent = true,
                onClick = onSoftExit,
            )
            PowerMenuRow(
                idKey = "pwr_lock",
                title = "Lock screen",
                subtitle = "Lock device without ending session",
                tokens = tokens,
                onClick = onLockScreen,
            )
            PowerMenuRow(
                idKey = "pwr_shot",
                title = "Screenshot",
                subtitle = "Capture current desktop display",
                tokens = tokens,
                onClick = onScreenshot,
            )
            PowerMenuRow(
                idKey = "pwr_reboot",
                title = if (armedAction == "reboot") "Tap again to confirm Reboot" else "Reboot",
                subtitle = "Restart Android cleanly",
                tokens = tokens,
                destructive = armedAction == "reboot",
                onClick = {
                    if (armedAction == "reboot") {
                        onReboot(false)
                    } else {
                        armedAction = "reboot"
                    }
                },
            )
            PowerMenuRow(
                idKey = "pwr_recovery",
                title = if (armedAction == "recovery") "Tap again to confirm Recovery" else "Reboot to Recovery",
                subtitle = "Restart into recovery mode",
                tokens = tokens,
                destructive = armedAction == "recovery",
                onClick = {
                    if (armedAction == "recovery") {
                        onReboot(true)
                    } else {
                        armedAction = "recovery"
                    }
                },
            )
        }
    }
}

@Composable
private fun PowerMenuRow(
    idKey: String,
    title: String,
    subtitle: String,
    tokens: RootPlasmaTokens,
    accent: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        destructive -> tokens.destructiveBg
        accent -> tokens.cardActiveBg
        else -> tokens.cardBg
    }
    val fg = if (destructive) tokens.destructiveText else tokens.textPrimary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CardShape)
            .background(bg)
            .border(1.dp, tokens.border.copy(alpha = 0.45f), CardShape)
            .plasmaUnifiedPointer(
                key = idKey,
                cursor = PointerIcon.Hand,
                onPrimaryClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            text = subtitle,
            color = if (destructive) tokens.destructiveText.copy(alpha = 0.85f) else tokens.textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
