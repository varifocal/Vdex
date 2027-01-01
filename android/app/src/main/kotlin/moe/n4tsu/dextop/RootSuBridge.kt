package moe.n4tsu.dextop

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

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
        val res = executeScriptOneShot("id", timeoutSeconds)
        val granted = res.succeeded && res.output.contains("uid=0")
        rootGrantedCached = granted
        if (!granted) closePersistentShell()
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
        if (rootGrantedCached) {
            persistentChannel.execute(script, timeoutSeconds)?.let { return it }
        }
        return executeScriptOneShot(script, timeoutSeconds)
    }

    fun closePersistentShell() {
        persistentChannel.close()
        wmChannel.close()
    }

    internal fun executeScriptOneShot(script: String, timeoutSeconds: Long = 20L): PrivilegedAccess.CommandResult {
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

    private val persistentChannel = PersistentSuChannel(poolName = "VdexSuBg")
    private val wmChannel = PersistentSuChannel(poolName = "VdexSuWm")

    /** Executes a latency-sensitive window-management command on the dedicated WM root channel. */
    fun executeWm(vararg arguments: String, timeoutSeconds: Long = 5L): PrivilegedAccess.CommandResult {
        if (arguments.isEmpty()) return PrivilegedAccess.CommandResult(-1, "", "empty command")
        return executeWmScript(joinShellCommand(arguments), timeoutSeconds = timeoutSeconds)
    }

    /** Executes a latency-sensitive window-management script without blocking behind background QS/telemetry polls. */
    fun executeWmScript(script: String, timeoutSeconds: Long = 6L): PrivilegedAccess.CommandResult {
        if (usePersistentChannel) {
            wmChannel.execute(script, timeoutSeconds)?.let { return it }
        }
        return executeScriptOneShot(script, timeoutSeconds)
    }

    /**
     * Synchronized interactive `su` channel that amortizes `su` exec + policy IPC across
     * rapid Desktop/WM/QS commands while isolating each payload in a subshell and enforcing
     * per-command timeouts with automatic teardown + respawn.
     */
    internal class PersistentSuChannel(
        private val shellCommand: Array<String> = arrayOf("su"),
        private val poolName: String = "VdexSuPipe",
    ) {
        private val lock = Any()
        private val seq = AtomicLong(0L)
        private val rng = java.security.SecureRandom()
        private val ioPool = Executors.newFixedThreadPool(2) { r ->
            Thread(r, poolName).apply { isDaemon = true }
        }

        private fun nextMarker(): String {
            val bytes = ByteArray(16)
            rng.nextBytes(bytes)
            val hex = StringBuilder(32)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                hex.append(Character.forDigit(v ushr 4, 16))
                hex.append(Character.forDigit(v and 0x0F, 16))
            }
            return "__VDEX_SU_DONE_${seq.incrementAndGet()}_${hex}__"
        }

        private var proc: Process? = null
        private var stdin: BufferedWriter? = null
        private var stdout: BufferedReader? = null
        private var stderr: BufferedReader? = null

        fun execute(script: String, timeoutSeconds: Long): PrivilegedAccess.CommandResult? {
            synchronized(lock) {
                if (!ensureStartedLocked()) return null
                val marker = nextMarker()
                val outReader = stdout ?: return null
                val errReader = stderr ?: return null
                val writer = stdin ?: return null

                try {
                    // Subshell prevents script `exit`, `cd`, or `set -e` from killing the persistent shell.
                    writer.write("(\n")
                    writer.write(script)
                    writer.write("\n)\n__vdex_rc=$?\n")
                    writer.write("printf '\\n%s %d\\n' '$marker' \"\$__vdex_rc\"\n")
                    writer.write("printf '\\n%s\\n' '$marker' >&2\n")
                    writer.flush()
                } catch (e: Exception) {
                    closeLocked()
                    return null
                }

                val outFuture = ioPool.submit(Callable { readStdoutUntilMarker(outReader, marker) })
                val errFuture = ioPool.submit(Callable { readStderrUntilMarker(errReader, marker) })

                return try {
                    val (exitCode, outText) = outFuture.get(timeoutSeconds, TimeUnit.SECONDS)
                    val errText = runCatching { errFuture.get(1L, TimeUnit.SECONDS) }.getOrDefault("")
                    if (exitCode == Int.MIN_VALUE) {
                        // Shell hit EOF unexpectedly; tear down so next command cleanly respawns.
                        closeLocked()
                        null
                    } else {
                        PrivilegedAccess.CommandResult(exitCode, outText, errText)
                    }
                } catch (_: TimeoutException) {
                    outFuture.cancel(true)
                    errFuture.cancel(true)
                    closeLocked()
                    PrivilegedAccess.CommandResult(-1, "", "su timed out after ${timeoutSeconds}s")
                } catch (_: Exception) {
                    outFuture.cancel(true)
                    errFuture.cancel(true)
                    closeLocked()
                    null
                }
            }
        }

        fun close() {
            synchronized(lock) { closeLocked() }
        }

        private fun ensureStartedLocked(): Boolean {
            val current = proc
            if (current != null && current.isAlive && stdin != null && stdout != null && stderr != null) {
                return true
            }
            closeLocked()
            return runCatching {
                val p = ProcessBuilder(*shellCommand).start()
                proc = p
                stdin = BufferedWriter(OutputStreamWriter(p.outputStream))
                stdout = BufferedReader(InputStreamReader(p.inputStream))
                stderr = BufferedReader(InputStreamReader(p.errorStream))
                true
            }.getOrDefault(false)
        }

        private fun closeLocked() {
            runCatching { stdin?.close() }
            runCatching { stdout?.close() }
            runCatching { stderr?.close() }
            runCatching { proc?.destroyForcibly() }
            stdin = null
            stdout = null
            stderr = null
            proc = null
        }

        private fun readStdoutUntilMarker(reader: BufferedReader, marker: String): Pair<Int, String> {
            val buf = StringBuilder()
            val prefix = "$marker "
            while (true) {
                val line = reader.readLine() ?: return Int.MIN_VALUE to buf.toString().trim()
                if (line.startsWith(prefix)) {
                    val rc = line.substring(prefix.length).trim().toIntOrNull()
                    if (rc != null) {
                        return rc to buf.toString().trim()
                    }
                }
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line)
            }
        }

        private fun readStderrUntilMarker(reader: BufferedReader, marker: String): String {
            val buf = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: return buf.toString().trim()
                if (line == marker) return buf.toString().trim()
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line)
            }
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
