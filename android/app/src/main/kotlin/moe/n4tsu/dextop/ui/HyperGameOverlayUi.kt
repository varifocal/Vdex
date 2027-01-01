@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.HyperGameModeController
import moe.n4tsu.dextop.HyperPowerProfiles
import moe.n4tsu.dextop.RootSuBridge
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.BookSlider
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
    val dieTempC: Int,
    val skinTempC: Int,
    val battTempC: Int,
    val thermalTier: HyperPowerProfiles.ThermalTier,
    val thermalLatched: Boolean,
    val overclockOn: Boolean,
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
 * AOSP Android 16/17 QPR2 Material 3 Expressive Quick Settings overlay shown ONLY on
 * `Power + VolUp x2`. Mirrors Plasma Desktop's `BookPanels` QS architecture:
 * - Morphing pill (28dp) -> squircle (16dp) tiles with `M3ExpressiveMotion` springs
 * - Native 52dp `BookSlider` pill tracks with embedded icons
 * - `AnimatedContent` sub-pages for Wi-Fi networks & Bluetooth devices
 * - Strictly on-demand data loading when opened (zero background polling when closed)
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
        var overclockOn by remember {
            mutableStateOf(HyperGameModeController.currentPowerProfile == HyperPowerProfiles.PROFILE_OVERCLOCK)
        }
        var hudOn by remember { mutableStateOf(persistentHudEnabled) }
        var page by remember { mutableStateOf("main") }
        var actionNote by remember { mutableStateOf<String?>(null) }

        suspend fun refreshSnapshot() {
            val loaded = withContext(Dispatchers.IO) { loadOverlaySnapshot(context, audio, controls) }
            snap = loaded
            mediaVol = loaded.mediaVolFraction
            mediaMuted = loaded.mediaMuted
            brightness = loaded.brightnessFraction
            activeProfile = loaded.activeProfileId
            overclockOn = loaded.overclockOn
        }

        LaunchedEffect(Unit) {
            refreshSnapshot()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = colors.surfaceContainer,
                shadowElevation = 20.dp,
                modifier = Modifier
                    .widthIn(min = 320.dp, max = 440.dp)
                    .heightIn(max = 680.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = { AospMotion.subPageTransition() },
                    label = "hyper-qs-page",
                ) { activePage ->
                    when (activePage) {
                        "wifi" -> WifiSubPage(
                            snap = snap,
                            onBack = { page = "main" },
                            onToggleWifi = { next ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("cmd", "wifi", "set-wifi-enabled", if (next) "enabled" else "disabled")
                                    }
                                    refreshSnapshot()
                                }
                            },
                            onConnect = { net ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("cmd", "wifi", "connect-network", net.ssid, net.security)
                                    }
                                    actionNote = "Connecting to ${net.ssid}"
                                    page = "main"
                                    refreshSnapshot()
                                }
                            },
                        )

                        "bluetooth" -> BluetoothSubPage(
                            snap = snap,
                            onBack = { page = "main" },
                            onToggleBt = { next ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("cmd", "bluetooth_manager", if (next) "enable" else "disable")
                                    }
                                    refreshSnapshot()
                                }
                            },
                            onToggleDevice = { dev ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        controls.connectBluetoothDevice(dev.address, !dev.connected)
                                    }
                                    actionNote = if (dev.connected) "Disconnecting ${dev.name}" else "Connecting ${dev.name}"
                                    page = "main"
                                    refreshSnapshot()
                                }
                            },
                        )

                        else -> MainQsPage(
                            gameLabel = gameLabel,
                            snap = snap,
                            mediaVol = mediaVol,
                            mediaMuted = mediaMuted,
                            brightness = brightness,
                            activeProfile = activeProfile,
                            overclockOn = overclockOn,
                            hudOn = hudOn,
                            actionNote = actionNote,
                            onDismiss = onDismiss,
                            onAttendCall = onAttendCall,
                            onExitAndCloseGame = onExitAndCloseGame,
                            onOpenWifiPage = { page = "wifi" },
                            onOpenBtPage = { page = "bluetooth" },
                            onToggleWifi = {
                                val next = !(snap?.wifiEnabled ?: false)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("cmd", "wifi", "set-wifi-enabled", if (next) "enabled" else "disabled")
                                    }
                                    actionNote = if (next) "Wi-Fi on" else "Wi-Fi off"
                                    refreshSnapshot()
                                }
                            },
                            onToggleBt = {
                                val next = !(snap?.btEnabled ?: false)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("cmd", "bluetooth_manager", if (next) "enable" else "disable")
                                    }
                                    actionNote = if (next) "Bluetooth on" else "Bluetooth off"
                                    refreshSnapshot()
                                }
                            },
                            onToggleMobileData = {
                                val next = !(snap?.mobileDataEnabled ?: false)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        RootSuBridge.execute("svc", "data", if (next) "enable" else "disable")
                                    }
                                    actionNote = if (next) "Mobile data on" else "Mobile data off"
                                    refreshSnapshot()
                                }
                            },
                            onToggleHud = {
                                val next = !hudOn
                                hudOn = next
                                onTogglePersistentHud(next)
                                actionNote = if (next) "HUD unlocked — drag corner pill" else "HUD hidden"
                            },
                            onVolumeChange = { frac ->
                                mediaMuted = false
                                mediaVol = frac
                                runCatching {
                                    val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                                    audio?.setStreamVolume(
                                        AudioManager.STREAM_MUSIC,
                                        (frac * max).roundToInt().coerceIn(0, max),
                                        0, // silent: zero SystemUI volume rocker popup
                                    )
                                }
                            },
                            onBrightnessChange = { frac ->
                                brightness = frac
                                val v = (frac * 255f).roundToInt().coerceIn(10, 255)
                                scope.launch(Dispatchers.IO) {
                                    RootSuBridge.execute("settings", "put", "system", "screen_brightness_mode", "0")
                                    RootSuBridge.execute("settings", "put", "system", "screen_brightness", v.toString())
                                }
                            },
                            onSelectProfile = { prof ->
                                activeProfile = prof.id
                                overclockOn = prof.id == HyperPowerProfiles.PROFILE_OVERCLOCK
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        HyperGameModeController.switchPowerProfileLive(context, prof.id)
                                    }
                                    actionNote = "${prof.title} active"
                                    refreshSnapshot()
                                }
                            },
                            onToggleOverclock = {
                                val wantOn = !overclockOn
                                scope.launch {
                                    val (nowOn, msg) = withContext(Dispatchers.IO) {
                                        HyperGameModeController.toggleOverclockLive(context, wantOn)
                                    }
                                    overclockOn = nowOn
                                    activeProfile = HyperGameModeController.currentPowerProfile
                                    actionNote = msg
                                    refreshSnapshot()
                                }
                            },
                            onFreeRam = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { HyperGameModeController.reclaimRamNow() }
                                    actionNote = "RAM caches reclaimed"
                                    refreshSnapshot()
                                }
                            },
                            onScreenshot = {
                                onDismiss()
                                scope.launch(Dispatchers.IO) {
                                    val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                                        .format(java.util.Date())
                                    val path = "/sdcard/Pictures/Vdex/Hyper_$ts.png"
                                    RootSuBridge.executeScript("sleep 0.25; mkdir -p /sdcard/Pictures/Vdex; screencap -p $path")
                                }
                            },
                            onToggleRecord = {
                                val wasRec = snap?.screenRecording == true
                                scope.launch {
                                    withContext(Dispatchers.IO) { controls.toggleScreenRecord() }
                                    actionNote = if (wasRec) "Recording saved" else "Recording started"
                                    refreshSnapshot()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MainQsPage(
    gameLabel: String,
    snap: HyperOverlaySnapshot?,
    mediaVol: Float,
    mediaMuted: Boolean,
    brightness: Float,
    activeProfile: String,
    overclockOn: Boolean,
    hudOn: Boolean,
    actionNote: String?,
    onDismiss: () -> Unit,
    onAttendCall: () -> Unit,
    onExitAndCloseGame: () -> Unit,
    onOpenWifiPage: () -> Unit,
    onOpenBtPage: () -> Unit,
    onToggleWifi: () -> Unit,
    onToggleBt: () -> Unit,
    onToggleMobileData: () -> Unit,
    onToggleHud: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onSelectProfile: (HyperPowerProfiles.DynamicProfile) -> Unit,
    onToggleOverclock: () -> Unit,
    onFreeRam: () -> Unit,
    onScreenshot: () -> Unit,
    onToggleRecord: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val activeProfileObj = snap?.profiles?.firstOrNull { it.id == activeProfile }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header strip with tonal telemetry pills (AOSP QS top row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = gameLabel.ifBlank { "Hyper Game Mode" },
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val telemetry = snap?.let { s ->
                    buildString {
                        if (s.dieTempC > 0) append("Die ${s.dieTempC}°C")
                        if (s.skinTempC > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("Skin ${s.skinTempC}°C")
                        }
                        if (isNotEmpty()) append(" · ")
                        append("${s.batteryPct}%")
                        if (s.charging) append("+")
                        if (s.freeRamMb > 0) append(" · ${s.freeRamMb} MB")
                    }
                } ?: "Reading SM-X216B telemetry..."
                Text(
                    text = telemetry,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHighest)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Sym("close", colors.onSurfaceVariant, 20.dp)
            }
        }

        // Incoming Call Urgent Pill
        if (snap?.callRinging == true) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1B5E20))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Sym("ring_volume", Color.White, 22.dp, filled = true)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Incoming Call", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    Text(
                        text = snap.callNumber.ifBlank { "Tap to restore Android & answer" },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
                Button(
                    onClick = onAttendCall,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF66BB6A), contentColor = Color.Black),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text("Attend")
                }
            }
        }

        if (actionNote != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.secondaryContainer)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Sym("info", colors.onSecondaryContainer, 16.dp, filled = true)
                Text(actionNote, style = MaterialTheme.typography.labelMedium, color = colors.onSecondaryContainer)
            }
        }

        // Native 52dp AOSP 17 QPR2 Pill Sliders (exact same BookSlider used in Plasma QS)
        BookSlider(
            value = if (mediaMuted) 0f else mediaVol,
            symbol = if (mediaMuted || mediaVol <= 0.01f) "volume_off" else "volume_up",
            onChange = onVolumeChange,
            modifier = Modifier.fillMaxWidth(),
        )
        BookSlider(
            value = brightness,
            symbol = "brightness_high",
            onChange = onBrightnessChange,
            modifier = Modifier.fillMaxWidth(),
        )

        // AOSP Morphing QS Tiles (28dp pill -> 16dp squircle on active)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AospExpressiveTile(
                modifier = Modifier.weight(1f),
                title = "Wi-Fi",
                subtitle = when {
                    snap == null -> "..."
                    !snap.wifiEnabled -> "Off"
                    snap.wifiSsid.isNotBlank() -> snap.wifiSsid
                    else -> "Not connected"
                },
                symbol = if (snap?.wifiEnabled == true) "wifi" else "wifi_off",
                active = snap?.wifiEnabled == true,
                dualTarget = true,
                onIconClick = onToggleWifi,
                onBodyClick = onOpenWifiPage,
            )
            AospExpressiveTile(
                modifier = Modifier.weight(1f),
                title = "Bluetooth",
                subtitle = when {
                    snap == null -> "..."
                    !snap.btEnabled -> "Off"
                    else -> snap.btDevices.firstOrNull { it.connected }?.name ?: "On"
                },
                symbol = if (snap?.btEnabled == true) "bluetooth" else "bluetooth_disabled",
                active = snap?.btEnabled == true,
                dualTarget = true,
                onIconClick = onToggleBt,
                onBodyClick = onOpenBtPage,
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AospExpressiveTile(
                modifier = Modifier.weight(1f),
                title = "Mobile data",
                subtitle = if (snap?.mobileDataEnabled == true) "On" else "Off",
                symbol = "signal_cellular_alt",
                active = snap?.mobileDataEnabled == true,
                dualTarget = false,
                onIconClick = onToggleMobileData,
                onBodyClick = onToggleMobileData,
            )
            AospExpressiveTile(
                modifier = Modifier.weight(1f),
                title = "Perf HUD",
                subtitle = if (hudOn) "Drag pill to move" else "Off",
                symbol = "memory",
                active = hudOn,
                dualTarget = false,
                onIconClick = onToggleHud,
                onBodyClick = onToggleHud,
            )
        }

        // Dedicated SM-X216B Thermal-Guarded Overclock Button
        val tier = snap?.thermalTier ?: HyperPowerProfiles.ThermalTier.NOMINAL
        val thermalSteppedDown = tier != HyperPowerProfiles.ThermalTier.NOMINAL
        val ocCorner by animateDpAsState(
            targetValue = if (overclockOn) 18.dp else 28.dp,
            animationSpec = spring(
                dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING,
                stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS,
            ),
            label = "oc-corner",
        )
        val ocBg by animateColorAsState(
            targetValue = when {
                thermalSteppedDown -> colors.errorContainer
                overclockOn -> colors.tertiaryContainer
                else -> colors.surfaceContainerHigh
            },
            animationSpec = spring(dampingRatio = 1f, stiffness = 1400f),
            label = "oc-bg",
        )
        val ocFg = when {
            thermalSteppedDown -> colors.onErrorContainer
            overclockOn -> colors.onTertiaryContainer
            else -> colors.onSurface
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ocCorner))
                .background(ocBg)
                .clickable(onClick = onToggleOverclock)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            thermalSteppedDown -> colors.error
                            overclockOn -> colors.tertiary
                            else -> colors.surfaceContainerHighest
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Sym(
                    name = if (thermalSteppedDown) "shield" else "bolt",
                    tint = when {
                        thermalSteppedDown -> colors.onError
                        overclockOn -> colors.onTertiary
                        else -> colors.onSurface
                    },
                    size = 20.dp,
                    filled = overclockOn || thermalSteppedDown,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = when {
                        thermalSteppedDown -> "Overclock · ${tier.label}"
                        overclockOn -> "SM-X216B Overclock · Active"
                        else -> "SM-X216B Overclock · Off"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = ocFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val tempSummary = snap?.let { s ->
                    val battStr = if (s.battTempC > 0) " · Batt ${s.battTempC}°C" else ""
                    if (thermalSteppedDown) {
                        "Clocks lowered safely · Die ${s.dieTempC}°C / Frame ${s.skinTempC}°C$battStr"
                    } else if (overclockOn) {
                        "2.21GHz + 840MHz + DDR 2.09G · Guard ${HyperPowerProfiles.DIE_WARN_C}-${HyperPowerProfiles.DIE_LIMIT_C}°C"
                    } else {
                        "Tap to unlock peak SM6375 clocks · auto step-down at ${HyperPowerProfiles.DIE_WARN_C}-${HyperPowerProfiles.DIE_LIMIT_C}°C"
                    }
                } ?: "Closed-loop thermal protection (80-85°C die / 45°C batt)"
                Text(
                    text = tempSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = ocFg.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = overclockOn, onCheckedChange = { onToggleOverclock() })
        }

        // Dynamic Hardware Power Profile Row (AOSP Expressive morphing squircle pills)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(colors.surfaceContainerHigh)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Power profile", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                Text(
                    text = activeProfileObj?.specBadge ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                snap?.profiles.orEmpty().forEach { prof ->
                    val selected = activeProfile == prof.id
                    val corner by animateDpAsState(
                        if (selected) 16.dp else 24.dp,
                        spring(
                            dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING,
                            stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS,
                        ),
                        label = "prof-corner",
                    )
                    val bg by animateColorAsState(
                        if (selected) colors.primary else colors.surfaceContainerHighest,
                        spring(dampingRatio = 1f, stiffness = 1600f),
                        label = "prof-bg",
                    )
                    val fg = if (selected) colors.onPrimary else colors.onSurface
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(corner))
                            .background(bg)
                            .clickable { onSelectProfile(prof) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Sym(prof.symbol, fg, 18.dp, filled = selected)
                        Text(prof.shortTitle, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
                    }
                }
            }
        }

        // Quick Action Row (Free RAM, Screenshot, Screen Record)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallActionPill(
                modifier = Modifier.weight(1f),
                label = "Free RAM",
                symbol = "memory",
                active = false,
                onClick = onFreeRam,
            )
            SmallActionPill(
                modifier = Modifier.weight(1f),
                label = "Shot",
                symbol = "photo_camera",
                active = false,
                onClick = onScreenshot,
            )
            val rec = snap?.screenRecording == true
            SmallActionPill(
                modifier = Modifier.weight(1f),
                label = if (rec) "Stop" else "Record",
                symbol = if (rec) "videocam_off" else "videocam",
                active = rec,
                onClick = onToggleRecord,
            )
        }

        // AOSP QS Footer Actions
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onAttendCall,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                Text("Return / Call", maxLines = 1)
            }
            Button(
                onClick = onExitAndCloseGame,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                Text("Close & Exit", maxLines = 1)
            }
        }
    }
}

@Composable
private fun AospExpressiveTile(
    title: String,
    subtitle: String,
    symbol: String,
    active: Boolean,
    dualTarget: Boolean,
    onIconClick: () -> Unit,
    onBodyClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val tileCorner by animateDpAsState(
        if (active && !dualTarget) 16.dp else 28.dp,
        spring(
            dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS,
        ),
        label = "qs-tile-corner",
    )
    val badgeCorner by animateDpAsState(
        if (active) 16.dp else 28.dp,
        spring(
            dampingRatio = M3ExpressiveMotion.FAST_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.FAST_SPATIAL_STIFFNESS,
        ),
        label = "qs-badge-corner",
    )
    val tileBg by animateColorAsState(
        if (!dualTarget && active) colors.primary else colors.surfaceContainerHigh,
        spring(dampingRatio = 1f, stiffness = 1600f),
        label = "qs-tile-bg",
    )
    val badgeBg by animateColorAsState(
        when {
            !dualTarget -> Color.Transparent
            active -> colors.primary
            else -> colors.surfaceContainerHighest
        },
        spring(dampingRatio = 1f, stiffness = 1600f),
        label = "qs-badge-bg",
    )
    val iconFg = when {
        active -> colors.onPrimary
        else -> colors.onSurfaceVariant
    }
    val titleFg = if (!dualTarget && active) colors.onPrimary else colors.onSurface
    val subFg = if (!dualTarget && active) colors.onPrimary.copy(alpha = 0.8f) else colors.onSurfaceVariant

    Row(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(tileCorner))
            .background(tileBg)
            .clickable(onClick = onBodyClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(badgeCorner))
                .background(badgeBg)
                .clickable(onClick = onIconClick),
            contentAlignment = Alignment.Center,
        ) {
            Sym(symbol, iconFg, 20.dp, filled = active)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = titleFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (dualTarget) {
            Sym("chevron_right", subFg, 16.dp)
        }
    }
}

@Composable
private fun SmallActionPill(
    label: String,
    symbol: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        if (active) colors.error else colors.surfaceContainerHigh,
        label = "small-pill-bg",
    )
    val fg = if (active) colors.onError else colors.onSurface
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(21.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Sym(symbol, fg, 16.dp, filled = active)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

@Composable
private fun WifiSubPage(
    snap: HyperOverlaySnapshot?,
    onBack: () -> Unit,
    onToggleWifi: (Boolean) -> Unit,
    onConnect: (OverlayWifiNetwork) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Sym("arrow_back", colors.onSurface, 20.dp)
            }
            Text("Wi-Fi", style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
            Switch(checked = snap?.wifiEnabled == true, onCheckedChange = onToggleWifi)
        }
        val nets = snap?.wifiNetworks.orEmpty()
        if (nets.isEmpty()) {
            Text("No saved networks found", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                nets.take(8).forEach { net ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (net.connected) colors.primaryContainer else colors.surfaceContainerHigh)
                            .clickable { onConnect(net) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val fg = if (net.connected) colors.onPrimaryContainer else colors.onSurface
                        Sym("wifi", fg, 20.dp, filled = net.connected)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(net.ssid, style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (net.connected) "Connected" else "Tap to switch",
                                style = MaterialTheme.typography.bodySmall,
                                color = fg.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BluetoothSubPage(
    snap: HyperOverlaySnapshot?,
    onBack: () -> Unit,
    onToggleBt: (Boolean) -> Unit,
    onToggleDevice: (OverlayBtDevice) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Sym("arrow_back", colors.onSurface, 20.dp)
            }
            Text("Bluetooth", style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
            Switch(checked = snap?.btEnabled == true, onCheckedChange = onToggleBt)
        }
        val devs = snap?.btDevices.orEmpty()
        if (devs.isEmpty()) {
            Text("No paired devices found", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                devs.take(8).forEach { dev ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (dev.connected) colors.primaryContainer else colors.surfaceContainerHigh)
                            .clickable { onToggleDevice(dev) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val fg = if (dev.connected) colors.onPrimaryContainer else colors.onSurface
                        Sym("bluetooth", fg, 20.dp, filled = dev.connected)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.name, style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (dev.connected) "Connected · tap to disconnect" else "Tap to connect",
                                style = MaterialTheme.typography.bodySmall,
                                color = fg.copy(alpha = 0.78f),
                            )
                        }
                    }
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

    val thermalNow = HyperPowerProfiles.readSmX216bThermals()
    val thermalState = HyperGameModeController.thermalStatus

    val batchScript = """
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
        dieTempC = thermalNow.dieC.takeIf { it > 0 } ?: thermalState.dieC,
        skinTempC = thermalNow.skinC.takeIf { it > 0 } ?: thermalState.skinC,
        battTempC = thermalNow.battC.takeIf { it > 0 } ?: thermalState.battC,
        thermalTier = thermalState.tier,
        thermalLatched = thermalState.thermalLatched,
        overclockOn = HyperGameModeController.currentPowerProfile == HyperPowerProfiles.PROFILE_OVERCLOCK,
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
