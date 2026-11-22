package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PostedCaptureTest {
    private val context = UserContext("synthetic-a", "context-a")
    private fun observation(key: String = "synthetic-key", pkg: String = "test.app", body: String? = "synthetic body") =
        PostedObservation(key, pkg, "synthetic label", "synthetic title", body, false, false, 1_000, 100, "msg")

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
        override suspend fun deleteRecords(ownerUid: String, recordId: String?): Long = error("Posted fixture must not delete records")
        override suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult = error("Posted fixture must not store removals")
        val calls = CopyOnWriteArrayList<PostedRecordWrite>()
        var before: suspend (PostedRecordWrite) -> Unit = {}
        var updateResult = PostedWriteResult.UPDATED
        override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult {
            calls += write
            before(write)
            return if (write.first) PostedWriteResult.INSERTED else updateResult
        }
    }

    private class Harness(val coordinator: CollectionCoordinator, val queue: SerialCommandQueue, val sink: Sink,
                          val auth: AtomicReference<UserContext?>)
    private suspend fun fixture(capacity: Int = 3, block: suspend (Harness) -> Unit) {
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
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }
    private fun permit(h: Harness, pkg: String = "test.app") = checkNotNull(h.coordinator.tryAcquirePermit(pkg))
    private suspend fun drain(h: Harness) {
        val done = CompletableDeferred<Unit>()
        while (!h.queue.trySubmit({ done.complete(Unit) }, {})) yield()
        done.await()
    }

    @Test fun firstPostAndUpdateKeepOriginalRecordAndAdmissionSequence() = runBlocking {
        fixture { h ->
            val p = permit(h)
            val first = h.coordinator.offerPosted(p, observation()) as CaptureReceipt.Accepted
            val next = h.coordinator.offerPosted(p, observation(body = null)) as CaptureReceipt.Accepted
            drain(h)
            assertEquals(2, h.sink.calls.size)
            assertTrue(h.sink.calls[0].first)
            assertFalse(h.sink.calls[1].first)
            assertEquals(h.sink.calls[0].ref, h.sink.calls[1].ref)
            assertEquals(context.ownerUid, h.sink.calls[1].ref.ownerUid)
            assertEquals(listOf(first.sequence, next.sequence), h.sink.calls.map { it.sequence })
            assertTrue(next.sequence > first.sequence)
            assertNull(h.sink.calls[1].observation.body)
        }
    }

    @Test fun acceptedReceiptDoesNotWaitForTheInsertToCommit() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.before = { if (it.first) { entered.complete(Unit); release.await() } }
            val p = permit(h)
            assertTrue(h.coordinator.offerPosted(p, observation()) is CaptureReceipt.Accepted)
            entered.await()
            assertTrue(h.coordinator.offerPosted(p, observation(body = "synthetic update")) is CaptureReceipt.Accepted)
            assertEquals(1, h.sink.calls.size)
            release.complete(Unit)
            drain(h)
            assertEquals(h.sink.calls[0].ref, h.sink.calls[1].ref)
        }
    }

    @Test fun identicalContentOnDifferentKeysOrPackagesDoesNotMerge() = runBlocking {
        fixture { h ->
            h.coordinator.offerPosted(permit(h), observation("key-a"))
            h.coordinator.offerPosted(permit(h), observation("key-b"))
            h.coordinator.offerPosted(permit(h, "test.other"), observation("key-a", "test.other"))
            drain(h)
            assertEquals(3, h.sink.calls.map { it.ref.recordId }.toSet().size)
            assertTrue(h.sink.calls.all { it.first })
        }
    }

    @Test fun failedFirstInsertCancelsDependentUpdateWithoutReplacementInsert() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.before = { entered.complete(Unit); release.await(); error("synthetic SQL failure") }
            val p = permit(h)
            h.coordinator.offerPosted(p, observation())
            entered.await()
            h.coordinator.offerPosted(p, observation(body = "synthetic update"))
            release.complete(Unit)
            drain(h)
            assertEquals(1, h.sink.calls.size)
            assertEquals(AppCode.WRITE_FAILED, h.coordinator.state.value.storageBlock!!.error.code)
        }
    }

    @Test fun saturationDoesNotCancelAlreadyAcceptedWritesOrLeaveANewMapping() = runBlocking {
        fixture(capacity = 1) { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.before = { if (it.first) { entered.complete(Unit); release.await() } }
            val p = permit(h)
            h.coordinator.offerPosted(p, observation())
            entered.await()
            assertTrue(h.coordinator.offerPosted(p, observation(body = "synthetic update")) is CaptureReceipt.Accepted)
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)), h.coordinator.offerPosted(p, observation("unaccepted-key")))
            val block = h.coordinator.state.value.storageBlock!!
            release.complete(Unit)
            drain(h)
            assertEquals(2, h.sink.calls.size)
            h.sink.before = {}
            h.coordinator.retryStorage(context, block.blockId).awaitResult()
            h.coordinator.offerPosted(permit(h), observation("unaccepted-key"))
            drain(h)
            assertTrue(h.sink.calls.last().first)
        }
    }

    @Test fun stopRejectsNewEventsButAnAdmittedPostCanFinish() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            val p = permit(h)
            h.coordinator.offerPosted(p, observation())
            val stop = h.coordinator.requestStop(context)
            assertTrue(h.coordinator.offerPosted(p, observation("late-key")) is CaptureReceipt.Ignored)
            release.complete(Unit)
            stop.awaitResult()
            assertEquals(1, h.sink.calls.size)
            assertEquals(context.ownerUid, h.sink.calls.single().ref.ownerUid)
        }
    }

    @Test fun acceptedWriteRetainsItsUidAcrossAccountSwitch() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            h.coordinator.offerPosted(permit(h), observation())
            val next = UserContext("synthetic-b", "context-b")
            h.auth.set(next)
            val prepare = h.coordinator.attachContext(next)
            release.complete(Unit)
            prepare.awaitResult()
            assertEquals(context.ownerUid, h.sink.calls.single().ref.ownerUid)
            assertEquals(next, h.coordinator.state.value.context)
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun oldAccountWriteFailureDoesNotBlockTheNewContext() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.sink.before = { entered.complete(Unit); release.await(); error("synthetic write failure") }
            h.coordinator.offerPosted(permit(h), observation())
            entered.await()
            val next = UserContext("synthetic-b", "context-b")
            h.auth.set(next)
            val prepare = h.coordinator.attachContext(next)
            release.complete(Unit)
            prepare.awaitResult()
            assertEquals(next, h.coordinator.state.value.context)
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun validEventWithAClosedWriterIsFailedRatherThanIgnored() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.queue.close()
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)), h.coordinator.offerPosted(p, observation()))
            assertEquals(AppCode.CAPTURE_QUEUE_UNAVAILABLE, h.coordinator.state.value.storageBlock!!.error.code)
            assertTrue(h.sink.calls.isEmpty())
        }
    }

    @Test fun invalidInputAndPackageMismatchDoNotConsumeStorageOrBlockCollection() = runBlocking {
        fixture { h ->
            val p = permit(h)
            assertEquals(CaptureReceipt.Failed(AppError(AppCode.INVALID_INPUT, false)), h.coordinator.offerPosted(p, observation(" ")))
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.STALE_PERMIT), h.coordinator.offerPosted(p, observation(pkg = "test.other")))
            assertTrue(h.sink.calls.isEmpty())
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun reselectionAndReconnectCreateNewRecordIdsWhileOtherAppMappingSurvives() = runBlocking {
        fixture { h ->
            h.coordinator.offerPosted(permit(h), observation())
            h.coordinator.offerPosted(permit(h, "test.other"), observation(pkg = "test.other"))
            drain(h)
            val a = h.sink.calls[0].ref
            val b = h.sink.calls[1].ref
            h.coordinator.setSelectedApps(context, setOf("test.other")).awaitResult()
            h.coordinator.setSelectedApps(context, setOf("test.app", "test.other")).awaitResult()
            h.coordinator.offerPosted(permit(h), observation())
            h.coordinator.offerPosted(permit(h, "test.other"), observation(pkg = "test.other"))
            drain(h)
            assertNotEquals(a, h.sink.calls[2].ref)
            assertEquals(b, h.sink.calls[3].ref)
            h.coordinator.listenerConnectionChanged(false)
            h.coordinator.listenerConnectionChanged(true)
            h.coordinator.offerPosted(permit(h), observation())
            drain(h)
            assertNotEquals(h.sink.calls[2].ref, h.sink.calls.last().ref)
        }
    }

    @Test fun missingUpdateTargetNeverTurnsIntoAnotherInsert() = runBlocking {
        fixture { h ->
            val p = permit(h)
            h.coordinator.offerPosted(p, observation())
            drain(h)
            h.sink.updateResult = PostedWriteResult.NOT_FOUND
            h.coordinator.offerPosted(p, observation(body = "changed"))
            h.coordinator.offerPosted(p, observation(body = "changed again"))
            drain(h)
            assertEquals(listOf(true, false, false), h.sink.calls.map { it.first })
            assertEquals(1, h.sink.calls.map { it.ref }.toSet().size)
            assertNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun workerShutdownPublishesFailureForAnAcceptedUnfinishedPost() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            h.sink.before = { entered.complete(Unit); awaitCancellation() }
            assertTrue(h.coordinator.offerPosted(permit(h), observation()) is CaptureReceipt.Accepted)
            entered.await()
            h.queue.close()
            assertEquals(AppCode.CAPTURE_QUEUE_UNAVAILABLE, h.coordinator.state.value.storageBlock!!.error.code)
        }
    }

    @Test fun concurrentPostsOfOneKeyHaveOneInsertAndKeepGlobalAdmissionOrder() = runBlocking {
        fixture(capacity = 32) { h ->
            val p = permit(h)
            val receipts = coroutineScope {
                (1..8).map { index -> async(Dispatchers.Default) {
                    h.coordinator.offerPosted(p, observation(body = "synthetic-$index")) as CaptureReceipt.Accepted
                } }.awaitAll()
            }
            drain(h)
            assertEquals(8, h.sink.calls.size)
            assertEquals(1, h.sink.calls.count { it.first })
            assertEquals(1, h.sink.calls.map { it.ref }.toSet().size)
            assertEquals(receipts.map { it.sequence }.sorted(), h.sink.calls.map { it.sequence })
        }
    }
}
