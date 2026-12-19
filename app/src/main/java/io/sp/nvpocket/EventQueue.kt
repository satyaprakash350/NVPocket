package io.sp.nvpocket

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Handles accessibility events on one background thread.
 *
 * Handles accessibility events on one background thread.
 * Handles accessibility events on one background thread.
 * Handles accessibility events on one background thread.
 */
class EventQueue(
    private val consumer: (AccessibilityEvent) -> Unit
) {

    private val worker = HandlerThread(
        WORKER_NAME,
        Process.THREAD_PRIORITY_DEFAULT
    ).apply {
        start()
    }

    private val handler = Handler(worker.looper)
    private val stateLock = Any()

    @Volatile
    private var stopped = false

    private var pending: AccessibilityEvent? = null
    private var drainPosted = false

    /**
     // Handles accessibility events on one background thread.
     // Handles accessibility events on one background thread.
     */
    fun offer(event: AccessibilityEvent) {
        val copy = AccessibilityEvent.obtain(event)
        var shouldPostDrain = false

        synchronized(stateLock) {
            if (stopped) {
                copy.recycle()
                return
            }

            pending?.recycle()
            pending = copy

            if (!drainPosted) {
                drainPosted = true
                shouldPostDrain = true
            }
        }

        if (shouldPostDrain) {
            val accepted = handler.post(::drain)
            if (!accepted) {
                var orphan: AccessibilityEvent? = null
                synchronized(stateLock) {
                    if (pending === copy) {
                        orphan = pending
                        pending = null
                    }
                    drainPosted = false
                }
                orphan?.recycle()
            }
        }
    }

    // Handles accessibility events on one background thread.
    private fun drain() {
        while (true) {
            val next = synchronized(stateLock) {
                if (stopped) {
                    pending?.recycle()
                    pending = null
                    drainPosted = false
                    null
                } else {
                    val current = pending
                    pending = null
                    if (current == null) {
                        drainPosted = false
                    }
                    current
                }
            } ?: return

            try {
                consumer(next)
            } catch (problem: Throwable) {
                // One bad event must not take the screen reader service down.
                Log.e(TAG, "Event consumer failed", problem)
            } finally {
                next.recycle()
            }
        }
    }

    // Handles accessibility events on one background thread.
    fun shutdown() {
        synchronized(stateLock) {
            if (stopped) return
            stopped = true
            pending?.recycle()
            pending = null
            drainPosted = false
        }

        handler.removeCallbacksAndMessages(null)
        worker.quitSafely()
    }

    private companion object {
        const val TAG = "TalkingEye"
        const val WORKER_NAME = "talkingeye-worker"
    }
}
