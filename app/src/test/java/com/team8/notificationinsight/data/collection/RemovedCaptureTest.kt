package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.NotificationCapturePort
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RemovedCaptureTest {
    private val context = UserContext("synthetic-a", "context-a")
    private fun post(key: String = "synthetic-key", mono: Long? = 100) =
        PostedObservation(key, "test.app", null, "synthetic title", null, false, false, 1_000, mono)
    private fun removal(key: String = "synthetic-key", reason: Int = 1, mono: Long? = 600, at: Long = 2_000) =
        RemovedObservation(key, "test.app", reason, at, mono)

    private class Settings : CollectionPreparationStore, CollectionControlStore {
        var value = CollectionSettings(setOf("test.app", "test.other"), false, 0)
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
        override suspend fun deleteRecords(ownerUid: String, recordId: String?): Long = error("Removal fixture must not delete records")
        val posts = CopyOnWriteArrayList<PostedRecordWrite>()
        val removals = CopyOnWriteArrayList<RemovedRecordWrite>()
        val order = CopyOnWriteArrayList<Long>()
        var beforePost: suspend () -> Unit = {}
        var beforeRemoval: suspend () -> Unit = {}
        var removalResult = RemovedWriteResult.UPDATED
        override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult {
            posts += write; order += write.sequence; beforePost()
            return if (write.first) PostedWriteResult.INSERTED else PostedWriteResult.UPDATED
        }
        override suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult {
            removals += write; order += write.sequence; beforeRemoval()
            return removalResult
        }
    }
    private class Harness(val coordinator: CollectionCoordinator, val port: NotificationCapturePort,
                          val queue: SerialCommandQueue, val sink: Sink, val auth: AtomicReference<UserContext?>)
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
                block(Harness(coordinator, coordinator, queue, sink, auth))
            }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }
    private fun permit(h: Harness) = checkNotNull(h.port.tryAcquirePermit("test.app"))
    private suspend fun drain(h: Harness) {
        val done = CompletableDeferred<Unit>()
        while (!h.queue.trySubmit({ done.complete(Unit) }, {})) yield()
        done.await()
    }

    @Test fun postRemoveAndRepostHaveFixedIdsAndOneAdmissionOrder() = runBlocking {
        fixture { h ->
            val p = permit(h)
            val posted = h.port.offerPosted(p, post()) as CaptureReceipt.Accepted
            val removed = h.port.offerRemoved(p, removal()) as CaptureReceipt.Accepted
            val reposted = h.port.offerPosted(p, post()) as CaptureReceipt.Accepted
            drain(h)
            assertEquals(listOf(posted.sequence, removed.sequence, reposted.sequence), h.sink.order.toList())
            assertEquals(h.sink.posts[0].ref, h.sink.removals.single().ref)
            assertNotEquals(h.sink.posts[0].ref, h.sink.posts[1].ref)
            assertTrue(h.sink.posts.all { it.first })
            assertEquals(500L, h.sink.removals.single().elapsedMillis)
        }
    }

    @Test fun removalCanBeAcceptedWhileItsFirstInsertIsStillPending() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforePost = { entered.complete(Unit); release.await() }
            val p = permit(h)
            h.port.offerPosted(p, post())
            entered.await()
            assertTrue(h.port.offerRemoved(p, removal()) is CaptureReceipt.Accepted)
            assertTrue(h.sink.removals.isEmpty())
            release.complete(Unit)
            drain(h)
            assertEquals(h.sink.posts.single().ref, h.sink.removals.single().ref)
        }
    }

    @Test fun absentAndDuplicateRemovalsAreIgnoredWithoutAnInsert() = runBlocking {
        fixture { h ->
            val p = permit(h)
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.NO_ACTIVE_RECORD), h.port.offerRemoved(p, removal()))
            h.port.offerPosted(p, post())
            h.port.offerRemoved(p, removal())
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.NO_ACTIVE_RECORD), h.port.offerRemoved(p, removal(reason = 3)))
            drain(h)
            assertEquals(1, h.sink.posts.size)
            assertEquals(1, h.sink.removals.size)
            assertEquals(1, h.sink.removals.single().observation.rawReason)
        }
    }

    @Test fun everyReasonUsesFirstMonotonicTimeAndIgnoresWallClockChanges() = runBlocking {
        fixture { h ->
            val p = permit(h)
            for (reason in listOf(1, 2, 3, 999)) {
                val key = "synthetic-$reason"
                h.port.offerPosted(p, post(key))
                h.port.offerPosted(p, post(key, 400).copy(title = "synthetic update"))
                h.port.offerRemoved(p, removal(key, reason, 600, at = 500))
                drain(h)
            }
            assertEquals(listOf(1, 2, 3, 999), h.sink.removals.map { it.observation.rawReason })
            assertTrue(h.sink.removals.all { it.elapsedMillis == 500L && it.observation.observedAt == 500L })
        }
    }

    @Test fun unknownInvalidAndReversedClocksStayNullWhileZeroIsValid() = runBlocking {
        fixture { h ->
            val p = permit(h)
            val cases = listOf(null to 600L, -1L to 600L, 100L to null, 100L to -1L, 600L to 100L, 100L to 100L)
            for ((index, pair) in cases.withIndex()) {
                val key = "clock-$index"
                h.port.offerPosted(p, post(key, pair.first))
                h.port.offerRemoved(p, removal(key, mono = pair.second))
                drain(h)
            }
            assertEquals(listOf(null, null, null, null, null, 0L), h.sink.removals.map { it.elapsedMillis })
        }
    }

    @Test fun stopRejectsNewRemovalButAllowsAnAlreadyAcceptedOneToFinish() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            drain(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            h.port.offerRemoved(p, removal())
            val stop = h.coordinator.requestStop(context)
            assertTrue(h.port.offerRemoved(p, removal()) is CaptureReceipt.Ignored)
            release.complete(Unit)
            stop.awaitResult()
            assertEquals(context.ownerUid, h.sink.removals.single().ref.ownerUid)
        }
    }

    @Test fun firstInsertFailureCancelsDependentRemovalWithoutCreatingAReactionRow() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforePost = { entered.complete(Unit); release.await(); error("synthetic insert failure") }
            val p = permit(h)
            h.port.offerPosted(p, post())
            entered.await()
            h.port.offerRemoved(p, removal())
            release.complete(Unit)
            drain(h)
            assertTrue(h.sink.removals.isEmpty())
            assertEquals(AppCode.WRITE_FAILED, h.coordinator.state.value.storageBlock!!.error.code)
        }
    }

    @Test fun fullQueueDoesNotConfirmRemovalOrCancelEarlierAcceptedPost() = runBlocking {
        fixture(capacity = 1) { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforePost = { entered.complete(Unit); release.await() }
            val p = permit(h)
            h.port.offerPosted(p, post())
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)), h.port.offerRemoved(p, removal()))
            release.complete(Unit)
            drain(h)
            assertEquals(1, h.sink.posts.size)
            assertTrue(h.sink.removals.isEmpty())
        }
    }

    @Test fun closedQueueReturnsFailureForAValidConnectedRemoval() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            drain(h)
            h.queue.close()
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)), h.port.offerRemoved(p, removal()))
            assertEquals(AppCode.CAPTURE_QUEUE_UNAVAILABLE, h.coordinator.state.value.storageBlock!!.error.code)
        }
    }

    @Test fun lateFailureIsKeptWithItsOriginalContextAndCannotBlockTheNextAccount() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            drain(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.beforeRemoval = { entered.complete(Unit); release.await(); error("synthetic removal failure") }
            h.port.offerRemoved(p, removal())
            entered.await()
            val next = UserContext("synthetic-b", "context-b")
            h.auth.set(next)
            val prepare = h.coordinator.attachContext(next)
            release.complete(Unit)
            prepare.awaitResult()
            assertEquals(context.ownerUid, h.sink.removals.single().ref.ownerUid)
            assertEquals(next, h.coordinator.state.value.context)
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun reconnectDoesNotAttachAnOldRemovalToAPreviousStoredKey() = runBlocking {
        fixture { h ->
            h.port.offerPosted(permit(h), post())
            drain(h)
            h.port.listenerConnectionChanged(false)
            h.port.listenerConnectionChanged(true)
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.NO_ACTIVE_RECORD), h.port.offerRemoved(permit(h), removal()))
            assertTrue(h.sink.removals.isEmpty())
        }
    }

    @Test fun missingOrAlreadyRemovedDatabaseRowsAreNormalResults() = runBlocking {
        fixture { h ->
            val p = permit(h)
            for (result in listOf(RemovedWriteResult.NOT_FOUND, RemovedWriteResult.ALREADY_REMOVED)) {
                h.port.offerPosted(p, post())
                h.sink.removalResult = result
                h.port.offerRemoved(p, removal())
                drain(h)
            }
            assertEquals(2, h.sink.removals.size)
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun concurrentDuplicateCallbacksAdmitOnlyOneRemoval() = runBlocking {
        fixture(capacity = 32) { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            drain(h)
            val receipts = coroutineScope { (1..8).map { async(Dispatchers.Default) { h.port.offerRemoved(p, removal()) } }.awaitAll() }
            drain(h)
            assertEquals(1, receipts.count { it is CaptureReceipt.Accepted })
            assertEquals(7, receipts.count { it is CaptureReceipt.Ignored })
            assertEquals(1, h.sink.removals.size)
        }
    }

    @Test fun invalidInputDoesNotCloseTheActiveMappingAndObservationsAreRedacted() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.INVALID_INPUT, false)), h.port.offerRemoved(p, removal(" ")))
            assertTrue(h.port.offerRemoved(p, removal().copy(packageName = "test.other")) is CaptureReceipt.Ignored)
            assertTrue(h.port.offerRemoved(p, removal()) is CaptureReceipt.Accepted)
            drain(h)
            assertEquals(1, h.sink.removals.size)
            assertFalse(removal("synthetic-sensitive-key").toString().contains("synthetic-sensitive-key"))
        }
    }

    @Test fun workerShutdownReportsAnAcceptedUnfinishedRemovalAsStorageFailure() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.port.offerPosted(p, post())
            drain(h)
            val entered = CompletableDeferred<Unit>()
            h.sink.beforeRemoval = { entered.complete(Unit); awaitCancellation() }
            assertTrue(h.port.offerRemoved(p, removal()) is CaptureReceipt.Accepted)
            entered.await()
            h.queue.close()
            assertEquals(AppCode.CAPTURE_QUEUE_UNAVAILABLE, h.coordinator.state.value.storageBlock!!.error.code)
        }
    }
}
