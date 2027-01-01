package moe.n4tsu.dextop

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Display
import moe.n4tsu.dextop.plasma.SystemUiCuller
import moe.n4tsu.dextop.plasma.SystemUiCuller.SettingSpec
import moe.n4tsu.dextop.plasma.SystemUiCuller.appendRestoreSetting
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Platform-agnostic root (`uid 0`) desktop optimizer for Display 0 sessions across
 * Android 10-16+ and any ROM or OEM skin.
 *
 * Batches all pre-mutation `settings get` reads into a single `su` call, delegates
 * SystemUI/OEM chrome culling to [SystemUiCuller], arms [PanicDaemonController] with
 * the exact snapshotted restore script, and restores everything cleanly on session exit.
 */
internal object VdexRootOptimizer {
    private const val TAG = "VdexRootOptimizer"
    private const val PREFS = "vdex_root_opt_restore"

    private const val KEY_ENGAGED = "engaged"
    private const val KEY_DENSITY_CHANGED = "density_changed"
    private const val KEY_DEX_BRIDGE_APPLIED = "dex_bridge_applied"
    private const val KEY_SYSTEMUI_TAKEN_OVER = "systemui_taken_over"
    private const val KEY_FREEFORM_APPLIED = "freeform_applied"
    private const val KEY_POLICY_CONTROL_APPLIED = "policy_control_applied"
    private const val KEY_MUTATED_OEM_KEYS = "mutated_oem_keys"
    private const val KEY_DEMOTED_HOME_PKG = "demoted_home_pkg"

    private val CORE_SNAPSHOT_SPECS: List<SettingSpec> = listOf(
        SettingSpec("saved_enable_freeform_support", "global", "enable_freeform_support"),
        SettingSpec("saved_force_resizable_activities", "global", "force_resizable_activities"),
        SettingSpec("saved_enable_non_resizable_multi_window", "global", "enable_non_resizable_multi_window"),
        SettingSpec("saved_override_desktop_mode_features", "global", "override_desktop_mode_features"),
        SettingSpec("saved_monitor_phantom_procs", "global", "settings_enable_monitor_phantom_procs"),
        SettingSpec("saved_min_refresh_rate", "system", "min_refresh_rate"),
        SettingSpec("saved_peak_refresh_rate", "system", "peak_refresh_rate"),
        SettingSpec("saved_policy_control", "global", "policy_control"),
        SettingSpec("saved_disable_window_blurs", "global", "disable_window_blurs"),
    )

    private val ALL_SNAPSHOT_SPECS: List<SettingSpec> =
        CORE_SNAPSHOT_SPECS + SystemUiCuller.OEM_CHROME_SPECS + SystemUiCuller.OEM_DESKTOP_SPECS

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootOpt").apply { isDaemon = true }
    }
    private val engaged = AtomicBoolean(false)
    private val screenReceiverRegistered = AtomicBoolean(false)

    @Volatile
    private var activeHighHz: Int = 0

    @Volatile
    private var savedMinRefreshRate: String = ""

    @Volatile
    private var savedPeakRefreshRate: String = ""

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!engaged.get() || activeHighHz <= 60) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> executor.execute {
                    val script = buildString {
                        appendRestoreSetting("system", "min_refresh_rate", savedMinRefreshRate)
                        appendRestoreSetting("system", "peak_refresh_rate", savedPeakRefreshRate)
                    }
                    RootSuBridge.executeScript(script, timeoutSeconds = 5L)
                }
                Intent.ACTION_SCREEN_ON -> executor.execute {
                    val hz = activeHighHz
                    if (hz > 60 && engaged.get()) {
                        val script = "settings put system min_refresh_rate $hz 2>/dev/null || true\n" +
                            "settings put system peak_refresh_rate $hz 2>/dev/null || true"
                        RootSuBridge.executeScript(script, timeoutSeconds = 5L)
                    }
                }
            }
        }
    }

    fun recoverIfDirty(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dirty = prefs.getBoolean(KEY_ENGAGED, false) || prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
        if (!dirty || engaged.get()) return
        executor.execute {
            if (!RootSuBridge.probeRoot().rootGranted) return@execute
            releaseDisplay0(appCtx)
        }
    }

    fun engageDisplay0(
        context: Context,
        selection: String,
        isSamsung: Boolean,
        requestedDensityDpi: Int,
        stockDensityDpi: Int,
    ) {
        val appCtx = context.applicationContext
        if (!RootSuBridge.isSuModeActive()) return

        val t0 = System.nanoTime()
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enableDexBridge = RootSuBridge.isNativeDexBridgeEnabled(appCtx)
        val enablePerf = RootSuBridge.isPerfTuningEnabled(appCtx)
        val enableSystemUiTakeover = RootSuBridge.isSystemUiTakeoverEnabled(appCtx)
        val isSystemDex = selection == WindowManagerSelection.SYSTEM
        // BookShell runs its own full-screen compositor; only force Display 0 freeform for DEXTOP_NATIVE / SYSTEM.
        val isBookCompositor = selection != WindowManagerSelection.DEXTOP_NATIVE && !isSystemDex
        val wantSystemUiTakeover = !isSystemDex && enableSystemUiTakeover
        val hadSystemUiTakeover = prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)

        // Single batched su read for all core + OEM chrome/desktop keys (replaces 16+ su spawns).
        val snapshot: Map<String, String> = if (engaged.compareAndSet(false, true) && !prefs.getBoolean(KEY_ENGAGED, false)) {
            val fresh = SystemUiCuller.readSettingsBatch(ALL_SNAPSHOT_SPECS)
            if (fresh.isEmpty()) {
                engaged.set(false)
                Log.w(TAG, "aborting Display 0 engage: failed to snapshot baseline settings")
                return
            }
            val editor = prefs.edit().putBoolean(KEY_ENGAGED, true)
            for (spec in ALL_SNAPSHOT_SPECS) {
                editor.putString(spec.id, fresh[spec.id].orEmpty())
            }
            editor.commit()
            fresh
        } else {
            loadSnapshotFromPrefs(prefs)
        }

        val mutatedOemKeys = HashSet(prefs.getStringSet(KEY_MUTATED_OEM_KEYS, emptySet()) ?: emptySet())
        val syncScript = buildString {
            if (!isBookCompositor) {
                appendLine("settings put global enable_freeform_support 1")
                appendLine("settings put global force_resizable_activities 1")
                appendLine("settings put global enable_non_resizable_multi_window 1")
                if (Build.VERSION.SDK_INT >= 34) {
                    appendLine("settings put global override_desktop_mode_features 1 2>/dev/null || true")
                }
                if (Build.VERSION.SDK_INT >= 35) {
                    appendLine("wm set-display-engagement-mode -d 0 3 2>/dev/null || true")
                }
                appendLine("wm set-ignore-orientation-request -d 0 true 2>/dev/null || true")
                appendLine("cmd window set-display-windowing-mode -d 0 5 2>/dev/null || wm set-display-windowing-mode -d 0 5 2>/dev/null || true")
            } else if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
            }

            if (wantSystemUiTakeover) {
                val (cullScript, newlyMutated) = SystemUiCuller.buildCullScript(
                    sdkInt = Build.VERSION.SDK_INT,
                    snapshot = snapshot,
                    disengageOemDesktop = !isSystemDex,
                    isSamsung = isSamsung,
                )
                append(cullScript)
                if (Build.VERSION.SDK_INT >= 31) {
                    appendLine("settings put global disable_window_blurs 1 2>/dev/null || true")
                }
                mutatedOemKeys.addAll(newlyMutated)
            } else if (hadSystemUiTakeover) {
                append(
                    SystemUiCuller.buildRestoreScript(
                        sdkInt = Build.VERSION.SDK_INT,
                        snapshot = snapshot,
                        mutatedIds = mutatedOemKeys,
                        policyControlApplied = prefs.getBoolean(KEY_POLICY_CONTROL_APPLIED, false),
                        savedPolicyControl = snapshot["saved_policy_control"],
                    )
                )
                mutatedOemKeys.clear()
            }

            if (isSamsung && enableDexBridge && isSystemDex) {
                appendLine("settings put global desktop_mode 1 2>/dev/null || true")
                appendLine("settings put system dex_on_screen 1 2>/dev/null || true")
                appendLine("cmd desktopmode toggle-desktop-mode 2>/dev/null || true")
            }
        }

        val syncRes = RootSuBridge.executeScript(syncScript, timeoutSeconds = 10L)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        val homePkg = resolveDefaultHomePackage(appCtx)
        prefs.edit()
            .putBoolean(KEY_FREEFORM_APPLIED, !isBookCompositor)
            .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, wantSystemUiTakeover)
            .putBoolean(KEY_POLICY_CONTROL_APPLIED, wantSystemUiTakeover && Build.VERSION.SDK_INT <= 30)
            .putBoolean(KEY_DEX_BRIDGE_APPLIED, isSamsung && enableDexBridge && isSystemDex)
            .putStringSet(KEY_MUTATED_OEM_KEYS, mutatedOemKeys)
            .putString(KEY_DEMOTED_HOME_PKG, homePkg?.takeIf { it != appCtx.packageName }.orEmpty())
            .commit()
        OperationLog.i(
            appCtx,
            TAG,
            "Display 0 engaged in ${elapsedMs}ms selection=$selection book=$isBookCompositor sysuiTakeover=$wantSystemUiTakeover oemKeys=${mutatedOemKeys.size} rc=${syncRes.exitCode}",
        )

        val willChangeDensity = requestedDensityDpi in 140..480 && requestedDensityDpi != stockDensityDpi
        val panicRestoreCommands = buildRestoreScript(prefs, forceDensityReset = willChangeDensity, includeHomeRestore = true)
        executor.execute {
            runCatching {
                PanicDaemonController.arm(appCtx, panicRestoreCommands)
            }.onFailure {
                Log.w(TAG, "panic daemon arm failed: ${it.message}")
            }
        }

        // Async universal root performance & Display 0 tuning.
        executor.execute {
            runCatching {
                val asyncScript = buildString {
                    if (willChangeDensity) {
                        appendLine("wm density $requestedDensityDpi -d 0 2>/dev/null || wm density $requestedDensityDpi 2>/dev/null || true")
                        prefs.edit().putBoolean(KEY_DENSITY_CHANGED, true).apply()
                    }
                    if (enablePerf) {
                        val pid = Process.myPid()
                        // Universal cgroup v1/v2 top-app pinning across AOSP and vendor kernels.
                        appendLine(
                            "for p in /dev/cpuset/top-app/cgroup.procs /sys/fs/cgroup/cpuset/top-app/cgroup.procs " +
                                "/sys/fs/cgroup/top-app/cgroup.procs /dev/stune/top-app/cgroup.procs; do " +
                                "[ -w \"\$p\" ] && echo $pid > \"\$p\" 2>/dev/null && break; done || true",
                        )
                        appendLine("renice -n -10 -p $pid 2>/dev/null || true")
                        if (Build.VERSION.SDK_INT >= 31) {
                            appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
                            appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
                            appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
                        }
                        val maxHz = detectMaxPanelHz(appCtx)
                        if (maxHz > 60f) {
                            val hzInt = maxHz.toInt()
                            activeHighHz = hzInt
                            savedMinRefreshRate = snapshot["saved_min_refresh_rate"].orEmpty()
                            savedPeakRefreshRate = snapshot["saved_peak_refresh_rate"].orEmpty()
                            registerScreenPowerReceiver(appCtx)
                            appendLine("settings put system min_refresh_rate $hzInt 2>/dev/null || true")
                            appendLine("settings put system peak_refresh_rate $hzInt 2>/dev/null || true")
                        }
                        if (!homePkg.isNullOrBlank() && homePkg != appCtx.packageName) {
                            val quotedHome = RootSuBridge.shellQuote(homePkg)
                            appendLine("am send-trim-memory $quotedHome COMPLETE 2>/dev/null || true")
                            appendLine(
                                "for _hpid in $(pidof $quotedHome 2>/dev/null); do " +
                                    "for _cg in /dev/cpuset/background/cgroup.procs /sys/fs/cgroup/cpuset/background/cgroup.procs " +
                                    "/sys/fs/cgroup/background/cgroup.procs; do " +
                                    "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                                    "renice -n 10 -p \"\$_hpid\" 2>/dev/null || true; done || true",
                            )
                        }
                    }
                }
                if (asyncScript.isNotBlank()) {
                    RootSuBridge.executeScript(asyncScript, timeoutSeconds = 12L)
                    OperationLog.i(appCtx, TAG, "Universal root tuning engaged (perf=$enablePerf home=$homePkg)")
                }
            }.onFailure {
                Log.w(TAG, "async root tuning failed: ${it.message}")
            }
        }
    }

    fun releaseDisplay0(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasEngaged = engaged.getAndSet(false) ||
            prefs.getBoolean(KEY_ENGAGED, false) ||
            prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
        if (!wasEngaged) return

        val script = buildRestoreScript(prefs, forceDensityReset = false, includeHomeRestore = false)
        activeHighHz = 0
        unregisterScreenPowerReceiver(appCtx)

        executor.execute {
            runCatching {
                RootSuBridge.executeScript(script, timeoutSeconds = 12L)
                PanicDaemonController.disarm()
                prefs.edit()
                    .putBoolean(KEY_ENGAGED, false)
                    .putBoolean(KEY_DENSITY_CHANGED, false)
                    .putBoolean(KEY_DEX_BRIDGE_APPLIED, false)
                    .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
                    .putBoolean(KEY_FREEFORM_APPLIED, false)
                    .putBoolean(KEY_POLICY_CONTROL_APPLIED, false)
                    .remove(KEY_MUTATED_OEM_KEYS)
                    .remove(KEY_DEMOTED_HOME_PKG)
                    .apply()
                OperationLog.i(appCtx, TAG, "Display 0 root state and SystemUI chrome restored cleanly")
            }.onFailure {
                Log.w(TAG, "releaseDisplay0 failed: ${it.message}")
            }
        }
    }

    private fun registerScreenPowerReceiver(appCtx: Context) {
        if (!screenReceiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(screenPowerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appCtx.registerReceiver(screenPowerReceiver, filter)
            }
        }.onFailure {
            screenReceiverRegistered.set(false)
        }
    }

    private fun unregisterScreenPowerReceiver(appCtx: Context) {
        if (!screenReceiverRegistered.compareAndSet(true, false)) return
        runCatching { appCtx.unregisterReceiver(screenPowerReceiver) }
    }

    private fun loadSnapshotFromPrefs(prefs: SharedPreferences): Map<String, String> {
        val map = LinkedHashMap<String, String>(ALL_SNAPSHOT_SPECS.size)
        for (spec in ALL_SNAPSHOT_SPECS) {
            map[spec.id] = prefs.getString(spec.id, "").orEmpty()
        }
        return map
    }

    private fun buildRestoreScript(
        prefs: SharedPreferences,
        forceDensityReset: Boolean,
        includeHomeRestore: Boolean = false,
    ): String {
        val snapshot = loadSnapshotFromPrefs(prefs)
        val mutatedOemKeys = prefs.getStringSet(KEY_MUTATED_OEM_KEYS, emptySet()) ?: emptySet()
        return buildString {
            if (prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false) || mutatedOemKeys.isNotEmpty()) {
                append(
                    SystemUiCuller.buildRestoreScript(
                        sdkInt = Build.VERSION.SDK_INT,
                        snapshot = snapshot,
                        mutatedIds = mutatedOemKeys,
                        policyControlApplied = prefs.getBoolean(KEY_POLICY_CONTROL_APPLIED, false),
                        savedPolicyControl = snapshot["saved_policy_control"],
                    )
                )
                appendLine("settings put global desktop_windowing_force_hide_taskbar 0 2>/dev/null || true")
            }
            if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
                appendLine("wm set-ignore-orientation-request -d 0 reset 2>/dev/null || true")
                if (Build.VERSION.SDK_INT >= 35) {
                    appendLine("wm set-display-engagement-mode -d 0 0 2>/dev/null || true")
                }
            }
            val demotedHome = prefs.getString(KEY_DEMOTED_HOME_PKG, "").orEmpty()
            if (demotedHome.isNotBlank()) {
                val quotedHome = RootSuBridge.shellQuote(demotedHome)
                appendLine(
                    "for _hpid in $(pidof $quotedHome 2>/dev/null); do " +
                        "for _cg in /dev/cpuset/foreground/cgroup.procs /sys/fs/cgroup/cpuset/foreground/cgroup.procs " +
                        "/sys/fs/cgroup/foreground/cgroup.procs /dev/cpuset/top-app/cgroup.procs; do " +
                        "[ -w \"\$_cg\" ] && echo \"\$_hpid\" > \"\$_cg\" 2>/dev/null && break; done; " +
                        "renice -n 0 -p \"\$_hpid\" 2>/dev/null || true; done || true",
                )
            }
            if (forceDensityReset || prefs.getBoolean(KEY_DENSITY_CHANGED, false)) {
                appendLine("wm density reset -d 0 2>/dev/null || wm density reset 2>/dev/null || true")
            }
            if (prefs.getBoolean(KEY_DEX_BRIDGE_APPLIED, false)) {
                appendRestoreSetting("global", "desktop_mode", snapshot["oem_desk_global_desktop_mode"])
                appendRestoreSetting("system", "dex_on_screen", snapshot["oem_desk_system_dex_on_screen"])
            }
            appendRestoreSetting("global", "enable_freeform_support", snapshot["saved_enable_freeform_support"])
            appendRestoreSetting("global", "force_resizable_activities", snapshot["saved_force_resizable_activities"])
            appendRestoreSetting("global", "enable_non_resizable_multi_window", snapshot["saved_enable_non_resizable_multi_window"])
            if (Build.VERSION.SDK_INT >= 34) {
                appendRestoreSetting("global", "override_desktop_mode_features", snapshot["saved_override_desktop_mode_features"])
            }
            if (Build.VERSION.SDK_INT >= 31) {
                appendLine("device_config set_sync_disabled_for_tests none 2>/dev/null || true")
                appendLine("device_config delete activity_manager max_phantom_processes 2>/dev/null || true")
                appendRestoreSetting("global", "settings_enable_monitor_phantom_procs", snapshot["saved_monitor_phantom_procs"])
                appendRestoreSetting("global", "disable_window_blurs", snapshot["saved_disable_window_blurs"])
            }
            appendRestoreSetting("system", "min_refresh_rate", snapshot["saved_min_refresh_rate"])
            appendRestoreSetting("system", "peak_refresh_rate", snapshot["saved_peak_refresh_rate"])
            if (includeHomeRestore) {
                appendLine("am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 2>/dev/null || true")
            }
        }
    }

    private fun resolveDefaultHomePackage(context: Context): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }.getOrNull()

    private fun detectMaxPanelHz(context: Context): Float = runCatching {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 60f
        val cur = display.mode
        display.supportedModes
            .filter { cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight) }
            .maxOfOrNull { it.refreshRate } ?: 60f
    }.getOrDefault(60f)
}
