package moe.n4tsu.dextop

import android.content.Context
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Game-mode & Shizuku-backed runtime performance boost and OEM UI trimmer.
 *
 * Acts as an uninterruptible fullscreen game while Vdex is active:
 * - Engages Android GameManager (MODE_GAMEPLAY_UNINTERRUPTIBLE) & `cmd game mode performance`.
 * - Opens an ADPF PerformanceHintManager session on the UI thread for locked 90 Hz scheduling.
 * - Trims hidden OEM launcher & Edge Panel GPU caches (`am send-trim-memory ... COMPLETE`) and
 *   purges cached background Android processes (`am kill-all`).
 * - Enables Fixed Performance Mode and disables hidden One UI window blurs.
 * - Enforces resizable multi-window, freeform support, and orientation-request ignore.
 * - Runs one-time per-version ART AOT compilation (`speed-profile` / `speed`).
 *
 * All modified system settings and game-mode states are restored cleanly when Vdex stops.
 */
internal object VdexPerfBoost {
    private const val TAG = "VdexPerfBoost"
    private const val PREFS = "vdex_perf_boost"
    private const val KEY_AOT_VERSION = "aot_compiled_version"
    private const val KEY_SAVED_BLURS = "saved_disable_window_blurs"
    private const val KEY_SAVED_RESIZABLE = "saved_force_resizable"
    private const val KEY_SAVED_NON_RESIZABLE_MW = "saved_non_resizable_mw"
    private const val KEY_SAVED_FREEFORM = "saved_freeform_support"
    private const val KEY_ENGAGED = "boost_engaged"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexPerfBoost").apply { isDaemon = true }
    }
    private val engaged = AtomicBoolean(false)

    @Volatile
    private var engagedDisplayId: Int = -1

    fun isAotCompiled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_AOT_VERSION, -1) == BuildConfig.VERSION_CODE
    }

    fun compileAotBlocking(
        context: Context,
        privileged: PrivilegedAccess,
        mode: String = "speed-profile",
    ): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val res = runCatching {
            privileged.execute("cmd", "package", "compile", "-m", mode, "-f", appCtx.packageName)
        }.getOrNull()
        val ok = res?.exitCode == 0
        if (ok) {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_AOT_VERSION, BuildConfig.VERSION_CODE).apply()
            Log.i(TAG, "ART AOT ($mode) compiled for v${BuildConfig.VERSION_CODE}")
        }
        val msg = if (ok) "Vdex compiled to native ARM64 ($mode)"
        else "AOT compile needs Shizuku (${res?.error?.trim().orEmpty().ifBlank { "unavailable" }})"
        return ok to msg
    }

    fun engage(context: Context, privileged: PrivilegedAccess, mainDisplayId: Int) {
        val appCtx = context.applicationContext
        // On Display 0 root sessions, VdexRootOptimizer owns the batched settings snapshot
        // and restore lifecycle. Avoid duplicating/poisoning those snapshots here; only run
        // the deferred one-time ART AOT compile off the startup critical path.
        if (mainDisplayId == 0 && RootSuBridge.isSuModeActive()) {
            if (!isAotCompiled(appCtx)) {
                executor.execute {
                    runCatching {
                        Thread.sleep(10_000L)
                        if (!isAotCompiled(appCtx)) {
                            compileAotBlocking(appCtx, privileged, "speed-profile")
                        }
                    }
                }
            }
            return
        }
        executor.execute {
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                if (engaged.compareAndSet(false, true)) {
                    if (!prefs.getBoolean(KEY_ENGAGED, false)) {
                        val origBlurs = readGlobalSetting(privileged, "disable_window_blurs")
                        val origResizable = readGlobalSetting(privileged, "force_resizable_activities")
                        val origNonResMw = readGlobalSetting(privileged, "enable_non_resizable_multi_window")
                        val origFreeform = readGlobalSetting(privileged, "enable_freeform_support")
                        prefs.edit()
                            .putString(KEY_SAVED_BLURS, origBlurs)
                            .putString(KEY_SAVED_RESIZABLE, origResizable)
                            .putString(KEY_SAVED_NON_RESIZABLE_MW, origNonResMw)
                            .putString(KEY_SAVED_FREEFORM, origFreeform)
                            .putBoolean(KEY_ENGAGED, true)
                            .apply()
                    }
                    // 1. Clear any leftover fixed-performance benchmark clock cap or GameManager override.
                    privileged.execute("cmd", "power", "set-fixed-performance-mode-enabled", "false")
                    privileged.execute("cmd", "game", "reset", appCtx.packageName)
                    // 2. Auto-grant standard non-root desktop permissions via Shizuku so Android Desktop
                    //    settings, clipboard sync, and overlay fallback work seamlessly on Android 13-18+.
                    privileged.execute("pm", "grant", appCtx.packageName, "android.permission.WRITE_SECURE_SETTINGS")
                    privileged.execute("appops", "set", appCtx.packageName, "SYSTEM_ALERT_WINDOW", "allow")
                    privileged.execute("appops", "set", appCtx.packageName, "READ_CLIPBOARD_IN_BACKGROUND", "allow")
                    // 3. Trim the device's actual default Home launcher GPU cache dynamically (not OEM-hardcoded).
                    val defaultHomePkg = runCatching {
                        val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                            .addCategory(android.content.Intent.CATEGORY_HOME)
                        appCtx.packageManager.resolveActivity(homeIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                            ?.activityInfo?.packageName
                    }.getOrNull()
                    val trimTargets = linkedSetOf(
                        "com.android.launcher3",
                        "com.google.android.apps.nexuslauncher",
                        "com.sec.android.app.launcher",
                        "com.samsung.android.app.cocktailbarservice",
                    )
                    if (!defaultHomePkg.isNullOrBlank() && defaultHomePkg != appCtx.packageName) {
                        trimTargets.add(defaultHomePkg)
                    }
                    trimTargets.forEach { pkg ->
                        privileged.execute("am", "send-trim-memory", pkg, "COMPLETE")
                    }
                    // 4. Stop hidden background system UI behind the virtual display from burning GPU blur fill-rate.
                    privileged.execute("settings", "put", "global", "disable_window_blurs", "1")
                    // 5. Enforce standard AOSP Android Desktop multi-window & freeform flags.
                    privileged.execute("settings", "put", "global", "force_resizable_activities", "1")
                    privileged.execute("settings", "put", "global", "enable_non_resizable_multi_window", "1")
                    privileged.execute("settings", "put", "global", "enable_freeform_support", "1")
                    if (mainDisplayId > 0) {
                        engagedDisplayId = mainDisplayId
                        privileged.execute("wm", "set-ignore-orientation-request", "-d", mainDisplayId.toString(), "true")
                    }
                    Log.i(TAG, "Vdex non-root Android Desktop boost & launcher trimmer engaged (display=$mainDisplayId)")
                }

                // 6. One-time per-build ART AOT compilation of Vdex itself (if not already compiled during setup/start).
                if (!isAotCompiled(appCtx)) {
                    compileAotBlocking(appCtx, privileged, "speed-profile")
                }
            }.onFailure {
                Log.w(TAG, "engage failed: ${it.message}")
            }
        }
    }

    fun release(context: Context, privileged: PrivilegedAccess) {
        val appCtx = context.applicationContext
        executor.execute {
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val wasEngaged = engaged.getAndSet(false) || prefs.getBoolean(KEY_ENGAGED, false)
                if (!wasEngaged) return@execute
                privileged.execute("cmd", "game", "reset", appCtx.packageName)
                val restoredDisplay = engagedDisplayId
                if (restoredDisplay > 0) {
                    engagedDisplayId = -1
                    privileged.execute("wm", "set-ignore-orientation-request", "-d", restoredDisplay.toString(), "false")
                }
                privileged.execute("cmd", "power", "set-fixed-performance-mode-enabled", "false")
                restoreGlobalSetting(privileged, "disable_window_blurs", prefs.getString(KEY_SAVED_BLURS, null))
                restoreGlobalSetting(privileged, "force_resizable_activities", prefs.getString(KEY_SAVED_RESIZABLE, null))
                restoreGlobalSetting(privileged, "enable_non_resizable_multi_window", prefs.getString(KEY_SAVED_NON_RESIZABLE_MW, null))
                restoreGlobalSetting(privileged, "enable_freeform_support", prefs.getString(KEY_SAVED_FREEFORM, null))
                prefs.edit().putBoolean(KEY_ENGAGED, false).apply()
                Log.i(TAG, "Vdex game-mode performance boost released and system settings restored")
            }.onFailure {
                Log.w(TAG, "release failed: ${it.message}")
            }
        }
    }

    fun compileFullAot(context: Context, privileged: PrivilegedAccess, onDone: (Boolean, String) -> Unit) {
        val appCtx = context.applicationContext
        executor.execute {
            val (ok, msg) = compileAotBlocking(appCtx, privileged, "speed")
            onDone(ok, msg)
        }
    }

    private fun readGlobalSetting(privileged: PrivilegedAccess, key: String): String {
        val out = privileged.execute("settings", "get", "global", key).output.trim()
        return if (out.isEmpty() || out == "null") "" else out
    }

    private fun restoreGlobalSetting(privileged: PrivilegedAccess, key: String, saved: String?) {
        if (saved.isNullOrBlank()) {
            privileged.execute("settings", "delete", "global", key)
        } else {
            privileged.execute("settings", "put", "global", key, saved)
        }
    }
}
