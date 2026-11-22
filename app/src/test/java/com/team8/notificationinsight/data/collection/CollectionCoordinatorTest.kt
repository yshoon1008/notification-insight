package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionCoordinatorTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private fun off(revision: Long = 0) = CollectionSettings(setOf("test.app"), false, revision)

    private class Harness(val coordinator: CollectionCoordinator, val queue: SerialCommandQueue, val auth: AtomicReference<UserContext?>)

    private suspend fun fixture(store: CollectionPreparationStore, capacity: Int = 2, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val auth = AtomicReference<UserContext?>(a)
        try {
            val unusedControl = object : CollectionControlStore {
                override suspend fun readSettings(ownerUid: String): CollectionSettings = error("Preparation must not read control")
                override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult = error("Preparation must not write control")
                override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Preparation must not write selection")
                override suspend fun verifyStorage(ownerUid: String): CollectionSettings = error("Preparation must not probe storage")
            }
            withTimeout(10_000) { block(Harness(CollectionCoordinator(store, queue, unusedControl, "synthetic.self", UnusedAccessPort, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get), queue, auth)) }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    @Test fun newRuntimeAndSuccessfulPreparationAlwaysStayOff() = runBlocking {
        fixture(offPreparationStore { off(7) }) { h ->
            assertNull(h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            val result = h.coordinator.attachContext(a).awaitResult() as CommandResult.Applied
            assertEquals(a, result.value.context)
            assertEquals(InitializationState.READY, result.value.initialization)
            assertEquals(off(7), (result.value.settings as LoadState.Content).value)
            assertFalse(result.value.effectiveDesired)
            assertNull(result.value.activeSessionId)
        }
    }

    @Test fun pendingDuplicatesAreBusyAndReadyDuplicatesNeverWriteAgain() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        fixture(offPreparationStore { calls.incrementAndGet(); entered.complete(Unit); release.await(); off() }) { h ->
            val first = h.coordinator.attachContext(a)
            entered.await()
            assertEquals(InitializationState.PENDING, h.coordinator.state.value.initialization)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(AppCode.BUSY, (h.coordinator.attachContext(a).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(AppCode.BUSY, (h.coordinator.retryInitialization(a).awaitResult() as CommandResult.Rejected).reason.code)
            release.complete(Unit)
            assertTrue(first.awaitResult() is CommandResult.Applied)
            val ready = h.coordinator.state.value
            assertEquals(CommandResult.Applied(ready), h.coordinator.attachContext(a).awaitResult())
            assertEquals(CommandResult.Applied(ready), h.coordinator.retryInitialization(a).awaitResult())
            assertEquals(1, calls.get())
        }
    }

    @Test fun onlyAnExplicitRetryReattemptsFailedPreparation() = runBlocking {
        val calls = AtomicInteger()
        fixture(offPreparationStore {
            if (calls.incrementAndGet() == 1) throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
            off()
        }) { h ->
            val failed = h.coordinator.attachContext(a)
            assertTrue(failed.awaitResult() is CommandResult.Failed)
            val state = h.coordinator.state.value
            assertEquals(InitializationState.FAILED, state.initialization)
            assertEquals(failed.requestId, state.controlWriteError!!.failedRequestId)
            assertEquals(ControlWriteKind.INITIALIZE, state.controlWriteError.kind)
            assertTrue(h.coordinator.attachContext(a).awaitResult() is CommandResult.Failed)
            assertEquals(1, calls.get())
            assertTrue(h.coordinator.retryInitialization(a).awaitResult() is CommandResult.Applied)
            assertEquals(2, calls.get())
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun accountSwitchSupersedesTheOldTicketAndKeepsWritesInUidOrder() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<String>()
        fixture(offPreparationStore { uid ->
            calls += uid
            if (uid == a.ownerUid) { entered.complete(Unit); release.await() }
            off()
        }) { h ->
            val old = h.coordinator.attachContext(a)
            entered.await()
            h.auth.set(b)
            val next = h.coordinator.attachContext(b)
            assertEquals(CommandResult.Superseded, old.awaitResult())
            assertEquals(b, h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            release.complete(Unit)
            assertTrue(next.awaitResult() is CommandResult.Applied)
            assertEquals(listOf(a.ownerUid, b.ownerUid), calls.toList())
            assertEquals(b, h.coordinator.state.value.context)
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.detachContext(a).awaitResult() as CommandResult.Rejected).reason.code)
        }
    }

    @Test fun sameUidWithANewIssuedContextMustInitializeAgain() = runBlocking {
        val calls = AtomicInteger()
        fixture(offPreparationStore { off(calls.incrementAndGet().toLong()) }) { h ->
            h.coordinator.attachContext(a).awaitResult()
            val relogged = a.copy(contextId = "context-new-login")
            h.auth.set(relogged)
            assertTrue(h.coordinator.attachContext(relogged).awaitResult() is CommandResult.Applied)
            assertEquals(2, calls.get())
            assertEquals(relogged, h.coordinator.state.value.context)
        }
    }

    @Test fun detachImmediatelyClearsTheContextAndLateCompletionCannotRestoreIt() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture(offPreparationStore { entered.complete(Unit); release.await(); off() }) { h ->
            val old = h.coordinator.attachContext(a)
            entered.await()
            h.auth.set(null)
            assertTrue(h.coordinator.detachContext(a).awaitResult() is CommandResult.Applied)
            assertNull(h.coordinator.state.value.context)
            assertEquals(CommandResult.Superseded, old.awaitResult())
            release.complete(Unit)
            val drained = CompletableDeferred<Unit>()
            assertTrue(h.queue.trySubmit({ drained.complete(Unit) }, { drained.completeExceptionally(IllegalStateException("Queue closed")) }))
            drained.await()
            assertNull(h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun authMustStillMatchWhenTheCommittedOffResultReturns() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture(offPreparationStore { entered.complete(Unit); release.await(); off() }) { h ->
            val old = h.coordinator.attachContext(a)
            entered.await()
            h.auth.set(b)
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, old.awaitResult())
            assertNull(h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun cancellingAScreenWaitDoesNotCancelPreparation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture(offPreparationStore { entered.complete(Unit); release.await(); off() }) { h ->
            val ticket = h.coordinator.attachContext(a)
            entered.await()
            val waiter = launch { ticket.awaitResult() }
            waiter.cancelAndJoin()
            release.complete(Unit)
            assertTrue(ticket.awaitResult() is CommandResult.Applied)
        }
    }

    @Test fun fullQueueReturnsACompletedFailureWithoutStartingStorage() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        fixture(offPreparationStore { calls.incrementAndGet(); off() }, capacity = 1) { h ->
            assertTrue(h.queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            val result = h.coordinator.attachContext(a).awaitResult() as CommandResult.Failed
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, result.error.code)
            assertEquals(0, calls.get())
            assertEquals(InitializationState.FAILED, h.coordinator.state.value.initialization)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            release.complete(Unit)
        }
    }

    @Test fun closingAQueueCompletesAnInFlightTicketAndBlocksFurtherPreparation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        fixture(offPreparationStore { entered.complete(Unit); awaitCancellation() }) { h ->
            val ticket = h.coordinator.attachContext(a)
            entered.await()
            h.queue.close()
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (ticket.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(InitializationState.FAILED, h.coordinator.state.value.initialization)
            assertTrue(h.coordinator.retryInitialization(a).awaitResult() is CommandResult.Failed)
        }
    }

    @Test fun closingAQueueAlsoCompletesAQueuedNewContextsTicket() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        fixture(offPreparationStore { entered.complete(Unit); awaitCancellation() }) { h ->
            val old = h.coordinator.attachContext(a)
            entered.await()
            h.auth.set(b)
            val queued = h.coordinator.attachContext(b)
            h.queue.close()
            assertEquals(CommandResult.Superseded, old.awaitResult())
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (queued.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(b, h.coordinator.state.value.context)
            assertEquals(InitializationState.FAILED, h.coordinator.state.value.initialization)
        }
    }

    @Test fun aStoreReturningOnCannotMakePreparationReady() = runBlocking {
        fixture(offPreparationStore { off().copy(collectionRequested = true) }) { h ->
            assertEquals(AppCode.DATA_INVALID, (h.coordinator.attachContext(a).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(InitializationState.FAILED, h.coordinator.state.value.initialization)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun staleOrBlankRootRequestsNeverTouchStorage() = runBlocking {
        val calls = AtomicInteger()
        fixture(offPreparationStore { calls.incrementAndGet(); off() }) { h ->
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.attachContext(b).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(AppCode.INVALID_INPUT, (h.coordinator.attachContext(a.copy(ownerUid = "")).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(0, calls.get())
            assertNull(h.coordinator.state.value.context)
        }
    }
}
