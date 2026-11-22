package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class NotificationDeletionTest {
    private val context = UserContext("synthetic-a", "context-a")
    private fun post(key: String = "synthetic-key") = PostedObservation(key, "test.app", null, "synthetic title", null, false, false, 1_000, 100)
    private fun remove(key: String = "synthetic-key") = RemovedObservation(key, "test.app", 1, 2_000, 600)
    private class Settings : CollectionPreparationStore, CollectionControlStore {
        var value = CollectionSettings(setOf("test.app"), false, 0)
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String) = value.copy(collectionRequested = false).also { value = it }
        override suspend fun readSettings(ownerUid: String) = value
        override suspend fun verifyStorage(ownerUid: String) = value
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            value = value.copy(collectionRequested = requested, controlRevision = value.controlRevision + 1)
            return ControlStoreResult.Saved(value)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult {
            value = value.copy(selectedPackages = packages, collectionRequested = value.collectionRequested && packages.isNotEmpty(), controlRevision = value.controlRevision + 1)
            return ControlStoreResult.Saved(value)
        }
    }
    private class Sink : PostedNotificationStore {
        val rows = ConcurrentHashMap<RecordRef, PostedRecordWrite>()
        val posts = CopyOnWriteArrayList<PostedRecordWrite>()
        val removals = CopyOnWriteArrayList<RemovedRecordWrite>()
        val deletions = CopyOnWriteArrayList<Pair<String, String?>>()
        var beforeDelete: suspend () -> Unit = {}
        override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult {
            posts += write
            if (!write.first && !rows.containsKey(write.ref)) return PostedWriteResult.NOT_FOUND
            rows[write.ref] = write
            return if (write.first) PostedWriteResult.INSERTED else PostedWriteResult.UPDATED
        }
        override suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult {
            removals += write
            return if (rows.containsKey(write.ref)) RemovedWriteResult.UPDATED else RemovedWriteResult.NOT_FOUND
        }
        override suspend fun deleteRecords(ownerUid: String, recordId: String?): Long {
            deletions += ownerUid to recordId
            beforeDelete()
            val keys = rows.keys.filter { it.ownerUid == ownerUid && (recordId == null || it.recordId == recordId) }
            keys.forEach { rows.remove(it) }
            return keys.size.toLong()
        }
    }
    private class Harness(val coordinator: CollectionCoordinator, val queue: SerialCommandQueue, val sink: Sink,
                          val auth: AtomicReference<UserContext?>)
    private suspend fun fixture(capacity: Int = 8, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val settings = Settings()
        val sink = Sink()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(settings, queue, settings, "synthetic.self", UnusedAccessPort, scope, sink,TestResumeGuardStore(),  auth::get)
        try {
            withTimeout(10_000) {
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, true).awaitResult()
                coordinator.requestStart(context).awaitResult()
                block(Harness(coordinator, queue, sink, auth))
            }
        } finally { queue.close(); scope.coroutineContext[Job]!!.cancelAndJoin() }
    }
    private fun permit(h: Harness) = checkNotNull(h.coordinator.tryAcquirePermit("test.app"))
    private suspend fun drain(h: Harness) {
        val done = CompletableDeferred<Unit>()
        while (!h.queue.trySubmit({ done.complete(Unit) }, {})) yield()
        done.await()
    }
    private suspend fun seed(h: Harness): RecordRef {
        h.coordinator.offerPosted(permit(h), post())
        drain(h)
        return h.sink.posts.last().ref
    }

    @Test fun deleteSuppressesUpdatesUntilRealRemovalAndRepostUsesANewId() = runBlocking {
        fixture { h ->
            val old = seed(h)
            val p = permit(h)
            val result = h.coordinator.deleteRecord(context, old.recordId).awaitResult() as CommandResult.Applied
            assertEquals(DeleteReceipt(1), result.value)
            assertTrue(h.sink.rows.isEmpty())
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED), h.coordinator.offerPosted(p, post().copy(title = "synthetic changed")))
            assertEquals(CaptureReceipt.SuppressionReleased, h.coordinator.offerRemoved(p, remove()))
            assertTrue(h.sink.removals.isEmpty())
            h.coordinator.offerPosted(p, post())
            drain(h)
            assertNotEquals(old, h.sink.posts.last().ref)
            assertEquals(1, h.sink.rows.size)
        }
    }

    @Test fun deleteAllIsABarrierAfterPriorInsertsAndBeforeNewKeys() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            val p = permit(h)
            h.coordinator.offerPosted(p, post("key-a"))
            h.coordinator.offerPosted(p, post("key-b"))
            val delete = h.coordinator.deleteAll(context)
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED), h.coordinator.offerPosted(p, post("key-a")))
            assertTrue(h.coordinator.offerPosted(p, post("key-c")) is CaptureReceipt.Accepted)
            release.complete(Unit)
            assertEquals(CommandResult.Applied(DeleteReceipt(2)), delete.awaitResult())
            drain(h)
            assertEquals("key-c", h.sink.rows.values.single().observation.systemKey)
            assertTrue(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun deletingHistoricalRecordDoesNotSuppressANewerSameKeyConnection() = runBlocking {
        fixture { h ->
            val a = seed(h)
            val p = permit(h)
            h.coordinator.offerRemoved(p, remove())
            h.coordinator.offerPosted(p, post())
            drain(h)
            val b = h.sink.posts.last().ref
            h.coordinator.deleteRecord(context, a.recordId).awaitResult()
            assertTrue(h.coordinator.offerPosted(p, post().copy(title = "synthetic update")) is CaptureReceipt.Accepted)
            drain(h)
            assertEquals(b, h.sink.posts.last().ref)
            assertFalse(h.sink.posts.last().first)
        }
    }

    @Test fun failedReservationDoesNotApplyDeletionOrSuppression() = runBlocking {
        fixture(capacity = 1) { h ->
            val target = seed(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            val before = h.coordinator.state.value
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (h.coordinator.deleteRecord(context, target.recordId).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(before, h.coordinator.state.value)
            assertTrue(h.sink.deletions.isEmpty())
            release.complete(Unit)
            drain(h)
            assertTrue(h.coordinator.offerPosted(permit(h), post()) is CaptureReceipt.Accepted)
            drain(h)
            assertEquals(target, h.sink.posts.last().ref)
        }
    }

    @Test fun failedAdmittedDeleteKeepsDataAndProtectionUntilActualRemoval() = runBlocking {
        fixture { h ->
            val target = seed(h)
            val p = permit(h)
            h.sink.beforeDelete = { error("synthetic deletion failure") }
            assertEquals(AppCode.WRITE_FAILED, (h.coordinator.deleteRecord(context, target.recordId).awaitResult() as CommandResult.Failed).error.code)
            assertTrue(h.sink.rows.containsKey(target))
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED), h.coordinator.offerPosted(p, post()))
            assertEquals(CaptureReceipt.SuppressionReleased, h.coordinator.offerRemoved(p, remove()))
            h.coordinator.offerPosted(p, post())
            drain(h)
            assertEquals(2, h.sink.rows.size)
            assertNotEquals(target, h.sink.posts.last().ref)
        }
    }

    @Test fun suppressionReleaseNeedsNoQueueSpaceOrDatabaseRow() = runBlocking {
        fixture(capacity = 1) { h ->
            val target = seed(h)
            val p = permit(h)
            h.coordinator.deleteRecord(context, target.recordId).awaitResult()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            assertEquals(CaptureReceipt.SuppressionReleased, h.coordinator.offerRemoved(p, remove()))
            assertTrue(h.sink.removals.isEmpty())
            assertTrue(h.sink.rows.isEmpty())
            release.complete(Unit)
        }
    }

    @Test fun missingSingleIsNotFoundButEmptyAllIsAppliedAndInputIsValidated() = runBlocking {
        fixture { h ->
            assertEquals(AppCode.INVALID_INPUT, (h.coordinator.deleteRecord(context, " ").awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(AppCode.NOT_FOUND, (h.coordinator.deleteRecord(context, "absent").awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(CommandResult.Applied(DeleteReceipt(0)), h.coordinator.deleteAll(context).awaitResult())
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.deleteAll(context.copy(contextId = "stale")).awaitResult() as CommandResult.Rejected).reason.code)
        }
    }

    @Test fun acceptedDeleteUsesOriginalUidAndOldCompletionDoesNotPublishToNewContext() = runBlocking {
        fixture { h ->
            val target = seed(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforeDelete = { entered.complete(Unit); release.await() }
            val delete = h.coordinator.deleteRecord(context, target.recordId)
            entered.await()
            val next = UserContext("synthetic-b", "context-b")
            h.auth.set(next)
            val prepare = h.coordinator.attachContext(next)
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, delete.awaitResult())
            prepare.awaitResult()
            assertEquals(context.ownerUid to target.recordId, h.sink.deletions.single())
            assertTrue(h.sink.rows.isEmpty())
            assertEquals(next, h.coordinator.state.value.context)
        }
    }

    @Test fun oldPermitCannotReleaseANewContextsSuppressionForTheSameKey() = runBlocking {
        fixture { h ->
            val old = seed(h)
            val oldPermit = permit(h)
            h.coordinator.deleteRecord(context, old.recordId).awaitResult()
            val next = context.copy(contextId = "next-context")
            h.auth.set(next)
            h.coordinator.attachContext(next).awaitResult()
            h.coordinator.environmentChanged(next, true, true).awaitResult()
            h.coordinator.requestStart(next).awaitResult()
            val current = seed(h)
            val currentPermit = permit(h)
            h.coordinator.deleteRecord(next, current.recordId).awaitResult()
            assertTrue(h.coordinator.offerRemoved(oldPermit, remove()) is CaptureReceipt.Ignored)
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED), h.coordinator.offerPosted(currentPermit, post()))
            assertEquals(CaptureReceipt.SuppressionReleased, h.coordinator.offerRemoved(currentPermit, remove()))
        }
    }

    @Test fun lateDeleteFailureCannotResuppressAKeyReleasedAndRepostedInTheMeantime() = runBlocking {
        fixture { h ->
            val target = seed(h)
            val p = permit(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforeDelete = { entered.complete(Unit); release.await(); error("synthetic deletion failure") }
            val delete = h.coordinator.deleteRecord(context, target.recordId)
            entered.await()
            assertEquals(CaptureReceipt.SuppressionReleased, h.coordinator.offerRemoved(p, remove()))
            assertTrue(h.coordinator.offerPosted(p, post()) is CaptureReceipt.Accepted)
            release.complete(Unit)
            assertTrue(delete.awaitResult() is CommandResult.Failed)
            drain(h)
            assertTrue(h.coordinator.offerPosted(p, post()) is CaptureReceipt.Accepted)
            drain(h)
            assertNotEquals(target, h.sink.posts.last().ref)
        }
    }

    @Test fun cancelledUiWaiterDoesNotCancelTheAcceptedDelete() = runBlocking {
        fixture { h ->
            val target = seed(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforeDelete = { entered.complete(Unit); release.await() }
            val delete = h.coordinator.deleteRecord(context, target.recordId)
            entered.await()
            val waiter = async { delete.awaitResult() }
            waiter.cancelAndJoin()
            release.complete(Unit)
            assertEquals(CommandResult.Applied(DeleteReceipt(1)), delete.awaitResult())
            assertTrue(h.sink.rows.isEmpty())
        }
    }

    @Test fun workerShutdownCompletesAnUnfinishedDeletionTicketWithFailure() = runBlocking {
        fixture { h ->
            val target = seed(h)
            val entered = CompletableDeferred<Unit>()
            h.sink.beforeDelete = { entered.complete(Unit); awaitCancellation() }
            val delete = h.coordinator.deleteRecord(context, target.recordId)
            entered.await()
            h.queue.close()
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (delete.awaitResult() as CommandResult.Failed).error.code)
        }
    }
}
