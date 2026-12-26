@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.BookGroup
import moe.n4tsu.dextop.plasma.BookListItem
import moe.n4tsu.dextop.plasma.BookStore
import moe.n4tsu.dextop.plasma.BookSwitchItem
import moe.n4tsu.dextop.plasma.BookTheme
import moe.n4tsu.dextop.plasma.DextopNotificationListener
import moe.n4tsu.dextop.plasma.IconPackInfo
import moe.n4tsu.dextop.plasma.IconPackManager
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.NavCard
import moe.n4tsu.dextop.plasma.PlasmaSettings
import moe.n4tsu.dextop.plasma.VdexAssetCache
import moe.n4tsu.dextop.plasma.SearchPill
import moe.n4tsu.dextop.plasma.Sym
import moe.n4tsu.dextop.plasma.VdexAboutContent
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

/**
 * Pure Jetpack Compose host activity for Vdex (replaces the removed FlutterActivity).
 * Preserves the static host hooks used by MirrorService, DesktopActivity, DextopTileService,
 * DextopShortcuts, and CarDex while rendering the full AOSP Expressive Compose UI.
 */
open class MainActivity : ComponentActivity() {

    companion object {
        private var instance: MainActivity? = null
        private var phoneTaskId = -1
        private var orientationBeforeSession = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        private var physicalOrientationBeforeSession = Configuration.ORIENTATION_UNDEFINED

        fun rememberOrientation() {
            instance?.let {
                orientationBeforeSession = it.requestedOrientation
                physicalOrientationBeforeSession = it.resources.configuration.orientation
            }
        }

        fun setDisplayOrientation(portrait: Boolean, reverse: Boolean = false) {
            instance?.requestedOrientation = when {
                portrait && reverse -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                reverse -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }

        fun notifySystemPromptActive(active: Boolean, detail: String = "") {
            instance?.runOnUiThread {
                instance?.systemPromptActive = active
                instance?.systemPromptDetail = detail
            }
        }

        fun restoreOrientation() {
            instance?.let { activity ->
                activity.requestedOrientation = orientationBeforeSession
                if (orientationBeforeSession == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                    activity.requestedOrientation = when (physicalOrientationBeforeSession) {
                        Configuration.ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        Configuration.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    activity.window.decorView.postDelayed({
                        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }, 500L)
                }
            }
        }

        fun phoneTaskId(): Int = phoneTaskId

        fun currentActivity(): MainActivity? = instance

        fun setSessionSystemBarsHidden(hidden: Boolean) {
            instance?.runOnUiThread {
                instance?.setSessionSystemBarsHiddenInternal(hidden)
            }
        }
    }

    private data class SavedWorkspace(
        val id: String,
        val name: String,
        val layout: String,
        val apps: Map<String, String>,
    )

    private data class LaunchableApp(
        val packageName: String,
        val label: String,
    )

    private data class SettingsCategory(
        val id: String,
        val title: String,
        val summary: String,
        val symbol: String,
    )

    private val shizukuPermissionCode = 9101
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val legacyImmersiveFlags = 5894

    private var refreshTick by mutableIntStateOf(0)
    private var statusMessage by mutableStateOf<String?>(null)
    private var startingSession by mutableStateOf(false)
    private var showSetupWizard by mutableStateOf(false)
    private var systemPromptActive by mutableStateOf(false)
    private var systemPromptDetail by mutableStateOf("")
    private var showExperimentalNativeDialog by mutableStateOf(false)
    private var installedApps by mutableStateOf<List<LaunchableApp>>(emptyList())
    private var activeTab by mutableStateOf("vdex")
    private var sessionSystemBarsHidden = false

    private fun resolveTab(raw: String?): String = when (raw?.lowercase()) {
        "style", "windows", "appearance" -> "appearance"
        "taskbar", "desktop" -> "taskbar"
        "input", "gaming" -> "input"
        "display" -> "display"
        "permissions" -> "permissions"
        "advanced" -> "advanced"
        "about" -> "about"
        else -> "vdex"
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == shizukuPermissionCode) {
            runOnUiThread { refreshTick++ }
        }
    }

    private fun flutterPrefs() = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
    private fun composePrefs() = getSharedPreferences("vdex_compose_prefs", Context.MODE_PRIVATE)

    private fun setSessionSystemBarsHiddenInternal(hidden: Boolean) {
        sessionSystemBarsHidden = hidden
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (hidden) legacyImmersiveFlags else View.SYSTEM_UI_FLAG_VISIBLE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (this !is DesktopActivity) {
            instance = this
            phoneTaskId = taskId
        }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
        moe.n4tsu.dextop.plasma.VdexAssetCache.prewarmSymbols()
        DextopShortcuts.publish(this)
        loadInstalledAppsAsync()

        val setupCompleted = flutterPrefs().getBoolean("flutter.setup_completed", false)
        showSetupWizard = !setupCompleted && !hasAllCorePermissions()

        if (DextopShortcuts.isStartDisplayAction(this, intent)) {
            handleShortcutToggle(DextopShortcuts.closesAfterStart(intent))
        }

        activeTab = resolveTab(intent?.getStringExtra("initial_page"))
        val root = ComposeView(this).apply {
            setContent {
                val tick = refreshTick
                val plasma = remember(tick) { PlasmaSettings.load(this@MainActivity) }
                val dark = BookTheme.dark(this@MainActivity, plasma)
                val scheme = BookTheme.scheme(this@MainActivity, dark)
                MaterialExpressiveTheme(
                    colorScheme = scheme,
                    typography = BookTheme.typography(),
                    motionScheme = MotionScheme.expressive(),
                ) {
                    val rootMode = when {
                        showSetupWizard -> "setup"
                        systemPromptActive && MirrorService.isActive() -> "return"
                        else -> "settings"
                    }
                    AnimatedContent(
                        targetState = rootMode,
                        transitionSpec = { AospMotion.subPageTransition() },
                        label = "vdex-root-mode",
                    ) { mode ->
                        when (mode) {
                            "setup" -> SetupWizardScreen(revision = tick)
                            "return" -> ReturnToVdexScreen(detail = systemPromptDetail)
                            else -> VdexAospSettingsRoot(revision = tick)
                        }
                    }

                    if (showExperimentalNativeDialog) {
                        AlertDialog(
                            onDismissRequest = { showExperimentalNativeDialog = false },
                            icon = { Sym("auto_awesome", MaterialTheme.colorScheme.primary, 28.dp, filled = true) },
                            title = { Text("Native mode is a bit wild") },
                            text = {
                                Text(
                                    "This hands windowing over to Android's own freeform mode. " +
                                        "Some apps and popups might act funny compared to regular Vbook."
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showExperimentalNativeDialog = false
                                        writeWindowManager(WindowManagerSelection.DEXTOP_NATIVE)
                                    },
                                ) {
                                    Text("Try it anyway")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showExperimentalNativeDialog = false }) {
                                    Text("Never mind")
                                }
                            },
                        )
                    }
                }
            }
        }
        setContentView(root)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("initial_page")?.let { activeTab = resolveTab(it) }
        if (DextopShortcuts.isStartDisplayAction(this, intent)) {
            handleShortcutToggle(DextopShortcuts.closesAfterStart(intent))
        }
    }

    override fun onResume() {
        super.onResume()
        if (this !is DesktopActivity) {
            instance = this
            phoneTaskId = taskId
        }
        refreshTick++
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        DextopShortcuts.release()
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun handleShortcutToggle(closeAfter: Boolean) {
        if (MirrorService.isActive()) {
            stopDesktopSession()
            if (closeAfter) finish()
        } else {
            val (w, h, dpi) = currentResolutionConfig()
            startDesktopSession(w, h, dpi) {
                if (closeAfter) finish()
            }
        }
    }

    private fun loadInstalledAppsAsync() {
        bgExecutor.execute {
            val pm = packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(query, 0) }.getOrDefault(emptyList())
            val list = resolved.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                LaunchableApp(pkg, label)
            }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
            runOnUiThread { installedApps = list }
        }
    }

    private fun shizukuStatus(): Pair<Boolean, Boolean> {
        val binder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binder && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return binder to granted
    }

    private fun isShizukuInstalled(): Boolean =
        runCatching { packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true }.getOrDefault(false)

    private fun hasSecureSettingsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun isAccessibilityServiceEnabled(): Boolean {
        val component = ComponentName(this, MirrorService::class.java).flattenToString()
        val current = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return current.split(':').any {
            it.isNotBlank() && ComponentName.unflattenFromString(it)?.flattenToString() == component
        }
    }

    private fun hasAllCorePermissions(): Boolean {
        val (_, shizukuOk) = shizukuStatus()
        return shizukuOk && hasSecureSettingsPermission() && Settings.canDrawOverlays(this)
    }

    private fun requestShizukuPermission() {
        val (binder, granted) = shizukuStatus()
        if (granted) {
            statusMessage = "Shizuku is already good to go."
            return
        }
        if (!binder) {
            statusMessage = "Wake up Shizuku first, then hop back here."
            runCatching {
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
            }
            return
        }
        runCatching { Shizuku.requestPermission(shizukuPermissionCode) }.onFailure {
            statusMessage = "Couldn't ask Shizuku for permission: ${it.message}"
        }
    }

    private fun grantSecureSettingsBlocking(): Result<Unit> {
        if (!hasSecureSettingsPermission()) {
            val command = PrivilegedAccess("VdexCompose").execute(
                "pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS,
            )
            val blockedByDevice = "android.permission.GRANT_RUNTIME_PERMISSIONS" in command.error ||
                "android.permission.GRANT_RUNTIME_PERMISSIONS" in command.output
            if (!command.succeeded) {
                val reason = if (blockedByDevice) {
                    "Your phone is blocking this. Turn on Disable Permission Monitoring in Developer Options so Shizuku can grant it."
                } else {
                    command.error.ifBlank { "Shizuku couldn't flip WRITE_SECURE_SETTINGS on." }
                }
                return Result.failure(IllegalStateException(reason))
            }
        }
        if (BuildConfig.DISTRIBUTION_CHANNEL == "github" && hasSecureSettingsPermission() && !isAccessibilityServiceEnabled()) {
            runCatching {
                val component = ComponentName(this, MirrorService::class.java).flattenToString()
                val services = Settings.Secure.getString(
                    contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty().split(':').filter { it.isNotBlank() }.toMutableSet()
                if (services.add(component)) {
                    Settings.Secure.putString(
                        contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        services.joinToString(":"),
                    )
                    Settings.Secure.putInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                }
            }
        }
        return Result.success(Unit)
    }

    private fun grantSecureSettingsAsync() {
        val (binder, granted) = shizukuStatus()
        if (!binder || !granted) {
            requestShizukuPermission()
            return
        }
        statusMessage = "Asking Shizuku to unlock secure settings..."
        bgExecutor.execute {
            val res = grantSecureSettingsBlocking()
            runOnUiThread {
                res.onSuccess {
                    statusMessage = "All good. Secure settings and Accessibility are set."
                }.onFailure { err ->
                    statusMessage = err.message ?: "Couldn't unlock secure settings."
                }
                refreshTick++
            }
        }
    }

    private fun grantNotificationAccessAsync() {
        val (binder, granted) = shizukuStatus()
        if (binder && granted) {
            bgExecutor.execute {
                val comp = DextopNotificationListener.component(this).flattenToString()
                val res = PrivilegedAccess("VdexCompose").execute("cmd", "notification", "allow_listener", comp)
                DextopNotificationListener.requestRebindIfNeeded(this)
                runOnUiThread {
                    if (res.succeeded) {
                        statusMessage = "Notifications hooked up via Shizuku."
                    } else {
                        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }
                    refreshTick++
                }
            }
        } else {
            DextopNotificationListener.requestRebindIfNeeded(this)
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
    }

    private fun resolutionPresets(): List<Triple<String, Pair<Int, Int>, Int>> {
        val dm = resources.displayMetrics
        val nativeW = maxOf(dm.widthPixels, dm.heightPixels)
        val nativeH = minOf(dm.widthPixels, dm.heightPixels)
        val nativeDpi = dm.densityDpi
        return listOf(
            Triple("Native (${nativeW}x${nativeH})", nativeW to nativeH, nativeDpi),
            Triple("1920x1200 (16:10)", 1920 to 1200, 240),
            Triple("1920x1080 (16:9)", 1920 to 1080, 240),
            Triple("2560x1600 (HiDPI)", 2560 to 1600, 320),
            Triple("1600x1000 (Compact)", 1600 to 1000, 213),
            Triple("1280x800 (Performance)", 1280 to 800, 180),
        )
    }

    private fun currentResolutionConfig(): Triple<Int, Int, Int> {
        val presets = resolutionPresets()
        val cPrefs = composePrefs()
        val idx = cPrefs.getInt("res_preset", 0).coerceIn(0, presets.lastIndex)
        val p = presets[idx]
        val dpi = cPrefs.getInt("custom_dpi", p.third).coerceIn(140, 480)
        return Triple(p.second.first, p.second.second, dpi)
    }

    private fun readWindowManager(): String = WindowManagerSelection.current(this)

    private fun requestWindowManagerChange(mode: String) {
        if (mode == WindowManagerSelection.DEXTOP_NATIVE && readWindowManager() != WindowManagerSelection.DEXTOP_NATIVE) {
            showExperimentalNativeDialog = true
            return
        }
        writeWindowManager(mode)
    }

    private fun writeWindowManager(mode: String) {
        flutterPrefs().edit().putString("flutter.window_manager", mode).apply()
        if (MirrorService.isActive()) {
            MirrorService.updateWindowManager()
        }
        refreshTick++
    }

    private fun startDesktopSession(width: Int, height: Int, density: Int, onStarted: (() -> Unit)? = null) {
        val (binder, granted) = shizukuStatus()
        if (!binder || !granted) {
            statusMessage = if (!binder) "Start Shizuku first, then try again."
            else "Give Vdex the okay in Shizuku first."
            requestShizukuPermission()
            return
        }
        if (startingSession) return
        startingSession = true
        statusMessage = "Waking up Vdex (${width}x${height} @ ${density} dpi)..."
        val secureDisplay = flutterPrefs().getBoolean("flutter.secure_display", false)
        rememberOrientation()

        val persistedCompile = VdexAssetCache.hasPersistedCompile(this, width, height, density)
        val needsCompile = !VdexAssetCache.isCompiledFor(width, height, density) && !persistedCompile
        if (persistedCompile && !VdexAssetCache.isCompiledFor(width, height, density)) {
            bgExecutor.execute { VdexAssetCache.precompileAllBlocking(this, width, height, density) }
        }
        val needsSecure = !hasSecureSettingsPermission()
        // Fast-path: already compiled for this exact screen size & permission granted -> instant launch!
        if (!needsCompile && !needsSecure) {
            launchMirror(width, height, density, secureDisplay, onStarted)
            return
        }
        if (needsCompile) {
            statusMessage = "Warming up icons and animations for ${width}x${height}..."
        }
        bgExecutor.execute {
            if (needsSecure) {
                val grantResult = grantSecureSettingsBlocking()
                if (grantResult.isFailure) {
                    runOnUiThread {
                        startingSession = false
                        statusMessage = grantResult.exceptionOrNull()?.message
                            ?: "Couldn't unlock secure settings."
                        refreshTick++
                    }
                    return@execute
                }
            }
            if (needsCompile) {
                VdexAssetCache.precompileAllBlocking(this, width, height, density) { msg ->
                    runOnUiThread { statusMessage = msg }
                }
                if (!VdexPerfBoost.isAotCompiled(this)) {
                    runOnUiThread { statusMessage = "Tuning things up for first launch..." }
                    VdexPerfBoost.compileAotBlocking(this, PrivilegedAccess("VdexStartAot"), "speed-profile")
                }
            }
            runOnUiThread {
                statusMessage = "Waking up Vdex (${width}x${height} @ ${density} dpi)..."
                launchMirror(width, height, density, secureDisplay, onStarted)
            }
        }
    }

    private fun launchMirror(width: Int, height: Int, density: Int, secure: Boolean, onStarted: (() -> Unit)?) {
        MirrorService.launch(
            context = this,
            width = width,
            height = height,
            density = density,
            secure = secure,
            decorations = true,
        ) { outcome ->
            runOnUiThread {
                startingSession = false
                outcome.onSuccess {
                    statusMessage = "Vdex is up and running."
                    refreshTick++
                    onStarted?.invoke()
                }.onFailure { err ->
                    statusMessage = "Couldn't start Vdex: ${err.message ?: "something went sideways"}"
                    refreshTick++
                }
            }
        }
    }

    private fun stopDesktopSession() {
        MirrorService.stopActive()
        statusMessage = "Vdex stopped. See you next time."
        refreshTick++
    }

    private fun restartDesktopSession() {
        val (w, h, dpi) = currentResolutionConfig()
        MirrorService.stopActive()
        statusMessage = "Give it a sec, restarting Vdex..."
        window.decorView.postDelayed({
            startDesktopSession(w, h, dpi)
        }, 420L)
    }

    private fun resumeDesktopSession() {
        when {
            MirrorService.isPausedForAndroid() -> {
                MirrorService.resumeFromTemporaryAndroid()
                systemPromptActive = false
                statusMessage = "Back in Vdex."
            }
            systemPromptActive -> {
                MirrorService.restoreFromSystemDialog()
                systemPromptActive = false
                statusMessage = "Back in Vdex."
            }
            MirrorService.isActive() -> {
                val (w, h, dpi) = currentResolutionConfig()
                startDesktopSession(w, h, dpi)
            }
        }
    }

    private fun loadWorkspaces(): List<SavedWorkspace> {
        val raw = flutterPrefs().getString("flutter.workspaces", "[]") ?: "[]"
        val out = mutableListOf<SavedWorkspace>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "ws_$i")
                val name = obj.optString("name", "Workspace ${i + 1}")
                val layout = obj.optString("layout", "two_columns")
                val appsObj = obj.optJSONObject("apps")
                val apps = linkedMapOf<String, String>()
                if (appsObj != null) {
                    val keys = appsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = appsObj.optString(k, "")
                        if (v.isNotBlank()) apps[k] = v
                    }
                }
                out += SavedWorkspace(id, name, layout, apps)
            }
        }
        return out
    }

    private fun saveWorkspaces(list: List<SavedWorkspace>) {
        val arr = JSONArray()
        list.forEach { ws ->
            val obj = JSONObject()
            obj.put("id", ws.id)
            obj.put("name", ws.name)
            obj.put("layout", ws.layout)
            val appsObj = JSONObject()
            ws.apps.forEach { (pos, pkg) -> appsObj.put(pos, pkg) }
            obj.put("apps", appsObj)
            arr.put(obj)
        }
        flutterPrefs().edit().putString("flutter.workspaces", arr.toString()).apply()
        refreshTick++
    }

    private fun launchWorkspace(ws: SavedWorkspace) {
        flutterPrefs().edit().putString("flutter.last_workspace_id", ws.id).apply()
        val runApps = {
            var delayMs = 120L
            ws.apps.forEach { (pos, pkg) ->
                window.decorView.postDelayed({
                    MirrorService.launchPackageAt(pkg, pos)
                }, delayMs)
                delayMs += 180L
            }
            statusMessage = "Opened \"${ws.name}\"."
            refreshTick++
        }
        if (MirrorService.isActive()) {
            runApps()
        } else {
            val (w, h, dpi) = currentResolutionConfig()
            startDesktopSession(w, h, dpi) { runApps() }
        }
    }

    private fun completeSetup() {
        flutterPrefs().edit().putBoolean("flutter.setup_completed", true).apply()
        showSetupWizard = false
        val (w, h, dpi) = currentResolutionConfig()
        if (!VdexAssetCache.isCompiledFor(w, h, dpi)) {
            bgExecutor.execute {
                runCatching { VdexAssetCache.precompileAllBlocking(this, w, h, dpi) }
            }
        }
        refreshTick++
    }

    // region First-launch intro & permissions

    @Composable
    private fun SetupWizardScreen(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        var introDone by remember { mutableStateOf(false) }
        var iconMovedUp by remember { mutableStateOf(false) }
        var showTitle by remember { mutableStateOf(false) }
        var step by remember { mutableIntStateOf(0) }
        val totalSteps = 2

        LaunchedEffect(Unit) {
            delay(420L)
            iconMovedUp = true
            delay(260L)
            showTitle = true
            delay(1050L)
            introDone = true
        }

        LaunchedEffect(introDone, step) {
            if (introDone) {
                while (true) {
                    delay(1200L)
                    refreshTick++
                }
            }
        }

        Surface(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = colors.surfaceContainerLow,
        ) {
            AnimatedContent(
                targetState = introDone,
                transitionSpec = { AospMotion.subPageTransition() },
                label = "vdex-setup-phase",
            ) { showPerms ->
                if (!showPerms) {
                    val iconOffsetY by animateDpAsState(
                        targetValue = if (iconMovedUp) (-28).dp else 0.dp,
                        animationSpec = spring(
                            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
                        ),
                        label = "vdex-intro-icon-y",
                    )
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            VdexAppLogo(
                                size = 84.dp,
                                tint = colors.primary,
                                modifier = Modifier.offset(y = iconOffsetY),
                            )
                            AnimatedVisibility(
                                visible = showTitle,
                                enter = fadeIn() + slideInVertically { it / 2 },
                            ) {
                                Text(
                                    "Vdex",
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = colors.onSurface,
                                    modifier = Modifier.offset(y = (-8).dp),
                                )
                            }
                        }
                    }
                } else {
                    val shizukuInstalled = isShizukuInstalled()
                    val (binder, shizukuOk) = shizukuStatus()
                    val secureOk = hasSecureSettingsPermission()
                    val overlayOk = Settings.canDrawOverlays(this@MainActivity)
                    val notifOk = DextopNotificationListener.isConnected()
                    val a11yOk = isAccessibilityServiceEnabled()

                    val progress by animateFloatAsState(
                        targetValue = (step + 1) / totalSteps.toFloat(),
                        animationSpec = spring(
                            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
                        ),
                        label = "setup-progress",
                    )

                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier
                                .widthIn(max = 640.dp)
                                .fillMaxSize()
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "Step ${step + 1} of $totalSteps",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.primary,
                                    )
                                    TextButton(onClick = { completeSetup() }) {
                                        Text("Skip for now")
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                    color = colors.primary,
                                    trackColor = colors.surfaceContainerHighest,
                                )
                            }

                            Box(
                                Modifier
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
                                        when (activeStep) {
                                            0 -> {
                                                SetupHeroHeader(
                                                    symbol = "bolt",
                                                    title = "Hook up Shizuku",
                                                    subtitle = "Start Shizuku with Wireless debugging, then give Vdex the nod.",
                                                )
                                                BookGroup(
                                                    title = "First up",
                                                    rows = listOf(
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Get Shizuku",
                                                                summary = if (shizukuInstalled) "Installed and ready" else "Grab it so Vdex can run without root",
                                                                symbol = "open_in_new",
                                                                done = shizukuInstalled,
                                                                actionLabel = "Get",
                                                                shape = shape,
                                                                onClick = {
                                                                    runCatching {
                                                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                                                                    }
                                                                },
                                                            )
                                                        },
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Wake up Shizuku",
                                                                summary = if (binder) "Awake and listening" else "Open Shizuku, pair it, and hit Start",
                                                                symbol = "play_arrow",
                                                                done = binder,
                                                                actionLabel = "Open",
                                                                shape = shape,
                                                                onClick = {
                                                                    runCatching {
                                                                        packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
                                                                    }
                                                                },
                                                            )
                                                        },
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Let Vdex talk to it",
                                                                summary = if (shizukuOk) "We're in" else "Allow Vdex in Shizuku",
                                                                symbol = "vpn_key",
                                                                done = shizukuOk,
                                                                actionLabel = "Allow",
                                                                shape = shape,
                                                                onClick = { requestShizukuPermission() },
                                                            )
                                                        },
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Unlock secure settings",
                                                                summary = if (secureOk) "All good" else "Lets Shizuku flip the switch for you",
                                                                symbol = "shield",
                                                                done = secureOk,
                                                                actionLabel = "Unlock",
                                                                shape = shape,
                                                                onClick = { grantSecureSettingsAsync() },
                                                            )
                                                        },
                                                    ),
                                                )
                                            }

                                            else -> {
                                                SetupHeroHeader(
                                                    symbol = "shield",
                                                    title = "A few Android switches",
                                                    subtitle = "Just enough access to draw the dock, show notifications, and catch shortcuts.",
                                                )
                                                BookGroup(
                                                    title = "Android permissions",
                                                    rows = listOf(
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Draw over other apps",
                                                                summary = if (overlayOk) "All good" else "Needed for the taskbar, app menu, and shade",
                                                                symbol = "desktop_windows",
                                                                done = overlayOk,
                                                                actionLabel = "Allow",
                                                                shape = shape,
                                                                onClick = {
                                                                    runCatching {
                                                                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                                                    }
                                                                },
                                                            )
                                                        },
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Read notifications",
                                                                summary = if (notifOk) "Connected" else "Puts alerts and music controls in the shade",
                                                                symbol = "notifications",
                                                                done = notifOk,
                                                                actionLabel = "Turn on",
                                                                shape = shape,
                                                                onClick = { grantNotificationAccessAsync() },
                                                            )
                                                        },
                                                        { shape ->
                                                            SetupStepRow(
                                                                title = "Accessibility service",
                                                                summary = if (a11yOk) "Turned on" else "Catches desktop gestures and keyboard combos",
                                                                symbol = "accessibility_new",
                                                                done = a11yOk,
                                                                actionLabel = "Turn on",
                                                                shape = shape,
                                                                onClick = {
                                                                    if (shizukuOk && !secureOk) grantSecureSettingsAsync()
                                                                    else runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            }
                                        }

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
                                    }
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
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
                                    step == 0 && (!shizukuOk || !secureOk) -> {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(onClick = { step = 1 }) { Text("Next") }
                                            Button(
                                                onClick = {
                                                    when {
                                                        !shizukuInstalled -> runCatching {
                                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                                                        }
                                                        !binder -> runCatching {
                                                            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
                                                        }
                                                        !shizukuOk -> requestShizukuPermission()
                                                        else -> grantSecureSettingsAsync()
                                                    }
                                                },
                                                shape = RoundedCornerShape(20.dp),
                                            ) {
                                                Text(
                                                    when {
                                                        !shizukuInstalled -> "Get Shizuku"
                                                        !binder -> "Open Shizuku"
                                                        !shizukuOk -> "Allow Shizuku"
                                                        else -> "Unlock settings"
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    step == 0 -> Button(onClick = { step = 1 }, shape = RoundedCornerShape(20.dp)) {
                                        Text("Next")
                                    }
                                    else -> Button(onClick = { completeSetup() }, shape = RoundedCornerShape(20.dp)) {
                                        Text("Let's go")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SetupHeroHeader(symbol: String, title: String, subtitle: String) {
        val colors = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Sym(symbol, colors.onPrimaryContainer, 30.dp, filled = true)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun SetupStepRow(
        title: String,
        summary: String,
        symbol: String,
        done: Boolean,
        actionLabel: String,
        shape: Shape,
        onClick: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        BookListItem(
            title = title,
            summary = summary,
            symbol = symbol,
            shape = shape,
            onClick = onClick,
        ) {
            if (done) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("check", colors.onPrimaryContainer, 18.dp, filled = true)
                }
            } else {
                FilledTonalButton(onClick = onClick, shape = RoundedCornerShape(16.dp)) {
                    Text(actionLabel)
                }
            }
        }
    }

    // endregion

    // region Main Vdex Settings Shell

    @Composable
    private fun VdexAppLogo(
        size: Dp,
        tint: Color = MaterialTheme.colorScheme.primary,
        modifier: Modifier = Modifier,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_monochrome),
            contentDescription = "Vdex",
            tint = tint,
            modifier = modifier.size(size),
        )
    }

    @Composable
    private fun ReturnToVdexScreen(detail: String) {
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.fillMaxSize().background(colors.surface).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(colors.surfaceContainer)
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                VdexAppLogo(68.dp, tint = colors.primary)
                Row(
                    Modifier.clip(CircleShape).background(colors.primaryContainer)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Sym("bolt", colors.onPrimaryContainer, 16.dp, filled = true)
                    Text("Still running in the back", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                }
                Text(
                    "Head back to Vdex",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                )
                Text(
                    detail.ifBlank { "Android popped a dialog up front. Your desktop is still waiting right where you left it." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        systemPromptActive = false
                        systemPromptDetail = ""
                        if (MirrorService.isPausedForAndroid()) MirrorService.resumeFromTemporaryAndroid() else MirrorService.restoreFromSystemDialog()
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = CircleShape,
                ) {
                    Sym("desktop_windows", colors.onPrimary, 20.dp, filled = true)
                    Spacer(Modifier.width(10.dp))
                    Text("Jump back in", style = MaterialTheme.typography.titleSmall)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = { systemPromptActive = false },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = CircleShape,
                    ) {
                        Sym("settings", colors.onSecondaryContainer, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Settings", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            systemPromptActive = false
                            systemPromptDetail = ""
                            MirrorService.stopActive()
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = CircleShape,
                    ) {
                        Sym("power_settings_new", colors.error, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Stop Vdex", color = colors.error, maxLines = 1)
                    }
                }
            }
        }
    }

    @Composable
    private fun VdexAospSettingsRoot(revision: Int) {
        val colors = MaterialTheme.colorScheme
        val selected = activeTab
        var search by remember { mutableStateOf("") }
        var liveActive by remember { mutableStateOf(MirrorService.isActive()) }
        var liveStopping by remember { mutableStateOf(MirrorService.isStopping()) }
        var liveFps by remember { mutableIntStateOf(0) }

        LaunchedEffect(Unit) {
            while (true) {
                val nowActive = MirrorService.isActive()
                val nowStopping = MirrorService.isStopping()
                if (nowActive != liveActive || nowStopping != liveStopping) {
                    liveActive = nowActive
                    liveStopping = nowStopping
                    refreshTick++
                }
                liveFps = if (nowActive) MirrorService.measuredFps().roundToInt() else 0
                delay(1500L)
            }
        }

        val categories = remember {
            listOf(
                SettingsCategory("vdex", "Vdex", "Session, shell mode, quick stuff", "desktop_windows"),
                SettingsCategory("display", "Display", "Size, sharpness, rotation", "desktop_windows"),
                SettingsCategory("appearance", "Look & feel", "Scale, corners, icon packs", "palette"),
                SettingsCategory("taskbar", "Taskbar & bar", "Dock, clock, top bar", "dock_to_bottom"),
                SettingsCategory("input", "Input & play", "Mouse, gestures, pen, games", "tune"),
                SettingsCategory("permissions", "Permissions", "Shizuku, overlays, access", "shield"),
                SettingsCategory("advanced", "Extras", "Foldables, cast, odd toggles", "tune"),
                SettingsCategory("about", "About", "Who made this and credits", "info"),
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
                                VdexAppLogo(32.dp, tint = colors.primary)
                                Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                            }
                            SearchPill(search, { search = it }, "Find a setting...")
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
                                        leadingIcon = if (cat.id == "vdex") ({
                                            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                                VdexAppLogo(
                                                    size = 28.dp,
                                                    tint = if (selected == "vdex") colors.primary else colors.onSurfaceVariant,
                                                )
                                            }
                                        }) else null,
                                        onClick = { activeTab = cat.id },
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
                            DetailPane(selected, liveActive, liveStopping, liveFps, revision)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VdexAppLogo(30.dp, tint = colors.primary)
                            Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                        }
                        LazyRow(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(categories, key = { it.id }) { cat ->
                                val active = selected == cat.id
                                Box(
                                    Modifier.height(40.dp).clip(CircleShape)
                                        .background(if (active) colors.primaryContainer else colors.surfaceContainerHigh)
                                        .clickable { activeTab = cat.id }
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (cat.id == "vdex") {
                                            VdexAppLogo(20.dp, tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                                        } else {
                                            Sym(cat.symbol, if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, 18.dp, filled = active)
                                        }
                                        if (active) {
                                            Text(cat.title, style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
                                        }
                                    }
                                }
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(12.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(colors.surface),
                        ) {
                            DetailPane(selected, liveActive, liveStopping, liveFps, revision)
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
            "vdex" -> c.primaryContainer to c.onPrimaryContainer
            "display" -> c.primaryContainer to c.onPrimaryContainer
            "appearance" -> c.secondaryContainer to c.onSecondaryContainer
            "taskbar" -> c.primaryContainer to c.onPrimaryContainer
            "input" -> c.tertiaryContainer to c.onTertiaryContainer
            "permissions" -> c.tertiaryContainer to c.onTertiaryContainer
            else -> c.surfaceContainerHighest to c.onSurfaceVariant
        }
    }

    @Composable
    private fun DetailPane(selected: String, liveActive: Boolean, liveStopping: Boolean, liveFps: Int, revision: Int) {
        val colors = MaterialTheme.colorScheme
        AnimatedContent(
            targetState = selected,
            transitionSpec = { AospMotion.subPageTransition() },
            label = "vdex-settings-page",
        ) { page ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val title = when (page) {
                    "vdex" -> "Vdex"
                    "display" -> "Display"
                    "appearance" -> "Look & feel"
                    "taskbar" -> "Taskbar & bar"
                    "input" -> "Input & play"
                    "permissions" -> "Permissions"
                    "about" -> "About"
                    else -> "Extras"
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
                    "vdex" -> VdexHomePage(liveActive, liveStopping, liveFps, revision)
                    "display" -> DisplayPage(revision)
                    "appearance" -> AppearancePage(revision)
                    "taskbar" -> TaskbarPage(revision)
                    "input" -> InputPage(revision)
                    "permissions" -> PermissionsPage(revision)
                    "about" -> VdexAboutContent(this@MainActivity) { url ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                    else -> AdvancedPage(revision)
                }
            }
        }
    }

    // endregion

    // region Vdex Home Page

    @Composable
    private fun VdexHomePage(liveActive: Boolean, liveStopping: Boolean, liveFps: Int, revision: Int) {
        val colors = MaterialTheme.colorScheme
        val (w, h, dpi) = remember(revision) { currentResolutionConfig() }
        val wmMode = readWindowManager()
        val permsReady = hasAllCorePermissions()
        var externalMode by remember(revision) {
            mutableStateOf(flutterPrefs().getString("flutter.external_display_mode", "off") ?: "off")
        }

        val heroBg by animateColorAsState(
            targetValue = when {
                !permsReady -> colors.errorContainer.copy(alpha = 0.55f)
                liveActive -> colors.primaryContainer
                else -> colors.surfaceContainerHigh
            },
            animationSpec = spring(
                dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
            ),
            label = "vdex-hero-bg",
        )
        val heroFg = when {
            !permsReady -> colors.onErrorContainer
            liveActive -> colors.onPrimaryContainer
            else -> colors.onSurface
        }
        val heroSub = heroFg.copy(alpha = 0.8f)

        val heroIconSymbol = when {
            !permsReady -> "gpp_maybe"
            startingSession || liveStopping -> "sync"
            systemPromptActive -> "pause_circle"
            liveActive -> "desktop_windows"
            else -> "power_settings_new"
        }
        val heroIconBg by animateColorAsState(
            targetValue = when {
                !permsReady -> colors.error
                startingSession || liveStopping -> colors.tertiaryContainer
                systemPromptActive -> colors.secondaryContainer
                liveActive -> colors.primary
                else -> colors.surfaceContainerHighest
            },
            label = "vdex-hero-icon-bg",
        )
        val heroIconFg by animateColorAsState(
            targetValue = when {
                !permsReady -> colors.onError
                startingSession || liveStopping -> colors.onTertiaryContainer
                systemPromptActive -> colors.onSecondaryContainer
                liveActive -> colors.onPrimary
                else -> colors.onSurfaceVariant
            },
            label = "vdex-hero-icon-fg",
        )

        val modeLabel = when (wmMode) {
            WindowManagerSelection.DEXTOP_NATIVE -> "Vbook Native"
            WindowManagerSelection.SYSTEM -> "System DeX"
            else -> "Vbook"
        }
        val stateTitle = when {
            !permsReady -> "Needs permissions first"
            startingSession -> "Waking up Vdex..."
            liveStopping -> "Packing up Vdex..."
            systemPromptActive -> "Paused for Android"
            liveActive -> "Vdex is running"
            else -> "Vdex Desktop"
        }
        val fpsSuffix = if (liveActive && liveFps > 0) " · ${liveFps} fps" else ""
        val stateSummary = when {
            !permsReady -> "Shizuku or overlay access is still missing"
            systemPromptActive && systemPromptDetail.isNotBlank() -> "$systemPromptDetail · Tap Resume when done"
            liveActive -> "$modeLabel · ${w}x${h} @ ${dpi} dpi$fpsSuffix"
            else -> "Standing by · $modeLabel · ${w}x${h} @ ${dpi} dpi"
        }

        @OptIn(ExperimentalLayoutApi::class)
        @Composable
        fun SessionActions() {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!permsReady) {
                    FilledTonalButton(onClick = { showSetupWizard = true }, shape = RoundedCornerShape(20.dp)) {
                        Sym("shield", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Fix perms")
                    }
                }
                if (liveActive) {
                    FilledTonalButton(onClick = { resumeDesktopSession() }, shape = RoundedCornerShape(20.dp)) {
                        Sym("open_in_new", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Jump in")
                    }
                    FilledTonalButton(onClick = { restartDesktopSession() }, shape = RoundedCornerShape(20.dp)) {
                        Sym("refresh", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Restart")
                    }
                    Button(
                        onClick = { stopDesktopSession() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Sym("power_settings_new", colors.onError, 18.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = { startDesktopSession(w, h, dpi) },
                        enabled = !startingSession && !liveStopping,
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        if (startingSession) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.onPrimary,
                            )
                        } else {
                            Sym("play_arrow", colors.onPrimary, 18.dp, filled = true)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (startingSession) "Starting..." else "Start desktop")
                    }
                }
            }
        }

        @Composable
        fun HeroStateBadge() {
            Box(
                Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(heroIconBg),
                contentAlignment = Alignment.Center,
            ) {
                Sym(heroIconSymbol, heroIconFg, 28.dp, filled = liveActive || !permsReady || systemPromptActive)
            }
        }

        BoxWithConstraints(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
                .background(heroBg)
                .padding(22.dp),
        ) {
            val wideHero = maxWidth >= 520.dp
            if (wideHero) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    HeroStateBadge()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stateTitle, style = MaterialTheme.typography.titleLarge, color = heroFg)
                        Text(stateSummary, style = MaterialTheme.typography.bodySmall, color = heroSub)
                        if (startingSession || liveStopping) {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            )
                        }
                    }
                    SessionActions()
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        HeroStateBadge()
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stateTitle, style = MaterialTheme.typography.titleLarge, color = heroFg)
                            Text(stateSummary, style = MaterialTheme.typography.bodySmall, color = heroSub)
                        }
                    }
                    SessionActions()
                }
            }
        }

        BookGroup(
            title = "How windows run",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Shell mode", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val modes = listOf(
                            WindowManagerSelection.DEXTOP_BOOK to "Vbook",
                            WindowManagerSelection.DEXTOP_NATIVE to "Native (Exp.)",
                            WindowManagerSelection.SYSTEM to "System DeX",
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            modes.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = wmMode == key,
                                    onClick = { requestWindowManagerChange(key) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size),
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                        Text(
                            when (wmMode) {
                                WindowManagerSelection.DEXTOP_NATIVE -> "Uses Android's own freeform windows with the Vdex dock on top. Expect quirks."
                                WindowManagerSelection.SYSTEM -> "Lets Samsung DeX or stock Android handle windows."
                                else -> "The sweet spot: each app gets its own 90 Hz virtual display and Vdex chrome."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                },
            ),
        )

        BookGroup(
            title = "Monitors & shortcuts",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("External monitor", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val extModes = listOf("off" to "Off", "mirror" to "Mirror", "extend" to "Extend", "external" to "External")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            extModes.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = externalMode == key,
                                    onClick = {
                                        externalMode = key
                                        flutterPrefs().edit().putString("flutter.external_display_mode", key).apply()
                                        if (MirrorService.isActive()) {
                                            MirrorService.setExternalDisplay(key) { applied ->
                                                runOnUiThread {
                                                    statusMessage = "External monitor set to $applied."
                                                }
                                            }
                                        }
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, extModes.size),
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookListItem(
                        title = "Pin a home screen toggle",
                        summary = "Drop a one-tap Vdex shortcut onto your launcher",
                        symbol = "keep",
                        shape = shape,
                        onClick = {
                            DextopShortcuts.requestPin(this) { pinned, err ->
                                runOnUiThread {
                                    statusMessage = when {
                                        err != null -> err
                                        pinned == true -> "Shortcut dropped onto your home screen."
                                        else -> "Sent the shortcut request to your launcher."
                                    }
                                }
                            }
                        },
                    ) {}
                },
                { shape ->
                    BookListItem(
                        title = "Unstick phone navigation",
                        summary = "Bring back your normal Android nav bar and gestures if they ever get stuck",
                        symbol = "refresh",
                        shape = shape,
                        onClick = {
                            MirrorService.restorePhoneNavigation(this)
                            statusMessage = "Phone navigation is back to normal."
                        },
                    ) {}
                },
            ),
        )
    }

    // endregion

    // region Display, Look & feel, Taskbar, Input, Permissions, Extras

    @Composable
    private fun DisplayPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val cPrefs = remember { composePrefs() }
        val fPrefs = remember { flutterPrefs() }
        val presets = remember { resolutionPresets() }
        var presetIdx by remember { mutableIntStateOf(cPrefs.getInt("res_preset", 0).coerceIn(0, presets.lastIndex)) }
        var customDpi by remember { mutableIntStateOf(cPrefs.getInt("custom_dpi", presets[presetIdx].third).coerceIn(140, 480)) }
        var orientationMode by remember { mutableStateOf(fPrefs.getString("flutter.home_orientation_mode", "landscape") ?: "landscape") }
        var secureDisplay by remember { mutableStateOf(fPrefs.getBoolean("flutter.secure_display", false)) }
        var keepAwake by remember { mutableStateOf(fPrefs.getBoolean("flutter.keep_awake_during_session", true)) }
        var perfHud by remember { mutableStateOf(fPrefs.getBoolean("flutter.performance_hud", false)) }
        var magPercent by remember {
            mutableIntStateOf(
                (fPrefs.getLong("flutter.desktop_workspace_magnification_percent", 100L).toInt()).coerceIn(75, 150)
            )
        }
        var magnifyWindows by remember { mutableStateOf(fPrefs.getBoolean("flutter.desktop_magnify_windows_with_display", true)) }

        BookGroup(
            title = "Screen size & sharpness",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Sym("desktop_windows", colors.primary, 20.dp, filled = true)
                            Text("Resolution", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        }
                        presets.forEachIndexed { idx, (label, _, dpi) ->
                            val picked = idx == presetIdx
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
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
                                    if (picked) "check_circle" else "desktop_windows",
                                    if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                    18.dp,
                                    filled = picked,
                                )
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (picked) colors.onPrimaryContainer else colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "$dpi dpi",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Sym("tune", colors.primary, 20.dp)
                            Text("Density", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                            Text("$customDpi dpi", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        }
                        Slider(
                            value = customDpi.toFloat(),
                            onValueChange = { customDpi = it.roundToInt() },
                            onValueChangeFinished = { cPrefs.edit().putInt("custom_dpi", customDpi).apply() },
                            valueRange = 140f..480f,
                        )
                    }
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Sym("screen_rotation", colors.primary, 20.dp)
                            Text("Rotation", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        }
                        val options = listOf("auto" to "Auto", "landscape" to "Landscape", "portrait" to "Portrait")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = orientationMode == key,
                                    onClick = {
                                        orientationMode = key
                                        fPrefs.edit().putString("flutter.home_orientation_mode", key).apply()
                                    },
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
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Sym("search", colors.primary, 20.dp)
                            Text("Workspace zoom", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                            Text("$magPercent%", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        }
                        Slider(
                            value = magPercent.toFloat(),
                            onValueChange = { magPercent = (it / 5f).roundToInt() * 5 },
                            onValueChangeFinished = {
                                fPrefs.edit().putLong("flutter.desktop_workspace_magnification_percent", magPercent.toLong()).apply()
                                MirrorService.displayScaleChanged()
                            },
                            valueRange = 75f..150f,
                        )
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Zoom windows too",
                        summary = "Scale open app windows along with the desktop zoom",
                        symbol = "search",
                        checked = magnifyWindows,
                        onChange = {
                            magnifyWindows = it
                            fPrefs.edit().putBoolean("flutter.desktop_magnify_windows_with_display", it).apply()
                            MirrorService.displayScaleChanged()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Protected display",
                        summary = "Mark virtual displays secure so DRM streams actually play",
                        symbol = "shield",
                        checked = secureDisplay,
                        onChange = {
                            secureDisplay = it
                            fPrefs.edit().putBoolean("flutter.secure_display", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Keep screen awake",
                        summary = "Don't doze off while Vdex is open",
                        symbol = "visibility",
                        checked = keepAwake,
                        onChange = {
                            keepAwake = it
                            fPrefs.edit().putBoolean("flutter.keep_awake_during_session", it).apply()
                            MirrorService.setKeepAwake(it)
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "FPS counter",
                        summary = "Show a tiny live frame rate readout on screen",
                        symbol = "tune",
                        checked = perfHud,
                        onChange = {
                            perfHud = it
                            fPrefs.edit().putBoolean("flutter.performance_hud", it).apply()
                            MirrorService.setPerformanceHud(it)
                        },
                        shape = shape,
                    )
                },
            ),
        )
    }

    @Composable
    private fun AppearancePage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        var scale by remember(revision) { mutableIntStateOf(BookStore.displayScale(this)) }
        var dimPercent by remember(revision) { mutableIntStateOf(BookStore.intVal(this, BookStore.WALLPAPER_DIM, 0)) }
        var cornerDp by remember(revision) { mutableIntStateOf(BookStore.intVal(this, BookStore.WINDOW_CORNER_DP, 16)) }
        var inactiveOpacity by remember(revision) { mutableIntStateOf(BookStore.intVal(this, BookStore.INACTIVE_WINDOW_OPACITY, 100)) }
        var activePack by remember(revision) { mutableStateOf(BookStore.string(this, BookStore.ICON_PACK, "")) }
        var installedPacks by remember { mutableStateOf<List<IconPackInfo>>(emptyList()) }

        LaunchedEffect(Unit) {
            bgExecutor.execute {
                val packs = runCatching { IconPackManager.installedPacks(this@MainActivity) }.getOrDefault(emptyList())
                runOnUiThread { installedPacks = packs }
            }
        }

        BookGroup(
            title = "Desktop & windows",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("UI size", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val scales = listOf(0 to "Auto", 85 to "Small", 100 to "Normal", 115 to "Big", 130 to "Huge")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            scales.forEachIndexed { idx, (pct, label) ->
                                SegmentedButton(
                                    selected = scale == pct,
                                    onClick = {
                                        scale = pct
                                        BookStore.setDisplayScale(this@MainActivity, pct)
                                        MirrorService.displayScaleChanged()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, scales.size),
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        Text("Wallpaper dim", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val dims = listOf(0 to "None", 20 to "20%", 40 to "40%", 60 to "60%")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            dims.forEachIndexed { idx, (pct, label) ->
                                SegmentedButton(
                                    selected = dimPercent == pct,
                                    onClick = {
                                        dimPercent = pct
                                        BookStore.setInt(this@MainActivity, BookStore.WALLPAPER_DIM, pct)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, dims.size),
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
                        Text("Window corners", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val corners = listOf(0 to "Sharp", 8 to "Snug", 16 to "Round", 24 to "Pill")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            corners.forEachIndexed { idx, (dpVal, label) ->
                                SegmentedButton(
                                    selected = cornerDp == dpVal,
                                    onClick = {
                                        cornerDp = dpVal
                                        BookStore.setInt(this@MainActivity, BookStore.WINDOW_CORNER_DP, dpVal)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, corners.size),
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
                        Text("Background window fade", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val opacities = listOf(100 to "Solid", 90 to "90%", 80 to "80%", 70 to "70%")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            opacities.forEachIndexed { idx, (pct, label) ->
                                SegmentedButton(
                                    selected = inactiveOpacity == pct,
                                    onClick = {
                                        inactiveOpacity = pct
                                        BookStore.setInt(this@MainActivity, BookStore.INACTIVE_WINDOW_OPACITY, pct)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, opacities.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
            ),
        )

        BookGroup(
            title = "Icon pack",
            rows = buildList {
                add { shape ->
                    val picked = activePack.isBlank()
                    BookListItem(
                        title = "System default",
                        summary = if (picked) "Active" else "Use each app's regular icon",
                        symbol = if (picked) "check_circle" else "apps",
                        shape = shape,
                        onClick = {
                            activePack = ""
                            BookStore.setString(this@MainActivity, BookStore.ICON_PACK, "")
                            MirrorService.reloadPlasmaSettings()
                        },
                    ) {}
                }
                installedPacks.forEach { pack ->
                    add { shape ->
                        val picked = activePack == pack.packageName
                        BookListItem(
                            title = pack.label,
                            summary = if (picked) "Active" else pack.packageName,
                            symbol = if (picked) "check_circle" else "palette",
                            shape = shape,
                            onClick = {
                                activePack = pack.packageName
                                BookStore.setString(this@MainActivity, BookStore.ICON_PACK, pack.packageName)
                                MirrorService.reloadPlasmaSettings()
                            },
                        ) {}
                    }
                }
            },
        )
    }

    @Composable
    private fun TaskbarPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val fPrefs = remember { flutterPrefs() }
        var plasma by remember(revision) { mutableStateOf(PlasmaSettings.load(this)) }
        var alwaysShow by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.ALWAYS_SHOW_TASKBAR, true)) }
        var floating by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DOCK_FLOATING, false)) }
        var autoExpand by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DOCK_AUTO_EXPAND, true)) }
        var dockOpacity by remember(revision) { mutableIntStateOf(BookStore.intVal(this, BookStore.DOCK_OPACITY, 100)) }
        var alignment by remember(revision) { mutableStateOf(BookStore.string(this, BookStore.TASKBAR_ALIGNMENT, "center")) }
        var compact by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_COMPACT, false)) }
        var showLabels by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_LABELS, false)) }
        var showPinned by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_PINNED, true)) }
        var showDesktopBtn by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_DESKTOP_BTN, true)) }
        var showTopBar by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.SHOW_TOP_BAR, true)) }
        var desktopIcons by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DESKTOP_ICONS, true)) }
        var iconSize by remember(revision) { mutableStateOf(BookStore.string(this, BookStore.DESKTOP_ICON_SIZE, "medium")) }
        var liveActivity by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.LIVE_ACTIVITY, true)) }
        var notifIcons by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.NOTIFICATION_ICONS, true)) }
        var clockDate by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.CLOCK_SHOW_DATE, true)) }
        var clockSeconds by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.CLOCK_SHOW_SECONDS, false)) }
        var floatingMenuBtn by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.floating_menu_button", false)) }

        fun setFlag(key: String, value: Boolean) {
            BookStore.setFlag(this, key, value)
            MirrorService.reloadPlasmaSettings()
            refreshTick++
        }

        fun savePlasma(next: PlasmaSettings) {
            plasma = next
            next.save(this)
            MirrorService.reloadPlasmaSettings()
            refreshTick++
        }

        BookGroup(
            title = "Dock & taskbar",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Keep taskbar around",
                        summary = "Don't hide the dock when a window goes full size",
                        symbol = "dock_to_bottom",
                        checked = alwaysShow,
                        onChange = { alwaysShow = it; setFlag(BookStore.ALWAYS_SHOW_TASKBAR, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Floating pill dock",
                        summary = "Float the dock off the bottom edge instead of stretching it",
                        symbol = "palette",
                        checked = floating,
                        onChange = { floating = it; setFlag(BookStore.DOCK_FLOATING, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Stretch dock when maximized",
                        summary = "Snap the floating dock edge-to-edge under maximized windows",
                        symbol = "open_in_full",
                        checked = autoExpand,
                        onChange = { autoExpand = it; setFlag(BookStore.DOCK_AUTO_EXPAND, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Dock alignment", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val aligns = listOf("left" to "Left", "center" to "Center", "right" to "Right")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            aligns.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = alignment == key,
                                    onClick = {
                                        alignment = key
                                        BookStore.setString(this@MainActivity, BookStore.TASKBAR_ALIGNMENT, key)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, aligns.size),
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
                        Text("Dock opacity", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val ops = listOf(60 to "60%", 80 to "80%", 90 to "90%", 100 to "Solid")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            ops.forEachIndexed { idx, (pct, label) ->
                                SegmentedButton(
                                    selected = dockOpacity == pct,
                                    onClick = {
                                        dockOpacity = pct
                                        BookStore.setInt(this@MainActivity, BookStore.DOCK_OPACITY, pct)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, ops.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Slim taskbar",
                        summary = "Tighter icon spacing and a shorter dock",
                        symbol = "tune",
                        checked = compact,
                        onChange = { compact = it; setFlag(BookStore.TASKBAR_COMPACT, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "App names in dock",
                        summary = "Show window titles next to open app icons",
                        symbol = "visibility",
                        checked = showLabels,
                        onChange = { showLabels = it; setFlag(BookStore.TASKBAR_SHOW_LABELS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Pinned apps",
                        summary = "Keep your regulars parked on the taskbar",
                        symbol = "keep",
                        checked = showPinned,
                        onChange = { showPinned = it; setFlag(BookStore.TASKBAR_SHOW_PINNED, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Peek desktop button",
                        summary = "Little corner button to minimize everything at once",
                        symbol = "desktop_windows",
                        checked = showDesktopBtn,
                        onChange = { showDesktopBtn = it; setFlag(BookStore.TASKBAR_SHOW_DESKTOP_BTN, it) },
                        shape = shape,
                    )
                },
            ),
        )

        BookGroup(
            title = "Top bar, clock & desktop",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Top status bar",
                        summary = "Clock, now-playing pill, and system icons up top",
                        symbol = "desktop_windows",
                        checked = showTopBar,
                        onChange = { showTopBar = it; setFlag(BookStore.SHOW_TOP_BAR, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Desktop icons",
                        summary = "Show shortcuts and widgets right on your wallpaper",
                        symbol = "apps",
                        checked = desktopIcons,
                        onChange = { desktopIcons = it; setFlag(BookStore.DESKTOP_ICONS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Desktop icon size", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val sizes = listOf("small" to "Small", "medium" to "Medium", "large" to "Large")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            sizes.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = iconSize == key,
                                    onClick = {
                                        iconSize = key
                                        BookStore.setString(this@MainActivity, BookStore.DESKTOP_ICON_SIZE, key)
                                        MirrorService.reloadPlasmaSettings()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, sizes.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Now playing pill",
                        summary = "Show whatever's playing in the top bar",
                        symbol = "music_note",
                        checked = liveActivity,
                        onChange = { liveActivity = it; setFlag(BookStore.LIVE_ACTIVITY, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Notification icons",
                        summary = "Show unread app icons up in the status bar",
                        symbol = "notifications",
                        checked = notifIcons,
                        onChange = { notifIcons = it; setFlag(BookStore.NOTIFICATION_ICONS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Battery percentage",
                        summary = "Put the exact number next to the battery icon",
                        symbol = "battery_full",
                        checked = plasma.trayBatteryPercent,
                        onChange = { savePlasma(plasma.copy(trayBatteryPercent = it)) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Date in clock",
                        summary = "Show the day and date beside the time",
                        symbol = "calendar_month",
                        checked = clockDate,
                        onChange = { clockDate = it; setFlag(BookStore.CLOCK_SHOW_DATE, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Seconds in clock",
                        summary = "Tick the clock every second",
                        symbol = "schedule",
                        checked = clockSeconds,
                        onChange = { clockSeconds = it; setFlag(BookStore.CLOCK_SHOW_SECONDS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Top-left hot corner",
                        summary = "Bump the cursor into the top-left corner for overview",
                        symbol = "dashboard",
                        checked = plasma.hotCorner,
                        onChange = { savePlasma(plasma.copy(hotCorner = it)) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Floating menu dot",
                        summary = "Keep a tiny quick-menu button floating on screen",
                        symbol = "check_circle",
                        checked = floatingMenuBtn,
                        onChange = {
                            floatingMenuBtn = it
                            fPrefs.edit().putBoolean("flutter.floating_menu_button", it).apply()
                            MirrorService.refreshSdexOverlays()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookListItem(
                        title = "Reset Quick Settings tiles",
                        summary = "Put the shade tiles back to their default lineup",
                        symbol = "refresh",
                        shape = shape,
                        onClick = {
                            BookStore.clearCustomQsTiles(this@MainActivity)
                            MirrorService.reloadPlasmaSettings()
                            statusMessage = "Quick Settings tiles are back to default."
                        },
                    ) {}
                },
            ),
        )
    }

    @Composable
    private fun InputPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val fPrefs = remember { flutterPrefs() }
        var naturalScroll by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.virtual_mouse_natural_scroll", true)) }
        var pointerHaptics by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.pointer_haptics_enabled", true)) }
        var hapticsStrength by remember(revision) { mutableIntStateOf(fPrefs.getLong("flutter.pointer_haptics_strength", 70L).toInt().coerceIn(0, 100)) }
        var penDirect by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.pen_direct_input", true)) }
        var focusFollowsMouse by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.FOCUS_FOLLOWS_MOUSE, false)) }
        var doubleClickTitlebar by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DOUBLE_CLICK_TITLEBAR, true)) }
        var twoFinger by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_two_finger", "right_click") ?: "right_click") }
        var threeFinger by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_three_finger", "menu") ?: "menu") }
        var longPress by remember(revision) { mutableStateOf(fPrefs.getString("flutter.gesture_long_press", "drag") ?: "drag") }
        var gamepad by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_gamepad", false)) }
        var kbHaptics by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.laptop_keyboard_haptics_enabled", true)) }
        var gamingClearRam by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.GAMING_CLEAR_RAM, true)) }
        var gamingBoost by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.GAMING_BOOST_CLOCKS, true)) }
        var gamingCapture by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.GAMING_AUTO_CAPTURE, false)) }

        BookGroup(
            title = "Pointer, pen & windows",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Natural scrolling",
                        summary = "Content moves the same way your fingers do",
                        symbol = "swap_horiz",
                        checked = naturalScroll,
                        onChange = {
                            naturalScroll = it
                            fPrefs.edit().putBoolean("flutter.virtual_mouse_natural_scroll", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Pointer buzz",
                        summary = "Tiny tap feel on clicks and window snaps",
                        symbol = "ring_volume",
                        checked = pointerHaptics,
                        onChange = {
                            pointerHaptics = it
                            fPrefs.edit().putBoolean("flutter.pointer_haptics_enabled", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Buzz strength", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                            Text("$hapticsStrength%", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        }
                        Slider(
                            value = hapticsStrength.toFloat(),
                            onValueChange = { hapticsStrength = it.roundToInt() },
                            onValueChangeFinished = {
                                fPrefs.edit().putLong("flutter.pointer_haptics_strength", hapticsStrength.toLong()).apply()
                            },
                            valueRange = 0f..100f,
                            enabled = pointerHaptics,
                        )
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Direct stylus input",
                        summary = "Send S Pen and stylus strokes straight into desktop apps",
                        symbol = "edit",
                        checked = penDirect,
                        onChange = {
                            penDirect = it
                            fPrefs.edit().putBoolean("flutter.pen_direct_input", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Focus follows mouse",
                        summary = "Bring a window to focus just by hovering over it",
                        symbol = "open_with",
                        checked = focusFollowsMouse,
                        onChange = {
                            focusFollowsMouse = it
                            BookStore.setFlag(this, BookStore.FOCUS_FOLLOWS_MOUSE, it)
                            MirrorService.reloadPlasmaSettings()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Double-click titlebar to maximize",
                        summary = "Pop windows full size and back with a quick double-click",
                        symbol = "expand_less",
                        checked = doubleClickTitlebar,
                        onChange = {
                            doubleClickTitlebar = it
                            BookStore.setFlag(this, BookStore.DOUBLE_CLICK_TITLEBAR, it)
                            MirrorService.reloadPlasmaSettings()
                        },
                        shape = shape,
                    )
                },
            ),
        )

        BookGroup(
            title = "Gestures & controllers",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Two-finger tap", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val opts = listOf("right_click" to "Right click", "scroll" to "Scroll", "none" to "Off")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            opts.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = twoFinger == key,
                                    onClick = {
                                        twoFinger = key
                                        fPrefs.edit().putString("flutter.gesture_two_finger", key).apply()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, opts.size),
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
                        Text("Three-finger swipe", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val opts = listOf("menu" to "Control panel", "home" to "Home", "stop" to "Stop")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            opts.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = threeFinger == key,
                                    onClick = {
                                        threeFinger = key
                                        fPrefs.edit().putString("flutter.gesture_three_finger", key).apply()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, opts.size),
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        Text("Long-press", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val opts = listOf("drag" to "Drag", "right_click" to "Right click", "none" to "Off")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            opts.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = longPress == key,
                                    onClick = {
                                        longPress = key
                                        fPrefs.edit().putString("flutter.gesture_long_press", key).apply()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, opts.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Gamepad passthrough",
                        summary = "Send controller buttons into virtual display apps (experimental)",
                        symbol = "sports_esports",
                        checked = gamepad,
                        onChange = {
                            gamepad = it
                            fPrefs.edit().putBoolean("flutter.experimental_gamepad", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Laptop keyboard buzz",
                        summary = "Light vibration when typing in foldable laptop mode",
                        symbol = "keyboard",
                        checked = kbHaptics,
                        onChange = {
                            kbHaptics = it
                            fPrefs.edit().putBoolean("flutter.laptop_keyboard_haptics_enabled", it).apply()
                        },
                        shape = shape,
                    )
                },
            ),
        )

        BookGroup(
            title = "Game mode",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Free up RAM for games",
                        summary = "Trim background clutter when a fullscreen game kicks off",
                        symbol = "bolt",
                        checked = gamingClearRam,
                        onChange = {
                            gamingClearRam = it
                            BookStore.setFlag(this, BookStore.GAMING_CLEAR_RAM, it)
                            MirrorService.reloadPlasmaSettings()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Boost clocks in games",
                        summary = "Ask Android for sustained performance while playing",
                        symbol = "speed",
                        checked = gamingBoost,
                        onChange = {
                            gamingBoost = it
                            BookStore.setFlag(this, BookStore.GAMING_BOOST_CLOCKS, it)
                            MirrorService.reloadPlasmaSettings()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Auto pointer lock",
                        summary = "Grab the mouse automatically when a game goes fullscreen",
                        symbol = "sports_esports",
                        checked = gamingCapture,
                        onChange = {
                            gamingCapture = it
                            BookStore.setFlag(this, BookStore.GAMING_AUTO_CAPTURE, it)
                            MirrorService.reloadPlasmaSettings()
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
        val secureOk = hasSecureSettingsPermission()
        val a11yOk = isAccessibilityServiceEnabled()
        val overlayOk = Settings.canDrawOverlays(this)
        val notifOk = DextopNotificationListener.isConnected()

        BookGroup(
            title = "What Vdex needs",
            rows = listOf(
                { shape ->
                    SetupStepRow(
                        title = "Shizuku",
                        summary = when {
                            shizukuOk -> "Connected and happy"
                            binder -> "Awake — tap to let Vdex in"
                            else -> "Asleep — tap to open Shizuku"
                        },
                        symbol = "bolt",
                        done = shizukuOk,
                        actionLabel = if (binder) "Allow" else "Open",
                        shape = shape,
                        onClick = { requestShizukuPermission() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Secure settings",
                        summary = if (secureOk) "All good" else "Tap to unlock via Shizuku",
                        symbol = "shield",
                        done = secureOk,
                        actionLabel = "Unlock",
                        shape = shape,
                        onClick = { grantSecureSettingsAsync() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Draw over other apps",
                        summary = if (overlayOk) "Allowed for taskbar, shade, and menus" else "Tap to let Vdex draw its overlays",
                        symbol = "desktop_windows",
                        done = overlayOk,
                        actionLabel = "Allow",
                        shape = shape,
                        onClick = {
                            runCatching {
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            }
                        },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Read notifications",
                        summary = if (notifOk) "Connected for shade alerts and music" else "Tap to turn on via Shizuku or settings",
                        symbol = "notifications",
                        done = notifOk,
                        actionLabel = "Turn on",
                        shape = shape,
                        onClick = { grantNotificationAccessAsync() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Accessibility service",
                        summary = if (a11yOk) "Listening for keyboard shortcuts" else "Tap to open Android Accessibility settings",
                        symbol = "accessibility_new",
                        done = a11yOk,
                        actionLabel = "Open",
                        shape = shape,
                        onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        },
                    )
                },
            ),
        )

        OutlinedButton(onClick = { showSetupWizard = true }, shape = RoundedCornerShape(18.dp)) {
            Text("Run setup again")
        }
    }

    @Composable
    private fun AdvancedPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val fPrefs = remember { flutterPrefs() }
        var foldableAuto by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_auto", true)) }
        var foldableLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_laptop_mode", false)) }
        var forceLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_force_laptop_mode", false)) }
        var samsungDesktop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_samsung_desktop_settings", false)) }

        BookGroup(
            title = "Foldables & odd toggles",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Auto-adjust on fold",
                        summary = "Resize the desktop when you open or close a foldable",
                        symbol = "devices",
                        checked = foldableAuto,
                        onChange = {
                            foldableAuto = it
                            fPrefs.edit().putBoolean("flutter.foldable_auto", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Foldable laptop mode",
                        summary = "Put a virtual keyboard and trackpad on the bottom half",
                        symbol = "computer",
                        checked = foldableLaptop,
                        onChange = {
                            foldableLaptop = it
                            fPrefs.edit().putBoolean("flutter.foldable_laptop_mode", it).apply()
                            MirrorService.updateLaptopModeEnabled(it)
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Force laptop mode",
                        summary = "Let the laptop overlay run even on flat screens",
                        symbol = "auto_awesome",
                        checked = forceLaptop,
                        onChange = {
                            forceLaptop = it
                            fPrefs.edit().putBoolean("flutter.experimental_force_laptop_mode", it).apply()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Samsung desktop tweaks",
                        summary = "Experimental Samsung DeX hooks",
                        symbol = "settings",
                        checked = samsungDesktop,
                        onChange = {
                            samsungDesktop = it
                            fPrefs.edit().putBoolean("flutter.experimental_samsung_desktop_settings", it).apply()
                        },
                        shape = shape,
                    )
                },
            ),
        )

        BookGroup(
            title = "Wireless displays",
            rows = listOf(
                { shape ->
                    BookListItem(
                        title = "Cast & Smart View",
                        summary = "Jump to Android's wireless display screen",
                        symbol = "devices",
                        shape = shape,
                        onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                                .onFailure { statusMessage = "This device doesn't have a wireless display settings screen." }
                        },
                    ) {}
                },
            ),
        )
    }

    // endregion
}
