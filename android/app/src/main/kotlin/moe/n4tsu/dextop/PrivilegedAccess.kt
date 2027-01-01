package moe.n4tsu.dextop

import android.os.IBinder
import android.util.Log
import moe.n4tsu.dextop.privilege.RootBinderClient
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

internal class PrivilegedAccess(private val tag: String) {
    fun isShizukuAvailable(): Boolean = runCatching {
        Shizuku.getBinder()?.isBinderAlive == true
    }.getOrDefault(false)

    fun isRootBinderAvailable(): Boolean =
        RootSuBridge.isSuModeActive() && (RootBinderClient.isAlive() || RootBinderClient.ensureConnected() != null)

    fun isAvailable(): Boolean = RootSuBridge.isSuModeActive() || isShizukuAvailable()

    fun wrapBinder(original: IBinder): IBinder = wrapBinderGlobal(original)

    fun serviceBinder(name: String): IBinder {
        if (RootSuBridge.isSuModeActive()) {
            RootBinderClient.getSystemService(name)?.let { return it }
            if (!isShizukuAvailable()) {
                error("Root Binder server unavailable for service '$name'")
            }
        }
        check(isShizukuAvailable()) { NativeStrings.text("nativeShizukuUnavailable") }
        return ShizukuBinderWrapper(SystemServiceHelper.getSystemService(name))
    }

    fun service(name: String, interfaceName: String): Any {
        val binder = serviceBinder(name)
        return Class.forName("$interfaceName\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
    }

    fun execute(vararg arguments: String): CommandResult {
        if (RootSuBridge.isSuModeActive()) {
            val rootResult = RootSuBridge.execute(*arguments)
            if (rootResult.succeeded || !isShizukuAvailable()) {
                return rootResult
            }
        }
        return runCatching {
            val binder = Shizuku.getBinder()
                ?: error(NativeStrings.text("nativeShizukuUnavailable"))
            val process = IShizukuService.Stub.asInterface(binder)
                .newProcess(arguments, null, null)
            val output = android.os.ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
                .bufferedReader().use { it.readText() }
            val error = android.os.ParcelFileDescriptor.AutoCloseInputStream(process.errorStream)
                .bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            CommandResult(exitCode, output.trim(), error.trim())
        }.onFailure {
            Log.e(tag, "privileged command failed: ${arguments.joinToString(" ")}", it)
        }.getOrElse { CommandResult(-1, "", it.message.orEmpty()) }
    }

    data class CommandResult(val exitCode: Int, val output: String, val error: String) {
        val succeeded: Boolean get() = exitCode == 0
    }

    companion object {
        fun wrapBinderGlobal(original: IBinder): IBinder {
            if (RootSuBridge.isSuModeActive()) {
                RootBinderClient.wrapBinder(original)?.let { return it }
            }
            return ShizukuBinderWrapper(original)
        }
    }
}
