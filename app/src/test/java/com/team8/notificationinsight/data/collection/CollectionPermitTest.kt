package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionPermitTest {
    private val context = UserContext("synthetic-a", "context-a")
    private val ownPackage = "synthetic.self"

    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.a", "test.b"), false, 0)
        var beforeControl: suspend () -> Unit = {}
        var beforeSelection: suspend () -> Unit = {}
        var beforeProbe: suspend () -> Unit = {}
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String) = settings.copy(collectionRequested = false).also { settings = it }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings { beforeProbe(); return settings }
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            beforeControl()
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            if (settings.collectionRequested != requested) settings = settings.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult {
            beforeSelection()
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            val desired = settings.collectionRequested && packages.isNotEmpty()
            if (settings.selectedPackages != packages || settings.collectionRequested != desired) settings = CollectionSettings(packages, desired, expectedRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
    }

    private class Access : NotificationAccessPort {
        @Volatile var failure: Exception? = null
        override fun readAccessState(): AccessSnapshot { failure?.let { throw it }; return AccessSnapshot(true) }
        override fun openAccessSettings(): CommandResult<Unit> = error("Must not open settings")
    }

    private class Harness(val coordinator: CollectionCoordinator, val queue: SerialCommandQueue, val store: Store,
                          val auth: AtomicReference<UserContext?>, val access: Access)

    private suspend fun fixture(capacity: Int = 2, block: suspend (Harness) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, capacity)
        val store = Store()
        val access = Access()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, ownPackage, access, scope, UnusedPostedStore,TestResumeGuardStore(),  auth::get)
        try {
            withTimeout(10_000) {
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, true).awaitResult()
                block(Harness(coordinator, queue, store, auth, access))
            }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    private fun permit(h: Harness, pkg: String = "test.a") = checkNotNull(h.coordinator.tryAcquirePermit(pkg))
    private suspend fun start(h: Harness) { assertTrue(h.coordinator.requestStart(context).awaitResult() is CommandResult.Applied) }

    @Test fun readyConditionsWithoutAnExplicitStartDoNotIssuePermits() = runBlocking {
        fixture { h ->
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNull(h.coordinator.state.value.activeSessionId)
            assertFalse(h.coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun startCommitCreatesOneStableSessionAndBoundedAppGrants() = runBlocking {
        fixture { h ->
            start(h)
            val a = permit(h)
            val b = permit(h, "test.b")
            assertSame(a, permit(h))
            assertEquals(context, a.context)
            assertEquals(h.coordinator.state.value.activeSessionId, a.collectionSessionId)
            assertEquals(a.collectionSessionId, b.collectionSessionId)
            assertNotEquals(a.appAdmissionId, b.appAdmissionId)
            assertEquals(CollectionPrimaryState.COLLECTING, h.coordinator.state.value.primaryState)
            assertNull(h.coordinator.validateCapturePermit(a, "test.a"))
            assertNull(h.coordinator.tryAcquirePermit("test.unselected"))
            assertNull(h.coordinator.tryAcquirePermit(ownPackage))
            assertNull(h.coordinator.tryAcquirePermit(" "))
        }
    }

    @Test fun waitingForOnCommitCannotIssueAPermit() = runBlocking {
        fixture { h ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeControl = { entered.complete(Unit); release.await() }
            val start = h.coordinator.requestStart(context)
            entered.await()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            release.complete(Unit)
            start.awaitResult()
            assertNotNull(h.coordinator.tryAcquirePermit("test.a"))
        }
    }

    @Test fun stopRevokesBeforeItsOffWriteAndRestartCannotReviveAnOldPermit() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeControl = { entered.complete(Unit); release.await() }
            val stop = h.coordinator.requestStop(context)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
            entered.await()
            release.complete(Unit)
            stop.awaitResult()
            h.store.beforeControl = {}
            start(h)
            assertNotEquals(old.collectionSessionId, permit(h).collectionSessionId)
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun failedStopReservationStillRevokesTheReadPermitImmediately() = runBlocking {
        fixture(capacity = 1) { h ->
            start(h)
            val old = permit(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            h.queue.trySubmit({}, {})
            assertTrue(h.coordinator.requestStop(context).awaitResult() is CommandResult.Failed)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
            release.complete(Unit)
        }
    }

    @Test fun disconnectedStartWaitsAndReconnectCreatesANewSession() = runBlocking {
        fixture { h ->
            h.coordinator.listenerConnectionChanged(false)
            start(h)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            h.coordinator.listenerConnectionChanged(true)
            val old = permit(h)
            h.coordinator.listenerConnectionChanged(false)
            assertNull(h.coordinator.state.value.activeSessionId)
            assertTrue(h.coordinator.state.value.effectiveDesired)
            h.coordinator.listenerConnectionChanged(true)
            assertNotEquals(old.collectionSessionId, permit(h).collectionSessionId)
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun duplicateConnectionAndReadyPreparationKeepTheSameSession() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.coordinator.listenerConnectionChanged(true)
            h.coordinator.attachContext(context).awaitResult()
            h.coordinator.retryInitialization(context).awaitResult()
            assertSame(old, permit(h))
        }
    }

    @Test fun partialDeselectionOnlyRevokesThatAppsGrantAndReselectionUsesANewGrant() = runBlocking {
        fixture { h ->
            start(h)
            val a = permit(h)
            val b = permit(h, "test.b")
            h.coordinator.setSelectedApps(context, setOf("test.b")).awaitResult()
            assertEquals(CaptureIgnoreReason.UNSELECTED, h.coordinator.validateCapturePermit(a, "test.a"))
            assertSame(b, permit(h, "test.b"))
            h.coordinator.setSelectedApps(context, setOf("test.a", "test.b")).awaitResult()
            val next = permit(h)
            assertEquals(a.collectionSessionId, next.collectionSessionId)
            assertNotEquals(a.appAdmissionId, next.appAdmissionId)
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(a, "test.a"))
            assertSame(b, permit(h, "test.b"))
        }
    }

    @Test fun selectionWriteFailurePreservesSavedAppsButBlocksOldGrants() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.store.beforeSelection = { error("synthetic failure") }
            assertTrue(h.coordinator.setSelectedApps(context, setOf("test.b")).awaitResult() is CommandResult.Failed)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
            assertNotNull(h.coordinator.state.value.storageBlock)
        }
    }

    @Test fun lastDeselectionRevokesBeforeCommitAndReselectionDoesNotStart() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.store.beforeSelection = { entered.complete(Unit); release.await() }
            val save = h.coordinator.setSelectedApps(context, emptySet())
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
            entered.await()
            release.complete(Unit)
            save.awaitResult()
            h.store.beforeSelection = {}
            h.coordinator.setSelectedApps(context, setOf("test.a")).awaitResult()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
        }
    }

    @Test fun permissionRevocationAndRegrantDoNotReviveTheOldPermit() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.coordinator.environmentChanged(context, false, true).awaitResult()
            h.coordinator.environmentChanged(context, true, true).awaitResult()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
            start(h)
            assertNotEquals(old.collectionSessionId, permit(h).collectionSessionId)
        }
    }

    @Test fun storageFailureRevokesAndRecoveryStartsANewEligibleSession() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            val block = (h.coordinator.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true)) as CommandResult.Applied).value
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            h.coordinator.retryStorage(context, block.blockId).awaitResult()
            assertNotEquals(old.collectionSessionId, permit(h).collectionSessionId)
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun unknownEnvironmentClosesTheSessionAndSuccessfulRefreshDoesNotReuseIt() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.access.failure = SecurityException("synthetic failure")
            h.coordinator.refreshEnvironment(context).awaitResult()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            h.access.failure = null
            h.coordinator.refreshEnvironment(context).awaitResult()
            assertNotEquals(old.collectionSessionId, permit(h).collectionSessionId)
        }
    }

    @Test fun changedAuthenticationIsCheckedAgainEvenWithoutARootDetach() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.auth.set(context.copy(contextId = "new-context"))
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertNull(h.coordinator.state.value.activeSessionId)
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun contextDetachAndNewLoginCannotReuseAPreviousContextPermit() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.coordinator.detachContext(context).awaitResult()
            h.coordinator.attachContext(context.copy(contextId = "stale-auth")).awaitResult()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            val next = context.copy(contextId = "next-login")
            h.auth.set(next)
            h.coordinator.attachContext(next).awaitResult()
            h.coordinator.environmentChanged(next, true, true).awaitResult()
            h.coordinator.requestStart(next).awaitResult()
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun forgedGettersAreNeverReadAndMatchingFieldsDoNotConferAuthority() = runBlocking {
        fixture { h ->
            start(h)
            val valid = permit(h)
            val copy = object : CapturePermit {
                override val context = valid.context
                override val collectionSessionId = valid.collectionSessionId
                override val packageName = valid.packageName
                override val appAdmissionId = valid.appAdmissionId
            }
            val hostile = object : CapturePermit {
                override val context: UserContext get() = error("Untrusted getter")
                override val collectionSessionId: String get() = error("Untrusted getter")
                override val packageName: String get() = error("Untrusted getter")
                override val appAdmissionId: String get() = error("Untrusted getter")
            }
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(copy, "test.a"))
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(hostile, "test.a"))
            assertEquals(CaptureIgnoreReason.STALE_PERMIT, h.coordinator.validateCapturePermit(valid, "test.b"))
            assertFalse(valid.toString().contains(context.ownerUid))
        }
    }

    @Test fun closedQueueRevokesPermitsAndReportsOneStorageBlock() = runBlocking {
        fixture { h ->
            start(h)
            val old = permit(h)
            h.queue.close()
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            val blocked = h.coordinator.state.value.storageBlock!!
            assertEquals(AppCode.CAPTURE_QUEUE_UNAVAILABLE, blocked.error.code)
            assertNull(h.coordinator.tryAcquirePermit("test.a"))
            assertEquals(blocked.blockId, h.coordinator.state.value.storageBlock!!.blockId)
            assertNotNull(h.coordinator.validateCapturePermit(old, "test.a"))
        }
    }

    @Test fun genuinePermitFromAnotherCoordinatorIsStillRejected() = runBlocking {
        fixture { first ->
            start(first)
            val other = permit(first)
            fixture { second ->
                start(second)
                assertEquals(CaptureIgnoreReason.STALE_PERMIT, second.coordinator.validateCapturePermit(other, "test.a"))
            }
        }
    }
}
