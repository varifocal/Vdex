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
 * Standalone root-only single-app Hyper Game Mode v2.
 *
 * - Completely separate from desktop sessions (stops MirrorService before launch).
 * - Uses Alarms-only DND (`cmd notification set_dnd alarms`, zen_mode=3) so calls & alerts
 *   are muted while media/game volume stays 100% unmuted and adjustable.
 * - Culls SystemUI bars, nav/back/home/recents, Samsung gesture pill, edge panels,
 *   Game Booster / GOS throttling, and user-selected third-party + non-critical system apps
 *   while hard-blocking crash-critical Android packages.
 * - Arms `vdex_panicd` with BOTH 3x(Power+VolUp+VolDown) exit AND 2x(Power+VolUp) quick overlay,
 *   and runs only the ultra-lean [HyperGameOverlayService].
 */
internal object HyperGameModeController {
    private const val TAG = "VdexHyperGame"
    private const val PREFS = "vdex_hyper_game_state"
    private const val ACTIVE_MARKER = "/data/adb/vdex/hyper_game.active"

    const val PRESET_BALANCED = "balanced"
    const val PRESET_COMPETITIVE = "competitive"
    const val PRESET_EXTREME = "extreme"

    // Hardware checkwall: Hyper Game Mode is exclusively calibrated and unlocked for SM-X216B (gta9p / blair).
    internal const val EXCLUSIVE_DEVICE_MODEL = "SM-X216B"
    internal const val EXCLUSIVE_DEVICE_BOARD = "blair"
    internal const val EXCLUSIVE_DEVICE_CODE = "gta9p"

    fun isDeviceSupported(
        model: String = Build.MODEL,
        board: String = Build.BOARD,
        device: String = Build.DEVICE,
    ): Boolean =
        model.equals(EXCLUSIVE_DEVICE_MODEL, ignoreCase = true) &&
            (board.equals(EXCLUSIVE_DEVICE_BOARD, ignoreCase = true) ||
                device.equals(EXCLUSIVE_DEVICE_CODE, ignoreCase = true))

    fun isFeatureAvailable(suActive: Boolean = RootSuBridge.isSuModeActive()): Boolean =
        suActive && isDeviceSupported()

    private const val KEY_ACTIVE = "active"
    private const val KEY_TARGET_PKG = "target_pkg"
    private const val KEY_TARGET_LABEL = "target_label"
    private const val KEY_PRESET = "preset"
    private const val KEY_PROFILE = "power_profile"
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
    private const val KEY_HW_SNAPSHOT_RAW = "hw_snapshot_raw"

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

    /** Store, OEM pill/overlay, and throttling packages culled by default across presets. */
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
        SettingSpec("saved_min_refresh_rate", "system", "min_refresh_rate"),
        SettingSpec("saved_peak_refresh_rate", "system", "peak_refresh_rate"),
        SettingSpec("saved_monitor_phantom_procs", "global", "settings_enable_monitor_phantom_procs"),
        SettingSpec("saved_disable_window_blurs", "global", "disable_window_blurs"),
        SettingSpec("saved_policy_control", "global", "policy_control"),
        SettingSpec("saved_show_touches", "system", "show_touches"),
        SettingSpec("saved_pointer_location", "system", "pointer_location"),
        SettingSpec("saved_cached_freezer", "global", "cached_apps_freezer"),
        SettingSpec("saved_nav_gesture_while_hidden", "global", "navigation_bar_gesture_while_hidden"),
        SettingSpec("saved_restricted_perf", "global", "restricted_device_performance"),
        SettingSpec("saved_low_power", "global", "low_power"),
        SettingSpec("saved_sem_cpu_resp", "global", "sem_enhanced_cpu_responsiveness"),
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
        val powerProfile: String,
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
    private var cachedHwSnapshot: HyperPowerProfiles.HardwareProfileSnapshot? = null

    @Volatile
    private var isExiting: Boolean = false

    @Volatile
    var currentPowerProfile: String = HyperPowerProfiles.PROFILE_PERFORMANCE
        private set

    @Volatile
    private var profileBeforeOverclock: String = HyperPowerProfiles.PROFILE_PERFORMANCE

    @Volatile
    var thermalStatus: HyperPowerProfiles.ThermalStatus = HyperPowerProfiles.ThermalStatus()
        private set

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
            powerProfile = p.getString(KEY_PROFILE, HyperPowerProfiles.PROFILE_PERFORMANCE)
                ?: HyperPowerProfiles.PROFILE_PERFORMANCE,
            keepGoogleSignIn = p.getBoolean(KEY_KEEP_GOOGLE_SIGNIN, true),
            persistentHud = p.getBoolean(KEY_PERSISTENT_HUD, false),
            userAllowed = HashSet(p.getStringSet(KEY_USER_ALLOWED_PKGS, emptySet()) ?: emptySet()),
            userCulled = HashSet(p.getStringSet(KEY_USER_CULLED_PKGS, emptySet()) ?: emptySet()),
        )
    }

    fun saveConfig(context: Context, cfg: ConfigState) {
        prefs(context).edit()
            .putString(KEY_PRESET, cfg.preset)
            .putString(KEY_PROFILE, cfg.powerProfile)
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
                powerProfile = HyperPowerProfiles.PROFILE_PERFORMANCE,
                keepGoogleSignIn = true,
                userAllowed = emptySet(),
                userCulled = emptySet(),
            )
            PRESET_EXTREME -> cur.copy(
                preset = PRESET_EXTREME,
                powerProfile = HyperPowerProfiles.PROFILE_OVERCLOCK,
                keepGoogleSignIn = cur.keepGoogleSignIn,
                userAllowed = emptySet(),
                userCulled = emptySet(),
            )
            else -> cur.copy(
                preset = PRESET_COMPETITIVE,
                powerProfile = HyperPowerProfiles.PROFILE_PERFORMANCE,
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

    fun getOrProbeHardware(context: Context): HyperPowerProfiles.HardwareProfileSnapshot {
        cachedHwSnapshot?.let { return it }
        return HyperPowerProfiles.probe(context).also { cachedHwSnapshot = it }
    }

    /** Switches power profile live mid-game from the quick overlay. */
    fun switchPowerProfileLive(context: Context, profileId: String): Boolean {
        if (!RootSuBridge.isSuModeActive() || !isDeviceSupported()) return false
        val hw = getOrProbeHardware(context)
        if (profileId != HyperPowerProfiles.PROFILE_OVERCLOCK) {
            profileBeforeOverclock = profileId
        }
        val script = HyperPowerProfiles.buildApplyScript(
            profileId = profileId,
            hw = hw,
            sdkInt = Build.VERSION.SDK_INT,
            targetPackage = activeTargetPackage.ifBlank { null },
        )
        val res = RootSuBridge.executeScript(script, timeoutSeconds = 6L)
        currentPowerProfile = profileId
        thermalStatus = thermalStatus.copy(
            overclockEnabled = profileId == HyperPowerProfiles.PROFILE_OVERCLOCK,
        )
        prefs(context).edit().putString(KEY_PROFILE, profileId).apply()
        return res.succeeded
    }

    /**
     * Dedicated overlay Overclock toggle button handler.
     * Refuses to engage if the SM-X216B thermal guard is currently latched in cooldown,
     * and returns a user-facing status note.
     */
    fun toggleOverclockLive(context: Context, enable: Boolean): Pair<Boolean, String> {
        if (!RootSuBridge.isSuModeActive() || !isDeviceSupported()) {
            return false to "Unavailable on this device"
        }
        if (enable) {
            val reading = HyperPowerProfiles.readSmX216bThermals()
            val (tier, latched) = HyperPowerProfiles.evaluateThermalTier(
                reading = reading,
                previousTier = thermalStatus.tier,
                wasLatched = thermalStatus.thermalLatched,
            )
            thermalStatus = thermalStatus.copy(
                dieC = reading.dieC,
                skinC = reading.skinC,
                battC = reading.battC,
                tier = tier,
                thermalLatched = latched,
            )
            if (tier == HyperPowerProfiles.ThermalTier.STEP_DOWN_2 ||
                tier == HyperPowerProfiles.ThermalTier.EMERGENCY_COOL
            ) {
                return false to "Too hot for OC (${reading.dieC}°C / ${reading.skinC}°C) — cooling down"
            }
            if (currentPowerProfile != HyperPowerProfiles.PROFILE_OVERCLOCK) {
                profileBeforeOverclock = currentPowerProfile
            }
            switchPowerProfileLive(context, HyperPowerProfiles.PROFILE_OVERCLOCK)
            return true to "SM-X216B Turbo OC active (guard < ${HyperPowerProfiles.DIE_LIMIT_C}°C)"
        } else {
            val fallback = profileBeforeOverclock.takeIf { it != HyperPowerProfiles.PROFILE_OVERCLOCK }
                ?: HyperPowerProfiles.PROFILE_PERFORMANCE
            switchPowerProfileLive(context, fallback)
            return false to "Overclock off · ${fallback.replaceFirstChar { it.uppercase() }}"
        }
    }

    /**
     * Closed-loop 3-zone thermal governor + OEM anti-reclamp tick run by [HyperGameOverlayService].
     * Continuously monitors SM-X216B Die, Skin, and Battery temps; if any threshold is reached,
     * automatically steps down clocks (or cuts off Overclock in Emergency Cool) so nothing ever overheats.
     */
    fun runClampGuardOnce(context: Context) {
        if (isExiting || !RootSuBridge.isSuModeActive() || !isDeviceSupported()) return
        val hw = cachedHwSnapshot ?: return
        val reading = HyperPowerProfiles.readSmX216bThermals()
        val prev = thermalStatus
        val (nextTier, nextLatched) = HyperPowerProfiles.evaluateThermalTier(
            reading = reading,
            previousTier = prev.tier,
            wasLatched = prev.thermalLatched,
        )
        var effectiveProfile = currentPowerProfile
        var ocEnabled = effectiveProfile == HyperPowerProfiles.PROFILE_OVERCLOCK

        if (nextTier == HyperPowerProfiles.ThermalTier.EMERGENCY_COOL && ocEnabled) {
            // Hard emergency cutout: disengage Overclock completely so the tablet cools down fast.
            effectiveProfile = HyperPowerProfiles.PROFILE_ECO
            currentPowerProfile = effectiveProfile
            ocEnabled = false
        }

        thermalStatus = HyperPowerProfiles.ThermalStatus(
            dieC = reading.dieC,
            skinC = reading.skinC,
            battC = reading.battC,
            tier = nextTier,
            overclockEnabled = ocEnabled,
            thermalLatched = nextLatched,
        )

        if (isExiting) return

        // If we just recovered from a thermal step-down back to NOMINAL, re-apply the requested profile cleanly.
        val script = if (nextTier == HyperPowerProfiles.ThermalTier.NOMINAL &&
            prev.tier != HyperPowerProfiles.ThermalTier.NOMINAL
        ) {
            HyperPowerProfiles.buildApplyScript(
                profileId = effectiveProfile,
                hw = hw,
                sdkInt = Build.VERSION.SDK_INT,
                targetPackage = activeTargetPackage.ifBlank { null },
            )
        } else {
            HyperPowerProfiles.buildThermalEnforcementScript(
                tier = nextTier,
                requestedProfileId = effectiveProfile,
                hw = hw,
                targetPackage = activeTargetPackage.ifBlank { null },
            )
        }
        if (script.isNotBlank() && !isExiting) {
            RootSuBridge.executeScript(script, timeoutSeconds = 3L)
        }
    }

    /** Reclaims cached background RAM without evicting hot shared libraries or shader caches. */
    fun reclaimRamNow(): Boolean {
        if (!RootSuBridge.isSuModeActive()) return false
        val script = "am kill-all 2>/dev/null || true\n" +
            "echo 1 > /proc/sys/vm/compact_memory 2>/dev/null || true"
        return RootSuBridge.executeScript(script, timeoutSeconds = 6L).succeeded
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
        if (!isDeviceSupported()) {
            return LaunchResult(false, "Hyper Game Mode is locked to Galaxy Tab A9+ 5G (SM-X216B).")
        }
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
            val hw = HyperPowerProfiles.probe(appCtx).also { cachedHwSnapshot = it }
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
                hw = hw,
                culledPackages = packagesToCull,
                demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
                policyControlApplied = true,
            )

            val p = prefs(appCtx)
            isExiting = false
            saveSessionPrefs(
                prefs = p,
                targetPackage = targetPackage,
                targetLabel = targetLabel,
                snapshot = snapshot,
                mutatedOem = mutatedOem,
                culledPackages = packagesToCull,
                demotedHomePkg = homePkg?.takeIf { it != appCtx.packageName },
                hwSnapshotSerialized = HyperPowerProfiles.serialize(hw),
            )
            activeTargetPackage = targetPackage
            activeTargetLabel = targetLabel
            currentPowerProfile = cfg.powerProfile
            if (cfg.powerProfile != HyperPowerProfiles.PROFILE_OVERCLOCK) {
                profileBeforeOverclock = cfg.powerProfile
            }
            thermalStatus = HyperPowerProfiles.ThermalStatus(
                overclockEnabled = cfg.powerProfile == HyperPowerProfiles.PROFILE_OVERCLOCK,
            )

            // 5. Arm vdex_panicd with BOTH 3-button exit AND 2-button (Power+VolUp x2) overlay trigger!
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

            // 6. Run full culling, Alarms-only DND (keeps media volume!), RAM reclaim, power profile, launch game.
            val engageScript = buildEngageScript(
                sdkInt = Build.VERSION.SDK_INT,
                targetPackage = targetPackage,
                componentShort = component.flattenToShortString(),
                snapshot = snapshot,
                isSamsung = isSamsung,
                hw = hw,
                powerProfileId = cfg.powerProfile,
                homePackage = homePkg?.takeIf { it != appCtx.packageName },
                packagesToCull = packagesToCull,
            )

            val res = RootSuBridge.executeScript(engageScript, timeoutSeconds = 30L)
            if (!res.succeeded) {
                Log.w(TAG, "engage script rc=${res.exitCode} err=${res.error}")
            }

            // 7. Start ONLY the ultra-lean overlay/button handler service, close Vdex UI activity,
            //    and let the target game take over cleanly before dismissing the cleaning splash.
            HyperGameOverlayService.start(appCtx, targetPackage, targetLabel)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { MainActivity.currentActivity()?.finishAndRemoveTask() }
            }
            runCatching { Thread.sleep(350L) }

            OperationLog.i(
                appCtx,
                TAG,
                "Hyper Game Mode active pkg=$targetPackage preset=${cfg.preset} profile=${cfg.powerProfile} culled=${packagesToCull.size}",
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
        isExiting = true
        // Stop the mid-game clamp guard FIRST so it can never race with hardware restoration.
        HyperGameOverlayService.stopClampGuardNow()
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
        val persistedHw = HyperPowerProfiles.deserialize(p.getString(KEY_HW_SNAPSHOT_RAW, "").orEmpty())
        val hw = persistedHw ?: cachedHwSnapshot ?: HyperPowerProfiles.probe(appCtx)

        val restoreScript = buildRestoreScript(
            sdkInt = Build.VERSION.SDK_INT,
            targetPackage = targetPkg,
            closeTargetApp = !attendCall,
            snapshot = snapshot,
            mutatedOemIds = mutated,
            hw = hw,
            culledPackages = culled,
            demotedHomePkg = demotedHome,
            policyControlApplied = p.getBoolean(KEY_POLICY_CONTROL_APPLIED, true),
            launchHome = !attendCall,
        )

        RootSuBridge.executeScript(restoreScript, timeoutSeconds = 15L)
        if (attendCall) {
            // Surface the active ringing / ongoing call screen immediately.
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
        cachedHwSnapshot = null
        isExiting = false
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
        hw: HyperPowerProfiles.HardwareProfileSnapshot,
        powerProfileId: String,
        homePackage: String?,
        packagesToCull: List<String>,
    ): String = buildString {
        val qTarget = RootSuBridge.shellQuote(targetPackage)
        val qComp = RootSuBridge.shellQuote(componentShort)

        appendLine("mkdir -p /data/adb/vdex && touch $ACTIVE_MARKER && chmod 600 $ACTIVE_MARKER")

        // 1. Alarms-only DND (zen_mode=3) blocks calls, rings, and notification alerts
        //    WITHOUT muting or locking STREAM_MUSIC media volume!
        appendLine("cmd notification set_dnd alarms 2>/dev/null || true")
        appendLine("settings put global zen_mode 3 2>/dev/null || true")
        appendLine("settings put global heads_up_notifications_enabled 0 2>/dev/null || true")
        appendLine("settings put secure immersive_mode_confirmations confirmed 2>/dev/null || true")

        // 2. Aggressive full-UI culling: SystemUI bars, nav/back/home/recents, Samsung pill/taskbar/edge, blur.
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

        // Direct touch-only visual hygiene.
        appendLine("settings put system show_touches 0 2>/dev/null || true")
        appendLine("settings put system pointer_location 0 2>/dev/null || true")

        // Trim and demote Home launcher (never killed so restore stays instant).
        if (!homePackage.isNullOrBlank()) {
            val qHome = RootSuBridge.shellQuote(homePackage)
            appendLine("am send-trim-memory $qHome COMPLETE 2>/dev/null || true")
            appendLine(
                "for _hpid in $(pidof $qHome 2>/dev/null); do " +
                    "for _cg in /dev/cpuset/background/cgroup.procs /sys/fs/cgroup/cpuset/background/cgroup.procs " +
                    "/sys/fs/cgroup/background/cgroup.procs; do " +
                    "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                    "renice -n 10 -p \"\$_hpid\" 2>/dev/null || true; done || true",
            )
        }

        // 3. Cull selected apps (Play Store, OEM pills/GOS, user apps, safe system apps).
        //    Never run `pm trim-caches` or `drop_caches`: those wipe compiled Vulkan/OpenGL
        //    shader caches (`code_cache`) and evict hot shared libraries, causing heavy stutter!
        for (pkg in packagesToCull) {
            val qPkg = RootSuBridge.shellQuote(pkg)
            appendLine("am force-stop $qPkg 2>/dev/null || true")
            appendLine("cmd appops set $qPkg RUN_IN_BACKGROUND ignore 2>/dev/null || true")
        }
        appendLine("settings put global cached_apps_freezer enabled 2>/dev/null || true")
        appendLine("am kill-all 2>/dev/null || true")

        // 4. Universal Android performance squeezing + selected dynamic hardware power profile.
        appendLine("settings put global window_animation_scale 0 2>/dev/null || true")
        appendLine("settings put global transition_animation_scale 0 2>/dev/null || true")
        if (sdkInt >= 31) {
            appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
            appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
            appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
        }
        append(HyperPowerProfiles.buildApplyScript(powerProfileId, hw, sdkInt, targetPackage))

        // 5. Launch the single target app fullscreen on Display 0 and pin ALL its threads to top-app.
        appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
        appendLine(
            "am start --user current --display 0 --windowingMode 1 " +
                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                "-n $qComp 2>/dev/null || monkey -p $qTarget -c android.intent.category.LAUNCHER 1 2>/dev/null || true",
        )
        val msmUnlockCmd = if (hw.hasMsmPerfMax && powerProfileId != HyperPowerProfiles.PROFILE_ECO) {
            val pairs = HyperPowerProfiles.formatMsmCpuPairs(hw) { 2_147_483_647L }
            if (pairs.isNotEmpty()) {
                "echo ${RootSuBridge.shellQuote(pairs)} > /sys/kernel/msm_performance/parameters/cpu_max_freq 2>/dev/null || true; "
            } else ""
        } else ""
        // Pin the game process into top-app cpuset/cpuctl + boost I/O & OOM protection.
        // Deliberately do NOT renice all `/proc/$gpid/task/*` threads to the same priority:
        // that destroys the game engine's own render > main > audio > background-loader hierarchy.
        appendLine(
            "(i=0; while [ \"\$i\" -lt 30 ]; do " +
                "_gpid=\$(pidof $qTarget 2>/dev/null | awk '{print \$1}'); " +
                "if [ -n \"\$_gpid\" ]; then " +
                "for _cg in /dev/cpuset/top-app/cgroup.procs /sys/fs/cgroup/cpuset/top-app/cgroup.procs /sys/fs/cgroup/top-app/cgroup.procs /dev/cpuctl/top-app/cgroup.procs; do " +
                "[ -w \"\$_cg\" ] && echo \"\$_gpid\" > \"\$_cg\" 2>/dev/null || true; done; " +
                "ionice -c 1 -n 0 -p \"\$_gpid\" 2>/dev/null || true; " +
                "echo -500 > \"/proc/\$_gpid/oom_score_adj\" 2>/dev/null || true; " +
                msmUnlockCmd +
                "for _p in /sys/devices/system/cpu/cpufreq/policy*; do " +
                "_mx=\$(cat \"\$_p/cpuinfo_max_freq\" 2>/dev/null || true); " +
                "[ -n \"\$_mx\" ] && echo \"\$_mx\" > \"\$_p/scaling_max_freq\" 2>/dev/null || true; done; " +
                "break; fi; sleep 0.2; i=\$((i+1)); done) >/dev/null 2>&1 &",
        )
    }

    internal fun buildRestoreScript(
        sdkInt: Int,
        targetPackage: String,
        closeTargetApp: Boolean,
        snapshot: Map<String, String>,
        mutatedOemIds: Set<String>,
        hw: HyperPowerProfiles.HardwareProfileSnapshot,
        culledPackages: List<String>,
        demotedHomePkg: String?,
        policyControlApplied: Boolean,
        launchHome: Boolean = true,
    ): String = buildString {
        // 1. Close the single game app (unless attending an incoming call).
        if (targetPackage.isNotBlank() && isValidPackageName(targetPackage)) {
            val qTarget = RootSuBridge.shellQuote(targetPackage)
            if (closeTargetApp) {
                appendLine("am force-stop $qTarget 2>/dev/null || true")
            }
            if (sdkInt >= 31) {
                appendLine("cmd game reset $qTarget 2>/dev/null || true")
            }
        }

        // 2. Restore CPU/GPU/PowerHAL/VM knobs.
        append(HyperPowerProfiles.buildRestoreHardwareScript(hw, sdkInt))

        // 3. Restore background permissions for all culled packages.
        for (pkg in culledPackages) {
            if (isValidPackageName(pkg)) {
                appendLine("cmd appops set ${RootSuBridge.shellQuote(pkg)} RUN_IN_BACKGROUND allow 2>/dev/null || true")
            }
        }
        appendLine("cmd appops set com.android.vending RUN_IN_BACKGROUND allow 2>/dev/null || true")

        // 4. Restore DND / calls / notifications.
        val savedZen = snapshot["saved_zen_mode"].orEmpty()
        if (savedZen.isBlank() || savedZen == "0") {
            appendLine("cmd notification set_dnd off 2>/dev/null || true")
        }
        appendRestoreSetting("global", "zen_mode", savedZen.ifBlank { "0" })
        appendRestoreSetting("global", "heads_up_notifications_enabled", snapshot["saved_heads_up"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("secure", "immersive_mode_confirmations", snapshot["saved_immersive_confirm"])

        // 5. Restore SystemUI, gesture pill, taskbar, edge, blur, and Home launcher.
        append(
            SystemUiCuller.buildRestoreScript(
                sdkInt = sdkInt,
                snapshot = snapshot,
                mutatedIds = mutatedOemIds,
                policyControlApplied = policyControlApplied,
                savedPolicyControl = snapshot["saved_policy_control"],
            ),
        )
        appendRestoreSetting("global", "navigation_bar_gesture_hint", snapshot["oem_global_nav_gesture_hint"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("global", "navigation_bar_gesture_while_hidden", snapshot["saved_nav_gesture_while_hidden"])
        appendRestoreSetting("secure", "back_gesture_inset_scale_left", snapshot["saved_back_gesture_left"])
        appendRestoreSetting("secure", "back_gesture_inset_scale_right", snapshot["saved_back_gesture_right"])
        appendRestoreSetting("secure", "game_double_swipe_enable", snapshot["saved_game_double_swipe"])
        appendRestoreSetting("global", "restricted_device_performance", snapshot["saved_restricted_perf"])
        appendRestoreSetting("global", "low_power", snapshot["saved_low_power"])
        appendRestoreSetting("global", "sem_enhanced_cpu_responsiveness", snapshot["saved_sem_cpu_resp"])
        appendRestoreSetting("global", "navigationbar_hide_bar_enabled", snapshot["oem_global_navbar_hide_bar"])
        appendRestoreSetting("secure", "hide_navigationbar_enable", snapshot["oem_secure_hide_navbar_enable"])
        appendRestoreSetting("global", "task_bar", snapshot["oem_global_task_bar"])
        appendRestoreSetting("secure", "edge_enable", snapshot["oem_secure_edge_enable"])
        appendLine("settings put global desktop_windowing_force_hide_taskbar 0 2>/dev/null || true")
        if (!demotedHomePkg.isNullOrBlank()) {
            val qHome = RootSuBridge.shellQuote(demotedHomePkg)
            appendLine(
                "for _hpid in $(pidof $qHome 2>/dev/null); do " +
                    "for _cg in /dev/cpuset/foreground/cgroup.procs /sys/fs/cgroup/cpuset/foreground/cgroup.procs " +
                    "/sys/fs/cgroup/foreground/cgroup.procs /dev/cpuset/top-app/cgroup.procs; do " +
                    "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                    "renice -n 0 -p \"\$_hpid\" 2>/dev/null || true; done || true",
            )
        }

        // 6. Restore animations, refresh rates, freezer, device_config, touch debug.
        appendRestoreSetting("global", "window_animation_scale", snapshot["saved_win_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("global", "transition_animation_scale", snapshot["saved_trans_anim_scale"].orEmpty().ifBlank { "1" })
        appendRestoreSetting("system", "min_refresh_rate", snapshot["saved_min_refresh_rate"])
        appendRestoreSetting("system", "peak_refresh_rate", snapshot["saved_peak_refresh_rate"])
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
        hwSnapshotSerialized: String = "",
    ) {
        val editor = prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_TARGET_PKG, targetPackage)
            .putString(KEY_TARGET_LABEL, targetLabel)
            .putStringSet(KEY_MUTATED_OEM_KEYS, mutatedOem)
            .putStringSet(KEY_CULLED_SESSION_PKGS, culledPackages.toSet())
            .putString(KEY_DEMOTED_HOME_PKG, demotedHomePkg.orEmpty())
            .putBoolean(KEY_POLICY_CONTROL_APPLIED, true)
            .putString(KEY_HW_SNAPSHOT_RAW, hwSnapshotSerialized)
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
