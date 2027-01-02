package moe.n4tsu.dextop.privilege

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import moe.n4tsu.dextop.input.PrivilegedInputService
import kotlin.system.exitProcess

/**
 * Standalone uid-0 Binder proxy spawned via `app_process` when Vdex Root Mode is active.
 *
 * Forwards system-service Binder transactions as uid 0 (replacing ShizukuBinderWrapper)
 * and hosts [PrivilegedInputService] directly in-process so uinput/evdev input works
 * without Shizuku. Automatically exits when the Vdex app process dies.
 */
@Keep
object RootBinderServer {
    private const val TAG = "VdexRootBinderServer"

    @Volatile
    private var inputService: PrivilegedInputService? = null

    @Volatile
    private var allowedClientUid: Int = -1

    internal fun isCallerAllowed(callingUid: Int, allowedUid: Int): Boolean {
        if (callingUid == 0) return true
        return allowedUid >= 0 && callingUid == allowedUid
    }

    private val proxyBinder: Binder by lazy {
        object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            val callerUid = Binder.getCallingUid()
            if (!isCallerAllowed(callerUid, allowedClientUid)) {
                Log.w(TAG, "rejected transaction code=$code from unauthorized uid=$callerUid (expected $allowedClientUid)")
                throw SecurityException("Unauthorized RootBinderServer caller uid=$callerUid")
            }
            return when (code) {
                RootBinderProtocol.CODE_TRANSACT_REMOTE -> {
                    val target = data.readStrongBinder() ?: return false
                    val targetCode = data.readInt()
                    val targetFlags = data.readInt()
                    val innerData = Parcel.obtain()
                    val innerReply = if (reply != null) Parcel.obtain() else null
                    try {
                        val avail = data.dataAvail()
                        if (avail > 0) {
                            innerData.appendFrom(data, data.dataPosition(), avail)
                            innerData.setDataPosition(0)
                        }
                        val ok = target.transact(targetCode, innerData, innerReply, targetFlags)
                        if (reply != null && innerReply != null && innerReply.dataSize() > 0) {
                            reply.appendFrom(innerReply, 0, innerReply.dataSize())
                        }
                        ok
                    } finally {
                        innerReply?.recycle()
                        innerData.recycle()
                    }
                }

                RootBinderProtocol.CODE_PING -> {
                    reply?.writeInt(RootBinderProtocol.VERSION)
                    reply?.writeInt(Process.myUid())
                    true
                }

                RootBinderProtocol.CODE_GET_SERVICE -> {
                    val name = data.readString()
                    val svc = if (!name.isNullOrBlank()) getSystemService(name) else null
                    reply?.writeStrongBinder(svc)
                    true
                }

                RootBinderProtocol.CODE_GET_INPUT_SERVICE -> {
                    val svc = synchronized(RootBinderServer) {
                        inputService ?: runCatching {
                            PrivilegedInputService().apply { allowedCallerUid = allowedClientUid }
                        }
                            .onFailure { Log.e(TAG, "PrivilegedInputService init failed", it) }
                            .getOrNull()
                            ?.also { inputService = it }
                    }
                    reply?.writeStrongBinder(svc?.asBinder())
                    true
                }

                RootBinderProtocol.CODE_SHUTDOWN -> {
                    Thread({
                        runCatching { Thread.sleep(40L) }
                        exitProcess(0)
                    }, "VdexRootBinderExit").start()
                    true
                }

                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 2) {
            System.err.println("usage: RootBinderServer <authority> <token> [package] [allowedUid]")
            exitProcess(2)
        }
        val authority = args[0]
        val token = args[1]
        val targetPackage = args.getOrNull(2).orEmpty()
        allowedClientUid = args.getOrNull(3)?.toIntOrNull()?.takeIf { it >= 0 }
            ?: resolvePackageUid(targetPackage)
        if (allowedClientUid < 0) {
            System.err.println("RootBinderServer: could not determine allowed client UID for $targetPackage")
            exitProcess(2)
        }

        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()

        val clientDeathToken = deliverBinder(authority, token, targetPackage)
        if (clientDeathToken == null) {
            System.err.println("RootBinderServer: failed to attach binder to $authority")
            exitProcess(1)
        }

        runCatching {
            clientDeathToken.linkToDeath({
                Log.i(TAG, "client process died; shutting down uid-0 root binder server")
                exitProcess(0)
            }, 0)
        }.onFailure {
            exitProcess(0)
        }

        Log.i(TAG, "attached uid=${Process.myUid()} pid=${Process.myPid()} allowedUid=$allowedClientUid authority=$authority")
        Looper.loop()
    }

    @SuppressLint("PrivateApi")
    private fun resolvePackageUid(packageName: String): Int {
        if (packageName.isBlank()) return -1
        val pmBinder = getSystemService("package") ?: return -1
        val pm = runCatching {
            Class.forName("android.content.pm.IPackageManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, pmBinder)
        }.getOrNull() ?: return -1
        for (method in pm.javaClass.methods.filter { it.name == "getPackageUid" }) {
            val types = method.parameterTypes
            val uid = when {
                types.size == 3 && types[0] == String::class.java && types[1] == Long::class.javaPrimitiveType ->
                    runCatching { method.invoke(pm, packageName, 0L, 0) as? Int }.getOrNull()
                types.size == 3 && types[0] == String::class.java && types[1] == Int::class.javaPrimitiveType ->
                    runCatching { method.invoke(pm, packageName, 0, 0) as? Int }.getOrNull()
                else -> null
            }
            if (uid != null && uid >= 0) return uid
        }
        return -1
    }

    @SuppressLint("PrivateApi")
    private fun getSystemService(name: String): IBinder? = runCatching {
        Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as? IBinder
    }.getOrNull()

    @SuppressLint("PrivateApi")
    private fun deliverBinder(authority: String, token: String, targetPackage: String): IBinder? {
        val amBinder = getSystemService("activity") ?: return null
        val am = runCatching {
            Class.forName("android.app.IActivityManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, amBinder)
        }.getOrNull() ?: return null

        val holderToken = Binder()
        val holder = acquireExternalProvider(am, authority, holderToken) ?: return null
        try {
            val provider = runCatching {
                holder.javaClass.getField("provider").get(holder)
            }.getOrNull() ?: return null

            val extras = Bundle().apply {
                putBinder(RootBinderProtocol.EXTRA_BINDER, proxyBinder)
            }
            val reply = invokeProviderCall(provider, authority, token, extras, targetPackage)
            return reply?.getBinder(RootBinderProtocol.EXTRA_CLIENT_TOKEN)
        } finally {
            releaseExternalProvider(am, authority, holderToken)
        }
    }

    private fun acquireExternalProvider(am: Any, authority: String, token: IBinder): Any? {
        val methods = am.javaClass.methods.filter { it.name == "getContentProviderExternal" }
        for (method in methods.sortedByDescending { it.parameterTypes.size }) {
            val args = when (method.parameterTypes.size) {
                4 -> arrayOf<Any?>(authority, 0, token, "vdex_root_binder")
                3 -> arrayOf<Any?>(authority, 0, token)
                else -> continue
            }
            val res = runCatching { method.invoke(am, *args) }
                .onFailure { System.err.println("getContentProviderExternal(${method.parameterTypes.size}) failed: ${it.cause ?: it}") }
                .getOrNull()
            if (res != null) return res
        }
        return null
    }

    private fun releaseExternalProvider(am: Any, authority: String, token: IBinder) {
        val methods = am.javaClass.methods.filter {
            it.name == "removeContentProviderExternalAsUser" || it.name == "removeContentProviderExternal"
        }
        for (method in methods.sortedByDescending { it.parameterTypes.size }) {
            val args = when (method.parameterTypes.size) {
                3 -> arrayOf<Any?>(authority, token, 0)
                2 -> arrayOf<Any?>(authority, token)
                else -> continue
            }
            if (runCatching { method.invoke(am, *args) }.isSuccess) return
        }
    }

    private fun invokeProviderCall(
        provider: Any,
        authority: String,
        token: String,
        extras: Bundle,
        targetPackage: String,
    ): Bundle? {
        val callMethods = provider.javaClass.methods.filter { it.name == "call" }
        for (method in callMethods) {
            val types = method.parameterTypes
            if (Build.VERSION.SDK_INT >= 31 && types.size == 5 &&
                types[0].name == "android.content.AttributionSource"
            ) {
                val sources = listOfNotNull(
                    runCatching { AttributionSource.Builder(Process.myUid()).build() }.getOrNull(),
                    runCatching { AttributionSource.Builder(Process.myUid()).setPackageName("root").build() }.getOrNull(),
                    targetPackage.takeIf { it.isNotBlank() }?.let { pkg ->
                        runCatching { AttributionSource.Builder(Process.myUid()).setPackageName(pkg).build() }.getOrNull()
                    },
                )
                for (src in sources) {
                    val res = runCatching {
                        method.invoke(provider, src, authority, RootBinderProtocol.METHOD_ATTACH, token, extras) as? Bundle
                    }.onFailure {
                        System.err.println("IContentProvider.call(AttributionSource) failed: ${it.cause ?: it}")
                    }.getOrNull()
                    if (res != null) return res
                }
            } else if (types.size == 6 && types[0] == String::class.java) {
                val res = runCatching {
                    method.invoke(provider, null, null, authority, RootBinderProtocol.METHOD_ATTACH, token, extras) as? Bundle
                }.onFailure {
                    System.err.println("IContentProvider.call(6) failed: ${it.cause ?: it}")
                }.getOrNull()
                if (res != null) return res
            } else if (types.size == 5 && types[0] == String::class.java) {
                val res = runCatching {
                    method.invoke(provider, null, authority, RootBinderProtocol.METHOD_ATTACH, token, extras) as? Bundle
                }.onFailure {
                    System.err.println("IContentProvider.call(5) failed: ${it.cause ?: it}")
                }.getOrNull()
                if (res != null) return res
            }
        }
        return null
    }
}
