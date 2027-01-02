package moe.n4tsu.dextop

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import android.util.Log
import moe.n4tsu.dextop.plasma.SystemUiCuller
import moe.n4tsu.dextop.plasma.SystemUiCuller.SettingSpec
import moe.n4tsu.dextop.plasma.SystemUiCuller.appendRestoreSetting

/**
 * Standalone root-only single-app Hyper Game Mode (available on any rooted Android device).
 *
 * Strictly focuses on clean app/UI isolation without touching CPU, GPU, RAM, power profiles,
 * thermal governors, or overclock sysfs nodes:
 * - Stops any running desktop session before launch.
 * - Uses Alarms-only DND (`cmd notification set_dnd alarms`, zen_mode=3) so calls & alerts
 *   are muted while media/game volume stays 100% unmuted and adjustable.
 * - Culls SystemUI bars, nav/back/home/recents, OEM gesture pills/edge panels/scrims,
 *   and user-selected third-party + non-critical system apps while hard-blocking crash-critical
 *   Android packages and framework overlays.
 * - Shows the centered Levi cleaning splash during cleanup, then launches the chosen app
 *   fullscreen with only the ultra-lean [HyperGameOverlayService] + `vdex_panicd` active.
 */
internal object HyperGameModeController {
    private const val TAG = "VdexHyperGame"
    private const val PREFS = "vdex_hyper_game_state"
    private const val ACTIVE_MARKER = "/data/adb/vdex/hyper_game.active"

    const val PRESET_BALANCED = "balanced"
    const val PRESET_COMPETITIVE = "competitive"
    const val PRESET_EXTREME = "extreme"

    private const val KEY_ACTIVE = "active"
    private const val KEY_TARGET_PKG = "target_pkg"
    private const val KEY_TARGET_LABEL = "target_label"
    private const val KEY_PRESET = "preset"
    private const val KEY_KEEP_GOOGLE_SIGNIN = "keep_google_signin"
    private const val KEY_PERSISTENT_HUD = "persistent_hud"
    private const val KEY_HUD_X = "hud_x"
    private const val KEY_HUD_Y = "hud_y"
    private const val KEY_USER_ALLOWED_PKGS = "user_allowed_pkgs"
    private const val KEY_USER_CULLED_PKGS = "user_culled_pkgs"
    private const val KEY_CULLED_SESSION_PKGS = "culled_session_pkgs"
    private const val KEY_MUTATED_OEM_KEYS = "mutated_oem_keys"
    private const val KEY_DEMOTED_HOME_PKG = "demoted_home_pkg"
    private const val KEY_POLICY_CONTROL_APPLIED = "policy_control_applied"

    /** Google Sign-In, OAuth, WebView, and Play Games auth packages. */
    internal val GOOGLE_SIGNIN_PACKAGES: Set<String> = setOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.gsf.login",
        "com.google.android.play.games",
        "com.google.android.webview",
        "com.android.webview",
    )

    /** Hard-protected packages that can crash Android, break audio/networking/calls/input, or lock out Vdex. */
    internal val CRASH_CRITICAL_EXACT: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.bluetooth",
        "com.android.se",
        "com.android.shell",
        "com.android.keychain",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.externalstorage",
        "com.android.localtransport",
        "com.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.mms.service",
        "com.android.captiveportallogin",
        "com.google.android.captiveportallogin",
        "com.android.webview",
        "com.google.android.webview",
    )

    internal val CRASH_CRITICAL_PREFIXES: List<String> = listOf(
        "com.android.providers.",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.android.connectivity",
        "com.google.android.connectivity",
        "com.android.wifi",
        "com.google.android.wifi",
        "com.android.inputmethod",
        "com.android.internal.",
        "com.qualcomm.",
        "vendor.",
        "android.auto_generated_rro",
        "com.sec.imsservice",
        "com.sec.android.sdhms",
    )

    internal fun isNonCullableFrameworkOverlay(packageName: String): Boolean =
        packageName.contains(".overlay.") ||
            packageName.endsWith(".resources") ||
            packageName.contains("auto_generated_rro") ||
            packageName.startsWith("com.android.theme.")

    /** Store, OEM pill/overlay, and bloat packages culled by default across presets. */
    internal val DEFAULT_OEM_AND_STORE_CULL: Set<String> = setOf(
        "com.android.vending",
        "com.samsung.android.app.cocktailbarservice",
        "com.samsung.android.app.clipboardedge",
        "com.samsung.android.app.smartcapture",
        "com.samsung.android.sidegesturepad",
        "com.samsung.android.game.gametools",
        "com.samsung.android.game.gos",
        "com.samsung.android.game.gamehome",
        "com.sec.android.app.gamehome",
        "com.sec.android.app.samsungapps",
        "com.samsung.android.bixby.agent",
        "com.samsung.android.app.spage",
    )

    /** Additional safe-to-cull user-facing system/OEM apps for Competitive & Extreme presets. */
    internal val SAFE_SYSTEM_CULL_CANDIDATES: Set<String> = setOf(
        "com.google.android.apps.wellbeing",
        "com.samsung.android.forest",
        "com.samsung.android.scloud",
        "com.samsung.android.oneconnect",
        "com.samsung.android.calendar",
        "com.samsung.android.app.notes",
        "com.samsung.android.app.reminder",
        "com.sec.android.gallery3d",
        "com.google.android.apps.photos",
        "com.google.android.youtube",
        "com.google.android.gm",
        "com.android.chrome",
        "com.sec.android.app.sbrowser",
        "com.samsung.android.ardrawing",
        "com.samsung.android.aremoji",
        "com.samsung.android.app.tips",
        "com.samsung.android.fmm",
        "com.samsung.android.mdx",
        "com.samsung.android.rubin.app",
        "com.samsung.android.scs",
        "com.sec.android.diagmonagent",
        "com.wssyncmldm",
        "com.sec.android.soagent",
    )

    private val CORE_SPECS: List<SettingSpec> = listOf(
        SettingSpec("saved_zen_mode", "global", "zen_mode"),
        SettingSpec("saved_heads_up", "global", "heads_up_notifications_enabled"),
        SettingSpec("saved_immersive_confirm", "secure", "immersive_mode_confirmations"),
        SettingSpec("saved_win_anim_scale", "global", "window_animation_scale"),
        SettingSpec("saved_trans_anim_scale", "global", "transition_animation_scale"),
        SettingSpec("saved_monitor_phantom_procs", "global", "settings_enable_monitor_phantom_procs"),
        SettingSpec("saved_disable_window_blurs", "global", "disable_window_blurs"),
        SettingSpec("saved_policy_control", "global", "policy_control"),
        SettingSpec("saved_show_touches", "system", "show_touches"),
        SettingSpec("saved_pointer_location", "system", "pointer_location"),
        SettingSpec("saved_cached_freezer", "global", "cached_apps_freezer"),
        SettingSpec("saved_nav_gesture_while_hidden", "global", "navigation_bar_gesture_while_hidden"),
        SettingSpec("saved_back_gesture_left", "secure", "back_gesture_inset_scale_left"),
        SettingSpec("saved_back_gesture_right", "secure", "back_gesture_inset_scale_right"),
        SettingSpec("saved_game_double_swipe", "secure", "game_double_swipe_enable"),
    )

    private val ALL_SPECS: List<SettingSpec> =
        CORE_SPECS + SystemUiCuller.OEM_CHROME_SPECS + SystemUiCuller.OEM_DESKTOP_SPECS

    internal data class LaunchableApp(
        val packageName: String,
        val label: String,
        val component: ComponentName,
        val isGame: Boolean,
        val icon: Drawable?,
    )

    internal data class CullAppEntry(
        val packageName: String,
        val label: String,
        val isSystem: Boolean,
        val isProtectedCritical: Boolean,
        val isGoogleSignIn: Boolean,
        val culled: Boolean,
    )

    internal data class ConfigState(
        val preset: String,
        val keepGoogleSignIn: Boolean,
        val persistentHud: Boolean,
        val userAllowed: Set<String>,
        val userCulled: Set<String>,
    )

    internal data class LaunchResult(
        val ok: Boolean,
        val message: String,
    )

    @Volatile
    var activeTargetPackage: String = ""
        private set

    @Volatile
    var activeTargetLabel: String = ""
        private set

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadConfig(context: Context): ConfigState {
        val p = prefs(context)
        return ConfigState(
            preset = p.getString(KEY_PRESET, PRESET_COMPETITIVE) ?: PRESET_COMPETITIVE,
            keepGoogleSignIn = p.getBoolean(KEY_KEEP_GOOGLE_SIGNIN, true),
            persistentHud = p.getBoolean(KEY_PERSISTENT_HUD, false),
            userAllowed = HashSet(p.getStringSet(KEY_USER_ALLOWED_PKGS, emptySet()) ?: emptySet()),
            userCulled = HashSet(p.getStringSet(KEY_USER_CULLED_PKGS, emptySet()) ?: emptySet()),
        )
    }

    fun saveConfig(context: Context, cfg: ConfigState) {
        prefs(context).edit()
            .putString(KEY_PRESET, cfg.preset)
            .putBoolean(KEY_KEEP_GOOGLE_SIGNIN, cfg.keepGoogleSignIn)
            .putBoolean(KEY_PERSISTENT_HUD, cfg.persistentHud)
            .putStringSet(KEY_USER_ALLOWED_PKGS, cfg.userAllowed)
            .putStringSet(KEY_USER_CULLED_PKGS, cfg.userCulled)
            .apply()
    }

    fun getHudPosition(context: Context): Pair<Int, Int> {
        val p = prefs(context)
        return p.getInt(KEY_HUD_X, 18) to p.getInt(KEY_HUD_Y, 18)
    }

    fun saveHudPosition(context: Context, x: Int, y: Int) {
        prefs(context).edit().putInt(KEY_HUD_X, x).putInt(KEY_HUD_Y, y).apply()
    }

    fun isPersistentHudEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PERSISTENT_HUD, false)

    fun setPersistentHudEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PERSISTENT_HUD, enabled).apply()
    }

    fun applyPresetDefaults(context: Context, preset: String): ConfigState {
        val cur = loadConfig(context)
        val next = when (preset) {
            PRESET_BALANCED -> cur.copy(
                preset = PRESET_BALANCED,
                keepGoogleSignIn = true,
                userAllowed = emptySet(),
                userCulled = emptySet(),
            )
            PRESET_EXTREME -> cur.copy(
                preset = PRESET_EXTREME,
                keepGoogleSignIn = cur.keepGoogleSignIn,
                userAllowed = emptySet(),
                userCulled = emptySet(),
            )
            else -> cur.copy(
                preset = PRESET_COMPETITIVE,
                keepGoogleSignIn = true,
                userAllowed = emptySet(),
                userCulled = emptySet(),
            )
        }
        saveConfig(context, next)
        return next
    }

    /** True if culling [packageName] could crash Android or break audio/networking/calls/input. */
    internal fun isCrashCriticalPackage(
        packageName: String,
        selfPackage: String,
        homePackage: String?,
        activeImePackage: String?,
        targetPackage: String? = null,
    ): Boolean {
        if (packageName == selfPackage || packageName == targetPackage) return true
        if (!homePackage.isNullOrBlank() && packageName == homePackage) return true
        if (!activeImePackage.isNullOrBlank() && packageName == activeImePackage) return true
        if (packageName in CRASH_CRITICAL_EXACT) return true
        if (isNonCullableFrameworkOverlay(packageName)) return true
        return CRASH_CRITICAL_PREFIXES.any { packageName.startsWith(it) }
    }

    /** Default cull decision for a package given [preset] and [keepGoogleSignIn]. */
    internal fun defaultShouldCull(
        packageName: String,
        isSystem: Boolean,
        preset: String,
        keepGoogleSignIn: Boolean,
    ): Boolean {
        if (packageName in DEFAULT_OEM_AND_STORE_CULL) return true
        if (keepGoogleSignIn && packageName in GOOGLE_SIGNIN_PACKAGES) return false
        if (!isSystem) return true
        return when (preset) {
            PRESET_BALANCED -> false
            PRESET_COMPETITIVE -> packageName in SAFE_SYSTEM_CULL_CANDIDATES
            PRESET_EXTREME -> packageName in SAFE_SYSTEM_CULL_CANDIDATES ||
                packageName.startsWith("com.samsung.android.app.") ||
                packageName.startsWith("com.google.android.apps.")
            else -> packageName in SAFE_SYSTEM_CULL_CANDIDATES
        }
    }

    /** Lists launchable apps with games sorted first, excluding Vdex itself. */
    fun loadLaunchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val selfPkg = context.packageName
        return runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .asSequence()
                .filter { it.activityInfo != null && it.activityInfo.packageName != selfPkg }
                .distinctBy { it.activityInfo.packageName }
                .map { ri ->
                    val ai = ri.activityInfo
                    val appInfo = ai.applicationInfo
                    val isGame = (appInfo.category == ApplicationInfo.CATEGORY_GAME) ||
                        @Suppress("DEPRECATION")
                        ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0)
                    LaunchableApp(
                        packageName = ai.packageName,
                        label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(ai.packageName),
                        component = ComponentName(ai.packageName, ai.name),
                        isGame = isGame,
                        icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                    )
                }
                .sortedWith(compareByDescending<LaunchableApp> { it.isGame }.thenBy { it.label.lowercase() })
                .toList()
        }.getOrDefault(emptyList())
    }

    /** Lists installed third-party and system packages for the Cull Manager UI. */
    fun loadCullAppEntries(context: Context, cfg: ConfigState, targetPackage: String?): List<CullAppEntry> {
        val pm = context.packageManager
        val homePkg = resolveDefaultHomePackage(context)
        val imePkg = resolveActiveImePackage(context)
        val selfPkg = context.packageName
        val apps = runCatching { pm.getInstalledApplications(PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
        return apps.asSequence()
            .filter { isValidPackageName(it.packageName) }
            .map { ai ->
                val pkg = ai.packageName
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isCritical = isCrashCriticalPackage(pkg, selfPkg, homePkg, imePkg, targetPackage)
                val isGms = pkg in GOOGLE_SIGNIN_PACKAGES
                val culled = if (isCritical) {
                    false
                } else when {
                    pkg in cfg.userAllowed -> false
                    pkg in cfg.userCulled -> true
                    else -> defaultShouldCull(pkg, isSystem, cfg.preset, cfg.keepGoogleSignIn)
                }
                CullAppEntry(
                    packageName = pkg,
                    label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg),
                    isSystem = isSystem,
                    isProtectedCritical = isCritical,
                    isGoogleSignIn = isGms,
                    culled = culled,
                )
            }
            .sortedWith(
                compareBy<CullAppEntry> { it.isProtectedCritical }
                    .thenBy { it.isSystem }
                    .thenBy { it.label.lowercase() },
            )
            .toList()
    }

    /** Pure decision helper for unit tests and runtime culling. */
    internal fun computePackagesToCull(
        installed: List<Pair<String, Boolean>>, // (packageName, isSystem)
        cfg: ConfigState,
        targetPackage: String,
        selfPackage: String,
        homePackage: String?,
        activeImePackage: String?,
    ): List<String> {
        val result = LinkedHashSet<String>()
        for (pkg in DEFAULT_OEM_AND_STORE_CULL) {
            if (!isCrashCriticalPackage(pkg, selfPackage, homePackage, activeImePackage, targetPackage) &&
                pkg !in cfg.userAllowed && isValidPackageName(pkg)
            ) {
                result.add(pkg)
            }
        }
        for ((pkg, isSystem) in installed) {
            if (!isValidPackageName(pkg)) continue
            if (isCrashCriticalPackage(pkg, selfPackage, homePackage, activeImePackage, targetPackage)) continue
            val shouldCull = when {
                pkg in cfg.userAllowed -> false
                pkg in cfg.userCulled -> true
                else -> defaultShouldCull(pkg, isSystem, cfg.preset, cfg.keepGoogleSignIn)
            }
            if (shouldCull) result.add(pkg)
        }
        return result.toList()
    }

    /**
     * Engages Hyper Game Mode for [targetPackage] / [component]. Must run off the main thread.
     * Arms and verifies `vdex_panicd` (with 2-button overlay + 3-button exit) BEFORE hiding UI.
     */
    fun engage(
        context: Context,
        targetPackage: String,
        targetLabel: String,
        component: ComponentName,
    ): LaunchResult {
        val appCtx = context.applicationContext
        if (!RootSuBridge.isSuModeActive()) {
            return LaunchResult(false, "Enable Root (SU) mode in Home first.")
        }
        if (!isValidPackageName(targetPackage)) {
            return LaunchResult(false, "Invalid package name.")
        }

        // 1. Ensure overlay permission first so the cleaning splash & Quick Overlay can draw.
        if (!Settings.canDrawOverlays(appCtx)) {
            RootSuBridge.execute("appops", "set", appCtx.packageName, "SYSTEM_ALERT_WINDOW", "allow")
        }

        // 2. Show full-screen Levi cleaning splash (80% centered GIF + caption) during cleanup.
        HyperGameCleaningSplash.show(appCtx)

        try {
            // 3. Stop any running desktop session so zero desktop overlays exist.
            if (MirrorService.isActive()) {
                MirrorService.stopActive()
                runCatching { Thread.sleep(350L) }
            }

            val cfg = loadConfig(appCtx)
            val snapshot = SystemUiCuller.readSettingsBatch(ALL_SPECS, timeoutSeconds = 10L)
            if (snapshot.isEmpty()) {
                return LaunchResult(false, "Failed to read baseline system settings via root.")
            }
            val homePkg = resolveDefaultHomePackage(appCtx)
            val activeImePkg = resolveActiveImePackage(appCtx)
            val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

            val (_, mutatedOem) = SystemUiCuller.buildCullScript(
                sdkInt = Build.VERSION.SDK_INT,
                snapshot = snapshot,
                disengageOemDesktop = true,
                isSamsung = isSamsung,
            )

            val installedPairs = runCatching {
                appCtx.packageManager.getInstalledApplications(PackageManager.MATCH_ALL).map {
                    it.packageName to ((it.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                }
            }.getOrDefault(emptyList())

            val packagesToCull = computePackagesToCull(
                installed = installedPairs,
                cfg = cfg,
                targetPackage = targetPackage,
                selfPackage = appCtx.packageName,
                homePackage = homePkg,
                activeImePackage = activeImePkg,
            )

            // 4. Build deterministic restore script & persist state BEFORE mutating anything.
            val restoreScript = buildRestoreScript(
                sdkInt = Build.VERSION.SDK_INT,
                targetPackage = targetPackage,
                closeTargetApp = true,
                snapshot = snapshot,
                mutatedOemIds = mutatedOem,
                culledPackages = packagesToCull,
                demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
                policyControlApplied = true,
            )

            val p = prefs(appCtx)
            saveSessionPrefs(
                prefs = p,
                targetPackage = targetPackage,
                targetLabel = targetLabel,
                snapshot = snapshot,
                mutatedOem = mutatedOem,
                culledPackages = packagesToCull,
                demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
            )
            activeTargetPackage = targetPackage
            activeTargetLabel = targetLabel

            // 5. Arm vdex_panicd with BOTH 3-button exit AND 2-button (Power+VolUp x2) overlay trigger.
            PanicDaemonController.arm(
                context = appCtx,
                restoreCommands = restoreScript,
                overlayAction = PanicDaemonController.ACTION_HYPER_OVERLAY_TOGGLE,
            )
            if (!verifyPanicDaemonAlive()) {
                p.edit().putBoolean(KEY_ACTIVE, false).apply()
                return LaunchResult(
                    false,
                    "Refused to start: hardware key daemon (vdex_panicd) did not start cleanly.",
                )
            }

            // 6. Run UI/app culling, Alarms-only DND (keeps media volume!), and launch target app fullscreen.
            val engageScript = buildEngageScript(
                sdkInt = Build.VERSION.SDK_INT,
                targetPackage = targetPackage,
                componentShort = component.flattenToShortString(),
                snapshot = snapshot,
                isSamsung = isSamsung,
                homePackage = homePkg?.takeIf { it != appCtx.packageName },
                packagesToCull = packagesToCull,
            )

            val res = RootSuBridge.executeScript(engageScript, timeoutSeconds = 30L)
            if (!res.succeeded) {
                Log.w(TAG, "engage script rc=${res.exitCode} err=${res.error}")
            }

            // 7. Start ONLY the ultra-lean overlay/button handler service and close Vdex UI activity.
            HyperGameOverlayService.start(appCtx, targetPackage, targetLabel)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { MainActivity.currentActivity()?.finishAndRemoveTask() }
            }
            runCatching { Thread.sleep(350L) }

            OperationLog.i(
                appCtx,
                TAG,
                "Hyper Game Mode active pkg=$targetPackage preset=${cfg.preset} culled=${packagesToCull.size}",
            )
            return LaunchResult(
                true,
                "Active. Power+VolUp x2 opens Quick Overlay; Power+VolUp+VolDown x3 exits.",
            )
        } finally {
            HyperGameCleaningSplash.dismiss()
        }
    }

    /**
     * Exits Hyper Game Mode cleanly from the Quick Overlay.
     * When [attendCall] is true, restores Android UI & DND and surfaces the incoming call
     * without force-closing the game; otherwise force-closes the game and returns to Home.
     */
    fun exitToAndroid(context: Context, attendCall: Boolean = false) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        val snapshot = LinkedHashMap<String, String>(ALL_SPECS.size)
        for (spec in ALL_SPECS) {
            snapshot[spec.id] = p.getString(spec.id, "").orEmpty()
        }
        val targetPkg = p.getString(KEY_TARGET_PKG, activeTargetPackage).orEmpty()
        val mutated = p.getStringSet(KEY_MUTATED_OEM_KEYS, emptySet()) ?: emptySet()
        val culled = (p.getStringSet(KEY_CULLED_SESSION_PKGS, emptySet()) ?: emptySet()).toList()
        val demotedHome = p.getString(KEY_DEMOTED_HOME_PKG, "").orEmpty().ifBlank { null }

        val restoreScript = buildRestoreScript(
            sdkInt = Build.VERSION.SDK_INT,
            targetPackage = targetPkg,
            closeTargetApp = !attendCall,
            snapshot = snapshot,
            mutatedOemIds = mutated,
            culledPackages = culled,
            demotedHomePkg = demotedHome,
            policyControlApplied = p.getBoolean(KEY_POLICY_CONTROL_APPLIED, true),
            launchHome = !attendCall,
        )

        RootSuBridge.executeScript(restoreScript, timeoutSeconds = 15L)
        if (attendCall) {
            RootSuBridge.executeScript(
                "am start -a android.intent.action.DIAL --display 0 2>/dev/null || " +
                    "am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 2>/dev/null || true",
                timeoutSeconds = 5L,
            )
            runCatching {
                val tm = appCtx.getSystemService(android.telecom.TelecomManager::class.java)
                tm?.showInCallScreen(false)
            }
        }
        PanicDaemonController.disarm()
        HyperGameOverlayService.stop(appCtx)
        p.edit().putBoolean(KEY_ACTIVE, false).apply()
        activeTargetPackage = ""
        activeTargetLabel = ""
    }

    /** Recovers state if Hyper Game Mode was interrupted unexpectedly (e.g. reboot). */
    fun recoverIfDirty(context: Context) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        if (!p.getBoolean(KEY_ACTIVE, false) || !RootSuBridge.isSuModeActive()) return
        Thread({
            runCatching {
                val markerExists = RootSuBridge.executeScript(
                    "[ -f $ACTIVE_MARKER ] && echo PRESENT || echo ABSENT",
                    timeoutSeconds = 4L,
                ).output.contains("PRESENT")
                if (!markerExists) {
                    p.edit().putBoolean(KEY_ACTIVE, false).apply()
                    return@runCatching
                }
                exitToAndroid(appCtx, attendCall = false)
                Log.i(TAG, "Recovered dirty Hyper Game Mode state cleanly")
            }.onFailure {
                Log.w(TAG, "recoverIfDirty failed: ${it.message}")
            }
        }, "VdexHyperGameRecover").apply { isDaemon = true }.start()
    }

    internal fun buildEngageScript(
        sdkInt: Int,
        targetPackage: String,
        componentShort: String,
        snapshot: Map<String, String>,
        isSamsung: Boolean,
        homePackage: String?,
        packagesToCull: List<String>,
    ): String = buildString {
        val qTarget = RootSuBridge.shellQuote(targetPackage)
        val qComp = RootSuBridge.shellQuote(componentShort)

        appendLine("mkdir -p /data/adb/vdex && touch $ACTIVE_MARKER && chmod 600 $ACTIVE_MARKER")

        // 1. Alarms-only DND (zen_mode=3) blocks calls, rings, and notification alerts
        //    WITHOUT muting or locking STREAM_MUSIC media volume.
        appendLine("cmd notification set_dnd alarms 2>/dev/null || true")
        appendLine("settings put global zen_mode 3 2>/dev/null || true")
        appendLine("settings put global heads_up_notifications_enabled 0 2>/dev/null || true")
        appendLine("settings put secure immersive_mode_confirmations confirmed 2>/dev/null || true")

        // 2. Aggressive full-UI culling: SystemUI bars, nav/back/home/recents, OEM pill/taskbar/edge, blur.
        val (cullScript, _) = SystemUiCuller.buildCullScript(
            sdkInt = sdkInt,
            snapshot = snapshot,
            disengageOemDesktop = true,
            isSamsung = isSamsung,
        )
        append(cullScript)
        appendLine("settings put global policy_control immersive.full=* 2>/dev/null || true")
        appendLine("settings put global navigation_bar_gesture_hint 0 2>/dev/null || true")
        appendLine("settings put global navigation_bar_gesture_while_hidden 0 2>/dev/null || true")
        appendLine("settings put secure back_gesture_inset_scale_left 0 2>/dev/null || true")
        appendLine("settings put secure back_gesture_inset_scale_right 0 2>/dev/null || true")
        appendLine("settings put secure game_double_swipe_enable 0 2>/dev/null || true")
        appendLine("settings put global navigationbar_hide_bar_enabled 1 2>/dev/null || true")
        appendLine("settings put secure hide_navigationbar_enable 3 2>/dev/null || true")
        appendLine("settings put global task_bar 0 2>/dev/null || true")
        appendLine("settings put secure edge_enable 0 2>/dev/null || true")
        if (isSamsung) {
            appendLine("settings put global desktop_windowing_force_hide_taskbar 1 2>/dev/null || true")
        }
        if (sdkInt >= 30) {
            appendLine(
                "cmd statusbar send-disable-flag back home recents search notification-peek " +
                    "statusbar-expansion system-icons clock notification-icons quick-settings 2>/dev/null || true",
            )
        }
        if (sdkInt >= 31) {
            appendLine("settings put global disable_window_blurs 1 2>/dev/null || true")
        }

        // Direct touch-only visual hygiene & zero window transition overhead.
        appendLine("settings put system show_touches 0 2>/dev/null || true")
        appendLine("settings put system pointer_location 0 2>/dev/null || true")
        appendLine("settings put global window_animation_scale 0 2>/dev/null || true")
        appendLine("settings put global transition_animation_scale 0 2>/dev/null || true")
        if (sdkInt >= 31) {
            appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
            appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
            appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
        }

        // Trim Home launcher memory without killing it so restore stays instant.
        if (!homePackage.isNullOrBlank()) {
            val qHome = RootSuBridge.shellQuote(homePackage)
            appendLine("am send-trim-memory $qHome COMPLETE 2>/dev/null || true")
        }

        // 3. Cull selected apps (Play Store, OEM overlays/bloat, user apps, safe system apps).
        for (pkg in packagesToCull) {
            val qPkg = RootSuBridge.shellQuote(pkg)
            appendLine("am force-stop $qPkg 2>/dev/null || true")
            appendLine("cmd appops set $qPkg RUN_IN_BACKGROUND ignore 2>/dev/null || true")
        }
        appendLine("settings put global cached_apps_freezer enabled 2>/dev/null || true")
        appendLine("am kill-all 2>/dev/null || true")

        // 4. Launch the single target app fullscreen on Display 0 (no CPU/GPU/RAM/power profile tweaks).
        appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
        appendLine(
            "am start --user current --display 0 --windowingMode 1 " +
                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                "-n $qComp 2>/dev/null || monkey -p $qTarget -c android.intent.category.LAUNCHER 1 2>/dev/null || true",
        )
    }

    internal fun buildRestoreScript(
        sdkInt: Int,
        targetPackage: String,
        closeTargetApp: Boolean,
        snapshot: Map<String, String>,
        mutatedOemIds: Set<String>,
        culledPackages: List<String>,
        demotedHomePkg: String?,
        policyControlApplied: Boolean,
        launchHome: Boolean = true,
    ): String = buildString {
        // 1. Close the single game app (unless attending an incoming call).
        if (targetPackage.isNotBlank() && isValidPackageName(targetPackage) && closeTargetApp) {
            val qTarget = RootSuBridge.shellQuote(targetPackage)
            appendLine("am force-stop $qTarget 2>/dev/null || true")
        }

        // 2. Restore background permissions for all culled packages.
        for (pkg in culledPackages) {
            if (isValidPackageName(pkg)) {
                appendLine("cmd appops set ${RootSuBridge.shellQuote(pkg)} RUN_IN_BACKGROUND allow 2>/dev/null || true")
            }
        }
        appendLine("cmd appops set com.android.vending RUN_IN_BACKGROUND allow 2>/dev/null || true")

        // 3. Restore DND / calls / notifications.
        val savedZen = snapshot["saved_zen_mode"].orEmpty()
        if (savedZen.isBlank() || savedZen == "0") {
            appendLine("cmd notification set_dnd off 2>/dev/null || true")
        }
        appendRestoreSetting("global", "zen_mode", savedZen.ifBlank { "0" })
        appendRestoreSetting("global", "heads_up_notifications_enabled", snapshot["saved_heads_up"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("secure", "immersive_mode_confirmations", snapshot["saved_immersive_confirm"])

        // 4. Restore SystemUI, gesture pill, taskbar, edge, blur.
        //    Self-heal against poisoned snapshots (e.g. if a previous session was interrupted
        //    before restore and a subsequent session snapshotted our own culled values).
        val safePolicyControl = snapshot["saved_policy_control"]
            ?.takeUnless { it.contains("immersive.full=*") }
        append(
            SystemUiCuller.buildRestoreScript(
                sdkInt = sdkInt,
                snapshot = snapshot,
                mutatedIds = mutatedOemIds,
                policyControlApplied = policyControlApplied,
                savedPolicyControl = safePolicyControl,
            ),
        )
        val safeHint = snapshot["oem_global_nav_gesture_hint"].orEmpty().takeUnless { it.isBlank() || it == "0" } ?: "1"
        val safeGestureWhileHidden = snapshot["saved_nav_gesture_while_hidden"].orEmpty().takeUnless { it.isBlank() || it == "0" } ?: "1"
        val safeBackLeft = snapshot["saved_back_gesture_left"].orEmpty().takeUnless { it.isBlank() || it == "0" || it == "0.0" } ?: "1.0"
        val safeBackRight = snapshot["saved_back_gesture_right"].orEmpty().takeUnless { it.isBlank() || it == "0" || it == "0.0" } ?: "1.0"
        val safeNavbarHide = snapshot["oem_global_navbar_hide_bar"].orEmpty().takeUnless { it == "1" }
        val safeHideNavbar = snapshot["oem_secure_hide_navbar_enable"].orEmpty().takeUnless { it == "3" }
        val safeGameDoubleSwipe = snapshot["saved_game_double_swipe"].orEmpty().takeUnless { it == "0" }
        appendRestoreSetting("global", "navigation_bar_gesture_hint", safeHint)
        appendRestoreSetting("global", "navigation_bar_gesture_while_hidden", safeGestureWhileHidden)
        appendRestoreSetting("secure", "back_gesture_inset_scale_left", safeBackLeft)
        appendRestoreSetting("secure", "back_gesture_inset_scale_right", safeBackRight)
        appendRestoreSetting("secure", "game_double_swipe_enable", safeGameDoubleSwipe)
        appendRestoreSetting("global", "navigationbar_hide_bar_enabled", safeNavbarHide)
        appendRestoreSetting("secure", "hide_navigationbar_enable", safeHideNavbar)
        appendRestoreSetting("global", "task_bar", snapshot["oem_global_task_bar"])
        appendRestoreSetting("secure", "edge_enable", snapshot["oem_secure_edge_enable"])
        appendLine("settings put global desktop_windowing_force_hide_taskbar 0 2>/dev/null || true")

        // 5. Restore animations, freezer, device_config, touch debug.
        appendRestoreSetting("global", "window_animation_scale", snapshot["saved_win_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("global", "transition_animation_scale", snapshot["saved_trans_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("system", "show_touches", snapshot["saved_show_touches"])
        appendRestoreSetting("system", "pointer_location", snapshot["saved_pointer_location"])
        appendRestoreSetting("global", "cached_apps_freezer", snapshot["saved_cached_freezer"])
        if (sdkInt >= 31) {
            appendLine("device_config set_sync_disabled_for_tests none 2>/dev/null || true")
            appendLine("device_config delete activity_manager max_phantom_processes 2>/dev/null || true")
            appendRestoreSetting("global", "settings_enable_monitor_phantom_procs", snapshot["saved_monitor_phantom_procs"])
            appendRestoreSetting("global", "disable_window_blurs", snapshot["saved_disable_window_blurs"])
        }

        appendLine("rm -f $ACTIVE_MARKER")
        if (launchHome) {
            appendLine("am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 2>/dev/null || true")
        }
        // Keep parameter referenced so restore call sites stay symmetric.
        if (!demotedHomePkg.isNullOrBlank()) {
            Log.d(TAG, "restored session with home=$demotedHomePkg")
        }
    }

    private fun verifyPanicDaemonAlive(): Boolean {
        val checkScript = """
            i=0
            while [ "${'$'}i" -lt 12 ]; do
              if [ -f ${PanicDaemonController.PID_FILE_PATH} ] && [ ! -L ${PanicDaemonController.PID_FILE_PATH} ]; then
                pid=${'$'}(cat ${PanicDaemonController.PID_FILE_PATH} 2>/dev/null || true)
                case "${'$'}pid" in ''|*[!0-9]*) pid='' ;; esac
                if [ -n "${'$'}pid" ] && kill -0 "${'$'}pid" 2>/dev/null && grep -q 'vdex_panicd' "/proc/${'$'}pid/cmdline" 2>/dev/null; then
                  echo PANICD_OK
                  exit 0
                fi
              fi
              sleep 0.1
              i=${'$'}((i+1))
            done
            echo PANICD_FAIL
            exit 1
        """.trimIndent()
        return RootSuBridge.executeScript(checkScript, timeoutSeconds = 5L).output.contains("PANICD_OK")
    }

    private fun saveSessionPrefs(
        prefs: SharedPreferences,
        targetPackage: String,
        targetLabel: String,
        snapshot: Map<String, String>,
        mutatedOem: Set<String>,
        culledPackages: List<String>,
        demotedHomePkg: String?,
    ) {
        val editor = prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_TARGET_PKG, targetPackage)
            .putString(KEY_TARGET_LABEL, targetLabel)
            .putStringSet(KEY_MUTATED_OEM_KEYS, mutatedOem)
            .putStringSet(KEY_CULLED_SESSION_PKGS, culledPackages.toSet())
            .putString(KEY_DEMOTED_HOME_PKG, demotedHomePkg.orEmpty())
            .putBoolean(KEY_POLICY_CONTROL_APPLIED, true)
        for (spec in ALL_SPECS) {
            editor.putString(spec.id, snapshot[spec.id].orEmpty())
        }
        editor.commit()
    }

    private fun resolveDefaultHomePackage(context: Context): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }.getOrNull()

    private fun resolveActiveImePackage(context: Context): String? = runCatching {
        val flat = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        flat?.let { ComponentName.unflattenFromString(it)?.packageName }
    }.getOrNull()

    private fun isValidPackageName(pkg: String): Boolean =
        pkg.isNotEmpty() && pkg.length <= 128 &&
            pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
}
