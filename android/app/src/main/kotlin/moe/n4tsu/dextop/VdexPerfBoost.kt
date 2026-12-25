package moe.n4tsu.dextop

import android.content.Context
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shizuku-backed runtime performance boost and background Android trimmer.
 *
 * When a Vdex virtual desktop session starts:
 * - Purges cached/empty background Android processes (am kill-all) to free RAM/CPU.
 * - Enables Android Fixed Performance Mode so the SoC/GPU stays locked for 90 Hz UI.
 * - Temporarily disables hidden One UI window blurs behind the virtual display.
 * - Enforces resizable multi-window & orientation-request ignore for full tablet app layouts.
 * - Runs a one-time background ART AOT compilation (speed-profile) per APK versionCode.
 *
 * All modified system settings are saved and restored cleanly when Vdex stops.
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

    fun engage(context: Context, privileged: PrivilegedAccess, mainDisplayId: Int) {
        val appCtx = context.applicationContext
        executor.execute {
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                if (engaged.compareAndSet(false, true)) {
                    // Snapshot original values once before modifying.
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
                    // 1. Purge cached/empty background Android apps safely.
                    privileged.execute("am", "kill-all")
                    // 2. Lock fixed performance clocks so 90 Hz UI animations don't drop frames.
                    privileged.execute("cmd", "power", "set-fixed-performance-mode-enabled", "true")
                    // 3. Stop hidden One UI behind the virtual display from burning GPU blur fill-rate.
                    privileged.execute("settings", "put", "global", "disable_window_blurs", "1")
                    // 4. Enforce adaptive tablet/multi-window layouts instead of portrait letterboxing.
                    privileged.execute("settings", "put", "global", "force_resizable_activities", "1")
                    privileged.execute("settings", "put", "global", "enable_non_resizable_multi_window", "1")
                    privileged.execute("settings", "put", "global", "enable_freeform_support", "1")
                    if (mainDisplayId > 0) {
                        privileged.execute("wm", "set-ignore-orientation-request", "-d", mainDisplayId.toString(), "true")
                    }
                    Log.i(TAG, "Vdex performance boost & tablet layout enforcement engaged (display=$mainDisplayId)")
                }

                // 5. One-time per-build ART AOT compilation of Vdex itself (eliminates Compose JIT stutter).
                val currentVer = BuildConfig.VERSION_CODE
                if (prefs.getInt(KEY_AOT_VERSION, -1) != currentVer) {
                    val res = privileged.execute("cmd", "package", "compile", "-m", "speed-profile", "-f", appCtx.packageName)
                    if (res.exitCode == 0) {
                        prefs.edit().putInt(KEY_AOT_VERSION, currentVer).apply()
                        Log.i(TAG, "ART AOT speed-profile compiled for v$currentVer")
                    }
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
                privileged.execute("cmd", "power", "set-fixed-performance-mode-enabled", "false")
                restoreGlobalSetting(privileged, "disable_window_blurs", prefs.getString(KEY_SAVED_BLURS, null))
                restoreGlobalSetting(privileged, "force_resizable_activities", prefs.getString(KEY_SAVED_RESIZABLE, null))
                restoreGlobalSetting(privileged, "enable_non_resizable_multi_window", prefs.getString(KEY_SAVED_NON_RESIZABLE_MW, null))
                restoreGlobalSetting(privileged, "enable_freeform_support", prefs.getString(KEY_SAVED_FREEFORM, null))
                prefs.edit().putBoolean(KEY_ENGAGED, false).apply()
                Log.i(TAG, "Vdex performance boost released and system settings restored")
            }.onFailure {
                Log.w(TAG, "release failed: ${it.message}")
            }
        }
    }

    fun compileFullAot(context: Context, privileged: PrivilegedAccess, onDone: (Boolean, String) -> Unit) {
        val appCtx = context.applicationContext
        executor.execute {
            val res = runCatching {
                privileged.execute("cmd", "package", "compile", "-m", "speed", "-f", appCtx.packageName)
            }.getOrNull()
            val ok = res?.exitCode == 0
            if (ok) {
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putInt(KEY_AOT_VERSION, BuildConfig.VERSION_CODE).apply()
            }
            val msg = if (ok) "Vdex compiled to native ARM64 (AOT speed mode)"
            else "AOT compile needs Shizuku (${res?.error?.trim().orEmpty().ifBlank { "unavailable" }})"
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
