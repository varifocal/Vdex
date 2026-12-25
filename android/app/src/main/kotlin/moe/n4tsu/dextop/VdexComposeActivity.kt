@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.BookGroup
import moe.n4tsu.dextop.plasma.BookListItem
import moe.n4tsu.dextop.plasma.BookStore
import moe.n4tsu.dextop.plasma.BookSwitchItem
import moe.n4tsu.dextop.plasma.BookTheme
import moe.n4tsu.dextop.plasma.DextopNotificationListener
import moe.n4tsu.dextop.plasma.NavCard
import moe.n4tsu.dextop.plasma.PlasmaSettings
import moe.n4tsu.dextop.plasma.SearchPill
import moe.n4tsu.dextop.plasma.Sym
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import rikka.shizuku.Shizuku

/**
 * Pure Jetpack Compose frontend replacing the Flutter launcher/settings shell.
 * Modeled directly on AOSP Android 17 Expressive Settings (adaptive two-pane on tablets,
 * single-pane on phones, Material You dynamic color, 24dp/4dp segmented preference groups).
 */
class VdexComposeActivity : ComponentActivity() {

    private val shizukuPermissionCode = 9101
    private var refreshTick by mutableIntStateOf(0)
    private var statusMessage by mutableStateOf<String?>(null)
    private var startingSession by mutableStateOf(false)

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == shizukuPermissionCode) {
            runOnUiThread { refreshTick++ }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
        val initialTab = intent?.getStringExtra("initial_page") ?: "desktop"
        val root = ComposeView(this).apply {
            setContent {
                val tick = refreshTick
                val plasma = remember(tick) { PlasmaSettings.load(this@VdexComposeActivity) }
                val dark = BookTheme.dark(this@VdexComposeActivity, plasma)
                val scheme = BookTheme.scheme(this@VdexComposeActivity, dark)
                MaterialExpressiveTheme(
                    colorScheme = scheme,
                    typography = BookTheme.typography(),
                    motionScheme = MotionScheme.expressive(),
                ) {
                    VdexAospSettingsRoot(initialTab = initialTab, revision = tick)
                }
            }
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshTick++
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        super.onDestroy()
    }

    private fun shizukuStatus(): Pair<Boolean, Boolean> {
        val binder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binder && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return binder to granted
    }

    private fun requestShizukuPermission() {
        val (binder, granted) = shizukuStatus()
        if (granted) {
            statusMessage = "Shizuku permission is already granted."
            return
        }
        if (!binder) {
            statusMessage = "Shizuku is not running. Open Shizuku and start the service first."
            runCatching {
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
            }
            return
        }
        runCatching { Shizuku.requestPermission(shizukuPermissionCode) }.onFailure {
            statusMessage = "Could not request Shizuku permission: ${it.message}"
        }
    }

    private fun readWindowManager(): String = WindowManagerSelection.current(this)

    private fun writeWindowManager(mode: String) {
        getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
            .edit()
            .putString("flutter.window_manager", mode)
            .apply()
        if (MirrorService.isActive()) {
            MirrorService.updateWindowManager()
        }
        refreshTick++
    }

    private fun startDesktopSession(width: Int, height: Int, density: Int) {
        val (binder, granted) = shizukuStatus()
        if (!binder || !granted) {
            statusMessage = if (!binder) "Start Shizuku first before launching Vdex Desktop."
            else "Grant Shizuku permission first."
            requestShizukuPermission()
            return
        }
        if (startingSession) return
        startingSession = true
        statusMessage = "Starting Vdex Desktop (${width}x${height} @ ${density}dpi)..."
        MirrorService.launch(this, width, height, density, secure = true, decorations = true) { outcome ->
            runOnUiThread {
                startingSession = false
                outcome.onSuccess {
                    statusMessage = "Vdex Desktop is running."
                    refreshTick++
                }.onFailure { err ->
                    statusMessage = "Launch failed: ${err.message ?: "unknown error"}"
                    refreshTick++
                }
            }
        }
    }

    private fun stopDesktopSession() {
        MirrorService.stopActive()
        statusMessage = "Vdex Desktop stopped."
        refreshTick++
    }

    private data class SettingsCategory(
        val id: String,
        val title: String,
        val summary: String,
        val symbol: String,
    )

    @Composable
    private fun VdexAospSettingsRoot(initialTab: String, revision: Int) {
        val colors = MaterialTheme.colorScheme
        var selected by remember { mutableStateOf(initialTab) }
        var search by remember { mutableStateOf("") }
        var liveActive by remember { mutableStateOf(MirrorService.isActive()) }

        // Keep session active badge synced while this screen is visible
        LaunchedEffect(Unit) {
            while (true) {
                val nowActive = MirrorService.isActive()
                if (nowActive != liveActive) {
                    liveActive = nowActive
                    refreshTick++
                }
                delay(1500L)
            }
        }

        val categories = remember {
            listOf(
                SettingsCategory("desktop", "Desktop & display", "Launch session, shell mode, resolution", "desktop_windows"),
                SettingsCategory("permissions", "Permissions & Shizuku", "Shizuku, overlays, notifications", "shield"),
                SettingsCategory("appearance", "Appearance & theme", "Material You, dark theme, motion", "palette"),
                SettingsCategory("taskbar", "Taskbar & Quick Settings", "Dock layout, auto-hide, labels", "dock_to_bottom"),
                SettingsCategory("about", "About Vdex", "Device, build info, diagnostics", "info"),
            )
        }
        val filtered = remember(search, categories) {
            if (search.isBlank()) categories
            else categories.filter {
                it.title.contains(search, ignoreCase = true) ||
                    it.summary.contains(search, ignoreCase = true)
            }
        }

        Surface(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = colors.surfaceContainerLow,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val twoPane = maxWidth >= 700.dp
                if (twoPane) {
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.width(340.dp).fillMaxHeight().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                                StatusPill(
                                    label = if (liveActive) "Running" else "Idle",
                                    active = liveActive,
                                )
                            }
                            SearchPill(search, { search = it }, "Search settings")
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(filtered, key = { it.id }) { cat ->
                                    val (bg, fg) = categoryColors(cat.id)
                                    NavCard(
                                        symbol = cat.symbol,
                                        title = cat.title,
                                        summary = cat.summary,
                                        selected = selected == cat.id,
                                        badgeContainer = bg,
                                        badgeContent = fg,
                                        onClick = { selected = cat.id },
                                    )
                                }
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .padding(top = 16.dp, end = 16.dp, bottom = 16.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(colors.surface),
                        ) {
                            DetailPane(selected, liveActive, revision)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                            StatusPill(label = if (liveActive) "Running" else "Idle", active = liveActive)
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            categories.forEach { cat ->
                                val active = selected == cat.id
                                Box(
                                    Modifier.weight(1f).height(40.dp).clip(CircleShape)
                                        .background(if (active) colors.primaryContainer else colors.surfaceContainerHigh)
                                        .clickable { selected = cat.id },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Sym(cat.symbol, if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, 20.dp, filled = active)
                                }
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(12.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(colors.surface),
                        ) {
                            DetailPane(selected, liveActive, revision)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun categoryColors(id: String): Pair<Color, Color> {
        val c = MaterialTheme.colorScheme
        return when (id) {
            "desktop" -> c.primaryContainer to c.onPrimaryContainer
            "permissions" -> c.tertiaryContainer to c.onTertiaryContainer
            "appearance" -> c.secondaryContainer to c.onSecondaryContainer
            "taskbar" -> c.primaryContainer to c.onPrimaryContainer
            else -> c.surfaceContainerHighest to c.onSurfaceVariant
        }
    }

    @Composable
    private fun StatusPill(label: String, active: Boolean) {
        val c = MaterialTheme.colorScheme
        Row(
            Modifier.clip(CircleShape)
                .background(if (active) c.primaryContainer else c.surfaceContainerHighest)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (active) c.primary else c.onSurfaceVariant.copy(alpha = 0.5f)))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) c.onPrimaryContainer else c.onSurfaceVariant)
        }
    }

    @Composable
    private fun DetailPane(selected: String, liveActive: Boolean, revision: Int) {
        val colors = MaterialTheme.colorScheme
        AnimatedContent(
            targetState = selected,
            transitionSpec = { AospMotion.subPageTransition() },
            label = "vdex-settings-page",
        ) { page ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val title = when (page) {
                    "desktop" -> "Desktop & display"
                    "permissions" -> "Permissions & Shizuku"
                    "appearance" -> "Appearance & theme"
                    "taskbar" -> "Taskbar & Quick Settings"
                    else -> "About Vdex"
                }
                Text(title, style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
                statusMessage?.let { msg ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .background(colors.secondaryContainer)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Sym("info", colors.onSecondaryContainer, 18.dp, filled = true)
                        Text(msg, style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer, modifier = Modifier.weight(1f))
                    }
                }
                when (page) {
                    "desktop" -> DesktopPage(liveActive, revision)
                    "permissions" -> PermissionsPage(revision)
                    "appearance" -> AppearancePage(revision)
                    "taskbar" -> TaskbarPage(revision)
                    else -> AboutPage()
                }
            }
        }
    }

    @Composable
    private fun DesktopPage(liveActive: Boolean, @Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val dm = resources.displayMetrics
        val nativeW = maxOf(dm.widthPixels, dm.heightPixels)
        val nativeH = minOf(dm.widthPixels, dm.heightPixels)
        val nativeDpi = dm.densityDpi
        val prefs = remember { getSharedPreferences("vdex_compose_prefs", Context.MODE_PRIVATE) }
        var presetIdx by remember { mutableIntStateOf(prefs.getInt("res_preset", 0)) }
        val presets = remember(nativeW, nativeH, nativeDpi) {
            listOf(
                Triple("Native (${nativeW}x${nativeH})", nativeW to nativeH, nativeDpi),
                Triple("1920x1200 (16:10)", 1920 to 1200, 240),
                Triple("1920x1080 (16:9)", 1920 to 1080, 240),
                Triple("2560x1600 (HiDPI)", 2560 to 1600, 320),
            )
        }
        val currentPreset = presets[presetIdx.coerceIn(0, presets.lastIndex)]
        val wmMode = readWindowManager()
        var keepAwake by remember { mutableStateOf(prefs.getBoolean("keep_awake", true)) }
        var perfHud by remember { mutableStateOf(prefs.getBoolean("perf_hud", false)) }

        // Hero launch card
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(if (liveActive) colors.primaryContainer else colors.surfaceContainerHigh)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .background(if (liveActive) colors.primary else colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("desktop_windows", if (liveActive) colors.onPrimary else colors.onPrimaryContainer, 24.dp, filled = true)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (liveActive) "Vdex Desktop is active" else "Ready to start Vdex Desktop",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (liveActive) colors.onPrimaryContainer else colors.onSurface,
                    )
                    Text(
                        "${currentPreset.first} · ${currentPreset.third} dpi",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (liveActive) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (liveActive) {
                    Button(
                        onClick = { stopDesktopSession() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                    ) {
                        Text("Stop desktop")
                    }
                } else {
                    Button(
                        onClick = { startDesktopSession(currentPreset.second.first, currentPreset.second.second, currentPreset.third) },
                        enabled = !startingSession,
                    ) {
                        Text(if (startingSession) "Starting..." else "Start Vdex Desktop")
                    }
                }
            }
        }

        // Desktop Shell Mode selector
        BookGroup(
            title = "Desktop shell mode",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Window manager", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val modes = listOf(
                            WindowManagerSelection.DEXTOP_BOOK to "Book (Virtual)",
                            WindowManagerSelection.DEXTOP_NATIVE to "Book Native",
                            WindowManagerSelection.SYSTEM to "System DeX",
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            modes.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = wmMode == key,
                                    onClick = { writeWindowManager(key) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size),
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                        Text(
                            when (wmMode) {
                                WindowManagerSelection.DEXTOP_NATIVE -> "Uses native Android freeform windows with Vdex Book dock and Dual Shade overlays."
                                WindowManagerSelection.SYSTEM -> "Hands off windowing to Samsung DeX / Android system desktop."
                                else -> "Runs each app on its own 90 Hz virtual display with AOSP Material 3 Expressive chrome."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                },
            ),
        )

        // Display Resolution & Session Options
        BookGroup(
            title = "Display & session",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Display resolution", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        presets.forEachIndexed { idx, (label, _, dpi) ->
                            val picked = idx == presetIdx
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(if (picked) colors.primaryContainer else colors.surfaceContainerHighest.copy(alpha = 0.6f))
                                    .clickable {
                                        presetIdx = idx
                                        prefs.edit().putInt("res_preset", idx).apply()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (picked) colors.onPrimaryContainer else colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${dpi} dpi",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Keep screen awake",
                        summary = "Prevent display sleep while Vdex Desktop is active",
                        symbol = "visibility",
                        checked = keepAwake,
                        onChange = {
                            keepAwake = it
                            prefs.edit().putBoolean("keep_awake", it).apply()
                            MirrorService.setKeepAwake(it)
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Performance HUD",
                        summary = "Show live frame rate and virtual display metrics",
                        symbol = "tune",
                        checked = perfHud,
                        onChange = {
                            perfHud = it
                            prefs.edit().putBoolean("perf_hud", it).apply()
                            MirrorService.setPerformanceHud(it)
                        },
                        shape = shape,
                    )
                },
            ),
        )
    }

    @Composable
    private fun PermissionsPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val (binder, shizukuOk) = shizukuStatus()
        val overlayOk = Settings.canDrawOverlays(this)
        val notifOk = DextopNotificationListener.isConnected()

        BookGroup(
            title = "Required system access",
            rows = listOf(
                { shape ->
                    BookListItem(
                        title = "Shizuku service",
                        summary = when {
                            shizukuOk -> "Connected and authorized (non-root shell ready)"
                            binder -> "Running — tap to grant permission"
                            else -> "Not running — tap to open Shizuku"
                        },
                        symbol = "bolt",
                        shape = shape,
                        onClick = { requestShizukuPermission() },
                    ) {
                        StatusPill(if (shizukuOk) "Granted" else if (binder) "Grant" else "Offline", shizukuOk)
                    }
                },
                { shape ->
                    BookListItem(
                        title = "Display over other apps",
                        summary = if (overlayOk) "Allowed for dock, Dual Shade, and popups" else "Tap to allow overlay windows",
                        symbol = "desktop_windows",
                        shape = shape,
                        onClick = {
                            runCatching {
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            }
                        },
                    ) {
                        StatusPill(if (overlayOk) "Allowed" else "Enable", overlayOk)
                    }
                },
                { shape ->
                    BookListItem(
                        title = "Notification access",
                        summary = if (notifOk) "Connected for Dual Shade notifications & media" else "Tap to enable notification listener",
                        symbol = "notifications",
                        shape = shape,
                        onClick = {
                            DextopNotificationListener.requestRebindIfNeeded(this)
                            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        },
                    ) {
                        StatusPill(if (notifOk) "Connected" else "Enable", notifOk)
                    }
                },
                { shape ->
                    BookListItem(
                        title = "Accessibility service",
                        summary = "Optional input forwarding and hardware keyboard shortcuts",
                        symbol = "accessibility_new",
                        shape = shape,
                        onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        },
                    ) {
                        Sym("chevron_right", MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
                    }
                },
            ),
        )
    }

    @Composable
    private fun AppearancePage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        var plasma by remember(revision) { mutableStateOf(PlasmaSettings.load(this)) }

        fun savePlasma(next: PlasmaSettings) {
            plasma = next
            next.save(this)
            MirrorService.reloadPlasmaSettings()
            refreshTick++
        }

        BookGroup(
            title = "Color & theme",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Theme", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val options = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = plasma.colorScheme == key,
                                    onClick = { savePlasma(plasma.copy(colorScheme = key)) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, options.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Animation speed", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val speeds = listOf(0f to "Off", 0.5f to "Fast", 1f to "Normal")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            speeds.forEachIndexed { idx, (spd, label) ->
                                SegmentedButton(
                                    selected = kotlin.math.abs(plasma.animationSpeed - spd) < 0.1f,
                                    onClick = { savePlasma(plasma.copy(animationSpeed = spd)) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, speeds.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
            ),
        )
    }

    @Composable
    private fun TaskbarPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        var alwaysShow by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.ALWAYS_SHOW_TASKBAR, true)) }
        var floating by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DOCK_FLOATING, true)) }
        var compact by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_COMPACT, false)) }
        var showLabels by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_LABELS, false)) }

        fun setFlag(key: String, value: Boolean) {
            BookStore.setFlag(this, key, value)
            MirrorService.reloadPlasmaSettings()
            refreshTick++
        }

        BookGroup(
            title = "Dock & taskbar",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Always show taskbar",
                        summary = "Keep the dock visible even when windows maximize",
                        symbol = "dock_to_bottom",
                        checked = alwaysShow,
                        onChange = { alwaysShow = it; setFlag(BookStore.ALWAYS_SHOW_TASKBAR, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Floating pill dock",
                        summary = "Detached Material 3 Expressive capsule dock",
                        symbol = "palette",
                        checked = floating,
                        onChange = { floating = it; setFlag(BookStore.DOCK_FLOATING, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Compact taskbar",
                        summary = "Use tighter icon spacing and smaller dock height",
                        symbol = "tune",
                        checked = compact,
                        onChange = { compact = it; setFlag(BookStore.TASKBAR_COMPACT, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Show app labels",
                        summary = "Display window titles next to running taskbar icons",
                        symbol = "visibility",
                        checked = showLabels,
                        onChange = { showLabels = it; setFlag(BookStore.TASKBAR_SHOW_LABELS, it) },
                        shape = shape,
                    )
                },
            ),
        )
    }

    @Composable
    private fun AboutPage() {
        val dm = resources.displayMetrics
        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val version = pkgInfo?.versionName ?: "dev"

        BookGroup(
            title = "Device & build",
            rows = listOf(
                { shape ->
                    BookListItem("Vdex version", "$version · Pure Jetpack Compose UI", "info", shape) {}
                },
                { shape ->
                    BookListItem("Device", "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT})", "smartphone", shape) {}
                },
                { shape ->
                    BookListItem("Display", "${dm.widthPixels}x${dm.heightPixels} @ ${dm.densityDpi} dpi", "desktop_windows", shape) {}
                },
            ),
        )

        OutlinedButton(
            onClick = {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        ) {
            Text("Open legacy Flutter interface")
        }
    }
}
