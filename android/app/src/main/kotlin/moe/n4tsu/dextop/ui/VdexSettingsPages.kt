@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import java.util.concurrent.Executor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import moe.n4tsu.dextop.DextopShortcuts
import moe.n4tsu.dextop.MirrorService
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.BookStore
import moe.n4tsu.dextop.plasma.IconPackInfo
import moe.n4tsu.dextop.plasma.IconPackManager
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.PlasmaSettings
import moe.n4tsu.dextop.plasma.Sym
import moe.n4tsu.dextop.RootSuBridge
import moe.n4tsu.dextop.plasma.WindowManagerSelection

internal data class PermissionSnapshot(
    val shizukuInstalled: Boolean,
    val shizukuBinder: Boolean,
    val shizukuGranted: Boolean,
    val secureSettings: Boolean,
    val overlay: Boolean,
    val notifications: Boolean,
    val accessibility: Boolean,
    val suActive: Boolean = false,
) {
    val allCoreReady: Boolean
        get() = (shizukuGranted || suActive) && secureSettings && overlay
}

internal data class PermissionActions(
    val onOpenShizukuDownload: () -> Unit,
    val onOpenShizukuApp: () -> Unit,
    val onRequestShizuku: () -> Unit,
    val onGrantSecureSettings: () -> Unit,
    val onOpenOverlaySettings: () -> Unit,
    val onGrantNotifications: () -> Unit,
    val onOpenAccessibility: () -> Unit,
)

@Composable
internal fun SetupPermissionsFlow(
    perms: PermissionSnapshot,
    actions: PermissionActions,
    statusMessage: String?,
    onPollTick: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var step by remember { mutableIntStateOf(0) }
    val totalSteps = 2

    LaunchedEffect(Unit) {
        while (true) {
            delay(1200L)
            onPollTick()
        }
    }

    val progress by animateFloatAsState(
        targetValue = (step + 1) / totalSteps.toFloat(),
        animationSpec = spring(
            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
        ),
        label = "setup-progress",
    )

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Step ${step + 1} of $totalSteps",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                    )
                    TextButton(onClick = onFinish) { Text("Skip for now") }
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHighest,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = { AospMotion.subPageTransition() },
                    label = "setup-step-content",
                ) { activeStep ->
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (activeStep == 0) {
                            if (perms.suActive) {
                                SetupStepHeader(
                                    symbol = "bolt",
                                    title = "Root (su) ready",
                                    subtitle = "Running on built-in root privileges — Shizuku is not required.",
                                )
                                SettingsGroup("Root privileges") {
                                    checklistRow(
                                        title = "Superuser (uid 0)",
                                        summary = "Root granted and built-in binder ready",
                                        symbol = "bolt",
                                        done = true,
                                        actionLabel = "Verified",
                                        onClick = actions.onRequestShizuku,
                                    )
                                    checklistRow(
                                        title = "Unlock secure settings",
                                        summary = if (perms.secureSettings) "All good" else "Grant via Root in one tap",
                                        symbol = "shield",
                                        done = perms.secureSettings,
                                        actionLabel = "Unlock",
                                        onClick = actions.onGrantSecureSettings,
                                    )
                                }
                            } else {
                                SetupStepHeader(
                                    symbol = "bolt",
                                    title = "Hook up Shizuku",
                                    subtitle = "Start Shizuku with Wireless debugging, then give Vdex the nod.",
                                )
                                SettingsGroup("First up") {
                                    checklistRow(
                                        title = "Get Shizuku",
                                        summary = if (perms.shizukuInstalled) "Installed and ready" else "Grab it so Vdex can run without root",
                                        symbol = "open_in_new",
                                        done = perms.shizukuInstalled,
                                        actionLabel = "Get",
                                        onClick = actions.onOpenShizukuDownload,
                                    )
                                    checklistRow(
                                        title = "Wake up Shizuku",
                                        summary = if (perms.shizukuBinder) "Awake and listening" else "Open Shizuku, pair it, and hit Start",
                                        symbol = "play_arrow",
                                        done = perms.shizukuBinder,
                                        actionLabel = "Open",
                                        onClick = actions.onOpenShizukuApp,
                                    )
                                    checklistRow(
                                        title = "Let Vdex talk to it",
                                        summary = if (perms.shizukuGranted) "We're in" else "Allow Vdex in Shizuku",
                                        symbol = "vpn_key",
                                        done = perms.shizukuGranted,
                                        actionLabel = "Allow",
                                        onClick = actions.onRequestShizuku,
                                    )
                                    checklistRow(
                                        title = "Unlock secure settings",
                                        summary = if (perms.secureSettings) "All good" else "Lets Shizuku flip the switch for you",
                                        symbol = "shield",
                                        done = perms.secureSettings,
                                        actionLabel = "Unlock",
                                        onClick = actions.onGrantSecureSettings,
                                    )
                                }
                            }
                        } else {
                            SetupStepHeader(
                                symbol = "shield",
                                title = "A few Android switches",
                                subtitle = "Just enough access to draw the dock, show notifications, and catch shortcuts.",
                            )
                            SettingsGroup("Android permissions") {
                                checklistRow(
                                    title = "Draw over other apps",
                                    summary = if (perms.overlay) "All good" else "Needed for the taskbar, app menu, and shade",
                                    symbol = "desktop_windows",
                                    done = perms.overlay,
                                    actionLabel = "Allow",
                                    onClick = actions.onOpenOverlaySettings,
                                )
                                checklistRow(
                                    title = "Read notifications",
                                    summary = if (perms.notifications) "Connected" else "Puts alerts and music controls in the shade",
                                    symbol = "notifications",
                                    done = perms.notifications,
                                    actionLabel = "Turn on",
                                    onClick = actions.onGrantNotifications,
                                )
                                checklistRow(
                                    title = "Accessibility service",
                                    summary = if (perms.accessibility) "Turned on" else "Catches desktop gestures and keyboard combos",
                                    symbol = "accessibility_new",
                                    done = perms.accessibility,
                                    actionLabel = "Turn on",
                                    onClick = actions.onOpenAccessibility,
                                )
                            }
                        }
                        if (statusMessage != null) {
                            StatusBanner(statusMessage)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    OutlinedButton(onClick = { step-- }, shape = RoundedCornerShape(20.dp)) {
                        Text("Back")
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                when {
                    step == 0 && ((!perms.suActive && !perms.shizukuGranted) || !perms.secureSettings) -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { step = 1 }) { Text("Next") }
                            Button(
                                onClick = {
                                    when {
                                        !perms.suActive && !perms.shizukuInstalled -> actions.onOpenShizukuDownload()
                                        !perms.suActive && !perms.shizukuBinder -> actions.onOpenShizukuApp()
                                        !perms.suActive && !perms.shizukuGranted -> actions.onRequestShizuku()
                                        else -> actions.onGrantSecureSettings()
                                    }
                                },
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Text(
                                    when {
                                        !perms.suActive && !perms.shizukuInstalled -> "Get Shizuku"
                                        !perms.suActive && !perms.shizukuBinder -> "Open Shizuku"
                                        !perms.suActive && !perms.shizukuGranted -> "Allow Shizuku"
                                        else -> "Unlock settings"
                                    }
                                )
                            }
                        }
                    }
                    step == 0 -> Button(onClick = { step = 1 }, shape = RoundedCornerShape(20.dp)) {
                        Text("Next")
                    }
                    else -> Button(onClick = onFinish, shape = RoundedCornerShape(20.dp)) {
                        Text("Let's go")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VdexHomePage(
    activity: Activity,
    fPrefs: SharedPreferences,
    sessionState: DesktopSessionState,
    wmMode: String,
    resolution: Triple<Int, Int, Int>,
    liveFps: Int,
    systemPromptDetail: String,
    onFixPermissions: () -> Unit,
    onStart: () -> Unit,
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onSelectWindowManager: (String) -> Unit,
    suModeEnabled: Boolean = false,
    rootGranted: Boolean = false,
    onToggleSuMode: (Boolean) -> Unit = {},
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (w, h, dpi) = resolution
    var externalMode by remember {
        mutableStateOf(fPrefs.getString("flutter.external_display_mode", "off") ?: "off")
    }
    var suZeroVd by remember(suModeEnabled) {
        mutableStateOf(RootSuBridge.isZeroVirtualDisplayEnabled(activity))
    }
    var suDexBridge by remember(suModeEnabled) {
        mutableStateOf(RootSuBridge.isNativeDexBridgeEnabled(activity))
    }
    var suPerfTuning by remember(suModeEnabled) {
        mutableStateOf(RootSuBridge.isPerfTuningEnabled(activity))
    }
    var suSystemUiTakeover by remember(suModeEnabled) {
        mutableStateOf(RootSuBridge.isSystemUiTakeoverEnabled(activity))
    }

    val zeroVdActive = suModeEnabled && rootGranted && suZeroVd
    val modeLabel = when {
        zeroVdActive && wmMode == WindowManagerSelection.SYSTEM -> "SU Native DeX (Display 0)"
        zeroVdActive && wmMode == WindowManagerSelection.DEXTOP_NATIVE -> "SU Native Freeform (Display 0)"
        zeroVdActive -> "SU Plasma Takeover (Display 0)"
        wmMode == WindowManagerSelection.DEXTOP_NATIVE -> "Vbook Native"
        wmMode == WindowManagerSelection.SYSTEM -> "System DeX"
        else -> "Vbook"
    }
    val title = when (sessionState) {
        DesktopSessionState.MissingPermissions -> "Needs permissions first"
        DesktopSessionState.Starting -> "Waking up Vdex..."
        DesktopSessionState.Stopping -> "Packing up Vdex..."
        DesktopSessionState.PausedForAndroid -> "Paused for Android"
        DesktopSessionState.Running -> "Vdex is running"
        DesktopSessionState.Stopped -> "Vdex Desktop"
    }
    val fpsSuffix = if (sessionState == DesktopSessionState.Running && liveFps > 0) " · $liveFps fps" else ""
    val summary = when (sessionState) {
        DesktopSessionState.MissingPermissions ->
            if (suModeEnabled) "Root or overlay access is still missing"
            else "Shizuku or overlay access is still missing"
        DesktopSessionState.PausedForAndroid -> if (systemPromptDetail.isNotBlank()) {
            "$systemPromptDetail · Tap Jump in when done"
        } else {
            "Android popped a dialog up front"
        }
        DesktopSessionState.Running -> "$modeLabel · ${w}x${h} @ ${dpi} dpi$fpsSuffix"
        else -> "Standing by · $modeLabel · ${w}x${h} @ ${dpi} dpi"
    }

    val isLive = sessionState == DesktopSessionState.Running || sessionState == DesktopSessionState.PausedForAndroid
    val isStarting = sessionState == DesktopSessionState.Starting
    val isBusy = isStarting || sessionState == DesktopSessionState.Stopping

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HeroSessionCard(state = sessionState, title = title, summary = summary) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sessionState == DesktopSessionState.MissingPermissions) {
                    FilledTonalButton(onClick = onFixPermissions, shape = RoundedCornerShape(20.dp)) {
                        Sym("shield", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Fix perms")
                    }
                }
                if (isLive) {
                    FilledTonalButton(onClick = onResume, shape = RoundedCornerShape(20.dp)) {
                        Sym("open_in_new", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Jump in")
                    }
                    FilledTonalButton(onClick = onRestart, shape = RoundedCornerShape(20.dp)) {
                        Sym("refresh", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Restart")
                    }
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Sym("power_settings_new", colors.onError, 18.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = onStart,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        if (isStarting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.onPrimary,
                            )
                        } else {
                            Sym("play_arrow", colors.onPrimary, 18.dp, filled = true)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (isStarting) "Starting..." else "Start desktop")
                    }
                }
            }
        }

        SettingsGroup("How windows run") {
            segmentedRow(
                title = "Shell mode",
                options = listOf(
                    WindowManagerSelection.DEXTOP_BOOK to "Vbook",
                    WindowManagerSelection.DEXTOP_NATIVE to "Native (Exp.)",
                    WindowManagerSelection.SYSTEM to "System DeX",
                ),
                selected = wmMode,
                onSelect = onSelectWindowManager,
                caption = when {
                    zeroVdActive && wmMode == WindowManagerSelection.SYSTEM ->
                        "Display 0 SU mode: drives native Samsung DeX and Display 0 freeform directly."
                    zeroVdActive && wmMode == WindowManagerSelection.DEXTOP_NATIVE ->
                        "Zero-VirtualDisplay SU mode: runs native Display 0 freeform with Vdex dock and SystemUI chrome hidden."
                    zeroVdActive ->
                        "Display 0 Plasma takeover: runs Vdex's full Plasma compositor and titlebars straight on Display 0 with SystemUI chrome hidden."
                    wmMode == WindowManagerSelection.DEXTOP_NATIVE ->
                        "Uses Android's own freeform windows with the Vdex dock on top. Expect quirks."
                    wmMode == WindowManagerSelection.SYSTEM ->
                        "Lets standard Android Desktop handle windows (no Samsung DeX required)."
                    else ->
                        "The sweet spot: each app runs in a full-rate Android VirtualDisplay with Vdex Plasma chrome and IME/touch fixes."
                },
            )
        }

        SettingsGroup("Superuser (SU) optimization") {
            switchRow(
                title = "Root (SU) mode",
                summary = when {
                    suModeEnabled && rootGranted -> "Active (uid 0) · direct root commands and Display 0 control"
                    suModeEnabled -> "Waiting for root (su) verification"
                    else -> "Use KernelSU/Magisk root for zero-VirtualDisplay DeX, Plasma, and scheduler tuning"
                },
                symbol = "shield",
                checked = suModeEnabled,
                onCheckedChange = onToggleSuMode,
            )
            if (suModeEnabled) {
                switchRow(
                    title = "Zero Virtual Display (Display 0)",
                    summary = "Skip VirtualDisplay and SurfaceView mirroring; run Native DeX or Plasma straight on Display 0",
                    symbol = "desktop_windows",
                    checked = suZeroVd,
                    onCheckedChange = { checked ->
                        suZeroVd = checked
                        RootSuBridge.setZeroVirtualDisplayEnabled(activity, checked)
                        onStatusMessage(if (checked) "Zero-VirtualDisplay Display 0 enabled." else "Standard VirtualDisplay mode restored.")
                    },
                )
                switchRow(
                    title = "Temporary SystemUI takeover",
                    summary = "Hide status bar, nav hints, One UI taskbar, and Edge Panel while Plasma owns Display 0 (safe, no SystemUI kill)",
                    symbol = "visibility_off",
                    checked = suSystemUiTakeover,
                    onCheckedChange = { checked ->
                        suSystemUiTakeover = checked
                        RootSuBridge.setSystemUiTakeoverEnabled(activity, checked)
                    },
                )
                switchRow(
                    title = "Native Samsung DeX & taskbar bridge",
                    summary = "Apply Display 0 freeform windowing and native Samsung DeX flags via root",
                    symbol = "tune",
                    checked = suDexBridge,
                    onCheckedChange = { checked ->
                        suDexBridge = checked
                        RootSuBridge.setNativeDexBridgeEnabled(activity, checked)
                    },
                )
                switchRow(
                    title = "Root scheduler & compositor tuning",
                    summary = "Pin Vdex to top-app cpuset, disable Phantom Process Killer, and lock max panel refresh rate",
                    symbol = "speed",
                    checked = suPerfTuning,
                    onCheckedChange = { checked ->
                        suPerfTuning = checked
                        RootSuBridge.setPerfTuningEnabled(activity, checked)
                    },
                )
            }
        }

        SettingsGroup("Monitors & shortcuts") {
            segmentedRow(
                title = "External monitor",
                options = listOf("off" to "Off", "mirror" to "Mirror", "extend" to "Extend", "external" to "External"),
                selected = externalMode,
                onSelect = { key ->
                    externalMode = key
                    fPrefs.editString("flutter.external_display_mode", key)
                    if (MirrorService.isActive()) {
                        MirrorService.setExternalDisplay(key) { applied ->
                            onStatusMessage("External monitor set to $applied.")
                        }
                    }
                },
            )
            actionRow(
                title = "Pin a home screen toggle",
                summary = "Drop a one-tap Vdex shortcut onto your launcher",
                symbol = "keep",
                onClick = {
                    DextopShortcuts.requestPin(activity) { pinned, err ->
                        onStatusMessage(
                            when {
                                err != null -> err
                                pinned == true -> "Shortcut dropped onto your home screen."
                                else -> "Sent the shortcut request to your launcher."
                            }
                        )
                    }
                },
            )
            actionRow(
                title = "Unstick phone navigation",
                summary = "Bring back your normal Android nav bar and gestures if they ever get stuck",
                symbol = "refresh",
                onClick = {
                    MirrorService.restorePhoneNavigation(activity)
                    onStatusMessage("Phone navigation is back to normal.")
                },
            )
        }
    }
}

@Composable
internal fun DisplaySettingsPage(
    cPrefs: SharedPreferences,
    fPrefs: SharedPreferences,
    presets: List<Triple<String, Pair<Int, Int>, Int>>,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var presetIdx by remember { mutableIntStateOf(cPrefs.getIntClamped("res_preset", 0, 0..presets.lastIndex)) }
    var customDpi by remember { mutableIntStateOf(cPrefs.getIntClamped("custom_dpi", presets[presetIdx].third, 140..480)) }
    var orientationMode by remember { mutableStateOf(fPrefs.getString("flutter.home_orientation_mode", "landscape") ?: "landscape") }
    var secureDisplay by remember { mutableStateOf(fPrefs.getBoolean("flutter.secure_display", false)) }
    var keepAwake by remember { mutableStateOf(fPrefs.getBoolean("flutter.keep_awake_during_session", true)) }
    var perfHud by remember { mutableStateOf(fPrefs.getBoolean("flutter.performance_hud", false)) }
    var magPercent by remember {
        mutableIntStateOf(fPrefs.getLong("flutter.desktop_workspace_magnification_percent", 100L).toInt().coerceIn(75, 150))
    }
    var magnifyWindows by remember { mutableStateOf(fPrefs.getBoolean("flutter.desktop_magnify_windows_with_display", true)) }

    SettingsGroup("Screen size & sharpness", modifier = modifier) {
        row { shape ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.surfaceContainerHigh)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Sym("desktop_windows", colors.primary, 20.dp, filled = true)
                    Text("Resolution", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                }
                presets.forEachIndexed { idx, (label, _, dpi) ->
                    val picked = idx == presetIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (picked) colors.primaryContainer else colors.surfaceContainerHighest.copy(alpha = 0.6f))
                            .clickable {
                                presetIdx = idx
                                customDpi = dpi
                                cPrefs.edit().putInt("res_preset", idx).putInt("custom_dpi", dpi).apply()
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Sym(
                            name = if (picked) "check_circle" else "desktop_windows",
                            tint = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            size = 18.dp,
                            filled = picked,
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (picked) colors.onPrimaryContainer else colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "$dpi dpi",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        sliderRow(
            title = "Density",
            valueLabel = "$customDpi dpi",
            value = customDpi.toFloat(),
            valueRange = 140f..480f,
            onValueChange = { customDpi = it.roundToInt() },
            onValueChangeFinished = { cPrefs.editInt("custom_dpi", customDpi) },
            symbol = "tune",
        )
        segmentedRow(
            title = "Rotation",
            options = listOf("auto" to "Auto", "landscape" to "Landscape", "portrait" to "Portrait"),
            selected = orientationMode,
            onSelect = {
                orientationMode = it
                fPrefs.editString("flutter.home_orientation_mode", it)
            },
            symbol = "screen_rotation",
        )
        sliderRow(
            title = "Workspace zoom",
            valueLabel = "$magPercent%",
            value = magPercent.toFloat(),
            valueRange = 75f..150f,
            onValueChange = { magPercent = (it / 5f).roundToInt() * 5 },
            onValueChangeFinished = {
                fPrefs.editLong("flutter.desktop_workspace_magnification_percent", magPercent.toLong())
                MirrorService.displayScaleChanged()
            },
            symbol = "search",
        )
        switchRow(
            title = "Zoom windows too",
            summary = "Scale open app windows along with the desktop zoom",
            symbol = "search",
            checked = magnifyWindows,
            onCheckedChange = {
                magnifyWindows = it
                fPrefs.editBool("flutter.desktop_magnify_windows_with_display", it)
                MirrorService.displayScaleChanged()
            },
        )
        switchRow(
            title = "Protected display",
            summary = "Mark virtual displays secure so DRM streams actually play",
            symbol = "shield",
            checked = secureDisplay,
            onCheckedChange = {
                secureDisplay = it
                fPrefs.editBool("flutter.secure_display", it)
            },
        )
        switchRow(
            title = "Keep screen awake",
            summary = "Don't doze off while Vdex is open",
            symbol = "visibility",
            checked = keepAwake,
            onCheckedChange = {
                keepAwake = it
                fPrefs.editBool("flutter.keep_awake_during_session", it)
                MirrorService.setKeepAwake(it)
            },
        )
        switchRow(
            title = "FPS counter",
            summary = "Show a tiny live frame rate readout on screen",
            symbol = "tune",
            checked = perfHud,
            onCheckedChange = {
                perfHud = it
                fPrefs.editBool("flutter.performance_hud", it)
                MirrorService.setPerformanceHud(it)
            },
        )
    }
}

@Composable
internal fun AppearanceSettingsPage(
    context: Context,
    bgExecutor: Executor,
    revision: Int,
    modifier: Modifier = Modifier,
) {
    var scale by remember(revision) { mutableIntStateOf(BookStore.displayScale(context)) }
    var dimPercent by remember(revision) { mutableIntStateOf(BookStore.intVal(context, BookStore.WALLPAPER_DIM, 0)) }
    var cornerDp by remember(revision) { mutableIntStateOf(BookStore.intVal(context, BookStore.WINDOW_CORNER_DP, 16)) }
    var inactiveOpacity by remember(revision) { mutableIntStateOf(BookStore.intVal(context, BookStore.INACTIVE_WINDOW_OPACITY, 100)) }
    var activePack by remember(revision) { mutableStateOf(BookStore.string(context, BookStore.ICON_PACK, "")) }
    var installedPacks by remember { mutableStateOf<List<IconPackInfo>>(emptyList()) }

    LaunchedEffect(Unit) {
        bgExecutor.execute {
            val packs = runCatching { IconPackManager.installedPacks(context) }.getOrDefault(emptyList())
            installedPacks = packs
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsGroup("Desktop & windows") {
            segmentedRow(
                title = "UI size",
                options = listOf(0 to "Auto", 85 to "Small", 100 to "Normal", 115 to "Big", 130 to "Huge"),
                selected = scale,
                onSelect = { pct ->
                    scale = pct
                    BookStore.setDisplayScale(context, pct)
                    MirrorService.displayScaleChanged()
                },
            )
            segmentedRow(
                title = "Wallpaper dim",
                options = listOf(0 to "None", 20 to "20%", 40 to "40%", 60 to "60%"),
                selected = dimPercent,
                onSelect = { pct ->
                    dimPercent = pct
                    BookStore.setInt(context, BookStore.WALLPAPER_DIM, pct)
                    MirrorService.reloadPlasmaSettings()
                },
            )
            segmentedRow(
                title = "Window corners",
                options = listOf(0 to "Sharp", 8 to "Snug", 16 to "Round", 24 to "Pill"),
                selected = cornerDp,
                onSelect = { dpVal ->
                    cornerDp = dpVal
                    BookStore.setInt(context, BookStore.WINDOW_CORNER_DP, dpVal)
                    MirrorService.reloadPlasmaSettings()
                },
            )
            segmentedRow(
                title = "Background window fade",
                options = listOf(100 to "Solid", 90 to "90%", 80 to "80%", 70 to "70%"),
                selected = inactiveOpacity,
                onSelect = { pct ->
                    inactiveOpacity = pct
                    BookStore.setInt(context, BookStore.INACTIVE_WINDOW_OPACITY, pct)
                    MirrorService.reloadPlasmaSettings()
                },
            )
        }

        SettingsGroup("Icon pack") {
            val defaultPicked = activePack.isBlank()
            actionRow(
                title = "System default",
                summary = if (defaultPicked) "Active" else "Use each app's regular icon",
                symbol = if (defaultPicked) "check_circle" else "apps",
                onClick = {
                    activePack = ""
                    BookStore.setString(context, BookStore.ICON_PACK, "")
                    MirrorService.reloadPlasmaSettings()
                },
            )
            installedPacks.forEach { pack ->
                val picked = activePack == pack.packageName
                actionRow(
                    title = pack.label,
                    summary = if (picked) "Active" else pack.packageName,
                    symbol = if (picked) "check_circle" else "palette",
                    onClick = {
                        activePack = pack.packageName
                        BookStore.setString(context, BookStore.ICON_PACK, pack.packageName)
                        MirrorService.reloadPlasmaSettings()
                    },
                )
            }
        }
    }
}

@Composable
internal fun TaskbarSettingsPage(
    context: Context,
    fPrefs: SharedPreferences,
    revision: Int,
    onSettingsMutated: () -> Unit,
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var plasma by remember(revision) { mutableStateOf(PlasmaSettings.load(context)) }
    var alwaysShow by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.ALWAYS_SHOW_TASKBAR, true)) }
    var floating by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.DOCK_FLOATING, false)) }
    var autoExpand by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.DOCK_AUTO_EXPAND, true)) }
    var dockOpacity by remember(revision) { mutableIntStateOf(BookStore.intVal(context, BookStore.DOCK_OPACITY, 100)) }
    var alignment by remember(revision) { mutableStateOf(BookStore.string(context, BookStore.TASKBAR_ALIGNMENT, "center")) }
    var compact by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_COMPACT, false)) }
    var showLabels by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_LABELS, false)) }
    var showPinned by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_PINNED, true)) }
    var showDesktopBtn by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.TASKBAR_SHOW_DESKTOP_BTN, true)) }
    var showTopBar by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.SHOW_TOP_BAR, true)) }
    var desktopIcons by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.DESKTOP_ICONS, true)) }
    var iconSize by remember(revision) { mutableStateOf(BookStore.string(context, BookStore.DESKTOP_ICON_SIZE, "medium")) }
    var liveActivity by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.LIVE_ACTIVITY, true)) }
    var notifIcons by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.NOTIFICATION_ICONS, true)) }
    var clockDate by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.CLOCK_SHOW_DATE, true)) }
    var clockSeconds by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.CLOCK_SHOW_SECONDS, false)) }
    var floatingMenuBtn by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.floating_menu_button", false)) }

    fun setFlag(key: String, value: Boolean) {
        BookStore.setFlag(context, key, value)
        MirrorService.reloadPlasmaSettings()
        onSettingsMutated()
    }

    fun savePlasma(next: PlasmaSettings) {
        plasma = next
        next.save(context)
        MirrorService.reloadPlasmaSettings()
        onSettingsMutated()
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsGroup("Dock & taskbar") {
            switchRow("Keep taskbar around", "Don't hide the dock when a window goes full size", "dock_to_bottom", alwaysShow) {
                alwaysShow = it
                setFlag(BookStore.ALWAYS_SHOW_TASKBAR, it)
            }
            switchRow("Floating pill dock", "Float the dock off the bottom edge instead of stretching it", "palette", floating) {
                floating = it
                setFlag(BookStore.DOCK_FLOATING, it)
            }
            switchRow("Stretch dock when maximized", "Snap the floating dock edge-to-edge under maximized windows", "open_in_full", autoExpand) {
                autoExpand = it
                setFlag(BookStore.DOCK_AUTO_EXPAND, it)
            }
            segmentedRow(
                title = "Dock alignment",
                options = listOf("left" to "Left", "center" to "Center", "right" to "Right"),
                selected = alignment,
                onSelect = { key ->
                    alignment = key
                    BookStore.setString(context, BookStore.TASKBAR_ALIGNMENT, key)
                    MirrorService.reloadPlasmaSettings()
                },
            )
            segmentedRow(
                title = "Dock opacity",
                options = listOf(60 to "60%", 80 to "80%", 90 to "90%", 100 to "Solid"),
                selected = dockOpacity,
                onSelect = { pct ->
                    dockOpacity = pct
                    BookStore.setInt(context, BookStore.DOCK_OPACITY, pct)
                    MirrorService.reloadPlasmaSettings()
                },
            )
            switchRow("Slim taskbar", "Tighter icon spacing and a shorter dock", "tune", compact) {
                compact = it
                setFlag(BookStore.TASKBAR_COMPACT, it)
            }
            switchRow("App names in dock", "Show window titles next to open app icons", "visibility", showLabels) {
                showLabels = it
                setFlag(BookStore.TASKBAR_SHOW_LABELS, it)
            }
            switchRow("Pinned apps", "Keep your regulars parked on the taskbar", "keep", showPinned) {
                showPinned = it
                setFlag(BookStore.TASKBAR_SHOW_PINNED, it)
            }
            switchRow("Peek desktop button", "Little corner button to minimize everything at once", "desktop_windows", showDesktopBtn) {
                showDesktopBtn = it
                setFlag(BookStore.TASKBAR_SHOW_DESKTOP_BTN, it)
            }
        }

        SettingsGroup("Top bar, clock & desktop") {
            switchRow("Top status bar", "Clock, now-playing pill, and system icons up top", "desktop_windows", showTopBar) {
                showTopBar = it
                setFlag(BookStore.SHOW_TOP_BAR, it)
            }
            switchRow("Desktop icons", "Show shortcuts and widgets right on your wallpaper", "apps", desktopIcons) {
                desktopIcons = it
                setFlag(BookStore.DESKTOP_ICONS, it)
            }
            segmentedRow(
                title = "Desktop icon size",
                options = listOf("small" to "Small", "medium" to "Medium", "large" to "Large"),
                selected = iconSize,
                onSelect = { key ->
                    iconSize = key
                    BookStore.setString(context, BookStore.DESKTOP_ICON_SIZE, key)
                    MirrorService.reloadPlasmaSettings()
                },
            )
            switchRow("Now playing pill", "Show whatever's playing in the top bar", "music_note", liveActivity) {
                liveActivity = it
                setFlag(BookStore.LIVE_ACTIVITY, it)
            }
            switchRow("Notification icons", "Show unread app icons up in the status bar", "notifications", notifIcons) {
                notifIcons = it
                setFlag(BookStore.NOTIFICATION_ICONS, it)
            }
            switchRow("Battery percentage", "Put the exact number next to the battery icon", "battery_full", plasma.trayBatteryPercent) {
                savePlasma(plasma.copy(trayBatteryPercent = it))
            }
            switchRow("Date in clock", "Show the day and date beside the time", "calendar_month", clockDate) {
                clockDate = it
                setFlag(BookStore.CLOCK_SHOW_DATE, it)
            }
            switchRow("Seconds in clock", "Tick the clock every second", "schedule", clockSeconds) {
                clockSeconds = it
                setFlag(BookStore.CLOCK_SHOW_SECONDS, it)
            }
            switchRow("Top-left hot corner", "Bump the cursor into the top-left corner for overview", "dashboard", plasma.hotCorner) {
                savePlasma(plasma.copy(hotCorner = it))
            }
            switchRow("Floating menu dot", "Keep a tiny quick-menu button floating on screen", "check_circle", floatingMenuBtn) {
                floatingMenuBtn = it
                fPrefs.editBool("flutter.floating_menu_button", it)
                MirrorService.refreshSdexOverlays()
            }
            actionRow(
                title = "Reset Quick Settings tiles",
                summary = "Put the shade tiles back to their default lineup",
                symbol = "refresh",
                onClick = {
                    BookStore.clearCustomQsTiles(context)
                    MirrorService.reloadPlasmaSettings()
                    onStatusMessage("Quick Settings tiles are back to default.")
                },
            )
        }
    }
}

@Composable
internal fun InputSettingsPage(
    context: Context,
    fPrefs: SharedPreferences,
    revision: Int,
    modifier: Modifier = Modifier,
) {
    var naturalScroll by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.virtual_mouse_natural_scroll", true)) }
    var pointerHaptics by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.pointer_haptics_enabled", true)) }
    var hapticsStrength by remember(revision) { mutableIntStateOf(fPrefs.getLong("flutter.pointer_haptics_strength", 70L).toInt().coerceIn(0, 100)) }
    var penDirect by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.pen_direct_input", true)) }
    var focusFollowsMouse by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.FOCUS_FOLLOWS_MOUSE, false)) }
    var doubleClickTitlebar by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.DOUBLE_CLICK_TITLEBAR, true)) }
    var twoFinger by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_two_finger", "right_click") ?: "right_click") }
    var threeFinger by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_three_finger", "menu") ?: "menu") }
    var longPress by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_long_press", "drag") ?: "drag") }
    var gamepad by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_gamepad", false)) }
    var kbHaptics by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.laptop_keyboard_haptics_enabled", true)) }
    var gamingClearRam by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.GAMING_CLEAR_RAM, true)) }
    var gamingBoost by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.GAMING_BOOST_CLOCKS, true)) }
    var gamingCapture by remember(revision) { mutableStateOf(BookStore.flag(context, BookStore.GAMING_AUTO_CAPTURE, false)) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsGroup("Pointer, pen & windows") {
            switchRow("Natural scrolling", "Content moves the same way your fingers do", "swap_horiz", naturalScroll) {
                naturalScroll = it
                fPrefs.editBool("flutter.virtual_mouse_natural_scroll", it)
            }
            switchRow("Pointer buzz", "Tiny tap feel on clicks and window snaps", "ring_volume", pointerHaptics) {
                pointerHaptics = it
                fPrefs.editBool("flutter.pointer_haptics_enabled", it)
            }
            sliderRow(
                title = "Buzz strength",
                valueLabel = "$hapticsStrength%",
                value = hapticsStrength.toFloat(),
                valueRange = 0f..100f,
                onValueChange = { hapticsStrength = it.roundToInt() },
                onValueChangeFinished = { fPrefs.editLong("flutter.pointer_haptics_strength", hapticsStrength.toLong()) },
                enabled = pointerHaptics,
            )
            switchRow("Direct stylus input", "Send S Pen and stylus strokes straight into desktop apps", "edit", penDirect) {
                penDirect = it
                fPrefs.editBool("flutter.pen_direct_input", it)
            }
            switchRow("Focus follows mouse", "Bring a window to focus just by hovering over it", "open_with", focusFollowsMouse) {
                focusFollowsMouse = it
                BookStore.setFlag(context, BookStore.FOCUS_FOLLOWS_MOUSE, it)
                MirrorService.reloadPlasmaSettings()
            }
            switchRow("Double-click titlebar to maximize", "Pop windows full size and back with a quick double-click", "expand_less", doubleClickTitlebar) {
                doubleClickTitlebar = it
                BookStore.setFlag(context, BookStore.DOUBLE_CLICK_TITLEBAR, it)
                MirrorService.reloadPlasmaSettings()
            }
        }

        SettingsGroup("Gestures & controllers") {
            segmentedRow(
                title = "Two-finger tap",
                options = listOf("right_click" to "Right click", "scroll" to "Scroll", "none" to "Off"),
                selected = twoFinger,
                onSelect = {
                    twoFinger = it
                    fPrefs.editString("flutter.gesture_two_finger", it)
                },
            )
            segmentedRow(
                title = "Three-finger swipe",
                options = listOf("menu" to "Control panel", "home" to "Home", "stop" to "Stop"),
                selected = threeFinger,
                onSelect = {
                    threeFinger = it
                    fPrefs.editString("flutter.gesture_three_finger", it)
                },
            )
            segmentedRow(
                title = "Long-press",
                options = listOf("drag" to "Drag", "right_click" to "Right click", "none" to "Off"),
                selected = longPress,
                onSelect = {
                    longPress = it
                    fPrefs.editString("flutter.gesture_long_press", it)
                },
            )
            switchRow("Gamepad passthrough", "Send controller buttons into virtual display apps (experimental)", "sports_esports", gamepad) {
                gamepad = it
                fPrefs.editBool("flutter.experimental_gamepad", it)
            }
            switchRow("Laptop keyboard buzz", "Light vibration when typing in foldable laptop mode", "keyboard", kbHaptics) {
                kbHaptics = it
                fPrefs.editBool("flutter.laptop_keyboard_haptics_enabled", it)
            }
        }

        SettingsGroup("Game mode") {
            switchRow("Free up RAM for games", "Trim background clutter when a fullscreen game kicks off", "bolt", gamingClearRam) {
                gamingClearRam = it
                BookStore.setFlag(context, BookStore.GAMING_CLEAR_RAM, it)
                MirrorService.reloadPlasmaSettings()
            }
            switchRow("Boost clocks in games", "Ask Android for sustained performance while playing", "speed", gamingBoost) {
                gamingBoost = it
                BookStore.setFlag(context, BookStore.GAMING_BOOST_CLOCKS, it)
                MirrorService.reloadPlasmaSettings()
            }
            switchRow("Auto pointer lock", "Grab the mouse automatically when a game goes fullscreen", "sports_esports", gamingCapture) {
                gamingCapture = it
                BookStore.setFlag(context, BookStore.GAMING_AUTO_CAPTURE, it)
                MirrorService.reloadPlasmaSettings()
            }
        }
    }
}

@Composable
internal fun PermissionsSettingsPage(
    perms: PermissionSnapshot,
    actions: PermissionActions,
    onRunSetupAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsGroup("What Vdex needs") {
            if (perms.suActive) {
                checklistRow(
                    title = "Superuser (root)",
                    summary = "Active — built-in root binder handles everything (no Shizuku needed)",
                    symbol = "bolt",
                    done = true,
                    actionLabel = "Re-check",
                    onClick = actions.onRequestShizuku,
                )
            } else {
                checklistRow(
                    title = "Shizuku",
                    summary = when {
                        perms.shizukuGranted -> "Connected and happy"
                        perms.shizukuBinder -> "Awake — tap to let Vdex in"
                        else -> "Asleep — tap to open Shizuku"
                    },
                    symbol = "bolt",
                    done = perms.shizukuGranted,
                    actionLabel = if (perms.shizukuBinder) "Allow" else "Open",
                    onClick = actions.onRequestShizuku,
                )
            }
            checklistRow(
                title = "Secure settings",
                summary = if (perms.secureSettings) "All good" else if (perms.suActive) "Tap to unlock via Root" else "Tap to unlock via Shizuku",
                symbol = "shield",
                done = perms.secureSettings,
                actionLabel = "Unlock",
                onClick = actions.onGrantSecureSettings,
            )
            checklistRow(
                title = "Draw over other apps",
                summary = if (perms.overlay) "Allowed for taskbar, shade, and menus" else if (perms.suActive) "Tap to grant via Root" else "Tap to let Vdex draw its overlays",
                symbol = "desktop_windows",
                done = perms.overlay,
                actionLabel = "Allow",
                onClick = actions.onOpenOverlaySettings,
            )
            checklistRow(
                title = "Read notifications",
                summary = if (perms.notifications) "Connected for shade alerts and music" else if (perms.suActive) "Tap to turn on via Root" else "Tap to turn on via Shizuku or settings",
                symbol = "notifications",
                done = perms.notifications,
                actionLabel = "Turn on",
                onClick = actions.onGrantNotifications,
            )
            checklistRow(
                title = "Accessibility service",
                summary = if (perms.accessibility) "Listening for keyboard shortcuts" else if (perms.suActive) "Tap to enable via Root" else "Tap to open Android Accessibility settings",
                symbol = "accessibility_new",
                done = perms.accessibility,
                actionLabel = if (perms.suActive) "Enable" else "Open",
                onClick = actions.onOpenAccessibility,
            )
        }
        OutlinedButton(onClick = onRunSetupAgain, shape = RoundedCornerShape(18.dp)) {
            Text("Run setup again")
        }
    }
}

@Composable
internal fun ExtrasSettingsPage(
    context: Context,
    fPrefs: SharedPreferences,
    revision: Int,
    suActive: Boolean = false,
    onOpenHyperGame: () -> Unit = {},
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var foldableAuto by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_auto", true)) }
    var foldableLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_laptop_mode", false)) }
    var forceLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_force_laptop_mode", false)) }
    var samsungDesktop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_samsung_desktop_settings", false)) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (suActive) {
            HyperGameModeRedirectCard(onOpen = onOpenHyperGame)
        }
        SettingsGroup("Foldables & odd toggles") {
            switchRow("Auto-adjust on fold", "Resize the desktop when you open or close a foldable", "devices", foldableAuto) {
                foldableAuto = it
                fPrefs.editBool("flutter.foldable_auto", it)
            }
            switchRow("Foldable laptop mode", "Put a virtual keyboard and trackpad on the bottom half", "computer", foldableLaptop) {
                foldableLaptop = it
                fPrefs.editBool("flutter.foldable_laptop_mode", it)
                MirrorService.updateLaptopModeEnabled(it)
            }
            switchRow("Force laptop mode", "Let the laptop overlay run even on flat screens", "auto_awesome", forceLaptop) {
                forceLaptop = it
                fPrefs.editBool("flutter.experimental_force_laptop_mode", it)
            }
            if (suActive) {
                switchRow("Samsung desktop tweaks", "Experimental root-only Samsung desktop hooks", "settings", samsungDesktop) {
                    samsungDesktop = it
                    fPrefs.editBool("flutter.experimental_samsung_desktop_settings", it)
                }
            }
        }

        SettingsGroup("Wireless displays") {
            actionRow(
                title = "Cast & Smart View",
                summary = "Jump to Android's wireless display screen",
                symbol = "devices",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                        .onFailure { onStatusMessage("This device doesn't have a wireless display settings screen.") }
                },
            )
        }
    }
}
