package moe.n4tsu.dextop

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root (`su`) execution bridge and preference state for Vdex Superuser Mode.
 *
 * When enabled on a rooted device (KernelSU / KernelSU-Next / Magisk / APatch),
 * Vdex executes privileged shell operations as uid 0 directly via `su`, unlocks
 * Display 0 zero-VirtualDisplay native Samsung DeX and Plasma/Vbook freeform
 * sessions, and applies reversible root-level scheduler/compositor optimizations.
 */
internal object RootSuBridge {
    private const val TAG = "VdexRootSu"
    private const val PREFS = "FlutterSharedPreferences"

    const val KEY_SU_MODE_ENABLED = "flutter.su_mode_enabled"
    const val KEY_SU_ZERO_VIRTUAL_DISPLAY = "flutter.su_zero_virtual_display"
    const val KEY_SU_NATIVE_DEX_BRIDGE = "flutter.su_native_dex_bridge"
    const val KEY_SU_PERF_TUNING = "flutter.su_perf_tuning"
    const val KEY_SU_SYSTEMUI_TAKEOVER = "flutter.su_systemui_takeover"

    private val SU_CANDIDATES = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/vendor/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/magisk/su",
        "/data/adb/ap/bin/su",
    )

    @Volatile
    private var suModeEnabledCached: Boolean = false

    @Volatile
    private var rootGrantedCached: Boolean = false

    private val probedOnce = AtomicBoolean(false)

    data class RootProbeResult(
        val suBinaryFound: Boolean,
        val rootGranted: Boolean,
        val idOutput: String,
    )

    fun syncPreferences(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        suModeEnabledCached = prefs.getBoolean(KEY_SU_MODE_ENABLED, false)
    }

    fun isSuModeEnabled(context: Context): Boolean {
        val enabled = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SU_MODE_ENABLED, false)
        suModeEnabledCached = enabled
        return enabled
    }

    fun setSuModeEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SU_MODE_ENABLED, enabled)
            .apply()
        suModeEnabledCached = enabled
    }

    fun isZeroVirtualDisplayEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SU_ZERO_VIRTUAL_DISPLAY, true)

    fun setZeroVirtualDisplayEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SU_ZERO_VIRTUAL_DISPLAY, enabled)
            .apply()
    }

    fun isNativeDexBridgeEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SU_NATIVE_DEX_BRIDGE, true)

    fun setNativeDexBridgeEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SU_NATIVE_DEX_BRIDGE, enabled)
            .apply()
    }

    fun isPerfTuningEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SU_PERF_TUNING, true)

    fun setPerfTuningEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SU_PERF_TUNING, enabled)
            .apply()
    }

    fun isSystemUiTakeoverEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SU_SYSTEMUI_TAKEOVER, true)

    fun setSystemUiTakeoverEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SU_SYSTEMUI_TAKEOVER, enabled)
            .apply()
    }

    /** True when SU mode is toggled on and root (`uid=0`) has been verified. */
    fun isSuModeActive(): Boolean = suModeEnabledCached && rootGrantedCached

    fun isRootGranted(): Boolean = rootGrantedCached

    fun isZeroVirtualDisplayActive(context: Context): Boolean {
        val enabled = isSuModeEnabled(context)
        if (!enabled) return false
        if (!probedOnce.get()) probeRoot()
        return rootGrantedCached && isZeroVirtualDisplayEnabled(context)
    }

    fun hasSuBinary(): Boolean =
        SU_CANDIDATES.any { runCatching { File(it).exists() }.getOrDefault(false) }

    /**
     * Probes `su -c id` with a bounded timeout. Safe to call off the main thread.
     */
    fun probeRoot(timeoutSeconds: Long = 8L): RootProbeResult {
        probedOnce.set(true)
        val binaryPresent = hasSuBinary()
        val res = executeScript("id", timeoutSeconds)
        val granted = res.succeeded && res.output.contains("uid=0")
        rootGrantedCached = granted
        return RootProbeResult(
            suBinaryFound = binaryPresent || granted,
            rootGranted = granted,
            idOutput = res.output.ifBlank { res.error },
        )
    }

    fun execute(vararg arguments: String, timeoutSeconds: Long = 20L): PrivilegedAccess.CommandResult {
        if (arguments.isEmpty()) return PrivilegedAccess.CommandResult(-1, "", "empty command")
        val commandLine = joinShellCommand(arguments)
        return executeScript(commandLine, timeoutSeconds)
    }

    fun executeScript(script: String, timeoutSeconds: Long = 20L): PrivilegedAccess.CommandResult {
        return runCatching {
            val process = ProcessBuilder("su", "-c", script).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val outThread = Thread({
                runCatching {
                    process.inputStream.bufferedReader().use { stdoutBuf.append(it.readText()) }
                }
            }, "VdexSuOut").apply { isDaemon = true; start() }
            val errThread = Thread({
                runCatching {
                    process.errorStream.bufferedReader().use { stderrBuf.append(it.readText()) }
                }
            }, "VdexSuErr").apply { isDaemon = true; start() }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return PrivilegedAccess.CommandResult(-1, stdoutBuf.toString().trim(), "su timed out after ${timeoutSeconds}s")
            }
            outThread.join(500)
            errThread.join(500)
            val exitCode = process.exitValue()
            PrivilegedAccess.CommandResult(exitCode, stdoutBuf.toString().trim(), stderrBuf.toString().trim())
        }.onFailure {
            Log.w(TAG, "su execution failed: ${it.message}")
        }.getOrElse {
            PrivilegedAccess.CommandResult(-1, "", it.message.orEmpty())
        }
    }

    internal fun joinShellCommand(arguments: Array<out String>): String =
        arguments.joinToString(" ") { shellQuote(it) }

    internal fun shellQuote(arg: String): String {
        if (arg.isEmpty()) return "''"
        if (arg.all { it.isLetterOrDigit() || it in "-_./:=,@+%" }) return arg
        return "'" + arg.replace("'", "'\\''") + "'"
    }
}
