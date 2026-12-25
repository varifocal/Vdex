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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.Image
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
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.NavCard
import moe.n4tsu.dextop.plasma.PlasmaPerformanceMode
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
    private var sessionSystemBarsHidden = false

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

        val initialTab = intent?.getStringExtra("initial_page") ?: "vdex"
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
                            else -> VdexAospSettingsRoot(initialTab = initialTab, revision = tick)
                        }
                    }

                    if (showExperimentalNativeDialog) {
                        AlertDialog(
                            onDismissRequest = { showExperimentalNativeDialog = false },
                            icon = { Sym("auto_awesome", MaterialTheme.colorScheme.primary, 28.dp, filled = true) },
                            title = { Text("Vbook Native is experimental") },
                            text = {
                                Text(
                                    "Native freeform mode relies on your device's built-in Android freeform windowing. " +
                                        "Some apps, popups, or OEM skins may behave unpredictably compared to Vbook."
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showExperimentalNativeDialog = false
                                        writeWindowManager(WindowManagerSelection.DEXTOP_NATIVE)
                                    },
                                ) {
                                    Text("Use Native")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showExperimentalNativeDialog = false }) {
                                    Text("Cancel")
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
            statusMessage = "Shizuku permission is already granted."
            return
        }
        if (!binder) {
            statusMessage = "Start Shizuku first, then return to Vdex."
            runCatching {
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
            }
            return
        }
        runCatching { Shizuku.requestPermission(shizukuPermissionCode) }.onFailure {
            statusMessage = "Could not request Shizuku permission: ${it.message}"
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
                    "Enable Disable Permission Monitoring in Developer Options so Shizuku can grant WRITE_SECURE_SETTINGS."
                } else {
                    command.error.ifBlank { "Failed to grant WRITE_SECURE_SETTINGS via Shizuku." }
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
        statusMessage = "Granting WRITE_SECURE_SETTINGS via Shizuku..."
        bgExecutor.execute {
            val res = grantSecureSettingsBlocking()
            runOnUiThread {
                res.onSuccess {
                    statusMessage = "Secure settings and Accessibility ready."
                }.onFailure { err ->
                    statusMessage = err.message ?: "Could not grant WRITE_SECURE_SETTINGS."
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
                        statusMessage = "Notification access granted via Shizuku."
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
            statusMessage = if (!binder) "Start Shizuku first before launching Vdex Desktop."
            else "Grant Shizuku permission first."
            requestShizukuPermission()
            return
        }
        if (startingSession) return
        startingSession = true
        statusMessage = "Starting Vdex Desktop (${width}x${height} @ ${density} dpi)..."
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
            statusMessage = "Pre-compiling assets & animations for ${width}x${height}..."
        }
        bgExecutor.execute {
            if (needsSecure) {
                val grantResult = grantSecureSettingsBlocking()
                if (grantResult.isFailure) {
                    runOnUiThread {
                        startingSession = false
                        statusMessage = grantResult.exceptionOrNull()?.message
                            ?: "Could not grant WRITE_SECURE_SETTINGS."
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
                    runOnUiThread { statusMessage = "Optimizing native ARM64 code (one-time)..." }
                    VdexPerfBoost.compileAotBlocking(this, PrivilegedAccess("VdexStartAot"), "speed-profile")
                }
            }
            runOnUiThread {
                statusMessage = "Starting Vdex Desktop (${width}x${height} @ ${density} dpi)..."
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
                    statusMessage = "Vdex Desktop is running."
                    refreshTick++
                    onStarted?.invoke()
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

    private fun restartDesktopSession() {
        val (w, h, dpi) = currentResolutionConfig()
        MirrorService.stopActive()
        statusMessage = "Restarting Vdex Desktop..."
        window.decorView.postDelayed({
            startDesktopSession(w, h, dpi)
        }, 420L)
    }

    private fun resumeDesktopSession() {
        when {
            MirrorService.isPausedForAndroid() -> {
                MirrorService.resumeFromTemporaryAndroid()
                systemPromptActive = false
                statusMessage = "Returned to Vdex Desktop."
            }
            systemPromptActive -> {
                MirrorService.restoreFromSystemDialog()
                systemPromptActive = false
                statusMessage = "Returned to Vdex Desktop."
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
            statusMessage = "Launched workspace \"${ws.name}\"."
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
        refreshTick++
    }

    // region Gold-Standard AOSP Setup Wizard

    @Composable
    private fun SetupWizardScreen(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        var step by remember { mutableIntStateOf(0) }
        val totalSteps = 4

        // Live-poll permission state while on steps 1–2 so badges flip green automatically on return
        LaunchedEffect(step) {
            if (step == 1 || step == 2) {
                while (true) {
                    delay(1200L)
                    refreshTick++
                }
            }
        }

        val shizukuInstalled = isShizukuInstalled()
        val (binder, shizukuOk) = shizukuStatus()
        val secureOk = hasSecureSettingsPermission()
        val overlayOk = Settings.canDrawOverlays(this)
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

        Surface(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = colors.surfaceContainerLow,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Header bar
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
                                Text("Skip")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHighest,
                        )
                    }

                    // Main step content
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
                                            symbol = "desktop_windows",
                                            title = "Welcome to Vdex",
                                            subtitle = "A full AOSP desktop environment on your Android device — no root required.",
                                        )
                                        BookGroup(
                                            title = "What Vdex sets up",
                                            rows = listOf(
                                                { shape ->
                                                    BookListItem(
                                                        title = "90 Hz virtual desktop",
                                                        summary = "Runs apps in resizable desktop windows with hardware keyboard and mouse support.",
                                                        symbol = "trending_up",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                                { shape ->
                                                    BookListItem(
                                                        title = "Zero-root Shizuku bridge",
                                                        summary = "Uses Shizuku to manage displays, rotation, and input without modifying system partitions.",
                                                        symbol = "bolt",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                                { shape ->
                                                    BookListItem(
                                                        title = "Private Accessibility routing",
                                                        summary = "Draws desktop overlays and restores your phone UI when you stop; no data is collected.",
                                                        symbol = "shield",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                            ),
                                        )
                                    }

                                    1 -> {
                                        SetupHeroHeader(
                                            symbol = "bolt",
                                            title = "Connect Shizuku",
                                            subtitle = "Pair Shizuku via Wireless debugging, start the service, and grant Vdex access.",
                                        )
                                        BookGroup(
                                            title = "Connection checklist",
                                            rows = listOf(
                                                { shape ->
                                                    SetupStepRow(
                                                        title = "Install Shizuku",
                                                        summary = if (shizukuInstalled) "Installed" else "Install Shizuku to enable non-root shell access",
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
                                                        title = "Start Shizuku service",
                                                        summary = if (binder) "Running" else "Open Shizuku, follow Pairing, then tap Start",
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
                                                        title = "Authorize Vdex",
                                                        summary = if (shizukuOk) "Authorized" else "Allow Vdex to talk to Shizuku",
                                                        symbol = "vpn_key",
                                                        done = shizukuOk,
                                                        actionLabel = "Grant",
                                                        shape = shape,
                                                        onClick = { requestShizukuPermission() },
                                                    )
                                                },
                                                { shape ->
                                                    SetupStepRow(
                                                        title = "Grant secure settings",
                                                        summary = if (secureOk) "Ready" else "Auto-grants WRITE_SECURE_SETTINGS via Shizuku",
                                                        symbol = "shield",
                                                        done = secureOk,
                                                        actionLabel = "Grant",
                                                        shape = shape,
                                                        onClick = { grantSecureSettingsAsync() },
                                                    )
                                                },
                                            ),
                                        )
                                    }

                                    2 -> {
                                        SetupHeroHeader(
                                            symbol = "shield",
                                            title = "System access",
                                            subtitle = "Allow overlays, Dual Shade notifications, and Accessibility input routing.",
                                        )
                                        BookGroup(
                                            title = "Android permissions",
                                            rows = listOf(
                                                { shape ->
                                                    SetupStepRow(
                                                        title = "Display over other apps",
                                                        summary = if (overlayOk) "Allowed" else "Required for the taskbar, App Menu, and Dual Shade",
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
                                                        title = "Notification access",
                                                        summary = if (notifOk) "Connected" else "Shows live notifications and media controls in Dual Shade",
                                                        symbol = "notifications",
                                                        done = notifOk,
                                                        actionLabel = "Enable",
                                                        shape = shape,
                                                        onClick = { grantNotificationAccessAsync() },
                                                    )
                                                },
                                                { shape ->
                                                    SetupStepRow(
                                                        title = "Accessibility service",
                                                        summary = if (a11yOk) "Enabled" else "Routes desktop gestures and keyboard shortcuts",
                                                        symbol = "accessibility_new",
                                                        done = a11yOk,
                                                        actionLabel = "Enable",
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

                                    else -> {
                                        val (setupW, setupH, setupDpi) = remember { currentResolutionConfig() }
                                        var precompileDone by remember { mutableStateOf(VdexAssetCache.isCompiledFor(setupW, setupH, setupDpi)) }
                                        var precompileStatus by remember { mutableStateOf("Pre-compiling icons, animations & curves for ${setupW}x${setupH}...") }
                                        LaunchedEffect(Unit) {
                                            if (!precompileDone) {
                                                bgExecutor.execute {
                                                    VdexAssetCache.precompileAllBlocking(this@MainActivity, setupW, setupH, setupDpi) { msg ->
                                                        runOnUiThread { precompileStatus = msg }
                                                    }
                                                    if (shizukuOk && !VdexPerfBoost.isAotCompiled(this@MainActivity)) {
                                                        runOnUiThread { precompileStatus = "Compiling native ARM64 bytecode (AOT)..." }
                                                        VdexPerfBoost.compileAotBlocking(this@MainActivity, PrivilegedAccess("VdexSetupAot"), "speed-profile")
                                                    }
                                                    runOnUiThread {
                                                        precompileDone = true
                                                        precompileStatus = "Compiled & ready for ${setupW}x${setupH} @ ${setupDpi} dpi"
                                                    }
                                                }
                                            } else {
                                                precompileStatus = "Compiled & ready for ${setupW}x${setupH} @ ${setupDpi} dpi"
                                            }
                                        }
                                        SetupHeroHeader(
                                            symbol = "bolt",
                                            title = "Ready & optimized",
                                            subtitle = "Vdex pre-compiles icons, animations, and native code for your display before you start.",
                                        )
                                        BookGroup(
                                            title = "First-time optimization",
                                            rows = listOf { shape ->
                                                SetupStepRow(
                                                    title = "Pre-compiled assets & animations",
                                                    summary = precompileStatus,
                                                    symbol = if (precompileDone) "check_circle" else "speed",
                                                    done = precompileDone,
                                                    actionLabel = if (precompileDone) "Ready" else "Compiling…",
                                                    shape = shape,
                                                    onClick = {},
                                                )
                                            },
                                        )
                                        BookGroup(
                                            title = "Gestures & shortcuts",
                                            rows = listOf(
                                                { shape ->
                                                    BookListItem(
                                                        title = "Three-finger edge swipe",
                                                        summary = "Swipe inward from the left edge (landscape) or top edge (portrait) to open the Vdex control panel.",
                                                        symbol = "swap_horiz",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                                { shape ->
                                                    BookListItem(
                                                        title = "Two-finger tap & scroll",
                                                        summary = "Tap with two fingers to right-click; drag with two fingers to scroll.",
                                                        symbol = "open_with",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                                { shape ->
                                                    BookListItem(
                                                        title = "Meta / Windows key",
                                                        summary = "Slides up the App Menu with instant app and calculator search.",
                                                        symbol = "keyboard",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
                                                },
                                                { shape ->
                                                    BookListItem(
                                                        title = "Alt + Tab",
                                                        summary = "Pulls focus to the desktop from any display and opens the unified window switcher.",
                                                        symbol = "filter_none",
                                                        shape = shape,
                                                        onClick = {},
                                                    ) {}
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

                    // Bottom action bar with smart contextual CTA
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
                            step == 0 -> Button(onClick = { step = 1 }, shape = RoundedCornerShape(20.dp)) {
                                Text("Get started")
                            }
                            step == 1 && (!shizukuOk || !secureOk) -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { step = 2 }) { Text("Next") }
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
                                                !shizukuInstalled -> "Install Shizuku"
                                                !binder -> "Open Shizuku"
                                                !shizukuOk -> "Grant Shizuku"
                                                else -> "Grant secure settings"
                                            }
                                        )
                                    }
                                }
                            }
                            step < totalSteps - 1 -> Button(onClick = { step++ }, shape = RoundedCornerShape(20.dp)) {
                                Text("Continue")
                            }
                            else -> Button(onClick = { completeSetup() }, shape = RoundedCornerShape(20.dp)) {
                                Text("Start using Vdex")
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

    // region Main AOSP Settings & Vdex Home Shell

    @Composable
    private fun VdexAppLogo(size: Dp, modifier: Modifier = Modifier) {
        val bmp = remember {
            runCatching {
                packageManager.getApplicationIcon(applicationInfo).toBitmap(128, 128).asImageBitmap()
            }.getOrNull()
        }
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Vdex",
                modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.28f)),
            )
        } else {
            Sym("desktop_windows", MaterialTheme.colorScheme.primary, size)
        }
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
                VdexAppLogo(72.dp)
                Row(
                    Modifier.clip(CircleShape).background(colors.primaryContainer)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Sym("bolt", colors.onPrimaryContainer, 16.dp, filled = true)
                    Text("Vdex session active", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                }
                Text(
                    "Return to Vdex",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                )
                Text(
                    detail.ifBlank { "Android is showing a system prompt. Your Vbook desktop is still running in the background." },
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
                    Text("Return to Vdex", style = MaterialTheme.typography.titleSmall)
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
                        Text("End session", color = colors.error, maxLines = 1)
                    }
                }
            }
        }
    }

    @Composable
    private fun VdexAospSettingsRoot(initialTab: String, revision: Int) {
        val colors = MaterialTheme.colorScheme
        var selected by remember { mutableStateOf(if (initialTab == "desktop") "vdex" else initialTab) }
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
                SettingsCategory("vdex", "Vdex", "Session, display mode, shortcuts", "desktop_windows"),
                SettingsCategory("display", "Display", "Resolution, DPI, orientation, scale", "desktop_windows"),
                SettingsCategory("appearance", "Appearance & theme", "Theme, wallpaper, performance", "palette"),
                SettingsCategory("taskbar", "Taskbar & Quick Settings", "Dock layout, clock, top bar", "dock_to_bottom"),
                SettingsCategory("input", "Input & gestures", "Mouse, gestures, stylus, gamepad", "tune"),
                SettingsCategory("permissions", "Permissions & setup", "Shizuku, overlays, notifications", "shield"),
                SettingsCategory("advanced", "Advanced & diagnostics", "Foldables, recovery, device info", "tune"),
                SettingsCategory("about", "About", "Version, credits, open-source licenses", "info"),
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
                                VdexAppLogo(36.dp)
                                Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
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
                                        leadingIcon = if (cat.id == "vdex") ({ VdexAppLogo(36.dp) }) else null,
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
                            VdexAppLogo(34.dp)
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
                                        .clickable { selected = cat.id }
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (cat.id == "vdex") VdexAppLogo(20.dp) else Sym(cat.symbol, if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, 18.dp, filled = active)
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
                    "appearance" -> "Appearance & theme"
                    "taskbar" -> "Taskbar & Quick Settings"
                    "input" -> "Input & gestures"
                    "permissions" -> "Permissions & setup"
                    "about" -> "About"
                    else -> "Advanced & diagnostics"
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

    // region Vdex Home Page (Session, Resume/Restart, Workspaces, Quick Launch Apps)

    @Composable
    private fun VdexHomePage(liveActive: Boolean, liveStopping: Boolean, liveFps: Int, revision: Int) {
        val colors = MaterialTheme.colorScheme
        val (w, h, dpi) = remember(revision) { currentResolutionConfig() }
        val wmMode = readWindowManager()
        val workspaces = remember(revision) { loadWorkspaces() }
        val lastWorkspaceId = remember(revision) { flutterPrefs().getString("flutter.last_workspace_id", null) }
        var appQuery by remember { mutableStateOf("") }
        var showCreateWorkspace by remember { mutableStateOf(false) }
        var externalMode by remember(revision) {
            mutableStateOf(flutterPrefs().getString("flutter.external_display_mode", "off") ?: "off")
        }

        val heroBg by animateColorAsState(
            targetValue = if (liveActive) colors.primaryContainer else colors.surfaceContainerHigh,
            animationSpec = spring(
                dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
                stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
            ),
            label = "vdex-hero-bg",
        )
        val heroFg = if (liveActive) colors.onPrimaryContainer else colors.onSurface
        val heroSub = if (liveActive) colors.onPrimaryContainer.copy(alpha = 0.82f) else colors.onSurfaceVariant

        val modeLabel = when (wmMode) {
            WindowManagerSelection.DEXTOP_NATIVE -> "Vbook Native (Experimental)"
            WindowManagerSelection.SYSTEM -> "System DeX"
            else -> "Vbook"
        }
        val stateTitle = when {
            startingSession -> "Starting Vdex Desktop..."
            liveStopping -> "Stopping Vdex Desktop..."
            systemPromptActive -> "System prompt open"
            liveActive -> "Vdex Desktop is running"
            else -> "Vdex Desktop"
        }
        val fpsSuffix = if (liveActive && liveFps > 0) " · ${liveFps} fps" else ""
        val stateSummary = if (systemPromptActive && systemPromptDetail.isNotBlank()) {
            "$systemPromptDetail · Tap Resume to return"
        } else {
            "$modeLabel · ${w}x${h} @ ${dpi} dpi$fpsSuffix"
        }

        @OptIn(ExperimentalLayoutApi::class)
        @Composable
        fun SessionActions() {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!hasAllCorePermissions()) {
                    FilledTonalButton(onClick = { showSetupWizard = true }, shape = RoundedCornerShape(20.dp)) {
                        Sym("shield", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Setup")
                    }
                }
                if (liveActive) {
                    FilledTonalButton(onClick = { resumeDesktopSession() }, shape = RoundedCornerShape(20.dp)) {
                        Sym("open_in_new", colors.onSecondaryContainer, 16.dp, filled = true)
                        Spacer(Modifier.width(6.dp))
                        Text("Resume")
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
                        Text(if (startingSession) "Starting session..." else "Start desktop")
                    }
                }
            }
        }

        // Session Hero Card (tablet puts actions on the right end; phone stacks cleanly)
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
                    Box(
                        Modifier.size(54.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (liveActive) colors.primary else colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        VdexAppLogo(38.dp)
                    }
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
                        Box(
                            Modifier.size(54.dp).clip(RoundedCornerShape(18.dp))
                                .background(if (liveActive) colors.primary else colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            VdexAppLogo(38.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stateTitle, style = MaterialTheme.typography.titleLarge, color = heroFg)
                            Text(stateSummary, style = MaterialTheme.typography.bodySmall, color = heroSub)
                        }
                    }
                    SessionActions()
                }
            }
        }

        // Desktop Shell Mode selector (Native flagged Experimental with confirmation dialog)
        BookGroup(
            title = "Desktop shell",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Window manager", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val modes = listOf(
                            WindowManagerSelection.DEXTOP_BOOK to "Vbook",
                            WindowManagerSelection.DEXTOP_NATIVE to "Vbook Native (Exp.)",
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
                                WindowManagerSelection.DEXTOP_NATIVE -> "Experimental: native Android freeform windows with Vdex dock and Dual Shade."
                                WindowManagerSelection.SYSTEM -> "Hands off window management to Samsung DeX / Android system desktop."
                                else -> "Recommended: 90 Hz virtual display per app with AOSP Expressive chrome."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                },
            ),
        )

        // External display & shortcuts
        BookGroup(
            title = "External display & shortcuts",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("External display output", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                                                    statusMessage = "External display set to $applied."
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
                        title = "Pin desktop shortcut",
                        summary = "Add a one-tap Vdex toggle icon to your home screen",
                        symbol = "keep",
                        shape = shape,
                        onClick = {
                            DextopShortcuts.requestPin(this) { pinned, err ->
                                runOnUiThread {
                                    statusMessage = when {
                                        err != null -> err
                                        pinned == true -> "Shortcut pinned to home screen."
                                        else -> "Shortcut pin request sent."
                                    }
                                }
                            }
                        },
                    ) {}
                },
                { shape ->
                    BookListItem(
                        title = "Restore phone navigation",
                        summary = "Reset Android navigation bar and system gestures if stuck",
                        symbol = "refresh",
                        shape = shape,
                        onClick = {
                            MirrorService.restorePhoneNavigation(this)
                            statusMessage = "Phone navigation restored."
                        },
                    ) {}
                },
            ),
        )

    }

    @Composable
    private fun CreateWorkspaceDialog(
        installedApps: List<LaunchableApp>,
        onDismiss: () -> Unit,
        onCreate: (SavedWorkspace) -> Unit,
    ) {
        var name by remember { mutableStateOf("Work") }
        var layout by remember { mutableStateOf("two_columns") }
        var leftPkg by remember { mutableStateOf(installedApps.firstOrNull()?.packageName ?: "") }
        var rightPkg by remember { mutableStateOf(installedApps.getOrNull(1)?.packageName ?: "") }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Workspace name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val layouts = listOf("two_columns" to "2 Columns", "three_columns" to "3 Columns")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        layouts.forEachIndexed { idx, (key, label) ->
                            SegmentedButton(
                                selected = layout == key,
                                onClick = { layout = key },
                                shape = SegmentedButtonDefaults.itemShape(idx, layouts.size),
                                label = { Text(label) },
                            )
                        }
                    }
                    Text("Select apps (tap to assign left / right):", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(installedApps.take(12), key = { it.packageName }) { app ->
                            val picked = app.packageName == leftPkg || app.packageName == rightPkg
                            FilledTonalButton(
                                onClick = {
                                    if (leftPkg == app.packageName) leftPkg = ""
                                    else if (rightPkg == app.packageName) rightPkg = ""
                                    else if (leftPkg.isBlank()) leftPkg = app.packageName
                                    else rightPkg = app.packageName
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = if (picked) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                            ) {
                                Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val apps = linkedMapOf<String, String>()
                        if (leftPkg.isNotBlank()) apps["left"] = leftPkg
                        if (rightPkg.isNotBlank()) apps["right"] = rightPkg
                        onCreate(
                            SavedWorkspace(
                                id = "ws_${System.currentTimeMillis()}",
                                name = name.ifBlank { "Workspace" },
                                layout = layout,
                                apps = apps,
                            )
                        )
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            },
        )
    }

    // endregion

    // region Display, Appearance, Taskbar, Input, Permissions, Advanced Pages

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
            title = "Resolution & scaling",
            rows = listOf(
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Sym("desktop_windows", colors.primary, 20.dp, filled = true)
                            Text("Display resolution", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                            Text("Display density", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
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
                            Text("Orientation", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                            Text("Workspace magnification", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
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
                        title = "Magnify windows with display",
                        summary = "Scale app windows together with workspace magnification",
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
                        title = "Secure display",
                        summary = "Mark virtual displays secure for DRM and protected content",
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
                        summary = "Prevent display sleep while Vdex Desktop is active",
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
                        title = "Performance HUD",
                        summary = "Show live frame rate and virtual display metrics",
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
                { shape ->
                    BookListItem(
                        title = "Compile Vdex to native ARM64 (AOT)",
                        summary = "Pre-compile Compose UI bytecode via ART speed mode to eliminate JIT stutter",
                        symbol = "bolt",
                        shape = shape,
                        onClick = {
                            statusMessage = "Compiling Vdex to native ARM64..."
                            VdexPerfBoost.compileFullAot(this@MainActivity, PrivilegedAccess("VdexAot")) { _, msg ->
                                runOnUiThread { statusMessage = msg }
                            }
                        },
                    )
                },
            ),
        )
    }

    @Composable
    private fun AppearancePage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val fPrefs = remember { flutterPrefs() }
        var plasma by remember(revision) { mutableStateOf(PlasmaSettings.load(this)) }
        var opaquePanels by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.opaque_dex_panels", true)) }
        var gamingNoAnim by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.GAMING_DISABLE_ANIMATIONS, false)) }

        fun savePlasma(next: PlasmaSettings) {
            plasma = next
            next.save(this)
            MirrorService.reloadPlasmaSettings()
            refreshTick++
        }

        BookGroup(
            title = "Color & visual quality",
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
                        Text("Performance profile", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val modes = listOf(
                            PlasmaPerformanceMode.EYECANDY to "Eye candy",
                            PlasmaPerformanceMode.NORMAL to "Normal",
                            PlasmaPerformanceMode.PERFORMANCE to "Performance",
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            modes.forEachIndexed { idx, (mode, label) ->
                                SegmentedButton(
                                    selected = plasma.performanceMode == mode,
                                    onClick = { savePlasma(plasma.copy(performanceMode = mode)) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size),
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
                        Text("Desktop wallpaper", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        val wallpapers = listOf("plasma" to "Plasma", "midnight" to "Midnight", "ocean" to "Ocean", "forest" to "Forest", "amoled" to "AMOLED")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            wallpapers.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = plasma.wallpaper == key,
                                    onClick = { savePlasma(plasma.copy(wallpaper = key)) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, wallpapers.size),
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
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Virtual desktops", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                            Text("${plasma.virtualDesktops}", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        }
                        Slider(
                            value = plasma.virtualDesktops.toFloat(),
                            onValueChange = { savePlasma(plasma.copy(virtualDesktops = it.roundToInt().coerceIn(1, 6))) },
                            valueRange = 1f..6f,
                            steps = 4,
                        )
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
                                    selected = abs(plasma.animationSpeed - spd) < 0.1f,
                                    onClick = { savePlasma(plasma.copy(animationSpeed = spd)) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, speeds.size),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                },
                { shape ->
                    BookSwitchItem(
                        title = "Window shadows",
                        summary = "Render elevation shadows around desktop windows",
                        symbol = "filter_none",
                        checked = plasma.windowShadows,
                        onChange = { savePlasma(plasma.copy(windowShadows = it)) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Opaque DeX panels",
                        summary = "Disable translucent panel backgrounds for extra GPU headroom",
                        symbol = "contrast",
                        checked = opaquePanels,
                        onChange = {
                            opaquePanels = it
                            fPrefs.edit().putBoolean("flutter.opaque_dex_panels", it).apply()
                            MirrorService.refreshSdexOverlays()
                        },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Disable animations in games",
                        summary = "Pause shell animations while a fullscreen game is focused",
                        symbol = "sports_esports",
                        checked = gamingNoAnim,
                        onChange = {
                            gamingNoAnim = it
                            BookStore.setFlag(this, BookStore.GAMING_DISABLE_ANIMATIONS, it)
                            MirrorService.reloadPlasmaSettings()
                        },
                        shape = shape,
                    )
                },
            ),
        )
    }

    @Composable
    private fun TaskbarPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val colors = MaterialTheme.colorScheme
        val fPrefs = remember { flutterPrefs() }
        var plasma by remember(revision) { mutableStateOf(PlasmaSettings.load(this)) }
        var alwaysShow by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.ALWAYS_SHOW_TASKBAR, true)) }
        var floating by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DOCK_FLOATING, false)) }
        var alignment by remember(revision) { mutableStateOf(BookStore.string(this, BookStore.TASKBAR_ALIGNMENT, "center")) }
        var compact by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_COMPACT, false)) }
        var showLabels by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_LABELS, false)) }
        var showPinned by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.TASKBAR_SHOW_PINNED, true)) }
        var showTopBar by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.SHOW_TOP_BAR, true)) }
        var desktopIcons by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.DESKTOP_ICONS, true)) }
        var liveActivity by remember(revision) { mutableStateOf(BookStore.flag(this, BookStore.LIVE_ACTIVITY, true)) }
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
                        title = "Always show taskbar",
                        summary = "Keep the taskbar visible even when windows maximize",
                        symbol = "dock_to_bottom",
                        checked = alwaysShow,
                        onChange = { alwaysShow = it; setFlag(BookStore.ALWAYS_SHOW_TASKBAR, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Floating capsule dock",
                        summary = "Detached pill dock instead of full-width edge taskbar",
                        symbol = "palette",
                        checked = floating,
                        onChange = { floating = it; setFlag(BookStore.DOCK_FLOATING, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    Column(
                        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Taskbar alignment", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                    BookSwitchItem(
                        title = "Compact taskbar",
                        summary = "Use tighter icon spacing and smaller taskbar height",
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
                { shape ->
                    BookSwitchItem(
                        title = "Show pinned apps",
                        summary = "Keep favorite apps pinned on the taskbar",
                        symbol = "keep",
                        checked = showPinned,
                        onChange = { showPinned = it; setFlag(BookStore.TASKBAR_SHOW_PINNED, it) },
                        shape = shape,
                    )
                },
            ),
        )

        BookGroup(
            title = "Status bar, clock & desktop",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Show top status bar",
                        summary = "Display top clock, live media pill, and system indicators",
                        symbol = "desktop_windows",
                        checked = showTopBar,
                        onChange = { showTopBar = it; setFlag(BookStore.SHOW_TOP_BAR, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Desktop icons",
                        summary = "Show pinned shortcuts and widgets on the wallpaper",
                        symbol = "apps",
                        checked = desktopIcons,
                        onChange = { desktopIcons = it; setFlag(BookStore.DESKTOP_ICONS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Live media activity",
                        summary = "Show active media playback pill in the bar",
                        symbol = "music_note",
                        checked = liveActivity,
                        onChange = { liveActivity = it; setFlag(BookStore.LIVE_ACTIVITY, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Battery percentage",
                        summary = "Show charge percentage next to the horizontal battery icon",
                        symbol = "battery_full",
                        checked = plasma.trayBatteryPercent,
                        onChange = { savePlasma(plasma.copy(trayBatteryPercent = it)) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Show date in clock",
                        summary = "Display weekday and date alongside time",
                        symbol = "calendar_month",
                        checked = clockDate,
                        onChange = { clockDate = it; setFlag(BookStore.CLOCK_SHOW_DATE, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Show seconds in clock",
                        summary = "Update clock display every second",
                        symbol = "schedule",
                        checked = clockSeconds,
                        onChange = { clockSeconds = it; setFlag(BookStore.CLOCK_SHOW_SECONDS, it) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Top-left hot corner",
                        summary = "Move cursor to top-left corner to open window overview",
                        symbol = "dashboard",
                        checked = plasma.hotCorner,
                        onChange = { savePlasma(plasma.copy(hotCorner = it)) },
                        shape = shape,
                    )
                },
                { shape ->
                    BookSwitchItem(
                        title = "Floating menu button",
                        summary = "Keep a quick floating desktop control button on screen",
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

        BookGroup(
            title = "Pointer, stylus & windows",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Natural scrolling",
                        summary = "Content follows finger direction on trackpad and touch",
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
                        title = "Pointer haptics",
                        summary = "Subtle haptic feedback on trackpad clicks and snaps",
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
                            Text("Haptic strength", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, modifier = Modifier.weight(1f))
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
                        title = "Stylus direct input",
                        summary = "Pass S Pen / stylus strokes straight to desktop apps",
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
                        summary = "Raise window focus automatically on pointer hover",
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
                        summary = "Toggle maximize/restore on window titlebar double-click",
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
            title = "Touchpad gestures & peripherals",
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
                        Text("Three-finger gesture", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                        Text("Long-press gesture", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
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
                        title = "Experimental gamepad forwarding",
                        summary = "Forward controller inputs to active virtual display apps",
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
                        title = "Laptop keyboard haptics",
                        summary = "Vibrate on key presses in foldable laptop overlay mode",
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
    }

    @Composable
    private fun PermissionsPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val (binder, shizukuOk) = shizukuStatus()
        val secureOk = hasSecureSettingsPermission()
        val a11yOk = isAccessibilityServiceEnabled()
        val overlayOk = Settings.canDrawOverlays(this)
        val notifOk = DextopNotificationListener.isConnected()

        BookGroup(
            title = "Required system access",
            rows = listOf(
                { shape ->
                    SetupStepRow(
                        title = "Shizuku service",
                        summary = when {
                            shizukuOk -> "Connected and authorized"
                            binder -> "Running — tap to grant permission"
                            else -> "Not running — tap to open Shizuku"
                        },
                        symbol = "bolt",
                        done = shizukuOk,
                        actionLabel = if (binder) "Grant" else "Open",
                        shape = shape,
                        onClick = { requestShizukuPermission() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Secure settings (WRITE_SECURE_SETTINGS)",
                        summary = if (secureOk) "Granted" else "Tap to auto-grant via Shizuku",
                        symbol = "shield",
                        done = secureOk,
                        actionLabel = "Grant",
                        shape = shape,
                        onClick = { grantSecureSettingsAsync() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Display over other apps",
                        summary = if (overlayOk) "Allowed for taskbar, Dual Shade, and popups" else "Tap to allow overlay windows",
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
                        title = "Notification access",
                        summary = if (notifOk) "Connected for Dual Shade notifications & media" else "Tap to enable via Shizuku or settings",
                        symbol = "notifications",
                        done = notifOk,
                        actionLabel = "Enable",
                        shape = shape,
                        onClick = { grantNotificationAccessAsync() },
                    )
                },
                { shape ->
                    SetupStepRow(
                        title = "Accessibility service",
                        summary = if (a11yOk) "Enabled for hardware keyboard shortcuts & input" else "Tap to open Android Accessibility settings",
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
            Text("Run setup wizard")
        }
    }

    @Composable
    private fun AdvancedPage(@Suppress("UNUSED_PARAMETER") revision: Int) {
        val fPrefs = remember { flutterPrefs() }
        var foldableAuto by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_auto", true)) }
        var foldableLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.foldable_laptop_mode", false)) }
        var forceLaptop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_force_laptop_mode", false)) }
        var samsungDesktop by remember(revision) { mutableStateOf(fPrefs.getBoolean("flutter.experimental_samsung_desktop_settings", false)) }

        val dm = resources.displayMetrics
        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val version = pkgInfo?.versionName ?: "dev"

        BookGroup(
            title = "Foldables & experimental",
            rows = listOf(
                { shape ->
                    BookSwitchItem(
                        title = "Foldable auto-profile",
                        summary = "Automatically adapt desktop layout when folding/unfolding",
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
                        summary = "Show virtual keyboard & trackpad on the lower half",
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
                        summary = "Allow laptop overlay mode even on non-foldable devices",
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
                        title = "Samsung desktop settings",
                        summary = "Enable experimental Samsung DeX integration options",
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
            title = "Recovery & external display",
            rows = listOf(
                { shape ->
                    BookListItem(
                        title = "Wireless display settings",
                        summary = "Open Android Cast / Smart View settings",
                        symbol = "devices",
                        shape = shape,
                        onClick = {
                            runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                                .onFailure { statusMessage = "Wireless display settings not available on this device." }
                        },
                    ) {}
                },
            ),
        )

        BookGroup(
            title = "Device & build",
            rows = listOf(
                { shape ->
                    BookListItem("Vdex version", "$version · Pure Jetpack Compose", "info", shape) {}
                },
                { shape ->
                    BookListItem("Device", "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT})", "smartphone", shape) {}
                },
                { shape ->
                    BookListItem("Display", "${dm.widthPixels}x${dm.heightPixels} @ ${dm.densityDpi} dpi", "desktop_windows", shape) {}
                },
            ),
        )
    }

    // endregion
}
