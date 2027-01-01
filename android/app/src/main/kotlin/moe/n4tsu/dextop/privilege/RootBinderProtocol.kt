package moe.n4tsu.dextop.privilege

import android.os.IBinder

internal object RootBinderProtocol {
    const val VERSION = 1
    const val CODE_TRANSACT_REMOTE = IBinder.FIRST_CALL_TRANSACTION + 1
    const val CODE_PING = IBinder.FIRST_CALL_TRANSACTION + 2
    const val CODE_GET_SERVICE = IBinder.FIRST_CALL_TRANSACTION + 3
    const val CODE_GET_INPUT_SERVICE = IBinder.FIRST_CALL_TRANSACTION + 4
    const val CODE_SHUTDOWN = IBinder.FIRST_CALL_TRANSACTION + 5

    const val METHOD_ATTACH = "attach"
    const val EXTRA_BINDER = "binder"
    const val EXTRA_CLIENT_TOKEN = "client"
    const val PROVIDER_SUFFIX = ".rootbinder"
    const val LOG_PATH = "/data/adb/vdex/vdex_root_binder.log"
}
