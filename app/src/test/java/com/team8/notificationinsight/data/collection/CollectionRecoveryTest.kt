package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionRecoveryTest {
    private val context = UserContext("synthetic-a", "context-a")
    private val writeError = AppError(AppCode.WRITE_FAILED, true)

    private class Store : CollectionPreparationStore, CollectionControlStore {
        @Volatile var settings = CollectionSettings(setOf("test.app"), false, 0)
        var beforeVerify: suspend () -> Unit = {}
        val probes = AtomicInteger()
        val writes = AtomicInteger()
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String) = settings.copy(collectionRequested = false).also { settings = it }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings {
            probes.incrementAndGet()
            beforeVerify()
            return settings
        }
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            writes.incrementAndGet()
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            if (settings.collectionRequested != requested) settings = settings.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Not a selection fixture")
    }

    private class Harness(val coordinator: CollectionCoordinator, val store: Store, val queue: SerialCommandQueue,
                          val auth: AtomicReference<UserContext?>)

    private suspend fun fixture(capacity: Int = 2, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val store = Store()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, "synthetic.self", UnusedAccessPort, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get)
        try {
            withTimeout(10_000) {
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, false).awaitResult()
                block(Harness(coordinator, store, queue, auth))
            }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    private fun report(h: Harness, error: AppError = writeError): StorageBlock =
        (h.coordinator.reportStorageFailure(context, error) as CommandResult.Applied).value

    @Test fun eachReportedFailureGetsANewBlockAndPreservesTheCurrentIntent() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val first = report(h)
            val next = report(h, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true))
            assertNotEquals(first.blockId, next.blockId)
            assertEquals(next, h.coordinator.state.value.storageBlock)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertNull(h.coordinator.state.value.activeSessionId)
            assertEquals(CollectionPrimaryState.STORAGE_BLOCKED, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun stoppedRuntimeKeepsItsBlockAsASupplementaryError() = runBlocking {
        fixture { h ->
            report(h)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(CollectionPrimaryState.STOPPED, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun currentBlockIsClearedOnlyAfterTheWriteProbeAndNeverInventsASession() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val blocked = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val retry = h.coordinator.retryStorage(context, blocked.blockId)
            entered.await()
            assertEquals(blocked, h.coordinator.state.value.storageBlock)
            assertEquals(AppCode.BUSY, (h.coordinator.retryStorage(context, blocked.blockId).awaitResult() as CommandResult.Rejected).reason.code)
            release.complete(Unit)
            assertTrue(retry.awaitResult() is CommandResult.Applied)
            assertNull(h.coordinator.state.value.storageBlock)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertNull(h.coordinator.state.value.activeSessionId)
            assertEquals(CollectionPrimaryState.WAITING_CONNECTION, h.coordinator.state.value.primaryState)
            assertEquals(1, h.store.writes.get()) // No captured event or ON replay.
        }
    }

    @Test fun stopDuringRecoveryCannotBeUndoneByProbeCompletion() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val blocked = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val retry = h.coordinator.retryStorage(context, blocked.blockId)
            entered.await()
            val stop = h.coordinator.requestStop(context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            release.complete(Unit)
            assertTrue(retry.awaitResult() is CommandResult.Applied)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertNull(h.coordinator.state.value.storageBlock)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.store.settings.collectionRequested)
        }
    }

    @Test fun aNewFailureSupersedesAnInFlightRecoveryAndKeepsItsOwnBlock() = runBlocking {
        fixture { h ->
            val old = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val retry = h.coordinator.retryStorage(context, old.blockId)
            entered.await()
            val next = report(h)
            assertEquals(CommandResult.Superseded, retry.awaitResult())
            release.complete(Unit)
            val barrier = CompletableDeferred<Unit>()
            assertTrue(h.queue.trySubmit({ barrier.complete(Unit) }, {}))
            barrier.await()
            assertEquals(next, h.coordinator.state.value.storageBlock)
            assertEquals(CommandResult.Superseded, h.coordinator.retryStorage(context, old.blockId).awaitResult())
        }
    }

    @Test fun probeFailureKeepsTheSameBlockIdAndAllowsAnExplicitRetry() = runBlocking {
        fixture { h ->
            val blocked = report(h)
            h.store.beforeVerify = { error("synthetic database detail") }
            assertEquals(AppCode.WRITE_FAILED, (h.coordinator.retryStorage(context, blocked.blockId).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(blocked.blockId, h.coordinator.state.value.storageBlock!!.blockId)
            h.store.beforeVerify = {}
            assertTrue(h.coordinator.retryStorage(context, blocked.blockId).awaitResult() is CommandResult.Applied)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun failedReservationLeavesTheBlockAndIntentUntouched() = runBlocking {
        fixture(capacity = 1) { h ->
            val blocked = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            assertTrue(h.queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            val before = h.coordinator.state.value
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (h.coordinator.retryStorage(context, blocked.blockId).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(before, h.coordinator.state.value)
            assertEquals(0, h.store.probes.get())
            release.complete(Unit)
        }
    }

    @Test fun shutdownCannotPublishRecoverySuccessEvenIfAProbeIgnoresCancellation() = runBlocking {
        fixture { h ->
            val blocked = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            h.store.beforeVerify = { withContext(NonCancellable) { entered.complete(Unit); release.await(); finished.complete(Unit) } }
            val retry = h.coordinator.retryStorage(context, blocked.blockId)
            entered.await()
            try {
                h.queue.close()
                assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (retry.awaitResult() as CommandResult.Failed).error.code)
            } finally {
                release.complete(Unit)
            }
            finished.await()
            assertEquals(blocked.blockId, h.coordinator.state.value.storageBlock!!.blockId)
        }
    }

    @Test fun staleContextAndNonretryableErrorDoNotProbeOrClearAnything() = runBlocking {
        fixture { h ->
            val blocked = report(h, AppError(AppCode.DATA_INVALID, false))
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.retryStorage(context.copy(contextId = "old"), blocked.blockId).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(CommandResult.Failed(blocked.error), h.coordinator.retryStorage(context, blocked.blockId).awaitResult())
            assertTrue(h.coordinator.reportStorageFailure(context.copy(contextId = "old"), writeError) is CommandResult.Rejected)
            assertEquals(blocked, h.coordinator.state.value.storageBlock)
            assertEquals(0, h.store.probes.get())
        }
    }

    @Test fun contextSwitchSupersedesTheRecoveryAndPreparesOff() = runBlocking {
        fixture { h ->
            val blocked = report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val retry = h.coordinator.retryStorage(context, blocked.blockId)
            entered.await()
            val next = context.copy(contextId = "new-context")
            h.auth.set(next)
            val preparation = h.coordinator.attachContext(next)
            assertEquals(CommandResult.Superseded, retry.awaitResult())
            release.complete(Unit)
            preparation.awaitResult()
            assertEquals(next, h.coordinator.state.value.context)
            assertNull(h.coordinator.state.value.storageBlock)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun recoveryDoesNotClearAnUnrelatedStopPersistenceError() = runBlocking {
        fixture { h ->
            val blocked = report(h)
            h.queue.close()
            val stop = h.coordinator.requestStop(context)
            stop.awaitResult()
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (h.coordinator.retryStorage(context, blocked.blockId).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(stop.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun explicitStartVerifiesItsExistingBlockBeforeSavingOn() = runBlocking {
        fixture { h ->
            report(h)
            assertTrue(h.coordinator.requestStart(context).awaitResult() is CommandResult.Applied)
            assertEquals(1, h.store.probes.get())
            assertEquals(1, h.store.writes.get())
            assertNull(h.coordinator.state.value.storageBlock)
            assertTrue(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun stopDuringStartRecoveryPreventsAnyOnWrite() = runBlocking {
        fixture { h ->
            report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val stop = h.coordinator.requestStop(context)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            stop.awaitResult()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(1, h.store.writes.get()) // Only OFF.
            assertNotNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun newFailureDuringStartProbeCannotBeClearedByItsOldSuccess() = runBlocking {
        fixture { h ->
            report(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeVerify = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val next = report(h, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true))
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Failed)
            assertEquals(next, h.coordinator.state.value.storageBlock)
            assertEquals(0, h.store.writes.get())
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun failedStartProbeDoesNotSaveOnOrEraseTheBlock() = runBlocking {
        fixture { h ->
            val blocked = report(h)
            h.store.beforeVerify = { error("synthetic write failure") }
            assertEquals(AppCode.START_PERSIST_FAILED, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(blocked, h.coordinator.state.value.storageBlock)
            assertEquals(0, h.store.writes.get())
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }
}
