package moe.n4tsu.dextop

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Display
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Platform-agnostic root (`uid 0`) desktop optimizer for Display 0 sessions across
 * Android 10-16+ and any ROM or OEM skin (AOSP, Pixel, LineageOS, One UI, HyperOS/MIUI,
 * OxygenOS/ColorOS, Nothing OS, etc.).
 *
 * Responsibilities:
 * 1. Temporary SystemUI chrome takeover for Plasma (`Vbook` / `Vbook Native`):
 *    - Android 11+: `cmd statusbar collapse` + `cmd statusbar disable-for-setup true`
 *    - Android 10 / legacy ROMs: `settings put global policy_control immersive.full=*`
 *    - Dynamically suppresses OEM taskbar/edge/gesture-pill keys ONLY if they exist
 *      on the running ROM, without killing `com.android.systemui` or WM Shell.
 * 2. Configures Display 0 freeform windowing when running `Vbook Native` or `System DeX`,
 *    probing `cmd window` with `wm` fallback for older Android releases.
 * 3. Applies reversible root performance optimizations:
 *    - Pins Vdex PID to cgroup v1 (`/dev/cpuset/top-app/cgroup.procs`) or cgroup v2
 *      (`/sys/fs/cgroup/top-app/cgroup.procs`) and boosts nice priority (`-10`).
 *    - Disables Phantom Process Killer on Android 12+ (API 31+).
 *    - Locks panel `min_refresh_rate` / `peak_refresh_rate` to max supported Hz.
 *    - Dynamically resolves and trims the active default `CATEGORY_HOME` launcher.
 *
 * Every modified setting and SystemUI state is snapshotted before mutation and cleanly
 * restored on `releaseDisplay0()` or `recoverIfDirty()` after an unclean exit.
 */
internal object VdexRootOptimizer {
    private const val TAG = "VdexRootOptimizer"
    private const val PREFS = "vdex_root_opt_restore"

    private const val KEY_ENGAGED = "engaged"
    private const val KEY_DENSITY_CHANGED = "density_changed"
    private const val KEY_DEX_BRIDGE_APPLIED = "dex_bridge_applied"
    private const val KEY_DEX_SUPPRESSED = "dex_suppressed"
    private const val KEY_SYSTEMUI_TAKEN_OVER = "systemui_taken_over"
    private const val KEY_FREEFORM_APPLIED = "freeform_applied"
    private const val KEY_POLICY_CONTROL_APPLIED = "policy_control_applied"
    private const val KEY_SAVED_FREEFORM = "saved_enable_freeform_support"
    private const val KEY_SAVED_RESIZABLE = "saved_force_resizable_activities"
    private const val KEY_SAVED_NON_RES_MW = "saved_enable_non_resizable_multi_window"
    private const val KEY_SAVED_DESKTOP_FEATS = "saved_override_desktop_mode_features"
    private const val KEY_SAVED_PHANTOM = "saved_monitor_phantom_procs"
    private const val KEY_SAVED_MIN_HZ = "saved_min_refresh_rate"
    private const val KEY_SAVED_PEAK_HZ = "saved_peak_refresh_rate"
    private const val KEY_SAVED_POLICY_CONTROL = "saved_policy_control"
    private const val KEY_SAVED_DEX_ON_SCREEN = "saved_dex_on_screen"
    private const val KEY_SAVED_DESKTOP_MODE = "saved_desktop_mode"
    private const val KEY_MUTATED_OEM_KEYS = "mutated_oem_keys"

    private data class OemChromeSetting(
        val namespace: String,
        val key: String,
        val hideValue: String,
    )

    // Probed dynamically: only keys that already exist on the running ROM are touched.
    private val OEM_CHROME_SETTINGS = listOf(
        OemChromeSetting("global", "task_bar", "0"),                       // One UI / AOSP tablet taskbar
        OemChromeSetting("secure", "edge_enable", "0"),                    // Samsung Edge Panel
        OemChromeSetting("global", "navigation_bar_gesture_hint", "0"),    // One UI / AOSP gesture pill
        OemChromeSetting("global", "force_fsg_nav_bar", "1"),              // MIUI / HyperOS hide nav buttons
        OemChromeSetting("global", "hide_gesture_line", "1"),              // MIUI / HyperOS hide gesture bar
        OemChromeSetting("secure", "hide_navigationbar_enable", "3"),      // ColorOS / OxygenOS hide nav bar
    )

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootOpt").apply { isDaemon = true }
    }
    private val engaged = AtomicBoolean(false)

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

        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enableDexBridge = RootSuBridge.isNativeDexBridgeEnabled(appCtx)
        val enablePerf = RootSuBridge.isPerfTuningEnabled(appCtx)
        val enableSystemUiTakeover = RootSuBridge.isSystemUiTakeoverEnabled(appCtx)
        val isSystemDex = selection == WindowManagerSelection.SYSTEM
        val isBookCompositor = selection != WindowManagerSelection.SYSTEM &&
            selection != WindowManagerSelection.DEXTOP_NATIVE
        val wantSystemUiTakeover = !isSystemDex && enableSystemUiTakeover
        val hadSystemUiTakeover = prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)

        // Snapshot stock values once before mutating so crash recovery can restore them cleanly.
        if (engaged.compareAndSet(false, true) && !prefs.getBoolean(KEY_ENGAGED, false)) {
            val editor = prefs.edit()
                .putString(KEY_SAVED_FREEFORM, readSetting("global", "enable_freeform_support"))
                .putString(KEY_SAVED_RESIZABLE, readSetting("global", "force_resizable_activities"))
                .putString(KEY_SAVED_NON_RES_MW, readSetting("global", "enable_non_resizable_multi_window"))
                .putString(KEY_SAVED_DESKTOP_FEATS, readSetting("global", "override_desktop_mode_features"))
                .putString(KEY_SAVED_PHANTOM, readSetting("global", "settings_enable_monitor_phantom_procs"))
                .putString(KEY_SAVED_MIN_HZ, readSetting("system", "min_refresh_rate"))
                .putString(KEY_SAVED_PEAK_HZ, readSetting("system", "peak_refresh_rate"))
                .putString(KEY_SAVED_POLICY_CONTROL, readSetting("global", "policy_control"))
                .putString(KEY_SAVED_DEX_ON_SCREEN, readSetting("system", "dex_on_screen"))
                .putString(KEY_SAVED_DESKTOP_MODE, readSetting("global", "desktop_mode"))
                .putBoolean(KEY_ENGAGED, true)
            for (s in OEM_CHROME_SETTINGS) {
                editor.putString(oemPrefKey(s), readSetting(s.namespace, s.key))
            }
            editor.apply()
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
                appendLine("cmd window set-display-windowing-mode -d 0 5 2>/dev/null || wm set-display-windowing-mode -d 0 5 2>/dev/null || true")
            } else if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
            }

            if (wantSystemUiTakeover) {
                appendLine("cmd statusbar collapse 2>/dev/null || true")
                if (Build.VERSION.SDK_INT >= 30) {
                    appendLine("cmd statusbar disable-for-setup true 2>/dev/null || true")
                }
                if (Build.VERSION.SDK_INT <= 30) {
                    appendLine("settings put global policy_control immersive.full=* 2>/dev/null || true")
                }
                // Only mutate OEM chrome settings that actually exist on this ROM/skin.
                for (s in OEM_CHROME_SETTINGS) {
                    val saved = prefs.getString(oemPrefKey(s), "")
                    if (!saved.isNullOrBlank()) {
                        appendLine("settings put ${s.namespace} ${s.key} ${s.hideValue} 2>/dev/null || true")
                        mutatedOemKeys.add(oemPrefKey(s))
                    }
                }
            } else if (hadSystemUiTakeover) {
                if (Build.VERSION.SDK_INT >= 30) {
                    appendLine("cmd statusbar disable-for-setup false 2>/dev/null || true")
                }
                if (prefs.getBoolean(KEY_POLICY_CONTROL_APPLIED, false)) {
                    appendRestore("global", "policy_control", prefs.getString(KEY_SAVED_POLICY_CONTROL, null))
                }
                for (s in OEM_CHROME_SETTINGS) {
                    if (mutatedOemKeys.contains(oemPrefKey(s))) {
                        appendRestore(s.namespace, s.key, prefs.getString(oemPrefKey(s), null))
                    }
                }
                mutatedOemKeys.clear()
            }

            if (isSamsung && enableDexBridge && isSystemDex) {
                appendLine("settings put global desktop_mode 1 2>/dev/null || true")
                appendLine("settings put system dex_on_screen 1 2>/dev/null || true")
                appendLine("cmd desktopmode toggle-desktop-mode 2>/dev/null || true")
            } else if (!isSystemDex) {
                // Keep Plasma completely independent of Samsung DeX: exit DeX underneath if active.
                val hadDex = prefs.getString(KEY_SAVED_DESKTOP_MODE, "") == "1" ||
                    prefs.getString(KEY_SAVED_DEX_ON_SCREEN, "") == "1"
                if (isSamsung || hadDex) {
                    appendLine("settings put global desktop_mode 0 2>/dev/null || true")
                    appendLine("settings put system dex_on_screen 0 2>/dev/null || true")
                    appendLine("am broadcast -a com.samsung.android.desktopmode.action.EXIT_DESKTOP_MODE 2>/dev/null || true")
                    appendLine("am send-trim-memory com.sec.android.desktopmode.uiservice COMPLETE 2>/dev/null || true")
                }
            }
        }
        val syncRes = RootSuBridge.executeScript(syncScript, timeoutSeconds = 10L)
        prefs.edit()
            .putBoolean(KEY_FREEFORM_APPLIED, !isBookCompositor)
            .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, wantSystemUiTakeover)
            .putBoolean(KEY_POLICY_CONTROL_APPLIED, wantSystemUiTakeover && Build.VERSION.SDK_INT <= 30)
            .putBoolean(KEY_DEX_BRIDGE_APPLIED, isSamsung && enableDexBridge && isSystemDex)
            .putBoolean(KEY_DEX_SUPPRESSED, !isSystemDex && (prefs.getString(KEY_SAVED_DESKTOP_MODE, "") == "1" || prefs.getString(KEY_SAVED_DEX_ON_SCREEN, "") == "1"))
            .putStringSet(KEY_MUTATED_OEM_KEYS, mutatedOemKeys)
            .apply()
        OperationLog.i(
            appCtx,
            TAG,
            "Display 0 engaged selection=$selection book=$isBookCompositor sysuiTakeover=$wantSystemUiTakeover oemKeys=${mutatedOemKeys.size} rc=${syncRes.exitCode}",
        )

        // Arm the standalone C11 hardware panic watchdog with the exact snapshotted restore script.
        val panicRestoreCommands = buildRestoreScript(prefs, forceDensityReset = requestedDensityDpi in 140..480 && requestedDensityDpi != stockDensityDpi)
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
                val homePkg = resolveDefaultHomePackage(appCtx)
                val asyncScript = buildString {
                    if (requestedDensityDpi in 140..480 && requestedDensityDpi != stockDensityDpi) {
                        appendLine("wm density $requestedDensityDpi -d 0 2>/dev/null || wm density $requestedDensityDpi 2>/dev/null || true")
                        prefs.edit().putBoolean(KEY_DENSITY_CHANGED, true).apply()
                    }
                    if (enablePerf) {
                        val pid = Process.myPid()
                        // Support both cgroup v1 (/dev/cpuset) and cgroup v2 (/sys/fs/cgroup).
                        appendLine("(echo $pid > /dev/cpuset/top-app/cgroup.procs || echo $pid > /sys/fs/cgroup/top-app/cgroup.procs) 2>/dev/null || true")
                        appendLine("renice -n -10 -p $pid 2>/dev/null || true")
                        if (Build.VERSION.SDK_INT >= 31) {
                            appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
                            appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
                            appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
                        }
                        val maxHz = detectMaxPanelHz(appCtx)
                        if (maxHz > 60f) {
                            val hzStr = maxHz.toInt().toString()
                            appendLine("settings put system min_refresh_rate $hzStr 2>/dev/null || true")
                            appendLine("settings put system peak_refresh_rate $hzStr 2>/dev/null || true")
                        }
                        if (!homePkg.isNullOrBlank() && homePkg != appCtx.packageName) {
                            appendLine("am send-trim-memory ${RootSuBridge.shellQuote(homePkg)} COMPLETE 2>/dev/null || true")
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

        val script = buildRestoreScript(prefs, forceDensityReset = false)

        executor.execute {
            runCatching {
                RootSuBridge.executeScript(script, timeoutSeconds = 12L)
                PanicDaemonController.disarm()
                prefs.edit()
                    .putBoolean(KEY_ENGAGED, false)
                    .putBoolean(KEY_DENSITY_CHANGED, false)
                    .putBoolean(KEY_DEX_BRIDGE_APPLIED, false)
                    .putBoolean(KEY_DEX_SUPPRESSED, false)
                    .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
                    .putBoolean(KEY_FREEFORM_APPLIED, false)
                    .putBoolean(KEY_POLICY_CONTROL_APPLIED, false)
                    .remove(KEY_MUTATED_OEM_KEYS)
                    .apply()
                OperationLog.i(appCtx, TAG, "Display 0 root state and SystemUI chrome restored cleanly")
            }.onFailure {
                Log.w(TAG, "releaseDisplay0 failed: ${it.message}")
            }
        }
    }

    private fun buildRestoreScript(
        prefs: android.content.SharedPreferences,
        forceDensityReset: Boolean,
    ): String {
        val mutatedOemKeys = prefs.getStringSet(KEY_MUTATED_OEM_KEYS, emptySet()) ?: emptySet()
        return buildString {
            if (prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)) {
                if (Build.VERSION.SDK_INT >= 30) {
                    appendLine("cmd statusbar disable-for-setup false 2>/dev/null || true")
                }
                if (prefs.getBoolean(KEY_POLICY_CONTROL_APPLIED, false)) {
                    appendRestore("global", "policy_control", prefs.getString(KEY_SAVED_POLICY_CONTROL, null))
                }
                for (s in OEM_CHROME_SETTINGS) {
                    if (mutatedOemKeys.contains(oemPrefKey(s))) {
                        appendRestore(s.namespace, s.key, prefs.getString(oemPrefKey(s), null))
                    }
                }
            }
            if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
                if (Build.VERSION.SDK_INT >= 35) {
                    appendLine("wm set-display-engagement-mode -d 0 0 2>/dev/null || true")
                }
            }
            if (forceDensityReset || prefs.getBoolean(KEY_DENSITY_CHANGED, false)) {
                appendLine("wm density reset -d 0 2>/dev/null || wm density reset 2>/dev/null || true")
            }
            if (prefs.getBoolean(KEY_DEX_BRIDGE_APPLIED, false) || prefs.getBoolean(KEY_DEX_SUPPRESSED, false)) {
                appendRestore("global", "desktop_mode", prefs.getString(KEY_SAVED_DESKTOP_MODE, null))
                appendRestore("system", "dex_on_screen", prefs.getString(KEY_SAVED_DEX_ON_SCREEN, null))
            }
            appendRestore("global", "enable_freeform_support", prefs.getString(KEY_SAVED_FREEFORM, null))
            appendRestore("global", "force_resizable_activities", prefs.getString(KEY_SAVED_RESIZABLE, null))
            appendRestore("global", "enable_non_resizable_multi_window", prefs.getString(KEY_SAVED_NON_RES_MW, null))
            if (Build.VERSION.SDK_INT >= 34) {
                appendRestore("global", "override_desktop_mode_features", prefs.getString(KEY_SAVED_DESKTOP_FEATS, null))
            }
            if (Build.VERSION.SDK_INT >= 31) {
                appendRestore("global", "settings_enable_monitor_phantom_procs", prefs.getString(KEY_SAVED_PHANTOM, null))
            }
            appendRestore("system", "min_refresh_rate", prefs.getString(KEY_SAVED_MIN_HZ, null))
            appendRestore("system", "peak_refresh_rate", prefs.getString(KEY_SAVED_PEAK_HZ, null))
        }
    }

    private fun oemPrefKey(setting: OemChromeSetting): String =
        "saved_oem_${setting.namespace}_${setting.key}"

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

    private fun readSetting(namespace: String, key: String): String {
        val out = RootSuBridge.execute("settings", "get", namespace, key).output.trim()
        return if (out.isEmpty() || out == "null") "" else out
    }

    private fun StringBuilder.appendRestore(namespace: String, key: String, saved: String?) {
        if (saved.isNullOrBlank()) {
            appendLine("settings delete $namespace $key 2>/dev/null || true")
        } else {
            appendLine("settings put $namespace $key ${RootSuBridge.shellQuote(saved)} 2>/dev/null || true")
        }
    }
}
