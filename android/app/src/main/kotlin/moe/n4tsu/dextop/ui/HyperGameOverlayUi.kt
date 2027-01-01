@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.HyperGameModeController
import moe.n4tsu.dextop.HyperPowerProfiles
import moe.n4tsu.dextop.RootSuBridge
import moe.n4tsu.dextop.plasma.BookTheme
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.PlasmaSystemControls
import moe.n4tsu.dextop.plasma.Sym
import kotlin.math.roundToInt

internal data class OverlayWifiNetwork(
    val ssid: String,
    val netId: Int,
    val security: String,
    val connected: Boolean,
)

internal data class OverlayBtDevice(
    val address: String,
    val name: String,
    val connected: Boolean,
)

internal data class HyperOverlaySnapshot(
    val cpuTempC: Int?,
    val batteryPct: Int,
    val charging: Boolean,
    val freeRamMb: Int,
    val totalRamMb: Int,
    val callRinging: Boolean,
    val callNumber: String,
    val wifiEnabled: Boolean,
    val wifiSsid: String,
    val wifiNetworks: List<OverlayWifiNetwork>,
    val btEnabled: Boolean,
    val btDevices: List<OverlayBtDevice>,
    val mobileDataEnabled: Boolean,
    val profiles: List<HyperPowerProfiles.DynamicProfile>,
    val activeProfileId: String,
    val mediaVolFraction: Float,
    val mediaMuted: Boolean,
    val brightnessFraction: Float,
    val screenRecording: Boolean,
)

/**
 * M3 Expressive Hyper Game Quick Overlay shown ONLY on `Power + VolUp x2`.
 * Pulls all telemetry, Wi-Fi/BT/Mobile Data state, and dynamic power profiles
 * strictly on-demand when opened (zero background polling while closed).
 */
@Composable
internal fun HyperGameOverlayPanel(
    context: Context,
    gameLabel: String,
    persistentHudEnabled: Boolean,
    onTogglePersistentHud: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onAttendCall: () -> Unit,
    onExitAndCloseGame: () -> Unit,
) {
    MaterialExpressiveTheme(
        colorScheme = BookTheme.scheme(context, dark = true),
        typography = BookTheme.typography(),
        motionScheme = MotionScheme.expressive(),
    ) {
        val colors = MaterialTheme.colorScheme
        val scope = rememberCoroutineScope()
        val audio = remember { context.getSystemService(AudioManager::class.java) }
        val controls = remember {
            PlasmaSystemControls(context) { args ->
                RootSuBridge.execute(*args).takeIf { it.succeeded }?.output
            }
        }

        var snap by remember { mutableStateOf<HyperOverlaySnapshot?>(null) }
        var mediaVol by remember { mutableFloatStateOf(0.5f) }
        var mediaMuted by remember { mutableStateOf(false) }
        var brightness by remember { mutableFloatStateOf(0.6f) }
        var activeProfile by remember { mutableStateOf(HyperGameModeController.currentPowerProfile) }
        var hudOn by remember { mutableStateOf(persistentHudEnabled) }
        var expandedSection by remember { mutableStateOf<String?>(null) }
        var toastText by remember { mutableStateOf<String?>(null) }

        suspend fun refreshSnapshot() {
            val loaded = withContext(Dispatchers.IO) { loadOverlaySnapshot(context, audio, controls) }
            snap = loaded
            mediaVol = loaded.mediaVolFraction
            mediaMuted = loaded.mediaMuted
            brightness = loaded.brightnessFraction
            activeProfile = loaded.activeProfileId
        }

        LaunchedEffect(Unit) {
            refreshSnapshot()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = colors.surfaceContainerLow,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                shadowElevation = 18.dp,
                modifier = Modifier
                    .widthIn(min = 320.dp, max = 460.dp)
                    .heightIn(max = 680.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Header with live on-demand telemetry pills
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = gameLabel.ifBlank { "Hyper Game Mode" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = snap?.let { s ->
                                buildString {
                                    s.cpuTempC?.let { append("${it}°C · ") }
                                    append("${s.batteryPct}%")
                                    if (s.charging) append("⚡")
                                    if (s.freeRamMb > 0) append(" · ${s.freeRamMb}MB free")
                                }
                            } ?: "Reading system telemetry..."
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceContainerHigh)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Sym("close", colors.onSurfaceVariant, 18.dp)
                        }
                    }

                    // Urgent Incoming Call Banner (if phone is ringing)
                    val curSnap = snap
                    if (curSnap?.callRinging == true) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFF1B5E20),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Incoming Call",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                    Text(
                                        text = curSnap.callNumber.ifBlank { "Tap to restore Android & answer" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.85f),
                                    )
                                }
                                Button(
                                    onClick = onAttendCall,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF4CAF50),
                                        contentColor = Color.Black,
                                    ),
                                    shape = RoundedCornerShape(16.dp),
                                ) {
                                    Text("Attend")
                                }
                            }
                        }
                    }

                    if (toastText != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.secondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = toastText!!,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

                    // Connectivity + HUD QS Tile Grid (2x2 M3 Expressive pills)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OverlayQsTile(
                                modifier = Modifier.weight(1f),
                                title = "Wi-Fi",
                                subtitle = when {
                                    curSnap == null -> "..."
                                    !curSnap.wifiEnabled -> "Off"
                                    curSnap.wifiSsid.isNotBlank() -> curSnap.wifiSsid
                                    else -> "Not connected"
                                },
                                symbol = "wifi",
                                active = curSnap?.wifiEnabled == true,
                                expandable = true,
                                expanded = expandedSection == "wifi",
                                onClick = {
                                    val next = !(curSnap?.wifiEnabled ?: false)
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            RootSuBridge.execute("cmd", "wifi", "set-wifi-enabled", if (next) "enabled" else "disabled")
                                        }
                                        toastText = if (next) "Wi-Fi enabled" else "Wi-Fi disabled"
                                        refreshSnapshot()
                                    }
                                },
                                onExpand = {
                                    expandedSection = if (expandedSection == "wifi") null else "wifi"
                                },
                            )
                            OverlayQsTile(
                                modifier = Modifier.weight(1f),
                                title = "Bluetooth",
                                subtitle = when {
                                    curSnap == null -> "..."
                                    !curSnap.btEnabled -> "Off"
                                    else -> curSnap.btDevices.firstOrNull { it.connected }?.name ?: "On"
                                },
                                symbol = "bluetooth",
                                active = curSnap?.btEnabled == true,
                                expandable = true,
                                expanded = expandedSection == "bt",
                                onClick = {
                                    val next = !(curSnap?.btEnabled ?: false)
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            RootSuBridge.execute("cmd", "bluetooth_manager", if (next) "enable" else "disable")
                                        }
                                        toastText = if (next) "Bluetooth enabled" else "Bluetooth disabled"
                                        refreshSnapshot()
                                    }
                                },
                                onExpand = {
                                    expandedSection = if (expandedSection == "bt") null else "bt"
                                },
                            )
                        }

                        // Expandable Wi-Fi Network Picker
                        AnimatedVisibility(
                            visible = expandedSection == "wifi" && curSnap != null,
                            enter = expandVertically(spring(dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING)) + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "Saved Wi-Fi Networks",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.primary,
                                    )
                                    val nets = curSnap?.wifiNetworks.orEmpty()
                                    if (nets.isEmpty()) {
                                        Text(
                                            text = "No saved networks found",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    } else {
                                        nets.take(6).forEach { net ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(
                                                        if (net.connected) colors.primaryContainer.copy(alpha = 0.45f)
                                                        else Color.Transparent,
                                                    )
                                                    .clickable {
                                                        scope.launch {
                                                            withContext(Dispatchers.IO) {
                                                                RootSuBridge.execute("cmd", "wifi", "connect-network", net.ssid, net.security)
                                                            }
                                                            toastText = "Switching Wi-Fi to ${net.ssid}..."
                                                            refreshSnapshot()
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = net.ssid,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = colors.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    text = if (net.connected) "Connected" else "Connect",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (net.connected) colors.primary else colors.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Expandable Bluetooth Paired Device Picker
                        AnimatedVisibility(
                            visible = expandedSection == "bt" && curSnap != null,
                            enter = expandVertically(spring(dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING)) + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "Paired Bluetooth Devices",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.primary,
                                    )
                                    val devs = curSnap?.btDevices.orEmpty()
                                    if (devs.isEmpty()) {
                                        Text(
                                            text = "No paired devices found",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    } else {
                                        devs.take(6).forEach { dev ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(
                                                        if (dev.connected) colors.primaryContainer.copy(alpha = 0.45f)
                                                        else Color.Transparent,
                                                    )
                                                    .clickable {
                                                        scope.launch {
                                                            withContext(Dispatchers.IO) {
                                                                controls.connectBluetoothDevice(dev.address, !dev.connected)
                                                            }
                                                            toastText = if (dev.connected) "Disconnecting ${dev.name}" else "Connecting ${dev.name}"
                                                            refreshSnapshot()
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = dev.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = colors.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    text = if (dev.connected) "Disconnect" else "Connect",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (dev.connected) colors.primary else colors.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OverlayQsTile(
                                modifier = Modifier.weight(1f),
                                title = "Mobile Data",
                                subtitle = if (curSnap?.mobileDataEnabled == true) "Enabled" else "Off",
                                symbol = "signal_cellular_alt",
                                active = curSnap?.mobileDataEnabled == true,
                                expandable = false,
                                expanded = false,
                                onClick = {
                                    val next = !(curSnap?.mobileDataEnabled ?: false)
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            RootSuBridge.execute("svc", "data", if (next) "enable" else "disable")
                                        }
                                        toastText = if (next) "Mobile data enabled" else "Mobile data disabled"
                                        refreshSnapshot()
                                    }
                                },
                                onExpand = {},
                            )
                            OverlayQsTile(
                                modifier = Modifier.weight(1f),
                                title = "Perf HUD",
                                subtitle = if (hudOn) "Drag pill to move" else "Off",
                                symbol = "memory",
                                active = hudOn,
                                expandable = false,
                                expanded = false,
                                onClick = {
                                    val next = !hudOn
                                    hudOn = next
                                    onTogglePersistentHud(next)
                                    toastText = if (next) "HUD active — drag to position" else "HUD hidden"
                                },
                                onExpand = {},
                            )
                        }
                    }

                    // Media Volume (flags=0 -> ZERO SystemUI rocker!) & Brightness Sliders
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = colors.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceContainerHigh)
                                        .clickable {
                                            val nextMute = !mediaMuted
                                            mediaMuted = nextMute
                                            runCatching {
                                                audio?.adjustStreamVolume(
                                                    AudioManager.STREAM_MUSIC,
                                                    if (nextMute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                                                    0,
                                                )
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Sym(
                                        if (mediaMuted || mediaVol <= 0.01f) "volume_off" else "volume_up",
                                        colors.primary,
                                        18.dp,
                                    )
                                }
                                Slider(
                                    value = if (mediaMuted) 0f else mediaVol,
                                    onValueChange = { frac ->
                                        mediaMuted = false
                                        mediaVol = frac
                                        runCatching {
                                            val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                                            audio?.setStreamVolume(
                                                AudioManager.STREAM_MUSIC,
                                                (frac * max).roundToInt().coerceIn(0, max),
                                                0, // No FLAG_SHOW_UI -> zero SystemUI volume rocker!
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.primary,
                                        activeTrackColor = colors.primary,
                                    ),
                                )
                                Text(
                                    text = "${((if (mediaMuted) 0f else mediaVol) * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.width(34.dp),
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Sym("brightness_high", colors.primary, 18.dp)
                                }
                                Slider(
                                    value = brightness,
                                    onValueChange = { frac ->
                                        brightness = frac
                                        val v = (frac * 255f).roundToInt().coerceIn(10, 255)
                                        scope.launch(Dispatchers.IO) {
                                            RootSuBridge.execute("settings", "put", "system", "screen_brightness_mode", "0")
                                            RootSuBridge.execute("settings", "put", "system", "screen_brightness", v.toString())
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.primary,
                                        activeTrackColor = colors.primary,
                                    ),
                                )
                                Text(
                                    text = "${(brightness * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.width(34.dp),
                                )
                            }
                        }
                    }

                    // Dynamic Hardware Power Profiles (Overclock / Performance / Balanced / Eco)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Power Profile & Overclock",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        val profiles = curSnap?.profiles.orEmpty()
                        profiles.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { prof ->
                                    val selected = activeProfile == prof.id
                                    val bg by animateColorAsState(
                                        targetValue = if (selected) colors.primaryContainer else colors.surfaceContainer,
                                        label = "prof-bg",
                                    )
                                    val fg = if (selected) colors.onPrimaryContainer else colors.onSurface
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = bg,
                                        border = if (selected) BorderStroke(1.5.dp, colors.primary) else null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                activeProfile = prof.id
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        HyperGameModeController.switchPowerProfileLive(context, prof.id)
                                                    }
                                                    toastText = "Power profile: ${prof.title}"
                                                }
                                            },
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = prof.title,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fg,
                                            )
                                            Text(
                                                text = prof.specBadge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = fg.copy(alpha = 0.78f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Extra Utility Pills (Free RAM, Screenshot, Screen Record)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { HyperGameModeController.reclaimRamNow() }
                                    toastText = "RAM caches reclaimed"
                                    refreshSnapshot()
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Free RAM", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                onDismiss()
                                scope.launch(Dispatchers.IO) {
                                    val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                                        .format(java.util.Date())
                                    val path = "/sdcard/Pictures/Vdex/Hyper_$ts.png"
                                    RootSuBridge.executeScript("sleep 0.25; mkdir -p /sdcard/Pictures/Vdex; screencap -p $path")
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Shot", maxLines = 1)
                        }
                        val recording = curSnap?.screenRecording == true
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { controls.toggleScreenRecord() }
                                    toastText = if (recording) "Recording saved" else "Recording started"
                                    refreshSnapshot()
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (recording) "Stop Rec" else "Record", maxLines = 1)
                        }
                    }

                    // Bottom Exit / Attend Call Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onAttendCall,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Return / Call", maxLines = 1)
                        }
                        Button(
                            onClick = onExitAndCloseGame,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.errorContainer,
                                contentColor = colors.onErrorContainer,
                            ),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Close & Exit", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayQsTile(
    title: String,
    subtitle: String,
    symbol: String,
    active: Boolean,
    expandable: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (active) colors.primaryContainer else colors.surfaceContainer,
        label = "qs-tile-bg",
    )
    val fg = if (active) colors.onPrimaryContainer else colors.onSurface
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bg,
        modifier = modifier.height(60.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Sym(symbol, fg, 20.dp, filled = active)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (expandable) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(fg.copy(alpha = 0.12f))
                        .clickable(onClick = onExpand),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym(if (expanded) "expand_less" else "expand_more", fg, 16.dp)
                }
            }
        }
    }
}

private fun loadOverlaySnapshot(
    context: Context,
    audio: AudioManager?,
    controls: PlasmaSystemControls,
): HyperOverlaySnapshot {
    val hw = HyperGameModeController.getOrProbeHardware(context)
    val profiles = HyperPowerProfiles.buildDynamicProfiles(hw)

    val batchScript = """
        printf '__TEMP__\n'
        for z in /sys/class/thermal/thermal_zone*; do
          t=${'$'}(cat "${'$'}z/type" 2>/dev/null || true)
          case "${'$'}t" in *cpu*|*soc*|*tsens*)
            v=${'$'}(cat "${'$'}z/temp" 2>/dev/null || true)
            [ -n "${'$'}v" ] && echo "${'$'}v" && break
          ;; esac
        done
        printf '__MEM__\n'
        head -n 3 /proc/meminfo 2>/dev/null || true
        printf '__CALL__\n'
        dumpsys telephony.registry 2>/dev/null | grep -E 'mCallState=|mCallIncomingNumber=' | head -n 4 || true
        printf '__WIFI_ST__\n'
        cmd wifi status 2>/dev/null | head -n 6 || true
        printf '__WIFI_LIST__\n'
        cmd wifi list-networks 2>/dev/null | head -n 20 || true
        printf '__DATA__\n'
        settings get global mobile_data 2>/dev/null || true
        printf '__BT__\n'
        settings get global bluetooth_on 2>/dev/null || true
    """.trimIndent()
    val out = RootSuBridge.executeScript(batchScript, timeoutSeconds = 5L).output

    var cpuTempC: Int? = null
    var memTotalKb = 0L
    var memAvailKb = 0L
    var callRinging = false
    var callNumber = ""
    var wifiEnabled = false
    var wifiSsid = ""
    val wifiNetworks = LinkedHashMap<String, OverlayWifiNetwork>()
    var mobileData = false
    var btEnabled = false

    var section = ""
    out.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.startsWith("__") && line.endsWith("__")) {
            section = line
            return@forEach
        }
        if (line.isEmpty()) return@forEach
        when (section) {
            "__TEMP__" -> {
                val rawT = line.toIntOrNull()
                if (rawT != null) cpuTempC = if (rawT > 1000) rawT / 1000 else rawT
            }
            "__MEM__" -> {
                if (line.startsWith("MemTotal:")) memTotalKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                if (line.startsWith("MemAvailable:")) memAvailKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
            }
            "__CALL__" -> {
                if (line.contains("mCallState=1")) callRinging = true
                if (line.startsWith("mCallIncomingNumber=")) {
                    val num = line.substringAfter('=').trim()
                    if (num.isNotEmpty() && num != "null") callNumber = num
                }
            }
            "__WIFI_ST__" -> {
                if (line.contains("Wifi is enabled", ignoreCase = true)) wifiEnabled = true
                if (line.contains("Wifi is connected to")) {
                    wifiSsid = Regex("connected to \"([^\"]+)\"").find(line)?.groupValues?.get(1).orEmpty()
                }
            }
            "__WIFI_LIST__" -> {
                if (!line.startsWith("Network Id")) {
                    val m = Regex("^(\\d+)\\s+(.+?)\\s+(wpa2-psk|wpa3-sae\\^?|open|owe|wep|wpa-psk)\\s*$").find(line)
                    if (m != null) {
                        val id = m.groupValues[1].toIntOrNull() ?: -1
                        val ssid = m.groupValues[2].trim()
                        val sec = m.groupValues[3].replace("^", "").let {
                            when {
                                it.contains("wpa3") -> "wpa3"
                                it.contains("wpa") -> "wpa2"
                                else -> "open"
                            }
                        }
                        if (ssid.isNotEmpty() && ssid !in wifiNetworks) {
                            wifiNetworks[ssid] = OverlayWifiNetwork(ssid, id, sec, ssid == wifiSsid)
                        }
                    }
                }
            }
            "__DATA__" -> mobileData = line == "1"
            "__BT__" -> btEnabled = line == "1"
        }
    }

    val btDevices = runCatching {
        controls.bluetoothDevices().map { d ->
            OverlayBtDevice(address = d.address, name = d.name, connected = d.connected)
        }
    }.getOrDefault(emptyList())

    val battIntent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
    val battLevel = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val battScale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
    val battPct = if (battLevel >= 0) (battLevel * 100) / battScale else 0
    val battStatus = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = battStatus == BatteryManager.BATTERY_STATUS_CHARGING || battStatus == BatteryManager.BATTERY_STATUS_FULL

    val maxVol = (audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
    val curVol = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
    val muted = runCatching { audio?.isStreamMute(AudioManager.STREAM_MUSIC) == true }.getOrDefault(false)
    val curBright = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 150)
    }.getOrDefault(150)

    return HyperOverlaySnapshot(
        cpuTempC = cpuTempC,
        batteryPct = battPct,
        charging = charging,
        freeRamMb = (memAvailKb / 1024L).toInt(),
        totalRamMb = (memTotalKb / 1024L).toInt(),
        callRinging = callRinging,
        callNumber = callNumber,
        wifiEnabled = wifiEnabled,
        wifiSsid = wifiSsid,
        wifiNetworks = wifiNetworks.values.toList(),
        btEnabled = btEnabled,
        btDevices = btDevices,
        mobileDataEnabled = mobileData,
        profiles = profiles,
        activeProfileId = HyperGameModeController.currentPowerProfile,
        mediaVolFraction = (curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f),
        mediaMuted = muted,
        brightnessFraction = (curBright.toFloat() / 255f).coerceIn(0.05f, 1f),
        screenRecording = PlasmaSystemControls.isScreenRecording(),
    )
}
