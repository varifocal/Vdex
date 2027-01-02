package moe.n4tsu.dextop.privilege

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RootBinderProtocolTest {
    @Test
    fun transactionCodesAreDistinctAndAboveFirstCall() {
        val codes = listOf(
            RootBinderProtocol.CODE_TRANSACT_REMOTE,
            RootBinderProtocol.CODE_PING,
            RootBinderProtocol.CODE_GET_SERVICE,
            RootBinderProtocol.CODE_GET_INPUT_SERVICE,
            RootBinderProtocol.CODE_SHUTDOWN,
        )
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(codes.all { it > android.os.IBinder.FIRST_CALL_TRANSACTION })
        assertFalse(RootBinderProtocol.PROVIDER_SUFFIX.isBlank())
    }

    @Test
    fun rootBinderServerAllowsOnlyRootAndBoundClientUid() {
        val appUid = 10350
        assertTrue(RootBinderServer.isCallerAllowed(callingUid = 0, allowedUid = appUid))
        assertTrue(RootBinderServer.isCallerAllowed(callingUid = appUid, allowedUid = appUid))
        assertFalse(RootBinderServer.isCallerAllowed(callingUid = 10351, allowedUid = appUid))
        assertFalse(RootBinderServer.isCallerAllowed(callingUid = 2000, allowedUid = appUid))
        assertFalse(RootBinderServer.isCallerAllowed(callingUid = appUid, allowedUid = -1))
        assertTrue(RootBinderServer.isCallerAllowed(callingUid = 0, allowedUid = -1))
    }
}
