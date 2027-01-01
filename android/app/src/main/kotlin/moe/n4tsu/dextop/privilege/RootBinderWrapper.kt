package moe.n4tsu.dextop.privilege

import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import java.io.FileDescriptor

/**
 * Proxies every Binder transaction on [original] through the uid-0 [RootBinderServer]
 * so system services see callingUid == 0 without requiring Shizuku.
 */
internal class RootBinderWrapper(
    private val original: IBinder,
    private val proxy: IBinder,
) : IBinder {

    override fun getInterfaceDescriptor(): String? = original.interfaceDescriptor

    override fun pingBinder(): Boolean = proxy.pingBinder() && original.pingBinder()

    override fun isBinderAlive(): Boolean = proxy.isBinderAlive && original.isBinderAlive

    override fun queryLocalInterface(descriptor: String): IInterface? = null

    override fun dump(fd: FileDescriptor, args: Array<out String>?) {
        original.dump(fd, args)
    }

    override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) {
        original.dumpAsync(fd, args)
    }

    override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val wrapped = Parcel.obtain()
        return try {
            wrapped.writeStrongBinder(original)
            wrapped.writeInt(code)
            wrapped.writeInt(flags)
            if (data.dataSize() > 0) {
                wrapped.appendFrom(data, 0, data.dataSize())
            }
            proxy.transact(RootBinderProtocol.CODE_TRANSACT_REMOTE, wrapped, reply, flags)
        } finally {
            wrapped.recycle()
        }
    }

    override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
        original.linkToDeath(recipient, flags)
    }

    override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean =
        original.unlinkToDeath(recipient, flags)
}
