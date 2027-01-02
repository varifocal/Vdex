package moe.n4tsu.dextop.privilege

import android.os.Binder
import android.os.Bundle
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RootBinderClientTest {
    @Test
    fun concurrentAttachCompletesWithoutDeadlockAndConsumesSingleUseToken() {
        val fakeServerBinder = Binder()
        val token = "deadbeef0123456789abcdef01234567"
        val attachBundle = AtomicReference<Bundle?>()
        val replayBundle = AtomicReference<Bundle?>()
        val wrongTokenBundle = AtomicReference<Bundle?>()

        var worker: Thread? = null
        val attached = RootBinderClient.awaitPendingAttachForTest(token, timeoutMs = 2_000L) {
            worker = Thread {
                wrongTokenBundle.set(RootBinderClient.onServerAttached("wrong-token", fakeServerBinder))
                attachBundle.set(RootBinderClient.onServerAttached(token, fakeServerBinder))
                replayBundle.set(RootBinderClient.onServerAttached(token, fakeServerBinder))
            }.apply { start() }
        }
        worker?.join(2_000L)

        assertSame(fakeServerBinder, attached)
        assertNull(wrongTokenBundle.get())
        assertNotNull(attachBundle.get()?.getBinder(RootBinderProtocol.EXTRA_CLIENT_TOKEN))
        assertNull(replayBundle.get())
    }
}
