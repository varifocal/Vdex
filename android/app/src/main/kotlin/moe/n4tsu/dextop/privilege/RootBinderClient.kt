package moe.n4tsu.dextop.privilege

import android.annotation.SuppressLint
import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.util.Log
import moe.n4tsu.dextop.RootSuBridge
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Manages the in-app uid-0 [RootBinderServer] lifecycle and wraps system-service
 * [IBinder] handles so Root Mode requires zero Shizuku dependency.
 */
internal object RootBinderClient {
    private const val TAG = "VdexRootBinderClient"

    /** Serializes spawn attempts; never acquired by [onServerAttached] or [deathRecipient]. */
    private val connectLock = Any()

    /** Protects [proxyBinder], [pendingToken], and [pendingLatch] for brief in-memory updates only. */
    private val stateLock = Any()
    private val random = SecureRandom()
    private val clientDeathToken by lazy { Binder() }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var proxyBinder: IBinder? = null

    @Volatile
    private var pendingToken: String? = null

    @Volatile
    private var pendingLatch: CountDownLatch? = null

    private val deathRecipient = IBinder.DeathRecipient {
        Log.w(TAG, "uid-0 root binder server died; clearing cached proxy")
        synchronized(stateLock) {
            proxyBinder = null
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isAlive(): Boolean = proxyBinder?.isBinderAlive == true

    /** Called by [moe.n4tsu.dextop.RootBinderProvider] when uid 0 attaches its proxy binder. */
    fun onServerAttached(token: String?, binder: IBinder?): Bundle? {
        if (token.isNullOrBlank() || binder == null || !binder.isBinderAlive) return null
        val latchToRelease: CountDownLatch?
        synchronized(stateLock) {
            val expected = pendingToken ?: return null
            val matches = MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                token.toByteArray(Charsets.UTF_8),
            )
            if (!matches) {
                Log.w(TAG, "rejected root binder attach: token mismatch")
                return null
            }
            proxyBinder?.let { old -> runCatching { old.unlinkToDeath(deathRecipient, 0) } }
            proxyBinder = binder
            pendingToken = null
            latchToRelease = pendingLatch
            pendingLatch = null
            runCatching { binder.linkToDeath(deathRecipient, 0) }
        }
        latchToRelease?.countDown()
        return Bundle().apply {
            putBinder(RootBinderProtocol.EXTRA_CLIENT_TOKEN, clientDeathToken)
        }
    }

    /**
     * Test hook for verifying concurrent [connectLock] + [stateLock] handshake without spawning `su`.
     */
    internal fun awaitPendingAttachForTest(
        token: String,
        timeoutMs: Long,
        onArmed: () -> Unit,
    ): IBinder? = synchronized(connectLock) {
        val latch = CountDownLatch(1)
        synchronized(stateLock) {
            proxyBinder = null
            pendingToken = token
            pendingLatch = latch
        }
        onArmed()
        val attached = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        synchronized(stateLock) {
            if (pendingLatch === latch) {
                pendingLatch = null
                pendingToken = null
            }
            if (!attached) return@synchronized null
            proxyBinder?.takeIf { it.isBinderAlive }
        }
    }

    /** Ensures the uid-0 [RootBinderServer] is running and returns its live proxy [IBinder]. */
    fun ensureConnected(context: Context? = null, timeoutMs: Long = 6_000L): IBinder? {
        context?.let { appContext = it.applicationContext }
        proxyBinder?.takeIf { it.isBinderAlive }?.let { return it }

        val ctx = appContext ?: return null
        if (!RootSuBridge.isSuModeActive()) {
            RootSuBridge.syncPreferences(ctx)
            if (!RootSuBridge.isSuModeEnabled(ctx)) return null
            if (!RootSuBridge.isRootGranted() && !RootSuBridge.probeRoot().rootGranted) return null
        }

        synchronized(connectLock) {
            proxyBinder?.takeIf { it.isBinderAlive }?.let { return it }

            val token = generateToken()
            val latch = CountDownLatch(1)
            synchronized(stateLock) {
                pendingToken = token
                pendingLatch = latch
            }

            val authority = "${ctx.packageName}${RootBinderProtocol.PROVIDER_SUFFIX}"
            val launchScript = buildLaunchScript(ctx, authority, token)
            val res = RootSuBridge.executeScript(launchScript, timeoutSeconds = 8L)
            if (!res.succeeded) {
                Log.w(TAG, "root binder spawn failed rc=${res.exitCode} err=${res.error}")
            }

            val attached = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            synchronized(stateLock) {
                if (pendingLatch === latch) {
                    pendingLatch = null
                    pendingToken = null
                }
                if (!attached) {
                    Log.w(TAG, "timed out waiting ${timeoutMs}ms for uid-0 RootBinderServer attach")
                    return null
                }
                return proxyBinder?.takeIf { it.isBinderAlive }
            }
        }
    }

    fun wrapBinder(original: IBinder, context: Context? = null): IBinder? {
        val proxy = ensureConnected(context) ?: return null
        return RootBinderWrapper(original, proxy)
    }

    @SuppressLint("PrivateApi")
    fun getSystemService(name: String, context: Context? = null): IBinder? {
        val proxy = ensureConnected(context) ?: return null
        val local = runCatching {
            Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, name) as? IBinder
        }.getOrNull()
        val raw = local ?: fetchRemoteService(proxy, name) ?: return null
        return RootBinderWrapper(raw, proxy)
    }

    /** Returns the uid-0 [moe.n4tsu.dextop.input.IPrivilegedInputService] binder hosted in [RootBinderServer]. */
    fun getInputService(context: Context? = null): IBinder? {
        val proxy = ensureConnected(context) ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            if (proxy.transact(RootBinderProtocol.CODE_GET_INPUT_SERVICE, data, reply, 0)) {
                reply.readStrongBinder()
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "getInputService transaction failed: ${t.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun pingUid(context: Context? = null): Int? {
        val proxy = ensureConnected(context) ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            if (proxy.transact(RootBinderProtocol.CODE_PING, data, reply, 0)) {
                val version = reply.readInt()
                val uid = reply.readInt()
                if (version == RootBinderProtocol.VERSION) uid else null
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun fetchRemoteService(proxy: IBinder, name: String): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeString(name)
            if (proxy.transact(RootBinderProtocol.CODE_GET_SERVICE, data, reply, 0)) {
                reply.readStrongBinder()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    internal fun buildLaunchScript(context: Context, authority: String, token: String): String {
        val apkPath = context.applicationInfo.sourceDir.orEmpty()
        val nativeLibProp = resolveInputLibrarySpec(context)
        val appProcess = when {
            File("/system/bin/app_process64").exists() &&
                (Build.SUPPORTED_64_BIT_ABIS?.isNotEmpty() == true) -> "/system/bin/app_process64"
            else -> "/system/bin/app_process"
        }
        val qApk = RootSuBridge.shellQuote(apkPath)
        val qAuth = RootSuBridge.shellQuote(authority)
        val qToken = RootSuBridge.shellQuote(token)
        val qPkg = RootSuBridge.shellQuote(context.packageName)
        val allowedUid = Process.myUid()
        val propArg = if (!nativeLibProp.isNullOrBlank()) {
            " -Dmoe.n4tsu.dextop.embedded_input_library=${RootSuBridge.shellQuote(nativeLibProp)}"
        } else {
            ""
        }
        val logDir = "/data/adb/vdex"
        val logPath = RootBinderProtocol.LOG_PATH
        val cmd = "CLASSPATH=$qApk $appProcess$propArg /system/bin " +
            "--nice-name=vdex_root_binder " +
            "moe.n4tsu.dextop.privilege.RootBinderServer $qAuth $qToken $qPkg $allowedUid"
        return buildString {
            appendLine("mkdir -p $logDir && chown 0:0 $logDir && chmod 700 $logDir")
            appendLine(
                "if command -v setsid >/dev/null 2>&1; then " +
                    "setsid /system/bin/sh -c ${RootSuBridge.shellQuote(cmd)} </dev/null >$logPath 2>&1 & " +
                    "else nohup /system/bin/sh -c ${RootSuBridge.shellQuote(cmd)} </dev/null >$logPath 2>&1 & fi",
            )
        }
    }

    private fun resolveInputLibrarySpec(context: Context): String? {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        if (!nativeDir.isNullOrBlank()) {
            val direct = File(nativeDir, "libdextop_input.so")
            if (direct.isFile && direct.length() > 0L) return direct.absolutePath
        }
        val apkPath = context.applicationInfo.sourceDir
        if (!apkPath.isNullOrBlank()) {
            val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a"
            return "$apkPath!/lib/$abi/libdextop_input.so"
        }
        return null
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        val out = StringBuilder(64)
        for (b in bytes) {
            out.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return out.toString()
    }
}
