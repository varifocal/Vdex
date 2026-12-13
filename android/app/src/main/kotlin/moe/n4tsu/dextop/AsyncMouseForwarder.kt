package moe.n4tsu.dextop

import android.view.MotionEvent
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Dispatches physical mouse events on a single worker thread.
 *
 * Queued hover and move updates for the same display are coalesced so
 * high-polling-rate mice do not stall the UI thread or build input lag,
 * while button presses, releases, and scroll events keep arrival order.
 */
internal class AsyncMouseForwarder<T : Any>(
    private val send: (T, Int) -> Unit,
    private val recycle: (T) -> Unit,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
            runnable.run()
        }, "SdexHostMouse").apply { isDaemon = true }
    },
) {
    private data class Entry<T>(val event: T, val displayId: Int, val coalescable: Boolean)

    private val lock = Any()
    private val queue = ArrayDeque<Entry<T>>()
    private var draining = false
    private var closed = false

    fun enqueue(event: T, displayId: Int, actionMasked: Int) {
        val coalescable = isCoalescable(actionMasked)
        var evicted: T? = null
        var shouldSchedule = false
        synchronized(lock) {
            if (closed) {
                evicted = event
            } else {
                val tail = queue.peekLast()
                if (coalescable && tail != null && tail.coalescable && tail.displayId == displayId) {
                    evicted = queue.removeLast().event
                }
                queue.addLast(Entry(event, displayId, coalescable))
                if (!draining) {
                    draining = true
                    shouldSchedule = true
                }
            }
        }
        evicted?.let(recycle)
        if (shouldSchedule) {
            runCatching { executor.execute(::drain) }.onFailure { clearQueue() }
        }
    }

    fun close() {
        synchronized(lock) { closed = true }
        clearQueue()
        executor.shutdownNow()
    }

    private fun drain() {
        while (true) {
            val next = synchronized(lock) {
                if (closed || queue.isEmpty()) {
                    draining = false
                    null
                } else {
                    queue.removeFirst()
                }
            } ?: return
            try {
                send(next.event, next.displayId)
            } finally {
                recycle(next.event)
            }
        }
    }

    private fun clearQueue() {
        val dropped = mutableListOf<T>()
        synchronized(lock) {
            while (queue.isNotEmpty()) dropped += queue.removeFirst().event
            draining = false
        }
        dropped.forEach(recycle)
    }

    companion object {
        fun isCoalescable(actionMasked: Int): Boolean =
            actionMasked == MotionEvent.ACTION_HOVER_MOVE || actionMasked == MotionEvent.ACTION_MOVE
    }
}
