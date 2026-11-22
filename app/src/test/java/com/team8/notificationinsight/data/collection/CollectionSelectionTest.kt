package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionSelectionTest {
    private val context = UserContext("synthetic-a", "context-a")
    private val ownPackage = "synthetic.self"

    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.a", "test.b"), false, 0)
        val operations = CopyOnWriteArrayList<String>()
        var beforeSelection: suspend () -> Unit = {}
        var beforeControl: suspend (Boolean) -> Unit = {}
        var conflicts = 0
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String): CollectionSettings {
            settings = settings.copy(collectionRequested = false)
            return settings
        }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings = error("Selection fixture must not probe storage")
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            beforeControl(requested)
            operations += "control:$requested"
            if (expectedRevision != settings.controlRevision) return ControlStoreResult.Conflict
            if (settings.collectionRequested != requested) settings = settings.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult {
            beforeSelection()
            operations += "selection"
            if (conflicts > 0) {
                conflicts--
                settings = settings.copy(controlRevision = settings.controlRevision + 1)
                return ControlStoreResult.Conflict
            }
            if (expectedRevision != settings.controlRevision) return ControlStoreResult.Conflict
            val requested = settings.collectionRequested && packages.isNotEmpty()
            if (settings.selectedPackages != packages || settings.collectionRequested != requested) {
                settings = CollectionSettings(packages.toSet(), requested, expectedRevision + 1)
            }
            return ControlStoreResult.Saved(settings)
        }
    }

    private class Harness(val store: Store, val coordinator: CollectionCoordinator, val queue: SerialCommandQueue,
                          val auth: AtomicReference<UserContext?>)

    private suspend fun fixture(capacity: Int = 2, ready: Boolean = true, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val store = Store()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, ownPackage, UnusedAccessPort, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get)
        try {
            withTimeout(10_000) {
                if (ready) {
                    coordinator.attachContext(context).awaitResult()
                    coordinator.environmentChanged(context, true, false).awaitResult()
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

    private fun selected(h: Harness) = (h.coordinator.state.value.settings as LoadState.Content).value.selectedPackages

    @Test fun selectionIsPublishedOnlyAfterCommitAndDoesNotStartCollection() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, setOf("test.c"))
            entered.await()
            assertEquals(setOf("test.a", "test.b"), selected(h))
            assertEquals(AppCode.BUSY, (h.coordinator.setSelectedApps(context, setOf("test.d")).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(AppCode.BUSY, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertEquals(setOf("test.c"), selected(h))
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun partialDeselectionPreservesCurrentOnAndDoesNotWriteAControlCommand() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            h.store.operations.clear()
            assertTrue(h.coordinator.setSelectedApps(context, setOf("test.b")).awaitResult() is CommandResult.Applied)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertTrue(h.store.settings.collectionRequested)
            assertEquals(setOf("test.b"), selected(h))
            assertEquals(listOf("selection"), h.store.operations.toList())
        }
    }

    @Test fun lastDeselectionIsOffBeforeCommitAndReselectionDoesNotRestart() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertNull(h.coordinator.state.value.activeSessionId)
            entered.await()
            assertTrue(h.store.settings.collectionRequested)
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertTrue(selected(h).isEmpty())
            assertFalse(h.store.settings.collectionRequested)
            assertEquals(CollectionPrimaryState.APPS_REQUIRED, h.coordinator.state.value.primaryState)
            h.store.beforeSelection = {}
            h.coordinator.setSelectedApps(context, setOf("test.a")).awaitResult()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.store.settings.collectionRequested)
        }
    }

    @Test fun lastDeselectionInvalidatesAnInFlightStartWithoutLosingSelectionWrite() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeControl = { on -> if (on) { entered.complete(Unit); release.await() } }
            val start = h.coordinator.requestStart(context)
            entered.await()
            val save = h.coordinator.setSelectedApps(context, emptySet())
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertEquals(listOf("control:true", "selection"), h.store.operations.toList())
            assertFalse(h.store.settings.collectionRequested)
            assertTrue(selected(h).isEmpty())
        }
    }

    @Test fun fullQueueDoesNotAdmitSelectionOrChangeCurrentOn() = runBlocking {
        fixture(capacity = 1) { h ->
            h.coordinator.requestStart(context).awaitResult()
            val release = occupy(h)
            assertTrue(h.queue.trySubmit({}, {}))
            val before = h.coordinator.state.value
            val result = h.coordinator.setSelectedApps(context, emptySet()).awaitResult() as CommandResult.Failed
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, result.error.code)
            assertEquals(before, h.coordinator.state.value)
            assertTrue(before.effectiveDesired)
            release.complete(Unit)
        }
    }

    @Test fun failedPartialSelectionPreservesSettingsAndIntentButBlocksCapture() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val before = h.coordinator.state.value
            h.store.beforeSelection = { error("synthetic failure") }
            assertEquals(AppCode.WRITE_FAILED, (h.coordinator.setSelectedApps(context, setOf("test.c")).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(before.settings, h.coordinator.state.value.settings)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertNotNull(h.coordinator.state.value.storageBlock)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
        }
    }

    @Test fun failedLastDeselectionKeepsSavedAppsButRemainsOffAndAllowsOnlyOffRetry() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            h.store.beforeSelection = { error("synthetic failure") }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            val failure = save.awaitResult() as CommandResult.Failed
            assertEquals(AppCode.WRITE_FAILED, failure.error.code)
            assertEquals(setOf("test.a", "test.b"), selected(h))
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertTrue(h.store.settings.collectionRequested)
            assertEquals(ControlWriteFailure(save.requestId, ControlWriteKind.STOP, failure.error), h.coordinator.state.value.controlWriteError)
            assertTrue(h.coordinator.retryStopPersistence(context, save.requestId).awaitResult() is CommandResult.Applied)
            assertFalse(h.store.settings.collectionRequested)
            assertEquals(setOf("test.a", "test.b"), selected(h))
        }
    }

    @Test fun aNewStopDoesNotDiscardAnAdmittedSelection() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            entered.await()
            val stop = h.coordinator.requestStop(context)
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertTrue(selected(h).isEmpty())
            assertFalse(h.store.settings.collectionRequested)
        }
    }

    @Test fun selectionFailureAfterANewerStopDoesNotReplaceThatStopsError() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await(); error("synthetic selection failure") }
            h.store.beforeControl = { error("synthetic stop failure") }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            entered.await()
            val stop = h.coordinator.requestStop(context)
            release.complete(Unit)
            assertEquals(AppCode.WRITE_FAILED, (save.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(AppCode.STOP_PERSIST_FAILED, (stop.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(stop.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun oldOffMetadataFromPartialSelectionDoesNotCancelAQueuedStart() = runBlocking {
        fixture { h ->
            val release = occupy(h)
            val start = h.coordinator.requestStart(context)
            val save = h.coordinator.setSelectedApps(context, setOf("test.c"))
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Applied)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertTrue(h.store.settings.collectionRequested)
        }
    }

    @Test fun queuedSelectionUsesAFrozenCopyOfTheCallersSet() = runBlocking {
        fixture { h ->
            val release = occupy(h)
            val input = mutableSetOf("test.unlisted")
            val save = h.coordinator.setSelectedApps(context, input)
            input.clear()
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertEquals(setOf("test.unlisted"), selected(h))
        }
    }

    @Test fun invalidSelfAndStaleInputsDoNotReserveOrChangeState() = runBlocking {
        fixture { h ->
            val before = h.coordinator.state.value
            for (packages in listOf(setOf(" "), setOf(ownPackage))) {
                assertEquals(AppCode.INVALID_INPUT, (h.coordinator.setSelectedApps(context, packages).awaitResult() as CommandResult.Rejected).reason.code)
            }
            assertEquals(AppCode.STALE_CONTEXT, (h.coordinator.setSelectedApps(context.copy(contextId = "stale"), emptySet()).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(before, h.coordinator.state.value)
            assertTrue(h.store.operations.isEmpty())
        }
    }

    @Test fun unchangedSelectionDoesNotIncrementRevision() = runBlocking {
        fixture { h ->
            assertTrue(h.coordinator.setSelectedApps(context, setOf("test.a", "test.b")).awaitResult() is CommandResult.Applied)
            assertEquals(0L, h.store.settings.controlRevision)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun selectionConflictRetriesAreFiniteAndKeepLastDeselectionOff() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            h.store.conflicts = 1
            assertTrue(h.coordinator.setSelectedApps(context, setOf("test.c")).awaitResult() is CommandResult.Applied)
            h.store.conflicts = 10
            val result = h.coordinator.setSelectedApps(context, emptySet()).awaitResult() as CommandResult.Failed
            assertEquals(AppCode.WRITE_FAILED, result.error.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(setOf("test.c"), selected(h))
            assertEquals(4, h.store.operations.count { it == "selection" })
        }
    }

    @Test fun staleSelectionCompletionCannotPublishIntoANewContext() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, setOf("test.c"))
            entered.await()
            val next = context.copy(contextId = "new-context")
            h.auth.set(next)
            val prepare = h.coordinator.attachContext(next)
            assertEquals(CommandResult.Superseded, save.awaitResult())
            release.complete(Unit)
            assertTrue(prepare.awaitResult() is CommandResult.Applied)
            assertEquals(next, h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun workerShutdownTerminatesAnAdmittedLastDeselectionAndKeepsOff() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); awaitCancellation() }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            entered.await()
            h.queue.close()
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (save.awaitResult() as CommandResult.Failed).error.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(save.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
        }
    }

    @Test fun selectionReservationFailureDoesNotSupersedeAnInFlightStart() = runBlocking {
        fixture(capacity = 1) { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeControl = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            assertTrue(h.queue.trySubmit({}, {}))
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (h.coordinator.setSelectedApps(context, emptySet()).awaitResult() as CommandResult.Failed).error.code)
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Applied)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertEquals(setOf("test.a", "test.b"), selected(h))
        }
    }

    @Test fun partialSelectionCompletionCannotUndoAnImmediateStop() = runBlocking {
        fixture { h ->
            h.coordinator.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, setOf("test.b"))
            entered.await()
            val stop = h.coordinator.requestStop(context)
            release.complete(Unit)
            assertTrue(save.awaitResult() is CommandResult.Applied)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertEquals(setOf("test.b"), selected(h))
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.store.settings.collectionRequested)
        }
    }
}
