@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.HyperGameModeController
import moe.n4tsu.dextop.HyperPowerProfiles
import moe.n4tsu.dextop.plasma.BookListItem
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.Sym

/**
 * Native M3 Expressive redirect card shown in Extras ONLY when Root mode is enabled in Home.
 * Uses the exact same grouped `SettingsGroup` / `BookListItem` chrome as the rest of Vdex.
 */
@Composable
internal fun HyperGameModeRedirectCard(
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SettingsGroup("SM-X216B Gaming (Root)") {
        row { shape ->
            BookListItem(
                title = "Hyper Game Mode",
                summary = "Tab A9+ 5G (SM6375) · thermal-guarded OC, DDR/L3 tuning & quick overlay",
                symbol = "sports_esports",
                shape = shape,
                onClick = onOpen,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("chevron_right", colors.onPrimaryContainer, 18.dp)
                }
            }
        }
    }
}

/**
 * Dedicated unlisted page for Hyper Game Mode styled identically to Vdex's AOSP Material 3
 * Expressive settings pages (`HeroSessionCard`, `SettingsGroup`, `SegmentedChoiceCard`, `BookSwitchItem`).
 */
@OptIn(ExperimentalLayoutApi::class)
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
        profiles = withContext(Dispatchers.IO) {
            val hw = HyperGameModeController.getOrProbeHardware(context)
            HyperPowerProfiles.buildDynamicProfiles(hw)
        }
    }

    fun updateConfig(transform: (HyperGameModeController.ConfigState) -> HyperGameModeController.ConfigState) {
        val next = transform(config)
        config = next
        HyperGameModeController.saveConfig(context, next)
    }

    val activeProfileObj = profiles.firstOrNull { it.id == config.powerProfile }

    val heroBg by animateColorAsState(
        targetValue = if (selectedApp != null) colors.primaryContainer else colors.surfaceContainerHigh,
        animationSpec = spring(
            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
        ),
        label = "hyper-hero-bg",
    )
    val heroFg = if (selectedApp != null) colors.onPrimaryContainer else colors.onSurface
    val heroSubFg = if (selectedApp != null) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Back navigation pill matching app top navigation rhythm
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(onClick = onBack, shape = RoundedCornerShape(20.dp)) {
                Sym("arrow_back", colors.onSecondaryContainer, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Extras")
            }
            Text(
                text = "Hyper Game Mode",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
        }

        // Expressive AOSP Hero Card (matches HeroSessionCard on Home)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(heroBg)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val app = selectedApp
                val bmp = remember(app?.packageName) {
                    app?.icon?.let { drawableToBitmap(it, 96) }?.asImageBitmap()
                }
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = app?.label,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(18.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Sym("sports_esports", colors.onPrimary, 28.dp, filled = true)
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = app?.label ?: "Pick a game or app",
                        style = MaterialTheme.typography.headlineSmall,
                        color = heroFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (app != null) {
                            "${activeProfileObj?.title ?: config.powerProfile} · ${activeProfileObj?.specBadge ?: app.packageName}"
                        } else {
                            "SM-X216B (SM6375 · Adreno 619 · 90Hz) · thermal guard <85°C"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = heroSubFg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { confirmLaunch = true },
                    enabled = selectedApp != null && !launching,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    if (launching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                        )
                    } else {
                        Sym("play_arrow", colors.onPrimary, 18.dp, filled = true)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (launching) "Launching..." else "Launch game")
                }
                FilledTonalButton(
                    onClick = { showAppPicker = true },
                    enabled = !launching,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Sym("apps", colors.onSecondaryContainer, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(if (selectedApp == null) "Pick app" else "Change app")
                }
            }
        }

        // Performance & Preset group using native SegmentedChoiceCard (matches Home Shell Mode)
        SettingsGroup("Performance & profile") {
            segmentedRow(
                title = "Optimization preset",
                symbol = "tune",
                options = listOf(
                    HyperGameModeController.PRESET_BALANCED to "Balanced",
                    HyperGameModeController.PRESET_COMPETITIVE to "Competitive",
                    HyperGameModeController.PRESET_EXTREME to "Extreme",
                ),
                selected = config.preset,
                onSelect = { id ->
                    config = HyperGameModeController.applyPresetDefaults(context, id)
                    onStatusMessage("Applied $id preset.")
                },
                caption = when (config.preset) {
                    HyperGameModeController.PRESET_BALANCED ->
                        "Stops user apps, Play Store, and OEM game/edge bloat while keeping system services intact."
                    HyperGameModeController.PRESET_EXTREME ->
                        "Maximum cull of every non-critical user and system package with full CPU/GPU unlock."
                    else ->
                        "Stops user apps, Play Store, GOS, and safe OEM/system bloat with unlocked peak clocks."
                },
            )

            if (profiles.isNotEmpty()) {
                segmentedRow(
                    title = "Hardware power profile",
                    symbol = "bolt",
                    options = profiles.map { it.id to it.shortTitle },
                    selected = config.powerProfile,
                    onSelect = { id -> updateConfig { it.copy(powerProfile = id) } },
                    caption = activeProfileObj?.let { "${it.title} — ${it.subtitle} (${it.specBadge})" },
                )
            } else {
                actionRow(
                    title = "Hardware power profile",
                    summary = "Probing CPU policies, core_ctl, uclamp, and GPU devfreq...",
                    symbol = "bolt",
                    onClick = {},
                )
            }
        }

        // Isolation, HUD & Per-App Cull Controls (native BookSwitchItem / BookListItem)
        SettingsGroup("Isolation & HUD") {
            switchRow(
                title = "Keep Google Sign-In active",
                summary = "Allows GMS and Play Games sign-in while Play Store stays stopped",
                symbol = "vpn_key",
                checked = config.keepGoogleSignIn,
            ) { checked ->
                updateConfig { it.copy(keepGoogleSignIn = checked) }
            }
            switchRow(
                title = "Persistent performance HUD",
                summary = "Click-through FPS, CPU, GPU, and RAM pill in top-left (draggable when overlay is open)",
                symbol = "memory",
                checked = config.persistentHud,
            ) { checked ->
                updateConfig { it.copy(persistentHud = checked) }
            }
            actionRow(
                title = "Culled apps & system services",
                summary = "Allow or cull any user or system package (crash-critical Android apps are locked safe)",
                symbol = "shield",
                onClick = { showCullManager = true },
            )
        }

        // Hardware Controls reference in native BookListItem rows
        SettingsGroup("Hardware shortcuts") {
            actionRow(
                title = "Power + Volume Up (2x)",
                summary = "Opens the on-demand Quick Overlay (Wi-Fi, Bluetooth, Data, Volume, Power Profiles, Attend Call, Move HUD)",
                symbol = "tune",
                onClick = {},
            )
            actionRow(
                title = "Power + Volume Up + Volume Down (3x)",
                summary = "Closes the game and restores full Android UI, DND, clocks, and background apps",
                symbol = "power_settings_new",
                onClick = {},
            )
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
                    "Vdex will show the cleaning splash while culling UI, OEM pills, and selected background apps, " +
                        "unlock all CPU cores and ${activeProfileObj?.title ?: config.powerProfile} clocks, " +
                        "mute calls (keeping media volume working), and launch ${target.label} fullscreen.\n\n" +
                        "Power + Vol Up (2x): Quick Overlay / Attend Call\n" +
                        "Power + Vol Up + Vol Down (3x): Close game & restore Android",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLaunch = false
                        launching = true
                        onStatusMessage("Launching ${target.label} in Hyper Game Mode...")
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
                    shape = RoundedCornerShape(20.dp),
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
        title = { Text("Culled apps & services") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search apps or packages") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                )
                val tabs = listOf("all" to "All", "user" to "User", "system" to "Sys", "protected" to "Safe")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    tabs.forEachIndexed { idx, (id, lbl) ->
                        SegmentedButton(
                            selected = filter == id,
                            onClick = { filter = id },
                            shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
                            label = { Text(lbl, maxLines = 1) },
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
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.surfaceContainerHigh)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.titleSmall,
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
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (item.isProtectedCritical) colors.primary else colors.onSurfaceVariant,
                                    )
                                }
                                if (item.isProtectedCritical) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(colors.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Sym("shield", colors.onPrimaryContainer, 18.dp, filled = true)
                                    }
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
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(20.dp)) {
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
        title = { Text("Choose one app") },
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
                    shape = RoundedCornerShape(18.dp),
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
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { app ->
                            val colors = MaterialTheme.colorScheme
                            val iconBitmap = remember(app.packageName) {
                                app.icon?.let { drawableToBitmap(it, 76) }?.asImageBitmap()
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.surfaceContainerHigh)
                                    .clickable { onSelect(app) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (iconBitmap != null) {
                                    Image(
                                        bitmap = iconBitmap,
                                        contentDescription = app.label,
                                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                                            .background(colors.surfaceContainerHighest),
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
                                            style = MaterialTheme.typography.titleSmall,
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
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(colors.primaryContainer)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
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
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(20.dp)) {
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
