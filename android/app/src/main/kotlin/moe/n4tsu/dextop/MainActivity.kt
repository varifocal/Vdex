package moe.n4tsu.dextop

import android.Manifest
import android.content.Intent
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.DisplayMetrics
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

open class MainActivity : FlutterActivity() {
    companion object {
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val CAR_COMPANION_PACKAGE = "moe.n4tsu.dextop.cardex"
        private const val SHIZUKU_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val EMBEDDED_NOTIFICATION_PERMISSION_REQUEST = 8104

        private var instance: MainActivity? = null
        private var phoneTaskId = -1
        private var orientationBeforeSession = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        private var physicalOrientationBeforeSession = android.content.res.Configuration.ORIENTATION_UNDEFINED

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
                instance?.flutterChannel?.invokeMethod(
                    "systemPromptChanged",
                    mapOf("active" to active, "detail" to detail),
                )
            }
        }

        fun restoreOrientation() {
            instance?.let { activity ->
                activity.requestedOrientation = orientationBeforeSession
                if (orientationBeforeSession == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                    activity.requestedOrientation = when (physicalOrientationBeforeSession) {
                        android.content.res.Configuration.ORIENTATION_PORTRAIT ->
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        android.content.res.Configuration.ORIENTATION_LANDSCAPE ->
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    activity.window.decorView.postDelayed({
                        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }, 500)
                }
            }
        }

        fun phoneTaskId(): Int = phoneTaskId

        fun currentActivity(): MainActivity? = instance

        /** Keeps the phone-side control task fullscreen while Dextop owns it. */
        fun setSessionSystemBarsHidden(hidden: Boolean) {
            instance?.runOnUiThread {
                instance?.setSessionSystemBarsHiddenInternal(hidden)
            }
        }
    }

    private val channelName = "app.freedextop/display"
    private val logTag = "Dextop"
    private val permissionRequestCode = 0x4458
    private var pendingPermissionResult: MethodChannel.Result? = null
    private var pendingStartResult: MethodChannel.Result? = null
    private var shizukuBinderAvailable = false
    private val permissionHandler = Handler(Looper.getMainLooper())
    private val permissionTimeout = Runnable {
        pendingPermissionResult?.error("permission_timeout", NativeStrings.text("nativeShizukuPermissionCheckTimedOut"), null)
        pendingPermissionResult = null
    }
    private val startTimeout = Runnable {
        val pendingResult = pendingStartResult ?: return@Runnable
        pendingStartResult = null
        MirrorService.stopActive()
        pendingResult.error(
            "start_timeout",
            moe.n4tsu.dextop.localText("uiDextopDidNotFinishCreatingAndAttachingTheDisplayInTime"),
            null
        )
    }
    private var flutterChannel: MethodChannel? = null
    private var pendingWirelessDebuggingResult: MethodChannel.Result? = null
    private var pendingNotificationPermissionResult: MethodChannel.Result? = null
    private val distributionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionSystemBarsHidden = false
    private val legacyImmersiveFlags = 5894

    private fun setSessionSystemBarsHiddenInternal(hidden: Boolean) {
        sessionSystemBarsHidden = hidden
        applySessionSystemBars()
    }

    private fun applySessionSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (sessionSystemBarsHidden) {
            legacyImmersiveFlags
        } else {
            window.decorView.systemUiVisibility and legacyImmersiveFlags.inv()
        }
        val controller = window.insetsController ?: return
        if (sessionSystemBarsHidden) {
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        } else {
            controller.show(WindowInsets.Type.systemBars())
        }
    }

    /**
     * Writes the device profile's window manager once, before Flutter reads its
     * preferences, so setup starts on it. A choice the user made is never changed.
     */
    private fun applyDefaultWindowManager() {
        val preferences = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE)
        if (preferences.contains("flutter.window_manager")) return
        preferences.edit().putString("flutter.window_manager", DesktopEnvironmentRegistry.current().defaultWindowManager).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyDefaultWindowManager()
        // Settings show the per-brand default until the user changes it.
        getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).let { prefs ->
            if (!prefs.contains("flutter.floating_menu_button")) {
                prefs.edit().putBoolean("flutter.floating_menu_button", floatingMenuButtonDefault()).apply()
            }
        }
        super.onCreate(savedInstanceState)
        // Flutter draws its own focus indicators. Android's legacy theme otherwise
        // outlines the focused, full-screen FlutterView in yellow-green.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            findViewById<FlutterView>(FLUTTER_VIEW_ID)?.setDefaultFocusHighlightEnabled(false)
        }
    }

    override fun onResume() {
        super.onResume()
        applySessionSystemBars()
    }

    override fun onMultiWindowModeChanged(
        isInMultiWindowMode: Boolean,
        newConfig: android.content.res.Configuration,
    ) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        flutterChannel?.invokeMethod("windowModeChanged", null)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySessionSystemBars()
    }

    /** Flutter's binary messenger is main-thread only, including Binder callbacks. */
    private fun notifyFlutterPrivilegeStatus() {
        runOnUiThread {
            flutterChannel?.invokeMethod("shizukuStatusChanged", null)
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshBinderAvailability()
        Log.i(logTag, "privilege binder received alive=$shizukuBinderAvailable")
        notifyFlutterPrivilegeStatus()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshBinderAvailability()
        Log.w(logTag, "privilege binder death reported alive=$shizukuBinderAvailable")
        notifyFlutterPrivilegeStatus()
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == permissionRequestCode) {
            permissionHandler.removeCallbacks(permissionTimeout)
            Log.i(logTag, "Shizuku permission result=$grantResult")
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                
                runCatching { grantSecureSettings() }
                    .onSuccess { pendingPermissionResult?.success(true) }
                    .onFailure { pendingPermissionResult?.error("grant", it.message, null) }
            } else if (grantResult == PackageManager.PERMISSION_DENIED) {
                pendingPermissionResult?.error(
                    "permission_denied",
                    NativeStrings.text("nativePermissionDeniedToShizuku"),
                    null
                )
            } else {
                pendingPermissionResult?.error(
                    "permission_unknown",
                    "${NativeStrings.text("nativeUnknownPermissionResult")}: $grantResult",
                    null
                )
            }
            pendingPermissionResult = null
        }
    }

    override fun onStart() {
        super.onStart()
        DextopShortcuts.publish(applicationContext)
        if (display?.displayId == android.view.Display.DEFAULT_DISPLAY) {
            instance = this
            phoneTaskId = taskId
            if (!MirrorService.isActive()) {
                MirrorService.restorePhoneNavigation(this)
                runCatching { DisplayEnvironmentSettings(this).prepareInactiveState() }
                    .onFailure { Log.w(logTag, "inactive topology cleanup deferred", it) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (DextopShortcuts.isStartDisplayAction(this, intent)) {
            // A shortcut tapped while the app is already in the foreground gets
            // no lifecycle callback, so forward the action to Flutter directly.
            runOnUiThread { flutterChannel?.invokeMethod("shortcutAction", null) }
        }
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            phoneTaskId = -1
        }
        super.onDestroy()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        flutterChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName)
        flutterChannel?.setMethodCallHandler { call, result ->
            when (call.method) {
                "status" -> result.success(status())
                "sessionState" -> result.success(mapOf(
                    "autoMode" to CardexRelayService.activeMode(),
                    "active" to MirrorService.isActive(),
                    "inputDegraded" to MirrorService.isInputDegraded(),
                    "stopping" to MirrorService.isStopping(),
                    "autoConnected" to AndroidAutoMirrorActivity.isAutoConnected(),
                    "autoActive" to (
                        AndroidAutoMirrorActivity.isAutoSessionActive() ||
                            MirrorService.isAutoOnlySessionActive() ||
                            CardexRelayService.isRelaySessionActive()
                        )
                ))
                "launchContext" -> {
                    val launchDisplayId = display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
                    val sdk31 = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                    result.success(mapOf(
                        "displayId" to launchDisplayId,
                        // Material You: the wallpaper-derived accent and full OS dynamic scheme.
                        "accentColor" to (if (sdk31) getColor(android.R.color.system_accent1_500) else null),
                        "dynamicLight" to (if (sdk31) dynamicColorSchemeMap(dark = false) else null),
                        "dynamicDark" to (if (sdk31) dynamicColorSchemeMap(dark = true) else null),
                        "externalDisplay" to (launchDisplayId != android.view.Display.DEFAULT_DISPLAY),
                        // A freeform/multi-window window has its own caption bar and
                        // never sits under the status bar, yet Android still reports
                        // the status-bar inset to it.
                        "windowed" to isInMultiWindowMode,
                        "desktopWindow" to (
                            MirrorService.isActive() &&
                                launchDisplayId != android.view.Display.DEFAULT_DISPLAY
                            )
                    ))
                }
                "requestShizuku" -> requestShizuku(result)
                "openShizuku" -> openShizuku(result)
                "requestOverlayPermission" -> requestOverlayPermission(result)
                "embeddedPrivilegeInfo" -> result.success(mapOf("included" to false))
                "selectPrivilegeProvider" -> result.success(status())
                "showOverlayDemo" -> {
                    MirrorService.showOverlayDemo(this)
                    result.success(true)
                }
                "hideOverlayDemo" -> {
                    MirrorService.hideOverlayDemo()
                    result.success(null)
                }
                "foldableLaptopMode" -> {
                    MirrorService.updateLaptopModeEnabled(call.argument<Boolean>("enabled") == true)
                    result.success(null)
                }
                "laptopKeyboardTheme" -> {
                    val themeId = call.argument<String>("themeId")
                    if (themeId.isNullOrBlank()) {
                        result.error("invalid_theme", moe.n4tsu.dextop.localText("uiAKeyboardThemeIdIsRequired"), null)
                    } else {
                        MirrorService.updateLaptopTheme(themeId)
                        result.success(null)
                    }
                }
                "laptopSwipeLanguagesChanged" -> {
                    MirrorService.updateLaptopSwipeSettings(
                        call.argument<Boolean>("enabled")
                    )
                    result.success(null)
                }
                "previewLaptopOverlay" -> {
                    val themeId = call.argument<String>("themeId")
                    MirrorService.setPendingLaptopPreviewTheme(themeId)
                    if (MirrorService.showLaptopPreview(themeId)) result.success(true)
                    else {
                        MirrorService.showLaptopDemo(this)
                        result.success(true)
                    }
                }
                "hideLaptopDemo" -> {
                    MirrorService.hideLaptopDemo()
                    result.success(null)
                }
                "exitLaptopPreview" -> {
                    MirrorService.exitLaptopPreview()
                    result.success(null)
                }
                "hideOverlayForSettings" -> {
                    MirrorService.setOverlayHiddenForSettings(true)
                    result.success(null)
                }
                "restoreOverlayAfterSettings" -> {
                    MirrorService.setOverlayHiddenForSettings(false)
                    result.success(null)
                }
                "isFoldableDevice" -> result.success(MirrorService.isFoldableDevice(this))
                "setWindowManager" -> {
                    MirrorService.updateWindowManager()
                    result.success(null)
                }
                "externalDisplayState" -> result.success(MirrorService.externalDisplayState(this))
                "setExternalDisplay" -> {
                    val mode = call.argument<String>("mode") ?: "off"
                    if (mode !in setOf("off", "external", "mirror", "extend")) {
                        result.error("INVALID_DISPLAY_MODE", moe.n4tsu.dextop.localText("uiUnknownDisplayMode"), null)
                    } else {
                        getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).edit()
                            .putString("flutter.external_display_mode", mode).apply()
                        MirrorService.setExternalDisplay(mode) { outcome ->
                            result.success(if (outcome == "no_session") "ok" else outcome)
                        }
                    }
                }
                "plasmaSettingsChanged" -> {
                    MirrorService.reloadPlasmaSettings()
                    MirrorService.reloadWindowManager()
                    result.success(null)
                }
                "bookSettings" -> result.success(moe.n4tsu.dextop.plasma.BookStore.appearance(this))
                "setBookSetting" -> runCatching {
                    val key = call.argument<String>("key") ?: error(moe.n4tsu.dextop.localText("uiASettingKeyIsRequired"))
                    val store = moe.n4tsu.dextop.plasma.BookStore
                    if (key == "display_scale") {
                        val value = call.argument<Int>("value") ?: error(moe.n4tsu.dextop.localText("uiAScaleIsRequired"))
                        require(value in setOf(0, 100, 125, 150, 175, 200))
                        store.setDisplayScale(this, value)
                        MirrorService.displayScaleChanged()
                    } else if (key == store.TASKBAR_ALIGNMENT) {
                        val value = call.argument<String>("value") ?: "center"
                        require(value in setOf("left", "center", "right"))
                        store.setString(this, key, value)
                    } else if (key == store.ICON_PACK) {
                        val value = (call.argument<String>("value") ?: "").trim()
                        store.setString(this, key, value)
                    } else if (key == store.TRAY_IN_TASKBAR) {
                        val enabled = call.argument<Boolean>("value") ?: error(moe.n4tsu.dextop.localText("uiABooleanIsRequired"))
                        store.setFlag(this, store.TRAY_IN_TASKBAR, enabled)
                        store.setFlag(this, store.SHOW_TOP_BAR, !enabled)
                    } else if (key == store.SHOW_TOP_BAR) {
                        val enabled = call.argument<Boolean>("value") ?: error(moe.n4tsu.dextop.localText("uiABooleanIsRequired"))
                        store.setFlag(this, store.SHOW_TOP_BAR, enabled)
                        store.setFlag(this, store.TRAY_IN_TASKBAR, !enabled)
                    } else {
                        require(key in store.appearanceFlags)
                        store.setFlag(this, key, call.argument<Boolean>("value") ?: error(moe.n4tsu.dextop.localText("uiABooleanIsRequired")))
                    }
                    store.appearance(this)
                }.onSuccess(result::success).onFailure { result.error("BOOK_SETTING", it.message, null) }
                "listIconPacks" -> runCatching {
                    moe.n4tsu.dextop.plasma.IconPackManager.installedPacks(this).map {
                        mapOf("packageName" to it.packageName, "label" to it.label)
                    }
                }.onSuccess(result::success).onFailure { result.error("ICON_PACKS", it.message, null) }
                "activeWindowManager" -> result.success(MirrorService.activeWindowManager())
                "start" -> startDisplay(call.arguments as? Map<*, *>, result)
                "currentDeviceDisplayProfile" -> {
                    val builtIn = getSystemService(DisplayManager::class.java)
                        .getDisplay(android.view.Display.DEFAULT_DISPLAY)
                    val metrics = DisplayMetrics()
                    @Suppress("DEPRECATION")
                    builtIn?.getRealMetrics(metrics)
                    val width = metrics.widthPixels.takeIf { it > 0 }
                        ?: resources.displayMetrics.widthPixels
                    val height = metrics.heightPixels.takeIf { it > 0 }
                        ?: resources.displayMetrics.heightPixels
                    val densityScale = metrics.density.takeIf { it > 0f }
                        ?: resources.displayMetrics.density
                    val automaticDensity = (160 + densityScale * 24).toInt().coerceIn(160, 320)
                    result.success(mapOf(
                        "width" to maxOf(width, height),
                        "height" to minOf(width, height),
                        "density" to automaticDensity
                    ))
                }
                "stop" -> stopDisplay(result)
                "dismissSystemPrompt" -> {
                    MirrorService.restoreFromSystemDialog()
                    result.success(null)
                }
                "stopAuto" -> {
                    AndroidAutoMirrorActivity.stopAutoSessionFromPhone()
                    CardexRelayService.stopFromPhone()
                    result.success(null)
                }
                "apps" -> Thread {
                    val apps = AppCatalog(this).launchableApps()
                    runOnUiThread { result.success(apps) }
                }.start()
                "appsMetadata" -> Thread {
                    val apps = AppCatalog(this).launchableApps(includeIcons = false)
                    runOnUiThread { result.success(apps) }
                }.start()
                "appIcons" -> Thread {
                    val icons = AppCatalog(this).launchableAppIcons()
                    runOnUiThread { result.success(icons) }
                }.start()
                "launchApp" -> launchApp(call.arguments as? Map<*, *>, result)
                "launchAutoWorkspace" -> {
                    val id = call.argument<String>("id").orEmpty()
                    result.success(
                        CardexRelayService.isDecoratedDirectSessionActive() &&
                            id.isNotBlank() && MirrorService.launchCardexWorkspace(id)
                    )
                }
                "diagnostics" -> result.success(DeviceDiagnostics(this).report())
                "samsungDesktopSettings" -> runCatching {
                    SamsungDesktopSettings(this).read()
                }.onSuccess(result::success).onFailure {
                    Log.e(logTag, "Samsung desktop settings read failed", it)
                    result.error("SAMSUNG_SETTINGS_READ", it.message, null)
                }
                "openWirelessDisplay" -> {
                    result.success(WirelessDisplayManager.openWirelessDisplayPicker(this))
                }
                "wirelessDisplaySummary" -> {
                    val summary = WirelessDisplayManager.querySummary(this)
                    result.success(mapOf(
                        "smartViewInstalled" to summary.smartViewInstalled,
                        "presentationDisplays" to summary.presentationDisplays,
                        "wifiDisplayActive" to summary.wifiDisplayActive,
                    ))
                }
                "toggleGameMouseMode" -> {
                    result.success(MirrorService.toggleGameMouseMode())
                }
                "refreshSdexOverlays" -> {
                    MirrorService.refreshSdexOverlays()
                    result.success(true)
                }
                "displayTopology" -> Thread {
                    // An extended Dextop desktop is arranged by Dextop itself, not Android's topology.
                    val state = MirrorService.extendedDisplayArrangement() ?: DisplayTopologyController(this).read()
                    runOnUiThread { result.success(state) }
                }.start()
                "displayModeDisplays" -> Thread {
                    val state = DisplayTopologyController(this).availableDisplays()
                    runOnUiThread { result.success(state) }
                }.start()
                "displayEnvironmentSettings" -> Thread {
                    val state = DisplayEnvironmentSettings(this).read()
                    runOnUiThread { result.success(state) }
                }.start()
                "setDisplayEnvironmentSetting" -> Thread {
                    runCatching {
                        val id = call.argument<String>("id") ?: error(moe.n4tsu.dextop.localText("uiASettingIdIsRequired"))
                        val enabled = call.argument<Boolean>("enabled")
                            ?: error(moe.n4tsu.dextop.localText("uiABooleanValueIsRequired"))
                        DisplayEnvironmentSettings(this).write(id, enabled)
                    }.onSuccess { state ->
                        runOnUiThread { result.success(state) }
                    }.onFailure { error ->
                        runOnUiThread {
                            result.error("DISPLAY_ENVIRONMENT_WRITE", error.message, null)
                        }
                    }
                }.start()
                "setVirtualPointerProfile" -> runCatching {
                    val profile = call.argument<String>("profile")
                        ?: error(moe.n4tsu.dextop.localText("uiAVirtualPointerProfileIsRequired"))
                    val normalized = profile.lowercase().let {
                        when (it) {
                            "touchpad", "mouse", "software" -> it
                            else -> error(moe.n4tsu.dextop.InlineStrings.format(moe.n4tsu.dextop.localText("uiUnknownVirtualPointerProfile0"), profile))
                        }
                    }
                    MirrorService.setVirtualPointerProfile(normalized)
                    mapOf("virtualPointerProfile" to normalized)
                }.onSuccess(result::success).onFailure {
                    result.error("VIRTUAL_POINTER_PROFILE_WRITE", it.message, null)
                }
                "setDisplayTopology" -> if (MirrorService.extendedDisplayArrangement() != null) {
                    val positions = call.argument<Map<*, *>>("positions") ?: emptyMap<Any, Any>()
                    MirrorService.arrangeExtendedDisplays(positions) { applied ->
                        val state = MirrorService.extendedDisplayArrangement()
                        if (applied && state != null) result.success(state)
                        else result.error("DISPLAY_TOPOLOGY_WRITE", moe.n4tsu.dextop.localText("uiTheExtendedDesktopCouldNotBeArranged"), null)
                    }
                } else Thread {
                    runCatching {
                        val positions = call.argument<Map<*, *>>("positions")
                            ?: error(moe.n4tsu.dextop.localText("uiDisplayPositionsAreRequired"))
                        DisplayTopologyController(this).rearrange(positions)
                    }.onSuccess { state ->
                        runOnUiThread { result.success(state) }
                    }.onFailure { error ->
                        Log.e(logTag, "Display topology update failed", error)
                        runOnUiThread {
                            result.error("DISPLAY_TOPOLOGY_WRITE", error.cause?.message ?: error.message, null)
                        }
                    }
                }.start()
                "setExtendedDisplayScale" -> MirrorService.setExtendedDisplayScale(
                    call.argument<Int>("displayId") ?: -1, call.argument<Int>("percent") ?: 100,
                ) { applied ->
                    if (applied) result.success(null)
                    else result.error("display_setting", moe.n4tsu.dextop.localText("uiTheExtendedDesktopIsNotRunning"), null)
                }
                "setDisplayDensity", "setDisplayRotation", "displayPhysicalDensity" -> Thread {
                    runCatching {
                        val displayId = call.argument<Int>("displayId") ?: error(moe.n4tsu.dextop.localText("uiADisplayIdIsRequired"))
                        val controller = DisplayTopologyController(this)
                        when (call.method) {
                            "setDisplayDensity" -> controller.setDensity(displayId, call.argument<Int>("dpi") ?: 0)
                            "setDisplayRotation" -> controller.setRotation(displayId, call.argument<Int>("rotation") ?: 0)
                            else -> controller.physicalDensity(displayId)
                        }
                    }.onSuccess { value -> runOnUiThread { result.success(value) } }
                        .onFailure { error -> runOnUiThread { result.error("display_setting", error.message, null) } }
                }.start()
                "setDisplayPreferredMode" -> Thread {
                    runCatching {
                        val displayId = call.argument<Int>("displayId")
                            ?: error(moe.n4tsu.dextop.localText("uiADisplayIdIsRequired"))
                        val width = call.argument<Int>("width")
                            ?: error(moe.n4tsu.dextop.localText("uiADisplayWidthIsRequired"))
                        val height = call.argument<Int>("height")
                            ?: error(moe.n4tsu.dextop.localText("uiADisplayHeightIsRequired"))
                        val refreshRate = (call.argument<Number>("refreshRate")
                            ?: error(moe.n4tsu.dextop.localText("uiARefreshRateIsRequired"))).toFloat()
                        DisplayTopologyController(this).setPreferredMode(
                            displayId = displayId,
                            width = width,
                            height = height,
                            refreshRate = refreshRate
                        )
                    }.onSuccess { state ->
                        runOnUiThread { result.success(state) }
                    }.onFailure { error ->
                        Log.e(logTag, "Display mode update failed", error)
                        runOnUiThread {
                            result.error(
                                "DISPLAY_MODE_WRITE",
                                error.cause?.message ?: error.message,
                                null
                            )
                        }
                    }
                }.start()
                "setSamsungDesktopSetting" -> runCatching {
                    val id = call.argument<String>("id") ?: error(moe.n4tsu.dextop.localText("uiASettingIdIsRequired"))
                    SamsungDesktopSettings(this).write(id, call.argument<Any>("value"))
                    SamsungDesktopSettings(this).read()
                }.onSuccess(result::success).onFailure {
                    Log.e(logTag, "Samsung desktop setting write failed", it)
                    result.error("SAMSUNG_SETTINGS_WRITE", it.message, null)
                }
                "backupSamsungDesktopSettings" -> runCatching {
                    SamsungDesktopSettings(this).backupIfNeeded()
                }.onSuccess(result::success).onFailure {
                    result.error("SAMSUNG_SETTINGS_BACKUP", it.message, null)
                }
                "restoreSamsungDesktopSettings" -> runCatching {
                    SamsungDesktopSettings(this).restoreBackup()
                }.onSuccess(result::success).onFailure {
                    result.error("SAMSUNG_SETTINGS_RESTORE", it.message, null)
                }
                "lastSessionLog" -> result.success(OperationLog.readLastSession(this))
                "deviceReportIdentity" -> result.success(mapOf(
                    "manufacturer" to Build.MANUFACTURER,
                    "brand" to Build.BRAND,
                    "model" to Build.MODEL,
                    "device" to Build.DEVICE,
                    "product" to Build.PRODUCT,
                    "salesCode" to deviceSalesCode(),
                    "android" to Build.VERSION.RELEASE,
                    "sdk" to Build.VERSION.SDK_INT,
                    "incremental" to Build.VERSION.INCREMENTAL,
                    "buildId" to Build.ID,
                    "fingerprint" to Build.FINGERPRINT,
                    "securityPatch" to Build.VERSION.SECURITY_PATCH,
                    "displayBuild" to Build.DISPLAY,
                    "appVersion" to packageManager.getPackageInfo(packageName, 0).versionName,
                    "buildNumber" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        packageManager.getPackageInfo(packageName, 0).longVersionCode
                    } else {
                        @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionCode
                    }
                ))
                "sendDeviceReportEmail" -> {
                    val recipient = "dextop-device@n4t.su"
                    val subject = call.argument<String>("subject").orEmpty()
                    val body = call.argument<String>("body").orEmpty()
                    // Keep the recipient in the literal mailto path. Some mail
                    // clients ignore an address stored only in EXTRA_EMAIL or
                    // in an opaque Uri.Builder part.
                    val uri = Uri.parse(
                        "mailto:$recipient" +
                            "?to=${Uri.encode(recipient)}" +
                            "&subject=${Uri.encode(subject)}" +
                            "&body=${Uri.encode(body)}"
                    )
                    val email = Intent(Intent.ACTION_SENDTO, uri).apply {
                        putExtra(Intent.EXTRA_EMAIL, arrayOf(recipient))
                        putExtra("android.intent.extra.EMAIL", arrayOf(recipient))
                        putExtra(Intent.EXTRA_SUBJECT, subject)
                        putExtra(Intent.EXTRA_TEXT, body)
                    }
                    runCatching { startActivity(email) }
                        .onSuccess { result.success(null) }
                        .onFailure { result.error("EMAIL_UNAVAILABLE", it.message, null) }
                }
                "repairState" -> result.success(repairState())
                "repairAndroid" -> repairAndroid(result)
                "restartApp" -> restartApp(result)
                "consumeTileAction" -> {
                    val tile = intent?.action == DextopTileService.ACTION_OPEN_LAST_WORKSPACE
                    val requested = tile && DextopIntentToken.isGenuine(this, intent)
                    if (tile) intent?.action = null
                    result.success(requested)
                }
                "consumeShortcutAction" -> {
                    if (DextopShortcuts.isStartDisplayAction(this, intent)) {
                        // The extra survives the action reset; a later resume
                        // must not start the session a second time.
                        val closesAfterStart = DextopShortcuts.closesAfterStart(intent)
                        intent?.action = null
                        result.success(mapOf("closeAfterStart" to closesAfterStart))
                    } else {
                        result.success(null)
                    }
                }
                "finishActivity" -> {
                    // Control-center starts hand the screen back to the Dextop
                    // overlay, so the activity closes itself once it answered.
                    result.success(null)
                    runOnUiThread { finish() }
                }
                "pinShortcut" -> {
                    val channel = flutterChannel
                    if (channel == null) {
                        result.error(
                            "channel_unavailable",
                            moe.n4tsu.dextop.localText("uiTheFlutterChannelIsNotReady"),
                            null,
                        )
                    } else {
                        DextopShortcuts.requestPin(this, channel, result)
                    }
                }
                "metrics" -> result.success(DeviceDiagnostics(this).metrics(MirrorService.inputMode(), MirrorService.measuredFps()))
                "diagnosticReport" -> Thread {
                    OperationLog.i(this, "MainActivity", "diagnostic report requested")
                    val report = DiagnosticReport(this).build()
                    runOnUiThread { result.success(report) }
                }.start()
                "clearDiagnosticLog" -> {
                    OperationLog.clear(this)
                    result.success(null)
                }
                "shareDiagnosticReport" -> Thread {
                    val report = DiagnosticReport(this).build()
                    runOnUiThread {
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, moe.n4tsu.dextop.localText("uiDextopDiagnosticReport"))
                            putExtra(Intent.EXTRA_TEXT, report)
                        }, moe.n4tsu.dextop.localText("uiShareDiagnosticReport")))
                        result.success(null)
                    }
                }.start()
                "performanceHud" -> {
                    MirrorService.setPerformanceHud(call.argument<Boolean>("enabled") == true)
                    result.success(null)
                }
                "keepAwake" -> {
                    MirrorService.setKeepAwake(call.argument<Boolean>("enabled") == true)
                    result.success(null)
                }
                "recovery" -> result.success(SessionJournal(this).snapshot())
                "clearRecovery" -> discardRecovery(result)
                "openAccessibility" -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, result)
                "openWirelessDebugging" -> openWirelessDebuggingSettings(result)
                "openWirelessDebuggingSettingsOnly" -> openSystemWirelessDebuggingSettings(result)
                "requestEmbeddedNotificationPermission" -> result.success(false)
                "requestStoreNotificationPermission" -> result.success(false)
                "prepareEmbeddedPairingNotification" -> result.success(null)
                "startDisplayShare" -> {
                    val mirror = call.argument<Boolean>("mirrorMode") == true
                    val bitrate = call.argument<Int>("bitrateMbps") ?: 10
                    val password = call.argument<String>("password")
                    val companionOnly = call.argument<Boolean>("companionOnly") == true
                    val position = call.argument<String>("position")
                    result.success(
                        moe.n4tsu.dextop.display.VdexDisplayHost.start(
                            this,
                            mirrorMode = mirror,
                            bitrateMbps = bitrate,
                            password = password,
                            companionOnly = companionOnly,
                            position = position,
                        )
                    )
                }
                "setDisplaySharePosition" -> {
                    val pos = call.argument<String>("position") ?: "right"
                    val applied = moe.n4tsu.dextop.display.VdexDisplayHost.setPosition(this, pos)
                    result.success(applied)
                }
                "stopDisplayShare" -> {
                    moe.n4tsu.dextop.display.VdexDisplayHost.stop(this)
                    result.success(moe.n4tsu.dextop.display.VdexDisplayHost.currentStatus(this))
                }
                "displayShareStatus" -> {
                    result.success(moe.n4tsu.dextop.display.VdexDisplayHost.currentStatus(this))
                }
                "openUrl" -> {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(call.argument<String>("url"))))
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        flutterChannel = null
        permissionHandler.removeCallbacks(permissionTimeout)
        permissionHandler.removeCallbacks(startTimeout)
        pendingPermissionResult = null
        pendingStartResult = null
        distributionScope.cancel()
        DextopShortcuts.release()
        super.cleanUpFlutterEngine(flutterEngine)
    }

    private fun status(): Map<String, Any> {
        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        val installed = isShizukuInstalled()
        val wirelessDebuggingEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching {
                Settings.Global.getInt(contentResolver, "adb_wifi_enabled", 0) == 1
            }.getOrDefault(false)
        val binderAlive = refreshBinderAvailability()
        val running = binderAlive
        val granted = running && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val notificationGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val accessibilityComponent = ComponentName(this, MirrorService::class.java)
        val accessibilityEnabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty().split(':').any { raw ->
            ComponentName.unflattenFromString(raw)?.let { enabled ->
                enabled.packageName == accessibilityComponent.packageName &&
                    enabled.className == accessibilityComponent.className
            } == true
        }
        val carCompanionInstalled = runCatching {
            packageManager.getPackageInfo(CAR_COMPANION_PACKAGE, 0)
        }.isSuccess
        return mapOf(
            "autoMode" to CardexRelayService.activeMode(),
            "active" to MirrorService.isActive(),
            "inputDegraded" to MirrorService.isInputDegraded(),
            "stopping" to MirrorService.isStopping(),
            "autoConnected" to AndroidAutoMirrorActivity.isAutoConnected(),
            "autoActive" to (
                AndroidAutoMirrorActivity.isAutoSessionActive() ||
                    MirrorService.isAutoOnlySessionActive() ||
                    CardexRelayService.isRelaySessionActive()
                ),
            "carCompanionInstalled" to carCompanionInstalled,
            "privileged" to hasSecureSettingsPermission(),
            "shizukuInstalled" to installed,
            "stellarInstalled" to false,
            "originalShizukuInstalled" to installed,
            "bothPrivilegeProvidersInstalled" to false,
            "embeddedPrivilegeIncluded" to false,
            "embeddedPrivilegeSelected" to false,
            "embeddedPrivilegePaired" to false,
            "embeddedReconnecting" to false,
            "embeddedPairingState" to "idle",
            "privilegeProviderSelectionRequired" to false,
            "privilegeProvider" to "shizuku",
            "privilegeProviderId" to SHIZUKU_PACKAGE,
            "privilegeProviderName" to "Shizuku",
            "privilegeProviders" to if (installed) listOf(
                mapOf("id" to SHIZUKU_PACKAGE, "name" to "Shizuku", "kind" to "shizuku")
            ) else emptyList<Map<String, String>>(),
            "externalPrivilegeAuthorizationRequired" to false,
            "embeddedPrivilegeSetupRequired" to false,
            "embeddedNotificationGranted" to notificationGranted,
            "distributionChannel" to BuildConfig.DISTRIBUTION_CHANNEL,
            "accessibilityEnabled" to accessibilityEnabled,
            "overlayGranted" to Settings.canDrawOverlays(this),
            "wirelessDebuggingEnabled" to wirelessDebuggingEnabled,
            "shizukuBinderAlive" to binderAlive,
            "shizukuRunning" to running,
            "shizukuGranted" to granted,
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "androidVersion" to Build.VERSION.RELEASE,
            "sdk" to Build.VERSION.SDK_INT,
            "appVersion" to packageInfo.versionName.orEmpty(),
            "desktopMode" to DesktopEnvironmentRegistry.current().displayName,
            "defaultWindowManager" to DesktopEnvironmentRegistry.current().defaultWindowManager
        )
    }

    private fun requestShizuku(result: MethodChannel.Result) {
        val current = status()
        val installed = current["shizukuInstalled"] == true
        if (!installed) {
            result.error("shizuku_missing", NativeStrings.text("nativePleaseInstallShizuku"), null)
            return
        }
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            result.error("shizuku_offline", NativeStrings.text("nativePleaseStartShizuku"), null)
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            runCatching { grantSecureSettings() }
                .onSuccess {
                    
                    result.success(true)
                }
                .onFailure { result.error("grant", it.message, null) }
            return
        }
        if (pendingPermissionResult != null) {
            permissionHandler.removeCallbacks(permissionTimeout)
            pendingPermissionResult = null
        }
        pendingPermissionResult = result
        permissionHandler.postDelayed(permissionTimeout, 15_000)
        runCatching { Shizuku.requestPermission(permissionRequestCode) }.onFailure {
            permissionHandler.removeCallbacks(permissionTimeout)
            pendingPermissionResult = null
            result.error("permission", it.message, null)
        }
    }

    private fun requestOverlayPermission(result: MethodChannel.Result) {
        if (Settings.canDrawOverlays(this)) {
            result.success(true)
            return
        }
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }.onSuccess {
            result.success(false)
        }.onFailure { err ->
            result.error("overlay_permission", err.message, null)
        }
    }

    private fun openShizuku(result: MethodChannel.Result) {
        val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?: packageManager.getLaunchIntentForPackage("moe.shizuku.manager")
        if (launch != null) {
            startActivity(launch)
            result.success(null)
            return
        }
        runCatching {
            val url = if (Build.VERSION.SDK_INT >= 36) {
                "https://github.com/RikkaApps/Shizuku/releases"
            } else {
                "https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api"
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onSuccess {
            result.success(null)
        }.onFailure {
            result.error("shizuku", it.message, null)
        }
    }

    private fun isShizukuInstalled(): Boolean = runCatching {
        packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
    }.isSuccess || runCatching {
        packageManager.getPackageInfo("moe.shizuku.manager", 0)
    }.isSuccess

    private fun refreshBinderAvailability(): Boolean {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        shizukuBinderAvailable = alive
        return alive
    }

    private fun startDisplay(arguments: Map<*, *>?, result: MethodChannel.Result) {
        // Auto-only Dextop owns its own virtual display. Keep the phone-side
        // companion start disabled for now; otherwise both sessions race on
        // the shared overlay specification and can attach to the wrong HOME.
        if (AndroidAutoMirrorActivity.ownsAutoSession()) {
            result.error(
                "auto_session_active",
                moe.n4tsu.dextop.localText("uiStopTheAndroidAutoDextopSessionBeforeStartingDextopOnThisPhone"),
                null
            )
            return
        }
        val width = (arguments?.get("width") as? Number)?.toInt() ?: 1920
        val height = (arguments?.get("height") as? Number)?.toInt() ?: 1080
        val density = (arguments?.get("density") as? Number)?.toInt() ?: 240
        val secure = arguments?.get("secure") == true
        val desktopEnvironment = DesktopEnvironmentRegistry.current()
        val decorations = (arguments?.get("decorations") as? Boolean)
            ?: (desktopEnvironment.displayChromeMode == DisplayChromeMode.VISIBLE)
        if (width !in 480..7680 || height !in 480..7680 || density !in 80..640) {
            result.error("profile", NativeStrings.text("nativeDisplayProfileIsOutOfRange"), null)
            return
        }
        
        val binderReady = refreshBinderAvailability()
        val permissionGranted = binderReady && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!permissionGranted) {
            shizukuBinderAvailable = binderReady
            result.error(
                "shizuku_offline",
                NativeStrings.text("nativePleaseStartShizuku"),
                null
            )
            return
        }
        if (pendingStartResult != null) {
            result.error("start_busy", moe.n4tsu.dextop.localText("uiADextopStartIsAlreadyInProgress"), null)
            return
        }
        Log.i(logTag, "startDisplay ${width}x$height/$density decorations=$decorations secure=$secure")
        rememberOrientation()
        requestedOrientation = if (height > width) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        pendingStartResult = result
        permissionHandler.postDelayed(startTimeout, 12_000)
        MirrorService.launch(this, width, height, density, secure, decorations) { outcome ->
            runOnUiThread {
                val pendingResult = pendingStartResult ?: return@runOnUiThread
                pendingStartResult = null
                permissionHandler.removeCallbacks(startTimeout)
                outcome.onSuccess { pendingResult.success(it) }
                    .onFailure { pendingResult.error("start_failed", it.message, null) }
            }
        }
    }

    private fun stopDisplay(result: MethodChannel.Result) {
        Log.i(logTag, "stopDisplay")
        permissionHandler.removeCallbacks(startTimeout)
        pendingStartResult?.error("start_cancelled", moe.n4tsu.dextop.localText("uiDextopStartupWasCancelled"), null)
        pendingStartResult = null
        MirrorService.stopActive()
        restoreOrientation()
        result.success(null)
    }

    private fun discardRecovery(result: MethodChannel.Result) {
        Log.i(logTag, "discardRecovery")
        MirrorService.stopActive()
        runCatching {
            val journal = SessionJournal(this)
            runCatching { DisplayEnvironmentSettings(this).restoreTopology() }
                .onFailure { Log.e(logTag, "discard recovery topology restoration failed", it) }
            runCatching {
                PhoneRotationController.restoreRecorded(this, PrivilegedAccess(logTag), journal)
            }.onFailure { Log.e(logTag, "discard recovery rotation restoration failed", it) }
            journal.restoreSystemSettings()
            // Recovery restores Dextop-owned display and system settings only.
            // Accessibility is a user-managed permission; removing this app
            // from ENABLED_ACCESSIBILITY_SERVICES is especially disruptive on
            // Play builds, where the user must enable it again manually.
            runCatching {
                PrivilegedAccess(logTag).execute(
                    "cmd", "statusbar", "send-disable-flag", "none"
                )
            }
            journal.clear()
            restoreOrientation()
            getSharedPreferences("dextop_cleanup_state", MODE_PRIVATE).edit()
                .putBoolean("cleanup_pending", false)
                .putBoolean("paused_by_user", false)
                .remove("paused_workspace")
                .putLong("verified_at", System.currentTimeMillis())
                .commit()
        }.onSuccess {
            result.success(null)
        }.onFailure { error ->
            Log.e(logTag, "discard recovery failed", error)
            result.error("recovery", error.message, null)
        }
    }

    private fun repairState(): Map<String, Any> {
        val component = ComponentName(this, MirrorService::class.java)
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty().split(':').any {
            ComponentName.unflattenFromString(it)?.let { name ->
                name.packageName == packageName && name.className == component.className
            } == true
        }
        val cleanupPreferences = getSharedPreferences("dextop_cleanup_state", MODE_PRIVATE)
        val cleanupPending = cleanupPreferences.getBoolean("cleanup_pending", false)
        val cardexRepairRequired = cleanupPreferences.getBoolean(
            CardexRecoveryReceiver.KEY_REPAIR_REQUIRED,
            false
        )
        val pausedByUser = cleanupPreferences.getBoolean("paused_by_user", false)
        val recovery = SessionJournal(this).snapshot()
        val transactionOpen = recovery["transactionOpen"] == true
        val pausedSession = recovery["recoverable"] == true && recovery["phase"] == "paused"
        val autoSessionActive = AndroidAutoMirrorActivity.isAutoSessionActive() ||
            MirrorService.isAutoOnlySessionActive() ||
            CardexRelayService.isRelaySessionActive()
        val phoneSessionOwned = MirrorService.ownsPhoneSession()
        return mapOf(
            // Accessibility can legitimately remain enabled during setup/demo.
            // A user-paused session is also intentional and must be resumed or
            // discarded through the recovery card, never treated as corruption.
            // Auto owns the shared journal while the phone session is absent;
            // that is a valid independent session, not a recovery condition.
            "required" to (cardexRepairRequired ||
                (!phoneSessionOwned && !autoSessionActive &&
                    !pausedByUser && !pausedSession &&
                    (transactionOpen || cleanupPending))),
            "accessibilityResidual" to enabled,
            "displayResidual" to (cardexRepairRequired || (transactionOpen && !autoSessionActive)),
            "cleanupPending" to cleanupPending,
            "cardexInterrupted" to cardexRepairRequired,
            "pausedByUser" to pausedByUser,
            "pausedSession" to pausedSession,
            "autoActive" to autoSessionActive,
            "phoneSession" to phoneSessionOwned
        )
    }

    private fun repairAndroid(result: MethodChannel.Result) {
        runCatching {
            MirrorService.stopActive()
            val journal = SessionJournal(this)
            runCatching { DisplayEnvironmentSettings(this).restoreTopology() }
                .onFailure { Log.e(logTag, "repair topology restoration failed", it) }
            runCatching {
                PhoneRotationController.restoreRecorded(this, PrivilegedAccess(logTag), journal)
            }.onFailure { Log.e(logTag, "repair rotation restoration failed", it) }
            journal.restoreSystemSettings()
            // Keep the user's AccessibilityService selection intact. Restore
            // permission must not turn off Dextop on builds that require the
            // user to enable Accessibility manually.
            runCatching {
                val access = PrivilegedAccess(logTag)
                access.execute("cmd", "statusbar", "send-disable-flag", "none")
            }
            journal.clear()
            restoreOrientation()
            getSharedPreferences("dextop_cleanup_state", MODE_PRIVATE).edit()
                .putBoolean("cleanup_pending", false)
                .putBoolean("paused_by_user", false)
                .putBoolean(CardexRecoveryReceiver.KEY_REPAIR_REQUIRED, false)
                .remove("cardex_interruption_reason")
                .remove("cardex_interrupted_at")
                .putLong("verified_at", System.currentTimeMillis())
                .commit()
        }.onSuccess { result.success(null) }
            .onFailure { error -> result.error("repair", error.message, null) }
    }

    private fun restartApp(result: MethodChannel.Result) {
        result.success(null)
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        } ?: return
        Handler(Looper.getMainLooper()).postDelayed({
            startActivity(launch)
            finishAffinity()
        }, 120)
    }

    private fun launchApp(arguments: Map<*, *>?, result: MethodChannel.Result) {
        val packageName = arguments?.get("package") as? String
        if (packageName.isNullOrBlank()) {
            result.error("app", NativeStrings.text("nativeNoAppSelected"), null)
            return
        }
        if (!MirrorService.isActive()) {
            result.error("display", NativeStrings.text("nativePleaseStartDextopFirst"), null)
            return
        }
        val bounds = (arguments["bounds"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            ?.takeIf { it.size == 4 }
            ?.let { android.graphics.Rect(it[0], it[1], it[2], it[3]) }
        val position = arguments["position"] as? String
        fun attempt(remaining: Int) {
            val launched = if (position != null) {
                MirrorService.launchPackageAt(packageName, position)
            } else {
                MirrorService.launchPackage(packageName, bounds)
            }
            if (launched) result.success(null)
            else if (remaining > 0 && MirrorService.isActive()) {
                Handler(Looper.getMainLooper()).postDelayed({ attempt(remaining - 1) }, 150)
            } else result.error("app", NativeStrings.text("nativeCouldNotStartApp"), null)
        }
        attempt(20)
    }

    private fun writeOverlaySetting(
        value: String,
        result: MethodChannel.Result,
        onSuccess: () -> Unit = {}
    ) {
        if (hasSecureSettingsPermission()) {
            Log.i(logTag, "writeOverlaySetting direct value=$value")
            runCatching {
                Settings.Global.putString(contentResolver, "overlay_display_devices", value)
            }.onSuccess {
                onSuccess()
                result.success(null)
            }.onFailure {
                Log.e(logTag, "writeOverlaySetting failed", it)
                result.error("settings", it.message, null)
            }
            return
        }
        if (!PrivilegedAccess(logTag).isAvailable()) {
            result.error("permission", NativeStrings.text("nativeRequiresConnectionToShizukuAndPermissions"), null)
            return
        }
        runCatching {
            Log.i(logTag, "writeOverlaySetting through Shizuku value=$value")
            val command = PrivilegedAccess(logTag).execute(
                "settings", "put", "global", "overlay_display_devices", value
            )
            check(command.succeeded) { command.error.ifBlank { moe.n4tsu.dextop.localText("uiSettingsCommandFailed") } }
        }.onSuccess {
            onSuccess()
            result.success(null)
        }.onFailure {
            Log.e(logTag, "Shizuku settings command failed", it)
            result.error("settings", it.message, null)
        }
    }

    private fun openSettings(action: String, result: MethodChannel.Result) {
        runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onSuccess {
            result.success(null)
        }.onFailure {
            result.error("settings", it.message, null)
        }
    }

    private fun openWirelessDebuggingSettings(result: MethodChannel.Result) {
        openSystemWirelessDebuggingSettings(result)
    }

    private fun openSystemWirelessDebuggingSettings(result: MethodChannel.Result) {
        val actions = listOf(
            "android.settings.WIRELESS_DEBUGGING_SETTINGS",
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
        )
        val launched = actions.firstNotNullOfOrNull { action ->
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(packageManager) == null) return@firstNotNullOfOrNull null
            runCatching { startActivity(intent) }.getOrNull()?.let { action }
        }
        if (launched != null) {
            OperationLog.i(this, "MainActivity", "opened wireless debugging settings action=$launched")
            result.success(null)
        } else {
            result.error(
                "settings_unavailable",
                moe.n4tsu.dextop.localText("uiWirelessDebuggingSettingsAreUnavailableOnThisDevice"),
                null,
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != EMBEDDED_NOTIFICATION_PERMISSION_REQUEST) return
        val permissionGranted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        pendingNotificationPermissionResult?.let { result ->
            pendingNotificationPermissionResult = null
            result.success(permissionGranted)
            return
        }
        val result = pendingWirelessDebuggingResult ?: return
        pendingWirelessDebuggingResult = null
        if (permissionGranted) {
            openSystemWirelessDebuggingSettings(result)
        } else {
            result.error(
                "notification_permission_denied",
                moe.n4tsu.dextop.localText("uiNotificationPermissionIsRequiredToEnterThePairingCodeWhileWirelessDebuggingIsOpen"),
                null,
            )
        }
    }

    private fun hasSecureSettingsPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    }

    private fun grantSecureSettings() {
        if (!hasSecureSettingsPermission()) {
            Log.i(logTag, "grantSecureSettings package=$packageName")
            val command = PrivilegedAccess(logTag).execute(
                "pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS
            )
            // OxygenOS, ColorOS and HyperOS withhold this permission from the shell until a
            // developer option is turned on; the raw stack trace does not say so (#24).
            val grantPermission = "android.permission.GRANT_RUNTIME_PERMISSIONS"
            val blockedByDevice = grantPermission in command.error || grantPermission in command.output
            check(command.succeeded) {
                if (blockedByDevice) {
                    moe.n4tsu.dextop.localText("uiGrantBlockedByPermissionMonitoring")
                } else {
                    command.error.ifBlank { moe.n4tsu.dextop.localText("uiWRITESECURESETTINGSGrantFailed") }
                }
            }
            Log.i(logTag, "grantSecureSettings complete")
        }
        if (BuildConfig.DISTRIBUTION_CHANNEL == "github") {
            enableDextopAccessibilityService()
        }
    }

    private fun enableDextopAccessibilityService() {
        val component = ComponentName(this, MirrorService::class.java).flattenToString()
        val services = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty().split(':').filter { it.isNotBlank() }.toMutableSet()
        if (services.add(component)) {
            check(Settings.Secure.putString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services.joinToString(":")
            )) { moe.n4tsu.dextop.localText("uiUnableToEnableDextopAccessibilityService") }
        }
        check(Settings.Secure.putInt(
            contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            1
        )) { moe.n4tsu.dextop.localText("uiUnableToEnableAndroidAccessibilityServices") }
        Log.i(logTag, "Dextop accessibility service enabled for GitHub distribution")
    }

    private fun dynamicColorSchemeMap(dark: Boolean): Map<String, Int>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val scheme = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
        return mapOf(
            "primary" to scheme.primary.toArgb(),
            "onPrimary" to scheme.onPrimary.toArgb(),
            "primaryContainer" to scheme.primaryContainer.toArgb(),
            "onPrimaryContainer" to scheme.onPrimaryContainer.toArgb(),
            "primaryFixed" to scheme.primaryFixed.toArgb(),
            "primaryFixedDim" to scheme.primaryFixedDim.toArgb(),
            "onPrimaryFixed" to scheme.onPrimaryFixed.toArgb(),
            "onPrimaryFixedVariant" to scheme.onPrimaryFixedVariant.toArgb(),
            "secondary" to scheme.secondary.toArgb(),
            "onSecondary" to scheme.onSecondary.toArgb(),
            "secondaryContainer" to scheme.secondaryContainer.toArgb(),
            "onSecondaryContainer" to scheme.onSecondaryContainer.toArgb(),
            "secondaryFixed" to scheme.secondaryFixed.toArgb(),
            "secondaryFixedDim" to scheme.secondaryFixedDim.toArgb(),
            "onSecondaryFixed" to scheme.onSecondaryFixed.toArgb(),
            "onSecondaryFixedVariant" to scheme.onSecondaryFixedVariant.toArgb(),
            "tertiary" to scheme.tertiary.toArgb(),
            "onTertiary" to scheme.onTertiary.toArgb(),
            "tertiaryContainer" to scheme.tertiaryContainer.toArgb(),
            "onTertiaryContainer" to scheme.onTertiaryContainer.toArgb(),
            "tertiaryFixed" to scheme.tertiaryFixed.toArgb(),
            "tertiaryFixedDim" to scheme.tertiaryFixedDim.toArgb(),
            "onTertiaryFixed" to scheme.onTertiaryFixed.toArgb(),
            "onTertiaryFixedVariant" to scheme.onTertiaryFixedVariant.toArgb(),
            "error" to scheme.error.toArgb(),
            "onError" to scheme.onError.toArgb(),
            "errorContainer" to scheme.errorContainer.toArgb(),
            "onErrorContainer" to scheme.onErrorContainer.toArgb(),
            "surface" to scheme.surface.toArgb(),
            "onSurface" to scheme.onSurface.toArgb(),
            "onSurfaceVariant" to scheme.onSurfaceVariant.toArgb(),
            "surfaceDim" to scheme.surfaceDim.toArgb(),
            "surfaceBright" to scheme.surfaceBright.toArgb(),
            "surfaceContainerLowest" to scheme.surfaceContainerLowest.toArgb(),
            "surfaceContainerLow" to scheme.surfaceContainerLow.toArgb(),
            "surfaceContainer" to scheme.surfaceContainer.toArgb(),
            "surfaceContainerHigh" to scheme.surfaceContainerHigh.toArgb(),
            "surfaceContainerHighest" to scheme.surfaceContainerHighest.toArgb(),
            "inverseSurface" to scheme.inverseSurface.toArgb(),
            "onInverseSurface" to scheme.inverseOnSurface.toArgb(),
            "inversePrimary" to scheme.inversePrimary.toArgb(),
            "surfaceTint" to scheme.surfaceTint.toArgb(),
            "outline" to scheme.outline.toArgb(),
            "outlineVariant" to scheme.outlineVariant.toArgb(),
            "scrim" to scheme.scrim.toArgb(),
        )
    }

}
