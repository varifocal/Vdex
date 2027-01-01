@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.HyperGameModeController
import moe.n4tsu.dextop.HyperPowerProfiles
import moe.n4tsu.dextop.plasma.Sym

/**
 * Redirect card shown inside Extras ONLY when Root mode is enabled in Home.
 * Opens the dedicated unlisted [HyperGamePage].
 */
@Composable
internal fun HyperGameModeRedirectCard(
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
                contentAlignment = Alignment.Center,
            ) {
                Sym("sports_esports", colors.onPrimary, 22.dp, filled = true)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hyper Game Mode",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Text(
                    text = "Root-only single-app lockdown, app/system culling, dynamic overclock & quick overlay",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Sym("chevron_right", colors.primary, 22.dp)
        }
    }
}

/**
 * Dedicated unlisted page for configuring and launching Hyper Game Mode.
 * Gives full control over presets, dynamic power profiles, persistent click-through HUD,
 * and per-app / system-app cull lists (with crash-critical packages hard-protected).
 */
@Composable
internal fun HyperGamePage(
    context: Context,
    onBack: () -> Unit,
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(HyperGameModeController.loadConfig(context)) }
    var profiles by remember { mutableStateOf<List<HyperPowerProfiles.DynamicProfile>>(emptyList()) }
    var selectedApp by remember { mutableStateOf<HyperGameModeController.LaunchableApp?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showCullManager by remember { mutableStateOf(false) }
    var launching by remember { mutableStateOf(false) }
    var confirmLaunch by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val probed = withContext(Dispatchers.IO) {
            val hw = HyperGameModeController.getOrProbeHardware(context)
            HyperPowerProfiles.buildDynamicProfiles(hw)
        }
        profiles = probed
    }

    fun updateConfig(transform: (HyperGameModeController.ConfigState) -> HyperGameModeController.ConfigState) {
        val next = transform(config)
        config = next
        HyperGameModeController.saveConfig(context, next)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Back header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(onClick = onBack, shape = RoundedCornerShape(16.dp)) {
                Sym("arrow_back", colors.onSecondaryContainer, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Extras")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hyper Game Mode",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Text(
                    text = "Zero-UI single-app mode · 100% Root",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        // 1. Target Game / App Picker Card
        SettingsGroup("1. Target game or app") {
            row { shape ->
                val app = selectedApp
                Surface(
                    shape = shape,
                    color = colors.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAppPicker = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val bmp = remember(app?.packageName) {
                            app?.icon?.let { drawableToBitmap(it, 76) }?.asImageBitmap()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = app?.label,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Sym("sports_esports", colors.onPrimaryContainer, 20.dp, filled = true)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app?.label ?: "Select one game or app",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                            )
                            Text(
                                text = app?.packageName ?: "Tap to browse installed games & apps",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FilledTonalButton(onClick = { showAppPicker = true }, shape = RoundedCornerShape(16.dp)) {
                            Text(if (app == null) "Pick" else "Change")
                        }
                    }
                }
            }
        }

        // 2. Presets
        SettingsGroup("2. Optimization preset") {
            row { shape ->
                Surface(
                    shape = shape,
                    color = colors.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val presetSpecs = listOf(
                            Triple(HyperGameModeController.PRESET_BALANCED, "Balanced", "User apps + stores"),
                            Triple(HyperGameModeController.PRESET_COMPETITIVE, "Competitive", "+ OEM bloat + OC"),
                            Triple(HyperGameModeController.PRESET_EXTREME, "Extreme", "Max system cull"),
                        )
                        presetSpecs.forEach { (id, title, sub) ->
                            val selected = config.preset == id
                            val bg by animateColorAsState(
                                targetValue = if (selected) colors.primaryContainer else colors.surfaceContainer,
                                label = "preset-bg",
                            )
                            val fg = if (selected) colors.onPrimaryContainer else colors.onSurface
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = bg,
                                border = if (selected) BorderStroke(1.5.dp, colors.primary) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        config = HyperGameModeController.applyPresetDefaults(context, id)
                                        onStatusMessage("Applied $title preset")
                                    },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg)
                                    Text(sub, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.78f), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Dynamic Hardware Power Profiles
        SettingsGroup("3. Power profile (detected from device hardware)") {
            row { shape ->
                Surface(
                    shape = shape,
                    color = colors.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (profiles.isEmpty()) {
                            Text(
                                text = "Probing CPU/GPU sysfs...",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        } else {
                            profiles.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { prof ->
                                        val selected = config.powerProfile == prof.id
                                        val bg by animateColorAsState(
                                            targetValue = if (selected) colors.primaryContainer else colors.surfaceContainer,
                                            label = "hw-prof-bg",
                                        )
                                        val fg = if (selected) colors.onPrimaryContainer else colors.onSurface
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = bg,
                                            border = if (selected) BorderStroke(1.5.dp, colors.primary) else null,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    updateConfig { it.copy(powerProfile = prof.id) }
                                                },
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text(prof.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg)
                                                Text(prof.specBadge, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Core Switches & Full App/System Cull Manager
        SettingsGroup("4. Background culling & HUD") {
            switchRow(
                title = "Keep Google Sign-In active",
                summary = "Allows GMS/Play Games auth while Play Store stays stopped",
                symbol = "vpn_key",
                checked = config.keepGoogleSignIn,
            ) { checked ->
                updateConfig { it.copy(keepGoogleSignIn = checked) }
            }
            switchRow(
                title = "Persistent Performance HUD",
                summary = "Click-through FPS/CPU/GPU/RAM pill in top-left (draggable when overlay is open)",
                symbol = "memory",
                checked = config.persistentHud,
            ) { checked ->
                updateConfig { it.copy(persistentHud = checked) }
            }
            actionRow(
                title = "Manage culled apps & system services",
                summary = "Full per-app allow/cull control (crash-critical Android packages are locked safe)",
                symbol = "shield",
                onClick = { showCullManager = true },
            )
        }

        // 5. Hardware Shortcuts Info + Launch CTA
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Hardware Controls Inside Game Mode",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
                Text(
                    text = "• Power + Vol Up (2x): Open M3 Quick Overlay (Wi-Fi, BT, Data, Volume, Overclock, Attend Call, Move HUD)",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Text(
                    text = "• Power + Vol Up + Vol Down (3x): Close game and restore full Android UI immediately",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        Button(
            onClick = { confirmLaunch = true },
            enabled = selectedApp != null && !launching,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
        ) {
            if (launching) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                Spacer(Modifier.width(10.dp))
                Text("Locking down & launching...")
            } else {
                Sym("play_arrow", colors.onPrimary, 20.dp, filled = true)
                Spacer(Modifier.width(8.dp))
                Text(selectedApp?.let { "Launch ${it.label}" } ?: "Select a game or app first")
            }
        }
    }

    if (showAppPicker) {
        HyperGamePickerDialog(
            context = context,
            onDismiss = { showAppPicker = false },
            onSelect = { chosen ->
                selectedApp = chosen
                showAppPicker = false
            },
        )
    }

    if (showCullManager) {
        CullRulesManagerDialog(
            context = context,
            config = config,
            targetPackage = selectedApp?.packageName,
            onDismiss = { showCullManager = false },
            onToggleApp = { pkg, nowCulled ->
                updateConfig { cur ->
                    val allowed = cur.userAllowed.toMutableSet()
                    val culled = cur.userCulled.toMutableSet()
                    if (nowCulled) {
                        allowed.remove(pkg)
                        culled.add(pkg)
                    } else {
                        culled.remove(pkg)
                        allowed.add(pkg)
                    }
                    cur.copy(userAllowed = allowed, userCulled = culled)
                }
            },
        )
    }

    val target = selectedApp
    if (confirmLaunch && target != null) {
        AlertDialog(
            onDismissRequest = { if (!launching) confirmLaunch = false },
            title = { Text("Enter Hyper Game Mode?") },
            text = {
                Text(
                    "Vdex will stop its desktop overlays, cull SystemUI/OEM pills & selected background apps, " +
                        "mute calls (keeping media volume working), apply the ${config.powerProfile} power profile, " +
                        "and launch ${target.label} fullscreen.\n\n" +
                        "• Power + Vol Up (2x): Open Quick Overlay / Attend Call\n" +
                        "• Power + Vol Up + Vol Down (3x): Close game & restore Android",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLaunch = false
                        launching = true
                        onStatusMessage("Arming daemon and optimizing system for ${target.label}...")
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                HyperGameModeController.engage(
                                    context = context,
                                    targetPackage = target.packageName,
                                    targetLabel = target.label,
                                    component = target.component,
                                )
                            }
                            launching = false
                            onStatusMessage(res.message)
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text("Launch")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLaunch = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun CullRulesManagerDialog(
    context: Context,
    config: HyperGameModeController.ConfigState,
    targetPackage: String?,
    onDismiss: () -> Unit,
    onToggleApp: (String, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var entries by remember { mutableStateOf<List<HyperGameModeController.CullAppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }

    LaunchedEffect(config, targetPackage) {
        entries = withContext(Dispatchers.IO) {
            HyperGameModeController.loadCullAppEntries(context, config, targetPackage)
        }
    }

    val filtered = remember(entries, query, filter) {
        val q = query.trim().lowercase()
        entries.orEmpty().filter { e ->
            val matchFilter = when (filter) {
                "user" -> !e.isSystem && !e.isProtectedCritical
                "system" -> e.isSystem && !e.isProtectedCritical
                "protected" -> e.isProtectedCritical
                else -> true
            }
            val matchQuery = q.isEmpty() ||
                e.label.lowercase().contains(q) ||
                e.packageName.lowercase().contains(q)
            matchFilter && matchQuery
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("App & System Cull Rules") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search packages or apps") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "All", "user" to "User", "system" to "System", "protected" to "Locked").forEach { (id, lbl) ->
                        FilterChip(
                            selected = filter == id,
                            onClick = { filter = id },
                            label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                if (entries == null) {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceContainer)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val tag = when {
                                        item.isProtectedCritical -> "System critical · locked safe"
                                        item.isGoogleSignIn -> "Google Sign-In · ${if (item.culled) "Culled" else "Allowed"}"
                                        item.isSystem -> "System · ${if (item.culled) "Culled" else "Allowed"}"
                                        else -> "User · ${if (item.culled) "Culled" else "Allowed"}"
                                    }
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.isProtectedCritical) colors.primary else colors.onSurfaceVariant,
                                    )
                                }
                                if (item.isProtectedCritical) {
                                    Sym("shield", colors.primary, 20.dp, filled = true)
                                } else {
                                    Switch(
                                        checked = item.culled,
                                        onCheckedChange = { shouldCull ->
                                            onToggleApp(item.packageName, shouldCull)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(16.dp)) {
                Text("Done")
            }
        },
    )
}

@Composable
private fun HyperGamePickerDialog(
    context: Context,
    onDismiss: () -> Unit,
    onSelect: (HyperGameModeController.LaunchableApp) -> Unit,
) {
    var apps by remember { mutableStateOf<List<HyperGameModeController.LaunchableApp>?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            HyperGameModeController.loadLaunchableApps(context)
        }
    }

    val filtered = remember(apps, query) {
        val list = apps.orEmpty()
        val q = query.trim().lowercase()
        if (q.isEmpty()) list
        else list.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose one app to launch") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search games or apps") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
                if (apps == null) {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { app ->
                            val colors = MaterialTheme.colorScheme
                            val iconBitmap = remember(app.packageName) {
                                app.icon?.let { drawableToBitmap(it, 72) }?.asImageBitmap()
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onSelect(app) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (iconBitmap != null) {
                                    Image(
                                        bitmap = iconBitmap,
                                        contentDescription = app.label,
                                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                            .background(colors.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Sym("apps", colors.onSurfaceVariant, 20.dp)
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (app.isGame) {
                                            Text(
                                                text = "GAME",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onPrimaryContainer,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(colors.primaryContainer)
                                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(18.dp)) {
                Text("Close")
            }
        },
    )
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? = runCatching {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    bmp
}.getOrNull()
