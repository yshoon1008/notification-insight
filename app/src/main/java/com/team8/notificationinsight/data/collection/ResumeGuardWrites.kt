package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.UserContext
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Shares command admission order, but never sends BLOCK through the Room queue. */
internal class ResumeGuardWrites(
    private val store: ResumeGuardStore,
    private val scope: CoroutineScope,
    private val lock: Any,
) {
    class Request(val ownerUid: String, val state: ResumeGuardState) {
        val operationId = UUID.randomUUID().toString()
        var confirmedRevision: Long? = null
        var blockConfirmed: Boolean? = null
        val callbacks = mutableListOf<(Boolean) -> Unit>()
    }

    private val latest = mutableMapOf<String, Request>()

    suspend fun read(ownerUid: String): ResumeGuardRead = store.read(ownerUid)

    fun checkpoint(ownerUid: String): Request? = latest[ownerUid]

    /** No write: acknowledge a freshly re-read persisted ALLOW only if no intervening protection exists. */
    fun adoptRestored(record: ResumeGuardRecord, expected: Request?): Boolean {
        if (!record.isValid() || record.state != ResumeGuardState.ALLOW || expected?.state == ResumeGuardState.BLOCK ||
            latest[record.ownerUid] !== expected) return false
        latest[record.ownerUid] = Request(record.ownerUid, ResumeGuardState.ALLOW).also { it.confirmedRevision = record.controlRevision }
        return true
    }

    /** Called under admissionLock. No storage is performed here. */
    fun reserveAllow(context: UserContext): Request = Request(context.ownerUid, ResumeGuardState.ALLOW).also {
        latest[context.ownerUid] = it
    }

    fun matches(ownerUid: String, revision: Long): Boolean = latest[ownerUid]?.let {
        it.state == ResumeGuardState.ALLOW && it.confirmedRevision == revision
    } == true

    suspend fun confirmAllow(request: Request, revision: Long, isCurrent: () -> Boolean): Boolean {
        val current = { synchronized(lock) { latest[request.ownerUid] === request && isCurrent() } }
        if (!current()) return false
        val result = store.writeIfCurrent(
            ResumeGuardRecord(1, request.ownerUid, ResumeGuardState.ALLOW, revision, request.operationId), current,
        )
        return synchronized(lock) {
            if (result == ResumeGuardWrite.Confirmed && current()) {
                request.confirmedRevision = revision
                true
            } else false
        }
    }

    /** Caller holds admissionLock. The IO dispatcher cannot enter the predicate until that lock is released. */
    fun block(ownerUid: String, onComplete: (Boolean) -> Unit = {}): Request {
        // Equivalent BLOCK requests can share a pending/confirmed write until a new ALLOW intent.
        // This also lets a late storage error strengthen an already accepted STOP.
        latest[ownerUid]?.takeIf { it.state == ResumeGuardState.BLOCK && it.blockConfirmed != false }?.let { previous ->
            if (previous.blockConfirmed == true) onComplete(true) else previous.callbacks += onComplete
            return previous
        }
        val request = Request(ownerUid, ResumeGuardState.BLOCK)
        request.callbacks += onComplete
        latest[ownerUid] = request
        fun finish(confirmed: Boolean) = synchronized(lock) {
            if (request.blockConfirmed == null) {
                request.blockConfirmed = confirmed
                val callbacks = request.callbacks.toList()
                request.callbacks.clear()
                callbacks.forEach { it(confirmed) }
            }
        }
        val job = scope.launch(Dispatchers.IO) {
            try {
                val result = store.writeIfCurrent(
                    ResumeGuardRecord(1, ownerUid, ResumeGuardState.BLOCK, null, request.operationId),
                ) { synchronized(lock) { latest[ownerUid] === request } }
                finish(result == ResumeGuardWrite.Confirmed)
            } catch (cancelled: CancellationException) {
                finish(false)
                throw cancelled
            } catch (_: Exception) {
                finish(false)
            }
        }
        job.invokeOnCompletion { if (it != null) finish(false) }
        return request
    }
}
