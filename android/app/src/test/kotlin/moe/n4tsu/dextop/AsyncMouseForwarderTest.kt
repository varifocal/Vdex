package moe.n4tsu.dextop

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

class AsyncMouseForwarderTest {
    private class ManualExecutor : AbstractExecutorService() {
        private val tasks = ArrayDeque<Runnable>()
        private var shutdown = false

        override fun execute(command: Runnable) {
            if (!shutdown) tasks.addLast(command)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }

        override fun shutdown() { shutdown = true }
        override fun shutdownNow(): MutableList<Runnable> {
            shutdown = true
            val remaining = tasks.toMutableList()
            tasks.clear()
            return remaining
        }
        override fun isShutdown() = shutdown
        override fun isTerminated() = shutdown && tasks.isEmpty()
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    @Test
    fun coalescesBackToBackHoverAndMoveEventsOnSameDisplay() {
        val executor = ManualExecutor()
        val sent = mutableListOf<Pair<String, Int>>()
        val recycled = mutableListOf<String>()
        val forwarder = AsyncMouseForwarder<String>(
            send = { event, displayId -> sent += event to displayId },
            recycle = { recycled += it },
            executor = executor,
        )

        forwarder.enqueue("hover1", displayId = 4, actionMasked = MotionEvent.ACTION_HOVER_MOVE)
        forwarder.enqueue("hover2", displayId = 4, actionMasked = MotionEvent.ACTION_HOVER_MOVE)
        forwarder.enqueue("move3", displayId = 4, actionMasked = MotionEvent.ACTION_MOVE)

        assertEquals(listOf("hover1", "hover2"), recycled)

        executor.runAll()

        assertEquals(listOf("move3" to 4), sent)
        assertEquals(listOf("hover1", "hover2", "move3"), recycled)
    }

    @Test
    fun preservesOrderOfClicksAndScrollsBetweenMoves() {
        val executor = ManualExecutor()
        val sent = mutableListOf<String>()
        val forwarder = AsyncMouseForwarder<String>(
            send = { event, _ -> sent += event },
            recycle = {},
            executor = executor,
        )

        forwarder.enqueue("move1", displayId = 2, actionMasked = MotionEvent.ACTION_HOVER_MOVE)
        forwarder.enqueue("move2", displayId = 2, actionMasked = MotionEvent.ACTION_HOVER_MOVE)
        forwarder.enqueue("press", displayId = 2, actionMasked = MotionEvent.ACTION_BUTTON_PRESS)
        forwarder.enqueue("release", displayId = 2, actionMasked = MotionEvent.ACTION_BUTTON_RELEASE)
        forwarder.enqueue("scroll", displayId = 2, actionMasked = MotionEvent.ACTION_SCROLL)
        forwarder.enqueue("move3", displayId = 2, actionMasked = MotionEvent.ACTION_HOVER_MOVE)

        executor.runAll()

        assertEquals(listOf("move2", "press", "release", "scroll", "move3"), sent)
    }

    @Test
    fun closeRecyclesQueuedAndSubsequentEvents() {
        val executor = ManualExecutor()
        val sent = mutableListOf<String>()
        val recycled = mutableListOf<String>()
        val forwarder = AsyncMouseForwarder<String>(
            send = { event, _ -> sent += event },
            recycle = { recycled += it },
            executor = executor,
        )

        forwarder.enqueue("queued", displayId = 3, actionMasked = MotionEvent.ACTION_DOWN)
        forwarder.close()
        forwarder.enqueue("afterClose", displayId = 3, actionMasked = MotionEvent.ACTION_UP)

        executor.runAll()

        assertTrue(sent.isEmpty())
        assertEquals(listOf("queued", "afterClose"), recycled)
    }
}
