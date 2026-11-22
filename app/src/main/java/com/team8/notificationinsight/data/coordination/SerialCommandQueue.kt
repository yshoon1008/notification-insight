package com.team8.notificationinsight.data.coordination

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One app-scope queue is injected into local writers; it is never owned by an awaiting screen. */
internal class SerialCommandQueue(scope: CoroutineScope, capacity: Int = 32) : AutoCloseable {
    private class Entry(val execute: suspend () -> Unit, val unavailable: () -> Unit) {
        private val finished = AtomicBoolean(false)
        fun succeed() { finished.compareAndSet(false, true) }
        fun fail() { if (finished.compareAndSet(false, true)) unavailable() }
    }

    /** Writers share this short admission gate; callbacks must not do storage or await work. */
    val admissionLock = Any()
    private val entries = Channel<Entry>(
        capacity = capacity.also { require(it > 0) },
        onUndeliveredElement = { it.fail() },
    )
    private var closed = false
    private var running: Entry? = null
    private var lastSequence = 0L
    private val worker = scope.launch(Dispatchers.Default) {
        try {
            for (entry in entries) {
                val accepted = synchronized(admissionLock) {
                    if (closed) false else { running = entry; true }
                }
                if (!accepted) { entry.fail(); continue }
                try {
                    entry.execute()
                    entry.succeed()
                } catch (cancelled: CancellationException) {
                    entry.fail()
                    throw cancelled
                } catch (_: Exception) {
                    entry.fail()
                } catch (fatal: Throwable) {
                    entry.fail()
                    throw fatal
                } finally {
                    synchronized(admissionLock) { if (running === entry) running = null }
                }
            }
        } finally {
            shutDown()
        }
    }.also { job -> job.invokeOnCompletion { shutDown() } }

    fun trySubmit(execute: suspend () -> Unit, unavailable: () -> Unit): Boolean =
        trySubmitSequenced({ execute() }, unavailable) != null

    fun trySubmitSequenced(execute: suspend (Long) -> Unit, unavailable: () -> Unit): Long? = synchronized(admissionLock) {
        if (closed || !worker.isActive || lastSequence == Long.MAX_VALUE) return@synchronized null
        val sequence = lastSequence + 1
        if (!entries.trySend(Entry({ execute(sequence) }, unavailable)).isSuccess) return@synchronized null
        lastSequence = sequence
        sequence
    }

    /** Recheck under the same admission gate before publishing successful storage recovery. */
    val isAvailable: Boolean get() = synchronized(admissionLock) { !closed && worker.isActive }

    private fun shutDown() {
        val failed = synchronized(admissionLock) {
            closed = true
            entries.close()
            buildList {
                running?.let { add(it) }
                while (true) add(entries.tryReceive().getOrNull() ?: break)
            }
        }
        // Drain first, then notify so callbacks do not extend this admission critical section.
        failed.forEach { it.fail() }
    }

    override fun close() {
        shutDown()
        worker.cancel()
    }
}
