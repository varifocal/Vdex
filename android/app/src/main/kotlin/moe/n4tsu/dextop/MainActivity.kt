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
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import moe.n4tsu.dextop.plasma.AospMotion
import moe.n4tsu.dextop.plasma.BookTheme
import moe.n4tsu.dextop.plasma.DextopNotificationListener
import moe.n4tsu.dextop.plasma.NavCard
import moe.n4tsu.dextop.plasma.PlasmaSettings
import moe.n4tsu.dextop.plasma.SearchPill
import moe.n4tsu.dextop.plasma.Sym
import moe.n4tsu.dextop.plasma.VdexAboutContent
import moe.n4tsu.dextop.plasma.VdexAssetCache
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import moe.n4tsu.dextop.ui.AppearanceSettingsPage
import moe.n4tsu.dextop.ui.DesktopSessionState
import moe.n4tsu.dextop.ui.DisplaySettingsPage
import moe.n4tsu.dextop.ui.ExperimentalNativeDialog
import moe.n4tsu.dextop.ui.ExtrasSettingsPage
import moe.n4tsu.dextop.ui.InputSettingsPage
import moe.n4tsu.dextop.ui.PermissionActions
import moe.n4tsu.dextop.ui.PermissionSnapshot
import moe.n4tsu.dextop.ui.PermissionsSettingsPage
import moe.n4tsu.dextop.ui.ReturnToVdexView
import moe.n4tsu.dextop.ui.SetupIntroSplash
import moe.n4tsu.dextop.ui.SetupPermissionsFlow
import moe.n4tsu.dextop.ui.StatusBanner
import moe.n4tsu.dextop.ui.TaskbarSettingsPage
import moe.n4tsu.dextop.ui.VdexHomePage
import moe.n4tsu.dextop.ui.VdexLogo
import moe.n4tsu.dextop.ui.editBool
import moe.n4tsu.dextop.ui.editString
import moe.n4tsu.dextop.ui.getIntClamped
import moe.n4tsu.dextop.ui.hasGrantedPermission
import moe.n4tsu.dextop.ui.isPackageInstalled
import rikka.shizuku.Shizuku

/**
 * Jetpack Compose host activity for Vdex.
 * Preserves the static host hooks used by MirrorService, DesktopActivity, DextopTileService,
 * DextopShortcuts, and CarDex while delegating UI rendering to stateless composables in ui/.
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
            instance?.let { act ->
                val target = when {
                    orientationBeforeSession != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED -> orientationBeforeSession
                    physicalOrientationBeforeSession == Configuration.ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    physicalOrientationBeforeSession == Configuration.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
                act.requestedOrientation = target
                orientationBeforeSession = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                physicalOrientationBeforeSession = Configuration.ORIENTATION_UNDEFINED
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
    private var activeTab by mutableStateOf("vdex")
    private var sessionSystemBarsHidden = false
    private var rootGranted by mutableStateOf(false)
    private var suModeEnabled by mutableStateOf(false)

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == shizukuPermissionCode) {
            runOnUiThread { refreshTick++ }
        }
    }

    private fun flutterPrefs() = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
    private fun composePrefs() = getSharedPreferences("vdex_compose_prefs", Context.MODE_PRIVATE)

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

    private fun setSessionSystemBarsHiddenInternal(hidden: Boolean) {
        sessionSystemBarsHidden = hidden
        if (hidden) {
            moe.n4tsu.dextop.plasma.SystemUiCuller.applyImmersiveChrome(window)
        } else if (android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching {
                window.insetsController?.show(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars()
                )
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching { window.setHideOverlayWindows(true) }
        }
        window.decorView.filterTouchesWhenObscured = true
        if (this !is DesktopActivity) {
            instance = this
            phoneTaskId = taskId
        }
        moe.n4tsu.dextop.privilege.RootBinderClient.init(applicationContext)
        suModeEnabled = RootSuBridge.isSuModeEnabled(this)
        if (suModeEnabled) {
            probeRootAsync(silent = true)
            HyperGameModeController.recoverIfDirty(this)
        }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
        VdexAssetCache.prewarmSymbols()
        DextopShortcuts.publish(this)

        val setupCompleted = flutterPrefs().getBoolean("flutter.setup_completed", false)
        showSetupWizard = !setupCompleted && !permissionSnapshot().allCoreReady

        if (DextopShortcuts.isStartDisplayAction(this, intent)) {
            handleShortcutToggle(DextopShortcuts.closesAfterStart(intent))
        }

        activeTab = resolveTab(intent?.getStringExtra("initial_page"))
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("vdex_wallpaper_preview", false) == true) {
            moe.n4tsu.dextop.plasma.SystemUiCuller.applyImmersiveChrome(window)
            // Probe root once in the background if SU mode is not yet cached so root wallpaper path works.
            if (!RootSuBridge.isRootGranted()) {
                RootSuBridge.setSuModeEnabled(this, true)
                probeRootAsync(silent = true)
            }
            setContentView(
                ComposeView(this).apply {
                    setContent {
                        moe.n4tsu.dextop.plasma.PlasmaWallpaperLayer(
                            onSnapshotChanged = { snap ->
                                android.util.Log.i(
                                    "VdexWallpaperPreview",
                                    "loaded source=${snap.source} detail=${snap.sourceDetail} size=${snap.width}x${snap.height}",
                                )
                            },
                        )
                    }
                }
            )
            return
        }
        setContentView(
            ComposeView(this).apply {
                setContent { VdexRootContent() }
            }
        )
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

    // region Session & Permission Logic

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

    private fun shizukuStatus(): Pair<Boolean, Boolean> {
        val binder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binder && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return binder to granted
    }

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

    private fun permissionSnapshot(): PermissionSnapshot {
        val (binder, granted) = shizukuStatus()
        return PermissionSnapshot(
            shizukuInstalled = isPackageInstalled("moe.shizuku.privileged.api"),
            shizukuBinder = binder,
            shizukuGranted = granted,
            secureSettings = hasGrantedPermission(Manifest.permission.WRITE_SECURE_SETTINGS),
            overlay = Settings.canDrawOverlays(this),
            notifications = DextopNotificationListener.isConnected(),
            accessibility = isAccessibilityServiceEnabled(),
            suActive = suModeEnabled && rootGranted,
        )
    }

    private fun permissionActions(): PermissionActions = PermissionActions(
        onOpenShizukuDownload = {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))) }
        },
        onOpenShizukuApp = {
            runCatching { packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity) }
        },
        onRequestShizuku = {
            if (RootSuBridge.isSuModeActive()) {
                probeRootAsync(silent = false, enableOnGrant = true)
            } else {
                requestShizukuPermission()
            }
        },
        onGrantSecureSettings = ::grantSecureSettingsAsync,
        onOpenOverlaySettings = {
            if (RootSuBridge.isSuModeActive()) {
                bgExecutor.execute {
                    RootSuBridge.execute("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
                    runOnUiThread {
                        statusMessage = "Overlay permission granted via Root."
                        refreshTick++
                    }
                }
            } else {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
        },
        onGrantNotifications = ::grantNotificationAccessAsync,
        onOpenAccessibility = {
            val perms = permissionSnapshot()
            if (perms.suActive || (perms.shizukuGranted && !perms.secureSettings)) {
                grantSecureSettingsAsync()
            } else {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
        },
    )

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
        if (!hasGrantedPermission(Manifest.permission.WRITE_SECURE_SETTINGS)) {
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
        if (BuildConfig.DISTRIBUTION_CHANNEL == "github" &&
            hasGrantedPermission(Manifest.permission.WRITE_SECURE_SETTINGS) &&
            !isAccessibilityServiceEnabled()
        ) {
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
        val hasRoot = RootSuBridge.isSuModeActive()
        val (binder, granted) = shizukuStatus()
        if (!hasRoot && (!binder || !granted)) {
            requestShizukuPermission()
            return
        }
        statusMessage = if (hasRoot) "Unlocking secure settings via Root..." else "Asking Shizuku to unlock secure settings..."
        bgExecutor.execute {
            if (hasRoot) {
                RootSuBridge.execute("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
            }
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
        val hasRoot = RootSuBridge.isSuModeActive()
        val (binder, granted) = shizukuStatus()
        if (hasRoot || (binder && granted)) {
            bgExecutor.execute {
                val comp = DextopNotificationListener.component(this).flattenToString()
                val res = PrivilegedAccess("VdexCompose").execute("cmd", "notification", "allow_listener", comp)
                DextopNotificationListener.requestRebindIfNeeded(this)
                runOnUiThread {
                    if (res.succeeded) {
                        statusMessage = if (hasRoot) "Notifications hooked up via Root." else "Notifications hooked up via Shizuku."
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
        val idx = cPrefs.getIntClamped("res_preset", 0, 0..presets.lastIndex)
        val preset = presets[idx]
        val dpi = cPrefs.getIntClamped("custom_dpi", preset.third, 140..480)
        return Triple(preset.second.first, preset.second.second, dpi)
    }

    private fun requestWindowManagerChange(mode: String) {
        if (mode == WindowManagerSelection.DEXTOP_NATIVE &&
            WindowManagerSelection.current(this) != WindowManagerSelection.DEXTOP_NATIVE
        ) {
            showExperimentalNativeDialog = true
            return
        }
        writeWindowManager(mode)
    }

    private fun writeWindowManager(mode: String) {
        flutterPrefs().editString("flutter.window_manager", mode)
        if (MirrorService.isActive()) {
            MirrorService.updateWindowManager()
        }
        refreshTick++
    }

    private fun probeRootAsync(silent: Boolean = false, enableOnGrant: Boolean = false) {
        bgExecutor.execute {
            val res = RootSuBridge.probeRoot()
            var binderReady = false
            if (res.rootGranted && (enableOnGrant || RootSuBridge.isSuModeEnabled(this))) {
                RootSuBridge.setSuModeEnabled(this, true)
                if (!hasGrantedPermission(Manifest.permission.WRITE_SECURE_SETTINGS)) {
                    RootSuBridge.execute("pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS)
                }
                if (!Settings.canDrawOverlays(this)) {
                    RootSuBridge.execute("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
                }
                if (!DextopNotificationListener.isConnected()) {
                    val notifComp = DextopNotificationListener.component(this).flattenToString()
                    RootSuBridge.execute("cmd", "notification", "allow_listener", notifComp)
                    DextopNotificationListener.requestRebindIfNeeded(this)
                }
                if (!isAccessibilityServiceEnabled()) {
                    grantSecureSettingsBlocking()
                }
                binderReady = moe.n4tsu.dextop.privilege.RootBinderClient.ensureConnected(this, timeoutMs = 4_000L) != null
            }
            runOnUiThread {
                rootGranted = res.rootGranted
                if (enableOnGrant) {
                    if (res.rootGranted) {
                        RootSuBridge.setSuModeEnabled(this, true)
                        suModeEnabled = true
                        statusMessage = if (binderReady) {
                            "Root (SU) mode enabled. Built-in root binder active (no Shizuku needed)."
                        } else {
                            "Root (SU) mode enabled (uid 0). Root binder will retry on desktop launch."
                        }
                    } else {
                        RootSuBridge.setSuModeEnabled(this, false)
                        suModeEnabled = false
                        statusMessage = "Root access denied or su binary not found."
                    }
                } else if (!silent) {
                    statusMessage = if (res.rootGranted) "Root (uid 0) verified."
                    else "Root (su) unavailable."
                }
                refreshTick++
            }
        }
    }

    private fun toggleSuMode(enabled: Boolean) {
        if (enabled) {
            statusMessage = "Requesting Superuser (su) access..."
            probeRootAsync(silent = false, enableOnGrant = true)
        } else {
            RootSuBridge.setSuModeEnabled(this, false)
            suModeEnabled = false
            statusMessage = "Switched back to standard Shizuku mode."
            refreshTick++
        }
    }

    private fun startDesktopSession(width: Int, height: Int, density: Int, onStarted: (() -> Unit)? = null) {
        val (binder, granted) = shizukuStatus()
        val hasRoot = RootSuBridge.isSuModeActive()
        if (!hasRoot && (!binder || !granted)) {
            statusMessage = if (!binder) "Start Shizuku (or enable SU mode) first, then try again."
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
        val needsSecure = !hasGrantedPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        val needsRootBinder = hasRoot && !moe.n4tsu.dextop.privilege.RootBinderClient.isAlive()
        val needsRootOverlay = hasRoot && !Settings.canDrawOverlays(this)
        if (!needsCompile && !needsSecure && !needsRootBinder && !needsRootOverlay) {
            launchMirror(width, height, density, secureDisplay, onStarted)
            return
        }
        if (needsRootBinder) {
            statusMessage = "Starting built-in root binder service..."
        } else if (needsCompile) {
            statusMessage = "Warming up icons and animations for ${width}x${height}..."
        }
        bgExecutor.execute {
            if (needsRootOverlay) {
                RootSuBridge.execute("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow")
            }
            if (needsRootBinder) {
                val rootBinder = moe.n4tsu.dextop.privilege.RootBinderClient.ensureConnected(this, timeoutMs = 6_000L)
                if (rootBinder == null) {
                    runOnUiThread {
                        startingSession = false
                        statusMessage = "Built-in root binder service failed to start. Check su permission."
                        refreshTick++
                    }
                    return@execute
                }
            }
            if (needsSecure) {
                val grantResult = grantSecureSettingsBlocking()
                if (grantResult.isFailure) {
                    runOnUiThread {
                        startingSession = false
                        statusMessage = grantResult.exceptionOrNull()?.message ?: "Couldn't unlock secure settings."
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
        window.decorView.postDelayed({ startDesktopSession(w, h, dpi) }, 420L)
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

    private fun completeSetup() {
        flutterPrefs().editBool("flutter.setup_completed", true)
        showSetupWizard = false
        val (w, h, dpi) = currentResolutionConfig()
        if (!VdexAssetCache.isCompiledFor(w, h, dpi)) {
            bgExecutor.execute {
                runCatching { VdexAssetCache.precompileAllBlocking(this, w, h, dpi) }
            }
        }
        refreshTick++
    }

    // endregion

    // region Compose Root & Navigation

    @Composable
    private fun VdexRootContent() {
        val tick = refreshTick
        val plasma = remember(tick) { PlasmaSettings.load(this) }
        val dark = BookTheme.dark(this, plasma)
        val scheme = BookTheme.scheme(this, dark)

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
                    "setup" -> SetupHost(revision = tick)
                    "return" -> ReturnToVdexView(
                        detail = systemPromptDetail,
                        onResume = {
                            systemPromptActive = false
                            systemPromptDetail = ""
                            if (MirrorService.isPausedForAndroid()) {
                                MirrorService.resumeFromTemporaryAndroid()
                            } else {
                                MirrorService.restoreFromSystemDialog()
                            }
                        },
                        onOpenSettings = { systemPromptActive = false },
                        onStop = {
                            systemPromptActive = false
                            systemPromptDetail = ""
                            MirrorService.stopActive()
                        },
                    )
                    else -> VdexSettingsRoot(revision = tick)
                }
            }

            if (showExperimentalNativeDialog) {
                ExperimentalNativeDialog(
                    onConfirm = {
                        showExperimentalNativeDialog = false
                        writeWindowManager(WindowManagerSelection.DEXTOP_NATIVE)
                    },
                    onDismiss = { showExperimentalNativeDialog = false },
                )
            }
        }
    }

    @Composable
    private fun SetupHost(revision: Int) {
        var introDone by remember { mutableStateOf(false) }
        val perms = remember(revision) { permissionSnapshot() }
        val actions = remember { permissionActions() }

        Surface(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            AnimatedContent(
                targetState = introDone,
                transitionSpec = { AospMotion.subPageTransition() },
                label = "vdex-setup-phase",
            ) { showPerms ->
                if (!showPerms) {
                    SetupIntroSplash(onFinished = { introDone = true })
                } else {
                    SetupPermissionsFlow(
                        perms = perms,
                        actions = actions,
                        statusMessage = statusMessage,
                        onPollTick = { refreshTick++ },
                        onFinish = ::completeSetup,
                    )
                }
            }
        }
    }

    @Composable
    private fun VdexSettingsRoot(revision: Int) {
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
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            color = colors.surfaceContainerLow,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth >= 700.dp) {
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.width(340.dp).fillMaxHeight().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                VdexLogo(size = 32.dp, tint = colors.primary)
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
                                                VdexLogo(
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
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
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
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VdexLogo(size = 30.dp, tint = colors.primary)
                            Text("Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(categories, key = { it.id }) { cat ->
                                val active = selected == cat.id
                                Box(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .clip(CircleShape)
                                        .background(if (active) colors.primaryContainer else colors.surfaceContainerHigh)
                                        .clickable { activeTab = cat.id }
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (cat.id == "vdex") {
                                            VdexLogo(size = 20.dp, tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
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
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(12.dp)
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
            "vdex", "display", "taskbar" -> c.primaryContainer to c.onPrimaryContainer
            "appearance" -> c.secondaryContainer to c.onSecondaryContainer
            "input", "permissions" -> c.tertiaryContainer to c.onTertiaryContainer
            else -> c.surfaceContainerHighest to c.onSurfaceVariant
        }
    }

    @Composable
    private fun DetailPane(
        selected: String,
        liveActive: Boolean,
        liveStopping: Boolean,
        liveFps: Int,
        revision: Int,
    ) {
        val colors = MaterialTheme.colorScheme
        val perms = remember(revision) { permissionSnapshot() }
        val actions = remember { permissionActions() }
        val fPrefs = remember { flutterPrefs() }
        val cPrefs = remember { composePrefs() }
        val presets = remember { resolutionPresets() }
        val resolution = remember(revision) { currentResolutionConfig() }

        val sessionState = when {
            !perms.allCoreReady -> DesktopSessionState.MissingPermissions
            startingSession -> DesktopSessionState.Starting
            liveStopping -> DesktopSessionState.Stopping
            systemPromptActive -> DesktopSessionState.PausedForAndroid
            liveActive -> DesktopSessionState.Running
            else -> DesktopSessionState.Stopped
        }

        AnimatedContent(
            targetState = selected,
            transitionSpec = { AospMotion.subPageTransition() },
            label = "vdex-settings-page",
        ) { page ->
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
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
                statusMessage?.let { StatusBanner(it) }

                when (page) {
                    "vdex" -> VdexHomePage(
                        activity = this@MainActivity,
                        fPrefs = fPrefs,
                        sessionState = sessionState,
                        wmMode = WindowManagerSelection.current(this@MainActivity),
                        resolution = resolution,
                        liveFps = liveFps,
                        systemPromptDetail = systemPromptDetail,
                        onFixPermissions = { showSetupWizard = true },
                        onStart = {
                            val (w, h, dpi) = resolution
                            startDesktopSession(w, h, dpi)
                        },
                        onResume = ::resumeDesktopSession,
                        onRestart = ::restartDesktopSession,
                        onStop = ::stopDesktopSession,
                        onSelectWindowManager = ::requestWindowManagerChange,
                        suModeEnabled = suModeEnabled,
                        rootGranted = rootGranted,
                        onToggleSuMode = ::toggleSuMode,
                        onStatusMessage = { msg -> runOnUiThread { statusMessage = msg } },
                    )
                    "display" -> DisplaySettingsPage(cPrefs = cPrefs, fPrefs = fPrefs, presets = presets)
                    "appearance" -> AppearanceSettingsPage(
                        context = this@MainActivity,
                        bgExecutor = bgExecutor,
                        revision = revision,
                    )
                    "taskbar" -> TaskbarSettingsPage(
                        context = this@MainActivity,
                        fPrefs = fPrefs,
                        revision = revision,
                        onSettingsMutated = { refreshTick++ },
                        onStatusMessage = { msg -> statusMessage = msg },
                    )
                    "input" -> InputSettingsPage(context = this@MainActivity, fPrefs = fPrefs, revision = revision)
                    "permissions" -> PermissionsSettingsPage(
                        perms = perms,
                        actions = actions,
                        onRunSetupAgain = { showSetupWizard = true },
                    )
                    "about" -> VdexAboutContent(this@MainActivity) { url ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                    "hyper_game" -> if (suModeEnabled && rootGranted) {
                        moe.n4tsu.dextop.ui.HyperGamePage(
                            context = this@MainActivity,
                            onBack = { activeTab = "advanced" },
                            onStatusMessage = { msg -> statusMessage = msg },
                        )
                    } else {
                        ExtrasSettingsPage(
                            context = this@MainActivity,
                            fPrefs = fPrefs,
                            revision = revision,
                            suActive = false,
                            onOpenHyperGame = {},
                            onStatusMessage = { msg -> statusMessage = msg },
                        )
                    }
                    else -> ExtrasSettingsPage(
                        context = this@MainActivity,
                        fPrefs = fPrefs,
                        revision = revision,
                        suActive = suModeEnabled && rootGranted,
                        onOpenHyperGame = { activeTab = "hyper_game" },
                        onStatusMessage = { msg -> statusMessage = msg },
                    )
                }
            }
        }
    }

    // endregion
}
