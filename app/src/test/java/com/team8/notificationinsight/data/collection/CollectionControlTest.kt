package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionControlTest {
    private val context = UserContext("synthetic-a", "context-a")

    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.app"), false, 0)
        val writes = CopyOnWriteArrayList<Boolean>()
        var beforePrepare: suspend () -> Unit = {}
        var beforeRead: suspend () -> Unit = {}
        var beforeWrite: suspend (Boolean) -> Unit = {}
        var conflicts = 0
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String): CollectionSettings {
            beforePrepare()
            settings = settings.copy(collectionRequested = false)
            return settings
        }
        override suspend fun readSettings(ownerUid: String): CollectionSettings {
            beforeRead()
            return settings
        }
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            beforeWrite(requested)
            writes += requested
            if (conflicts > 0) {
                conflicts--
                settings = settings.copy(controlRevision = settings.controlRevision + 1)
                return ControlStoreResult.Conflict
            }
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            if (settings.collectionRequested != requested) {
                settings = settings.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
            }
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Control tests must not write selection")
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings = error("Control fixture must not probe storage")
    }

    private class Harness(val store: Store, val coordinator: CollectionCoordinator, val queue: SerialCommandQueue,
                          val auth: AtomicReference<UserContext?>)

    private suspend fun fixture(capacity: Int = 2, ready: Boolean = true, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val store = Store()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, "synthetic.self", UnusedAccessPort, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get)
        try {
            withTimeout(10_000) {
                if (ready) {
                    assertTrue(coordinator.attachContext(context).awaitResult() is CommandResult.Applied)
                    coordinator.environmentChanged(context, permissionGranted = true, listenerConnected = false).awaitResult()
                }
                block(Harness(store, coordinator, queue, auth))
            }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    private suspend fun occupy(h: Harness): CompletableDeferred<Unit> {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        assertTrue(h.queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
        entered.await()
        return release
    }

    @Test fun startOnlyBecomesDesiredAfterCommitAndDoesNotInventASession() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(AppCode.BUSY, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Applied)
            val state = h.coordinator.state.value
            assertTrue(state.effectiveDesired)
            assertTrue((state.settings as LoadState.Content).value.collectionRequested)
            assertNull(state.activeSessionId)
            assertEquals(CollectionPrimaryState.WAITING_CONNECTION, state.primaryState)
        }
    }

    @Test fun readyReattachmentAndInitializationRetryPreserveOn() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val state = h.coordinator.state.value
            assertEquals(CommandResult.Applied(state), h.coordinator.attachContext(context).awaitResult())
            assertEquals(CommandResult.Applied(state), h.coordinator.retryInitialization(context).awaitResult())
            assertEquals(listOf(true), h.store.writes.toList())
        }
    }

    @Test fun stopSupersedesAnOnWriteAlreadyInFlightAndQueuesOffAfterIt() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { requested -> if (requested) { entered.complete(Unit); release.await() } }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val stop = h.coordinator.requestStop(context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertNull(h.coordinator.state.value.activeSessionId)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertEquals(listOf(true, false), h.store.writes.toList())
            assertFalse(h.store.settings.collectionRequested)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun supersededQueuedStartNeverTouchesStorage() = runBlocking {
        fixture { h ->
            val release = occupy(h)
            val start = h.coordinator.requestStart(context)
            val stop = h.coordinator.requestStop(context)
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertEquals(listOf(false), h.store.writes.toList())
        }
    }

    @Test fun fullQueueStillStopsImmediatelyAndPublishesTheSameFailureId() = runBlocking {
        fixture(capacity = 1) { h ->
            h.coordinator.requestStart(context).awaitResult()
            val release = occupy(h)
            assertTrue(h.queue.trySubmit({}, {}))
            val stop = h.coordinator.requestStop(context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            val failure = stop.awaitResult() as CommandResult.Failed
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, failure.error.code)
            assertEquals(ControlWriteFailure(stop.requestId, ControlWriteKind.STOP, failure.error), h.coordinator.state.value.controlWriteError)
            assertEquals(CollectionPrimaryState.STOPPED, h.coordinator.state.value.primaryState)
            assertTrue(h.store.settings.collectionRequested)
            release.complete(Unit)
        }
    }

    @Test fun startReservationFailureLeavesThePreviousStopAndFailureUntouched() = runBlocking {
        fixture(capacity = 1) { h ->
            h.queue.close()
            val stop = h.coordinator.requestStop(context)
            stop.awaitResult()
            val stopped = h.coordinator.state.value
            val start = h.coordinator.requestStart(context).awaitResult() as CommandResult.Failed
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, start.error.code)
            assertEquals(stopped, h.coordinator.state.value)
            assertEquals(stop.requestId, stopped.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun failedStopCanBeRetriedOnlyByItsCurrentIdAndRemainsOff() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            h.store.beforeWrite = { throw IllegalStateException("synthetic failure") }
            val stop = h.coordinator.requestStop(context)
            assertEquals(AppCode.STOP_PERSIST_FAILED, (stop.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(CommandResult.Superseded, h.coordinator.retryStopPersistence(context, "obsolete").awaitResult())
            h.store.beforeWrite = {}
            assertTrue(h.coordinator.retryStopPersistence(context, stop.requestId).awaitResult() is CommandResult.Applied)
            assertFalse(h.store.settings.collectionRequested)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertNull(h.coordinator.state.value.controlWriteError)
            assertEquals(CommandResult.Superseded, h.coordinator.retryStopPersistence(context, stop.requestId).awaitResult())
        }
    }

    @Test fun oldStopFailureCannotTurnOffALaterStart() = runBlocking {
        fixture { h ->
            h.store.beforeWrite = { throw IllegalStateException("synthetic failure") }
            val stop = h.coordinator.requestStop(context)
            stop.awaitResult()
            h.store.beforeWrite = {}
            h.coordinator.requestStart(context).awaitResult()
            val on = h.coordinator.state.value
            assertEquals(CommandResult.Superseded, h.coordinator.retryStopPersistence(context, stop.requestId).awaitResult())
            assertEquals(on, h.coordinator.state.value)
            assertTrue(on.effectiveDesired)
            assertEquals(listOf(true), h.store.writes.toList())
        }
    }

    @Test fun queuedStopRetryIsSupersededByANewStartWithoutAnOffWrite() = runBlocking {
        fixture { h ->
            h.store.beforeWrite = { throw IllegalStateException("synthetic failure") }
            val stop = h.coordinator.requestStop(context)
            stop.awaitResult()
            h.store.beforeWrite = {}
            val release = occupy(h)
            val retry = h.coordinator.retryStopPersistence(context, stop.requestId)
            val start = h.coordinator.requestStart(context)
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, retry.awaitResult())
            assertTrue(start.awaitResult() is CommandResult.Applied)
            assertEquals(listOf(true), h.store.writes.toList())
        }
    }

    @Test fun startFailureNeverEnablesRuntimeAndUsesItsOwnFailureId() = runBlocking {
        fixture { h ->
            h.store.beforeRead = { throw IllegalStateException("synthetic read failure") }
            val start = h.coordinator.requestStart(context)
            assertEquals(AppCode.START_PERSIST_FAILED, (start.awaitResult() as CommandResult.Failed).error.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(start.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun initializationPermissionAndAppsAreValidatedWithoutWritingOn() = runBlocking {
        fixture(ready = false) { h ->
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            h.coordinator.attachContext(context).awaitResult()
            assertEquals(AppCode.PERMISSION_REQUIRED, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            h.coordinator.environmentChanged(context, true, true).awaitResult()
            h.store.settings = h.store.settings.copy(selectedPackages = emptySet())
            assertEquals(AppCode.NO_SELECTED_APPS, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertTrue(h.store.writes.isEmpty())
        }
    }

    @Test fun permissionLossSupersedesInFlightStartAndGrantDoesNotRestart() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { on -> if (on) { entered.complete(Unit); release.await() } }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val revoke = h.coordinator.environmentChanged(context, false, true)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            assertTrue(revoke.awaitResult() is CommandResult.Applied)
            h.coordinator.environmentChanged(context, true, true).awaitResult()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.store.settings.collectionRequested)
        }
    }

    @Test fun authenticationChangeDuringCommitCannotPublishOldOn() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            h.auth.set(context.copy(contextId = "new-context"))
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            assertNull(h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun conflictsAreRereadAndRetriedOnlyWithinAFiniteBudget() = runBlocking {
        fixture { h ->
            h.store.conflicts = 1
            assertTrue(h.coordinator.requestStart(context).awaitResult() is CommandResult.Applied)
            assertEquals(2, h.store.writes.size)
            h.coordinator.requestStop(context).awaitResult()
            h.store.conflicts = 10
            val start = h.coordinator.requestStart(context)
            assertEquals(AppCode.START_PERSIST_FAILED, (start.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(5, h.store.writes.size)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun obsoleteConflictDoesNotRetryOnAfterStop() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.conflicts = 1
            h.store.beforeWrite = { on -> if (on) { entered.complete(Unit); release.await() } }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val stop = h.coordinator.requestStop(context)
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertEquals(listOf(true, false), h.store.writes.toList())
        }
    }

    @Test fun workerShutdownTerminatesPendingStartAndKeepsOff() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            h.store.beforeWrite = { entered.complete(Unit); awaitCancellation() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            h.queue.close()
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (start.awaitResult() as CommandResult.Failed).error.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun stopWhilePreparingIsImmediateAndItsQueueFailureSurvivesPreparation() = runBlocking {
        fixture(capacity = 1, ready = false) { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforePrepare = { entered.complete(Unit); release.await() }
            val preparation = h.coordinator.attachContext(context)
            entered.await()
            assertEquals(AppCode.NOT_INITIALIZED, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            assertTrue(h.queue.trySubmit({}, {}))
            val stop = h.coordinator.requestStop(context)
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (stop.awaitResult() as CommandResult.Failed).error.code)
            release.complete(Unit)
            assertTrue(preparation.awaitResult() is CommandResult.Applied)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(stop.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun corruptControlDataIsNotPublishedAsAnOnSuccess() = runBlocking {
        fixture { h ->
            h.store.settings = h.store.settings.copy(controlRevision = -1)
            val failed = h.coordinator.requestStart(context).awaitResult() as CommandResult.Failed
            assertEquals(AppError(AppCode.DATA_INVALID, false), failed.error)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertTrue(h.store.writes.isEmpty())
        }
    }

    @Test fun duplicateStopAndLateStartFailureDoNotReplaceTheNewestStopError() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { on -> if (on) { entered.complete(Unit); release.await() }; error("synthetic failure") }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val oldStop = h.coordinator.requestStop(context)
            val newStop = h.coordinator.requestStop(context)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            assertEquals(CommandResult.Superseded, oldStop.awaitResult())
            release.complete(Unit)
            assertEquals(AppCode.STOP_PERSIST_FAILED, (newStop.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(newStop.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun detachingAnInFlightStartNeverRestoresTheOldContext() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeWrite = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            h.auth.set(null)
            assertTrue(h.coordinator.detachContext(context).awaitResult() is CommandResult.Applied)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            assertNull(h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }
}
