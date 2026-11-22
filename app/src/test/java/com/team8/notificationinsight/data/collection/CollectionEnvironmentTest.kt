package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.platform.access.ListenerConnectionState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionEnvironmentTest {
    private val context = UserContext("synthetic-a", "context-a")

    private class Access : NotificationAccessPort {
        val calls = AtomicInteger()
        @Volatile var read: () -> AccessSnapshot = { AccessSnapshot(true) }
        override fun readAccessState(): AccessSnapshot { calls.incrementAndGet(); return read() }
        override fun openAccessSettings(): CommandResult<Unit> = error("Refresh must never open settings")
    }

    private class Store : CollectionPreparationStore, CollectionControlStore {
        @Volatile var settings = CollectionSettings(setOf("test.app"), false, 0)
        @Volatile var readFailure: Exception? = null
        var beforeControl: suspend () -> Unit = {}
        val writes = AtomicInteger()
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String) = settings.copy(collectionRequested = false).also { settings = it }
        override suspend fun readSettings(ownerUid: String): CollectionSettings { readFailure?.let { throw it }; return settings }
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings = error("Environment fixture must not probe storage")
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            beforeControl()
            writes.incrementAndGet()
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            if (settings.collectionRequested != requested) settings = settings.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Not a selection fixture")
    }

    private class Harness(val coordinator: CollectionCoordinator, val access: Access, val store: Store,
                          val queue: SerialCommandQueue, val scope: CoroutineScope,
                          val auth: AtomicReference<UserContext?>, val connection: ListenerConnectionState) {
        val gates = mutableListOf<CountDownLatch>()
        suspend fun slowGrantedRead(): CountDownLatch {
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1).also { gates += it }
            access.read = { entered.complete(Unit); check(release.await(5, TimeUnit.SECONDS)); AccessSnapshot(true) }
            coordinator.refreshEnvironment(coordinator.state.value.context!!)
            entered.await()
            return release
        }
        suspend fun finishReads() { scope.coroutineContext[Job]!!.children.toList().joinAll() }
    }

    private suspend fun fixture(capacity: Int = 2, ready: Boolean = true, block: suspend (Harness) -> Unit) {
        val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(queueScope, capacity)
        val store = Store()
        val access = Access()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, "synthetic.self", access, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get)
        val connection = ListenerConnectionState()
        val binding = connection.bind(coordinator::listenerConnectionChanged)
        val h = Harness(coordinator, access, store, queue, scope, auth, connection)
        try {
            withTimeout(10_000) {
                if (ready) coordinator.attachContext(context).awaitResult()
                block(h)
            }
        } finally {
            h.gates.forEach { it.countDown() }
            binding.close()
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            queueScope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    private suspend fun start(h: Harness) {
        assertTrue(h.coordinator.refreshEnvironment(context).awaitResult() is CommandResult.Applied)
        assertTrue(h.coordinator.requestStart(context).awaitResult() is CommandResult.Applied)
    }

    private suspend fun fillQueue(h: Harness): CompletableDeferred<Unit> {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        assertTrue(h.queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
        entered.await()
        assertTrue(h.queue.trySubmit({}, {}))
        return release
    }

    @Test fun freshGrantAndConnectionFactsDoNotStartOrInventASession() = runBlocking {
        fixture { h ->
            h.connection.onConnected(Any())
            assertTrue(h.coordinator.state.value.permissionGranted) // Initial preparation already checked access.
            assertTrue(h.coordinator.refreshEnvironment(context).awaitResult() is CommandResult.Applied)
            val state = h.coordinator.state.value
            assertTrue(state.permissionGranted)
            assertTrue(state.listenerConnected)
            assertFalse(state.effectiveDesired)
            assertNull(state.activeSessionId)
            assertEquals(0, h.store.writes.get())
        }
    }

    @Test fun revocationStopsBeforePersistenceAndUsesTheRefreshFailureId() = runBlocking {
        fixture { h ->
            start(h)
            h.access.read = { AccessSnapshot(false) }
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeControl = { entered.complete(Unit); release.await(); error("synthetic failure") }
            val refresh = h.coordinator.refreshEnvironment(context)
            entered.await()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.coordinator.state.value.permissionGranted)
            release.complete(Unit)
            assertEquals(AppCode.STOP_PERSIST_FAILED, (refresh.awaitResult() as CommandResult.Failed).error.code)
            assertEquals(refresh.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
            assertEquals(CollectionPrimaryState.PERMISSION_REQUIRED, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun slowSdkReadCannotDelayStopOrItsOffPersistence() = runBlocking {
        fixture { h ->
            start(h)
            val release = h.slowGrantedRead()
            assertTrue(h.coordinator.requestStop(context).awaitResult() is CommandResult.Applied)
            assertFalse(h.store.settings.collectionRequested)
            release.countDown()
            h.finishReads()
            // Drain the settings read admitted by the completed SDK read.
            val done = CompletableDeferred<Unit>()
            assertTrue(h.queue.trySubmit({ done.complete(Unit) }, {}))
            done.await()
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun queryFailureIsUnknownAndDoesNotPretendPermissionWasDenied() = runBlocking {
        fixture { h ->
            start(h)
            h.access.read = { throw SecurityException("synthetic platform detail") }
            assertEquals(AppCode.READ_FAILED, (h.coordinator.refreshEnvironment(context).awaitResult() as CommandResult.Failed).error.code)
            val unknown = h.coordinator.state.value
            assertTrue(unknown.permissionGranted) // Last observed fact, gated by the separate error.
            assertTrue(unknown.effectiveDesired)
            assertNull(unknown.activeSessionId)
            assertEquals(CollectionPrimaryState.ENVIRONMENT_UNAVAILABLE, unknown.primaryState)
            assertEquals(AppCode.READ_FAILED, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Failed).error.code)
            h.access.read = { AccessSnapshot(true) }
            assertTrue(h.coordinator.refreshEnvironment(context).awaitResult() is CommandResult.Applied)
            assertNull(h.coordinator.state.value.environmentError)
        }
    }

    @Test fun regrantAfterKnownRevocationDoesNotRestart() = runBlocking {
        fixture { h ->
            start(h)
            h.access.read = { AccessSnapshot(false) }
            h.coordinator.refreshEnvironment(context).awaitResult()
            h.access.read = { AccessSnapshot(true) }
            h.coordinator.refreshEnvironment(context).awaitResult()
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.store.settings.collectionRequested)
        }
    }

    @Test fun disconnectAndReconnectPreserveIntentAndCreateAFreshEligibleSession() = runBlocking {
        fixture { h ->
            start(h)
            val owner = Any()
            h.connection.onConnected(owner)
            val previous = h.coordinator.state.value.activeSessionId
            assertNotNull(previous)
            h.connection.onDisconnected(owner)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertFalse(h.coordinator.state.value.listenerConnected)
            h.connection.onConnected(owner)
            assertTrue(h.coordinator.state.value.listenerConnected)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            assertNotNull(h.coordinator.state.value.activeSessionId)
            assertNotEquals(previous, h.coordinator.state.value.activeSessionId)
            assertEquals(CollectionPrimaryState.COLLECTING, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun staleGrantCannotUndoANewerConfirmedRevocation() = runBlocking {
        fixture { h ->
            start(h)
            val release = h.slowGrantedRead()
            h.coordinator.environmentChanged(context, false, false).awaitResult()
            release.countDown()
            h.finishReads()
            assertFalse(h.coordinator.state.value.permissionGranted)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun oldQueryCannotPublishIntoANewAuthenticationContext() = runBlocking {
        fixture { h ->
            val release = h.slowGrantedRead()
            val next = context.copy(contextId = "new-context")
            h.auth.set(next)
            h.coordinator.attachContext(next).awaitResult()
            release.countDown()
            h.finishReads()
            assertEquals(next, h.coordinator.state.value.context)
            assertFalse(h.coordinator.state.value.permissionGranted)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun fullQueueCannotPreventConfirmedRevocationFromStopping() = runBlocking {
        fixture(capacity = 1) { h ->
            start(h)
            val release = fillQueue(h)
            h.access.read = { AccessSnapshot(false) }
            val refresh = h.coordinator.refreshEnvironment(context)
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (refresh.awaitResult() as CommandResult.Failed).error.code)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(refresh.requestId, h.coordinator.state.value.controlWriteError!!.failedRequestId)
            release.complete(Unit)
        }
    }

    @Test fun failedReadReservationDoesNotApplyAProtectiveStopForAKnownGrant() = runBlocking {
        fixture(capacity = 1) { h ->
            start(h)
            val release = fillQueue(h)
            val before = h.coordinator.state.value
            assertEquals(AppCode.COMMAND_QUEUE_UNAVAILABLE, (h.coordinator.refreshEnvironment(context).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(before, h.coordinator.state.value)
            release.complete(Unit)
        }
    }

    @Test fun settingsReadFailureKeepsSavedSelectionAndBlocksAdmissionAsUnknown() = runBlocking {
        fixture { h ->
            start(h)
            h.store.readFailure = IllegalStateException("synthetic database detail")
            assertEquals(AppCode.READ_FAILED, (h.coordinator.refreshEnvironment(context).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(setOf("test.app"), (h.coordinator.state.value.settings as LoadState.Content).value.selectedPackages)
            assertEquals(CollectionPrimaryState.ENVIRONMENT_UNAVAILABLE, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun refreshedStoredOffAndEmptySelectionDoNotHydrateOn() = runBlocking {
        fixture { h ->
            start(h)
            h.store.settings = CollectionSettings(emptySet(), false, 2)
            assertTrue(h.coordinator.refreshEnvironment(context).awaitResult() is CommandResult.Applied)
            assertFalse(h.coordinator.state.value.effectiveDesired)
            assertEquals(CollectionPrimaryState.APPS_REQUIRED, h.coordinator.state.value.primaryState)
        }
    }

    @Test fun cancelledEnvironmentScopeReturnsACompletedFailureTicket() = runBlocking {
        fixture { h ->
            h.scope.coroutineContext[Job]!!.cancelAndJoin()
            assertEquals(AppCode.READ_FAILED, (h.coordinator.refreshEnvironment(context).awaitResult() as CommandResult.Failed).error.code)
            assertEquals(1, h.access.calls.get()) // Only the completed initial query; no query after cancellation.
        }
    }

    @Test fun duplicateRefreshAndNewStartAreBusyWhileAQueryIsPending() = runBlocking {
        fixture { h ->
            val release = h.slowGrantedRead()
            assertEquals(AppCode.BUSY, (h.coordinator.refreshEnvironment(context).awaitResult() as CommandResult.Rejected).reason.code)
            assertEquals(AppCode.BUSY, (h.coordinator.requestStart(context).awaitResult() as CommandResult.Rejected).reason.code)
            release.countDown()
        }
    }

    @Test fun callbackDuringQueryCannotBeOverwrittenByACapturedConnectionValue() = runBlocking {
        fixture { h ->
            start(h)
            val owner = Any()
            h.connection.onConnected(owner)
            val release = h.slowGrantedRead()
            h.connection.onDisconnected(owner)
            release.countDown()
            h.finishReads()
            assertFalse(h.coordinator.state.value.listenerConnected)
            assertTrue(h.coordinator.state.value.effectiveDesired)
        }
    }
}
