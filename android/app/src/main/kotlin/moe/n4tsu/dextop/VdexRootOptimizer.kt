package moe.n4tsu.dextop

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Display
import moe.n4tsu.dextop.plasma.WindowManagerSelection
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-level (`uid 0`) desktop optimizer for Display 0 sessions.
 *
 * Responsibilities:
 * 1. Temporary SystemUI chrome takeover for Plasma (`Vbook` / `Vbook Native`):
 *    collapses and suppresses SystemUI status bar expansion/icons via
 *    `cmd statusbar disable-for-setup true`, hides Samsung One UI taskbar,
 *    Edge Panel, and gesture hint without killing `com.android.systemui`
 *    (so WM Shell transitions and Keyguard never hang or watchdog-reboot).
 * 2. Configures Display 0 native freeform windowing when running `Vbook Native`
 *    or `System DeX` (`cmd window set-display-windowing-mode -d 0 5`).
 * 3. Applies reversible root performance optimizations (top-app cpuset,
 *    nice -10, Phantom Process Killer disable, max panel Hz lock, optional
 *    Display 0 density override, and OEM UI memory trim).
 *
 * Every modified setting and SystemUI state is snapshotted before mutation and
 * restored on `releaseDisplay0()` or `recoverIfDirty()` after an unclean exit.
 */
internal object VdexRootOptimizer {
    private const val TAG = "VdexRootOptimizer"
    private const val PREFS = "vdex_root_opt_restore"

    private const val KEY_ENGAGED = "engaged"
    private const val KEY_DENSITY_CHANGED = "density_changed"
    private const val KEY_DEX_BRIDGE_APPLIED = "dex_bridge_applied"
    private const val KEY_TASKBAR_HIDDEN = "taskbar_hidden"
    private const val KEY_SYSTEMUI_TAKEN_OVER = "systemui_taken_over"
    private const val KEY_FREEFORM_APPLIED = "freeform_applied"
    private const val KEY_SAVED_FREEFORM = "saved_enable_freeform_support"
    private const val KEY_SAVED_RESIZABLE = "saved_force_resizable_activities"
    private const val KEY_SAVED_NON_RES_MW = "saved_enable_non_resizable_multi_window"
    private const val KEY_SAVED_DESKTOP_FEATS = "saved_override_desktop_mode_features"
    private const val KEY_SAVED_PHANTOM = "saved_monitor_phantom_procs"
    private const val KEY_SAVED_MIN_HZ = "saved_min_refresh_rate"
    private const val KEY_SAVED_PEAK_HZ = "saved_peak_refresh_rate"
    private const val KEY_SAVED_TASKBAR = "saved_task_bar"
    private const val KEY_SAVED_EDGE_ENABLE = "saved_edge_enable"
    private const val KEY_SAVED_GESTURE_HINT = "saved_navigation_bar_gesture_hint"
    private const val KEY_SAVED_DEX_ON_SCREEN = "saved_dex_on_screen"
    private const val KEY_SAVED_DESKTOP_MODE = "saved_desktop_mode"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootOpt").apply { isDaemon = true }
    }
    private val engaged = AtomicBoolean(false)

    /**
     * Restores SystemUI chrome and Display 0 settings if a previous session exited
     * abnormally while root takeover was active.
     */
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

        // Snapshot stock values once before mutating so crash recovery can restore them.
        if (engaged.compareAndSet(false, true) && !prefs.getBoolean(KEY_ENGAGED, false)) {
            prefs.edit()
                .putString(KEY_SAVED_FREEFORM, readSetting("global", "enable_freeform_support"))
                .putString(KEY_SAVED_RESIZABLE, readSetting("global", "force_resizable_activities"))
                .putString(KEY_SAVED_NON_RES_MW, readSetting("global", "enable_non_resizable_multi_window"))
                .putString(KEY_SAVED_DESKTOP_FEATS, readSetting("global", "override_desktop_mode_features"))
                .putString(KEY_SAVED_PHANTOM, readSetting("global", "settings_enable_monitor_phantom_procs"))
                .putString(KEY_SAVED_MIN_HZ, readSetting("system", "min_refresh_rate"))
                .putString(KEY_SAVED_PEAK_HZ, readSetting("system", "peak_refresh_rate"))
                .putString(KEY_SAVED_TASKBAR, readSetting("global", "task_bar"))
                .putString(KEY_SAVED_EDGE_ENABLE, readSetting("secure", "edge_enable"))
                .putString(KEY_SAVED_GESTURE_HINT, readSetting("global", "navigation_bar_gesture_hint"))
                .putString(KEY_SAVED_DEX_ON_SCREEN, readSetting("system", "dex_on_screen"))
                .putString(KEY_SAVED_DESKTOP_MODE, readSetting("global", "desktop_mode"))
                .putBoolean(KEY_ENGAGED, true)
                .apply()
        }

        val syncScript = buildString {
            if (!isBookCompositor) {
                appendLine("settings put global enable_freeform_support 1")
                appendLine("settings put global force_resizable_activities 1")
                appendLine("settings put global enable_non_resizable_multi_window 1")
                appendLine("settings put global override_desktop_mode_features 1")
                if (Build.VERSION.SDK_INT >= 35) {
                    appendLine("wm set-display-engagement-mode -d 0 3 2>/dev/null || true")
                }
                appendLine("cmd window set-display-windowing-mode -d 0 5 2>/dev/null || wm set-display-windowing-mode -d 0 5 2>/dev/null || true")
            } else if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
            }

            if (wantSystemUiTakeover) {
                // Suppress visible SystemUI bars and OEM chrome without killing SystemUI or WM Shell.
                appendLine("cmd statusbar collapse 2>/dev/null || true")
                appendLine("cmd statusbar disable-for-setup true 2>/dev/null || true")
                appendLine("settings put global task_bar 0 2>/dev/null || true")
                appendLine("settings put secure edge_enable 0 2>/dev/null || true")
                appendLine("settings put global navigation_bar_gesture_hint 0 2>/dev/null || true")
            } else if (hadSystemUiTakeover) {
                appendLine("cmd statusbar disable-for-setup false 2>/dev/null || true")
                appendRestore("global", "task_bar", prefs.getString(KEY_SAVED_TASKBAR, null))
                appendRestore("secure", "edge_enable", prefs.getString(KEY_SAVED_EDGE_ENABLE, null))
                appendRestore("global", "navigation_bar_gesture_hint", prefs.getString(KEY_SAVED_GESTURE_HINT, null))
            }

            if (isSamsung && enableDexBridge) {
                if (isSystemDex) {
                    appendLine("settings put global desktop_mode 1 2>/dev/null || true")
                    appendLine("settings put system dex_on_screen 1 2>/dev/null || true")
                    appendLine("cmd desktopmode toggle-desktop-mode 2>/dev/null || true")
                } else if (!wantSystemUiTakeover) {
                    appendLine("settings put global task_bar 0 2>/dev/null || true")
                }
            }
        }
        val syncRes = RootSuBridge.executeScript(syncScript, timeoutSeconds = 10L)
        prefs.edit()
            .putBoolean(KEY_FREEFORM_APPLIED, !isBookCompositor)
            .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, wantSystemUiTakeover)
            .putBoolean(KEY_DEX_BRIDGE_APPLIED, isSamsung && enableDexBridge && isSystemDex)
            .putBoolean(KEY_TASKBAR_HIDDEN, wantSystemUiTakeover || (isSamsung && enableDexBridge && !isSystemDex))
            .apply()
        OperationLog.i(
            appCtx,
            TAG,
            "Display 0 engaged selection=$selection book=$isBookCompositor sysuiTakeover=$wantSystemUiTakeover rc=${syncRes.exitCode}",
        )

        // Async higher-level root performance & Display 0 tuning.
        executor.execute {
            runCatching {
                val asyncScript = buildString {
                    if (requestedDensityDpi in 140..480 && requestedDensityDpi != stockDensityDpi) {
                        appendLine("wm density $requestedDensityDpi -d 0 2>/dev/null || true")
                        prefs.edit().putBoolean(KEY_DENSITY_CHANGED, true).apply()
                    }
                    if (enablePerf) {
                        val pid = Process.myPid()
                        appendLine("echo $pid > /dev/cpuset/top-app/cgroup.procs 2>/dev/null || true")
                        appendLine("renice -n -10 -p $pid 2>/dev/null || true")
                        appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
                        appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
                        appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
                        val maxHz = detectMaxPanelHz(appCtx)
                        if (maxHz > 60f) {
                            val hzStr = maxHz.toInt().toString()
                            appendLine("settings put system min_refresh_rate $hzStr 2>/dev/null || true")
                            appendLine("settings put system peak_refresh_rate $hzStr 2>/dev/null || true")
                        }
                        appendLine("am send-trim-memory com.sec.android.app.launcher COMPLETE 2>/dev/null || true")
                        appendLine("am send-trim-memory com.samsung.android.app.cocktailbarservice COMPLETE 2>/dev/null || true")
                    }
                }
                if (asyncScript.isNotBlank()) {
                    RootSuBridge.executeScript(asyncScript, timeoutSeconds = 12L)
                    OperationLog.i(appCtx, TAG, "Root performance tuning engaged (perf=$enablePerf)")
                }
            }.onFailure {
                Log.w(TAG, "async root tuning failed: ${it.message}")
            }
        }
    }

    /**
     * Restores SystemUI chrome, Display 0 windowing mode, stock density, refresh rate,
     * Samsung taskbar/DeX state, and global settings.
     */
    fun releaseDisplay0(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasEngaged = engaged.getAndSet(false) ||
            prefs.getBoolean(KEY_ENGAGED, false) ||
            prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
        if (!wasEngaged) return

        val script = buildString {
            if (prefs.getBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)) {
                appendLine("cmd statusbar disable-for-setup false 2>/dev/null || true")
                appendRestore("secure", "edge_enable", prefs.getString(KEY_SAVED_EDGE_ENABLE, null))
                appendRestore("global", "navigation_bar_gesture_hint", prefs.getString(KEY_SAVED_GESTURE_HINT, null))
            }
            if (prefs.getBoolean(KEY_FREEFORM_APPLIED, false)) {
                appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
                if (Build.VERSION.SDK_INT >= 35) {
                    appendLine("wm set-display-engagement-mode -d 0 0 2>/dev/null || true")
                }
            }
            if (prefs.getBoolean(KEY_DENSITY_CHANGED, false)) {
                appendLine("wm density reset -d 0 2>/dev/null || true")
            }
            if (prefs.getBoolean(KEY_DEX_BRIDGE_APPLIED, false)) {
                appendRestore("global", "desktop_mode", prefs.getString(KEY_SAVED_DESKTOP_MODE, null))
                appendRestore("system", "dex_on_screen", prefs.getString(KEY_SAVED_DEX_ON_SCREEN, null))
            }
            if (prefs.getBoolean(KEY_TASKBAR_HIDDEN, false)) {
                appendRestore("global", "task_bar", prefs.getString(KEY_SAVED_TASKBAR, null))
            }
            appendRestore("global", "enable_freeform_support", prefs.getString(KEY_SAVED_FREEFORM, null))
            appendRestore("global", "force_resizable_activities", prefs.getString(KEY_SAVED_RESIZABLE, null))
            appendRestore("global", "enable_non_resizable_multi_window", prefs.getString(KEY_SAVED_NON_RES_MW, null))
            appendRestore("global", "override_desktop_mode_features", prefs.getString(KEY_SAVED_DESKTOP_FEATS, null))
            appendRestore("global", "settings_enable_monitor_phantom_procs", prefs.getString(KEY_SAVED_PHANTOM, null))
            appendRestore("system", "min_refresh_rate", prefs.getString(KEY_SAVED_MIN_HZ, null))
            appendRestore("system", "peak_refresh_rate", prefs.getString(KEY_SAVED_PEAK_HZ, null))
        }

        executor.execute {
            runCatching {
                RootSuBridge.executeScript(script, timeoutSeconds = 12L)
                prefs.edit()
                    .putBoolean(KEY_ENGAGED, false)
                    .putBoolean(KEY_DENSITY_CHANGED, false)
                    .putBoolean(KEY_DEX_BRIDGE_APPLIED, false)
                    .putBoolean(KEY_TASKBAR_HIDDEN, false)
                    .putBoolean(KEY_SYSTEMUI_TAKEN_OVER, false)
                    .putBoolean(KEY_FREEFORM_APPLIED, false)
                    .apply()
                OperationLog.i(appCtx, TAG, "Display 0 root state and SystemUI chrome restored cleanly")
            }.onFailure {
                Log.w(TAG, "releaseDisplay0 failed: ${it.message}")
            }
        }
    }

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
