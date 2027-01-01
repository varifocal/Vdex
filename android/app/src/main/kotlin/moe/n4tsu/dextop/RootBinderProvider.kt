package moe.n4tsu.dextop

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import moe.n4tsu.dextop.privilege.RootBinderClient
import moe.n4tsu.dextop.privilege.RootBinderProtocol

/**
 * Handshake endpoint for Vdex's built-in uid-0 [moe.n4tsu.dextop.privilege.RootBinderServer].
 * Strictly rejects any caller whose UID is not 0 or whose one-time nonce does not match.
 */
class RootBinderProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        context?.let { RootBinderClient.init(it) }
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (Binder.getCallingUid() != 0) {
            throw SecurityException("RootBinderProvider requires uid 0")
        }
        if (method != RootBinderProtocol.METHOD_ATTACH || extras == null) {
            return null
        }
        val binder = extras.getBinder(RootBinderProtocol.EXTRA_BINDER)
        return RootBinderClient.onServerAttached(arg, binder)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
