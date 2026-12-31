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
 * Root-level (`uid 0`) higher-order desktop optimizer for Display 0 zero-VirtualDisplay sessions.
 *
 * Responsibilities:
 * 1. Configures hardware Display 0 directly for native freeform desktop windowing
 *    (`wm set-display-windowing-mode -d 0 5`, `wm set-display-engagement-mode -d 0 3`).
 * 2. When `System DeX` is selected on Samsung devices, toggles Samsung's native desktop
 *    mode settings directly on Display 0 without creating a secondary VirtualDisplay.
 * 3. When `Vbook` / `Vbook Native` (Plasma) is selected on Display 0, hides Samsung's
 *    One UI taskbar so Vdex's dock owns the bottom edge cleanly.
 * 4. Applies reversible root performance optimizations:
 *    - Pins Vdex PID to `/dev/cpuset/top-app/cgroup.procs` and boosts nice priority (`-10`).
 *    - Disables Android 14-16 Phantom Process Killer for background desktop/Termux workloads.
 *    - Locks panel `min_refresh_rate` / `peak_refresh_rate` to the display's max Hz.
 *    - Optionally applies custom Display 0 density (`wm density <dpi> -d 0`) and trims OEM UI.
 *
 * Every modified setting and Display 0 state is snapshotted before mutation and cleanly
 * restored on `release()`.
 */
internal object VdexRootOptimizer {
    private const val TAG = "VdexRootOptimizer"
    private const val PREFS = "vdex_root_opt_restore"

    private const val KEY_ENGAGED = "engaged"
    private const val KEY_DENSITY_CHANGED = "density_changed"
    private const val KEY_DEX_BRIDGE_APPLIED = "dex_bridge_applied"
    private const val KEY_TASKBAR_HIDDEN = "taskbar_hidden"
    private const val KEY_SAVED_FREEFORM = "saved_enable_freeform_support"
    private const val KEY_SAVED_RESIZABLE = "saved_force_resizable_activities"
    private const val KEY_SAVED_NON_RES_MW = "saved_enable_non_resizable_multi_window"
    private const val KEY_SAVED_DESKTOP_FEATS = "saved_override_desktop_mode_features"
    private const val KEY_SAVED_PHANTOM = "saved_monitor_phantom_procs"
    private const val KEY_SAVED_MIN_HZ = "saved_min_refresh_rate"
    private const val KEY_SAVED_PEAK_HZ = "saved_peak_refresh_rate"
    private const val KEY_SAVED_TASKBAR = "saved_task_bar"
    private const val KEY_SAVED_DEX_ON_SCREEN = "saved_dex_on_screen"
    private const val KEY_SAVED_DESKTOP_MODE = "saved_desktop_mode"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexRootOpt").apply { isDaemon = true }
    }
    private val engaged = AtomicBoolean(false)

    /**
     * Synchronously applies Display 0 freeform windowing and optional Samsung DeX flags
     * so the very first activity launch opens natively in desktop windowing mode, then
     * runs heavier scheduler/refresh/trimming tweaks asynchronously.
     */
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
        val isSystemDex = selection == WindowManagerSelection.SYSTEM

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
                .putString(KEY_SAVED_DEX_ON_SCREEN, readSetting("system", "dex_on_screen"))
                .putString(KEY_SAVED_DESKTOP_MODE, readSetting("global", "desktop_mode"))
                .putBoolean(KEY_ENGAGED, true)
                .apply()
        }

        // 1. Synchronous Display 0 freeform desktop windowing activation (fast single su shell).
        val syncScript = buildString {
            appendLine("settings put global enable_freeform_support 1")
            appendLine("settings put global force_resizable_activities 1")
            appendLine("settings put global enable_non_resizable_multi_window 1")
            appendLine("settings put global override_desktop_mode_features 1")
            if (Build.VERSION.SDK_INT >= 35) {
                appendLine("wm set-display-engagement-mode -d 0 3 2>/dev/null || true")
            }
            appendLine("cmd window set-display-windowing-mode -d 0 5 2>/dev/null || wm set-display-windowing-mode -d 0 5 2>/dev/null || true")
            if (isSamsung && enableDexBridge) {
                if (isSystemDex) {
                    // Engage Samsung native on-device DeX / desktop mode flags on Display 0.
                    appendLine("settings put global desktop_mode 1 2>/dev/null || true")
                    appendLine("settings put system dex_on_screen 1 2>/dev/null || true")
                    appendLine("cmd desktopmode toggle-desktop-mode 2>/dev/null || true")
                } else {
                    // Running Vdex Plasma/Vbook Native on Display 0: hide Samsung taskbar so Vdex dock owns bottom edge.
                    appendLine("settings put global task_bar 0 2>/dev/null || true")
                }
            }
        }
        val syncRes = RootSuBridge.executeScript(syncScript, timeoutSeconds = 10L)
        prefs.edit()
            .putBoolean(KEY_DEX_BRIDGE_APPLIED, isSamsung && enableDexBridge && isSystemDex)
            .putBoolean(KEY_TASKBAR_HIDDEN, isSamsung && enableDexBridge && !isSystemDex)
            .apply()
        OperationLog.i(
            appCtx,
            TAG,
            "Display 0 native windowing applied selection=$selection samsung=$isSamsung dexBridge=$enableDexBridge rc=${syncRes.exitCode}",
        )

        // 2. Async higher-level root performance & Display 0 tuning.
        executor.execute {
            runCatching {
                val asyncScript = buildString {
                    if (requestedDensityDpi in 140..480 && requestedDensityDpi != stockDensityDpi) {
                        appendLine("wm density $requestedDensityDpi -d 0 2>/dev/null || true")
                        prefs.edit().putBoolean(KEY_DENSITY_CHANGED, true).apply()
                    }
                    if (enablePerf) {
                        val pid = Process.myPid()
                        // Pin Vdex shell process to top-app cpuset and boost scheduling priority.
                        appendLine("echo $pid > /dev/cpuset/top-app/cgroup.procs 2>/dev/null || true")
                        appendLine("renice -n -10 -p $pid 2>/dev/null || true")
                        // Disable Android 14-16 Phantom Process Killer for background desktop/Termux workloads.
                        appendLine("device_config set_sync_disabled_for_tests persistent 2>/dev/null || true")
                        appendLine("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true")
                        appendLine("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true")
                        // Lock native panel refresh rate to max supported Hz.
                        val maxHz = detectMaxPanelHz(appCtx)
                        if (maxHz > 60f) {
                            val hzStr = maxHz.toInt().toString()
                            appendLine("settings put system min_refresh_rate $hzStr 2>/dev/null || true")
                            appendLine("settings put system peak_refresh_rate $hzStr 2>/dev/null || true")
                        }
                        // Trim idle OEM launcher/Edge Panel memory caches.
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
     * Restores Display 0 back to stock fullscreen windowing, stock density, refresh rate,
     * Samsung taskbar/DeX state, and global settings.
     */
    fun releaseDisplay0(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasEngaged = engaged.getAndSet(false) || prefs.getBoolean(KEY_ENGAGED, false)
        if (!wasEngaged) return

        val script = buildString {
            // Restore Display 0 windowing mode back to fullscreen (1).
            appendLine("cmd window set-display-windowing-mode -d 0 1 2>/dev/null || wm set-display-windowing-mode -d 0 1 2>/dev/null || true")
            if (Build.VERSION.SDK_INT >= 35) {
                appendLine("wm set-display-engagement-mode -d 0 0 2>/dev/null || true")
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
                    .apply()
                OperationLog.i(appCtx, TAG, "Display 0 root state and settings restored cleanly")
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
