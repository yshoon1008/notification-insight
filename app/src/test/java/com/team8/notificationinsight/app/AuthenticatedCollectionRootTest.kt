package com.team8.notificationinsight.app

import com.team8.notificationinsight.data.collection.TestResumeGuardStore

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.collection.*
import com.team8.notificationinsight.platform.access.ListenerConnectionState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class AuthenticatedCollectionRootTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private fun active(context: UserContext) = SessionState.Active(context, SessionEntryReason.SIGN_IN)

    /** Models a delayed app-root observer while the command worker and auth source can advance. */
    private class ManualDispatcher : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { repeat(1_000) { (tasks.poll() ?: return).run() } }
    }

    private class Sessions(initial: SessionState) : SessionController {
        override val state = MutableStateFlow(initial)
        override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = error("No auth SDK in fixture")
        override fun signUp(input: SignUpInput): CommandTicket<UserContext> = error("No auth SDK in fixture")
        override fun retrySessionCheck(): CommandTicket<Unit> = error("No auth SDK in fixture")
        override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> = error("No auth SDK in fixture")
    }

    private inner class Fixture(
        initial: SessionState = SessionState.SignedOut,
        beforePreparation: suspend (String) -> Unit = {},
        accessFailure: Boolean = false,
    ) : AutoCloseable {
        val dispatcher = ManualDispatcher()
        val parent = SupervisorJob()
        val sessions = Sessions(initial)
        val source = ListenerConnectionState()
        val owner = Any()
        val prepared = CopyOnWriteArrayList<String>()
        val settings = ConcurrentHashMap<String, CollectionSettings>()
        val posted = CopyOnWriteArrayList<PostedRecordWrite>()
        val accessReads = AtomicInteger()
        val guards = TestResumeGuardStore()
        private val control = object : CollectionControlStore {
            override suspend fun readSettings(ownerUid: String) = checkNotNull(settings[ownerUid])
            override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
                val previous = checkNotNull(settings[ownerUid])
                if (previous.controlRevision != expectedRevision) return ControlStoreResult.Conflict
                val next = previous.copy(collectionRequested = requested, controlRevision = expectedRevision + 1)
                settings[ownerUid] = next
                return ControlStoreResult.Saved(next)
            }
            override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult =
                error("This fixture does not change selection")
            override suspend fun verifyStorage(ownerUid: String) = checkNotNull(settings[ownerUid])
        }
        init { source.onConnected(owner) }
        val root = AuthenticatedCollectionRoot(sessions, CoroutineScope(parent + dispatcher), source,
            "synthetic.self", object : NotificationAccessPort {
                override fun readAccessState(): AccessSnapshot {
                    accessReads.incrementAndGet()
                    if (accessFailure) throw SecurityException("Synthetic unavailable")
                    return AccessSnapshot(true)
                }
                override fun openAccessSettings(): CommandResult<Unit> = error("Never open UI from root")
            }, object : CollectionPreparationStore {
                override suspend fun initializeOff(ownerUid: String) = prepare(ownerUid, true)
                override suspend fun readForRestore(ownerUid: String) = prepare(ownerUid, false)
                private suspend fun prepare(uid: String, reset: Boolean): CollectionSettings {
                    prepared += uid
                    beforePreparation(uid)
                    val previous = settings[uid] ?: CollectionSettings(setOf("synthetic.external"), false, 0)
                    return (if (reset) previous.copy(collectionRequested = false, controlRevision = previous.controlRevision + 1) else previous)
                        .also { settings[uid] = it }
                }
            }, control, object : PostedNotificationStore {
                override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult {
                    posted += write
                    return if (write.first) PostedWriteResult.INSERTED else PostedWriteResult.UPDATED
                }
                override suspend fun writeRemoved(write: RemovedRecordWrite) = RemovedWriteResult.UPDATED
                override suspend fun deleteRecords(ownerUid: String, recordId: String?) = 0L
            }, guards)

        suspend fun until(predicate: () -> Boolean) {
            withTimeout(10_000) {
                while (!predicate()) { dispatcher.drain(); yield() }
                dispatcher.drain()
            }
        }
        suspend fun ready(context: UserContext) = until {
            root.collection.state.value.let { it.context == context && it.initialization == InitializationState.READY && it.permissionGranted }
        }
        suspend fun start(context: UserContext) {
            ready(context)
            // Permission can be published before the queued settings refresh finishes.
            // Wait behind that refresh so this fixture tests logout, not an intentional BUSY start.
            val settled = CompletableDeferred<Unit>()
            check(root.commands.trySubmit({ settled.complete(Unit) }, {
                settled.completeExceptionally(IllegalStateException("Fixture command queue unavailable"))
            }))
            withTimeout(10_000) { settled.await() }
            assertTrue(root.collection.requestStart(context).awaitResult() is CommandResult.Applied)
        }
        override fun close() { root.close(); dispatcher.drain(); parent.cancel(); dispatcher.drain() }
    }

    @Test fun signedOutAndCheckingNeverPrepareAUserOrReadAccess() = runBlocking {
        Fixture().use { f ->
            f.dispatcher.drain()
            f.sessions.state.value = SessionState.Checking
            f.dispatcher.drain()
            assertTrue(f.prepared.isEmpty())
            assertEquals(0, f.accessReads.get())
            assertNull(f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun activeRestorationPreparesOffAndUsesTheSameBoundCoordinator() = runBlocking {
        Fixture(SessionState.Active(a, SessionEntryReason.PROCESS_RESTORE)).use { f ->
            f.ready(a)
            assertSame(f.root.collection, f.source.currentCapture(f.owner))
            assertFalse(f.root.collection.state.value.effectiveDesired)
            assertFalse(checkNotNull(f.settings[a.ownerUid]).collectionRequested)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            assertEquals(listOf(a.ownerUid), f.prepared.toList())
            assertEquals(1, f.accessReads.get())
        }
    }

    @Test fun sameContextEmissionDoesNotReinitializeOrStopAnExplicitStart() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val session = f.root.collection.state.value.activeSessionId
            f.sessions.state.value = SessionState.Active(a, SessionEntryReason.PROCESS_RESTORE)
            f.dispatcher.drain()
            assertEquals(listOf(a.ownerUid), f.prepared.toList())
            assertEquals(1, f.accessReads.get())
            assertEquals(session, f.root.collection.state.value.activeSessionId)
            assertNotNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun rootPropagatesProcessRestoreAndDoesNotRepeatTheInitialEnvironmentQuery() = runBlocking {
        Fixture().use { f ->
            f.settings[a.ownerUid] = CollectionSettings(setOf("synthetic.external"), true, 7)
            f.guards.records[a.ownerUid] = ResumeGuardRecord(1, a.ownerUid, ResumeGuardState.ALLOW, 7, "synthetic-stored")
            f.sessions.state.value = SessionState.Active(a, SessionEntryReason.PROCESS_RESTORE)
            f.ready(a)
            assertTrue(f.root.collection.state.value.effectiveDesired)
            assertNotNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            assertEquals(7L, f.settings[a.ownerUid]!!.controlRevision)
            assertEquals(1, f.accessReads.get())
            assertEquals(listOf(a.ownerUid), f.prepared.toList())
        }
    }

    @Test fun signingOutGatesThePortBeforeTheRootObserverCanRun() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val permit = checkNotNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            f.sessions.state.value = SessionState.SigningOut
            // Intentionally do not dispatch the root observer yet.
            assertEquals(a, f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            assertTrue(f.root.collection.offerPosted(permit, PostedObservation("synthetic-key", "synthetic.external",
                null, "Synthetic title", null, false, false, 100, 10)) is CaptureReceipt.Ignored)
            f.until { f.root.collection.state.value.context == null }
            assertTrue(f.posted.isEmpty())
        }
    }

    @Test fun accountSwitchDuringPreparationCannotPublishThePreviousOwner() = runBlocking {
        val release = CompletableDeferred<Unit>()
        Fixture(active(a), beforePreparation = { if (it == a.ownerUid) release.await() }).use { f ->
            f.until { f.prepared.contains(a.ownerUid) }
            f.sessions.state.value = active(b)
            f.until { f.root.collection.state.value.context == b }
            release.complete(Unit)
            f.ready(b)
            assertEquals(listOf(a.ownerUid, b.ownerUid), f.prepared.toList())
            assertEquals(b, f.root.collection.state.value.context)
            assertFalse(f.root.collection.state.value.effectiveDesired)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun sameUidWithNewContextRequiresOffPreparationAgain() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val next = a.copy(contextId = "new-context")
            f.sessions.state.value = active(next)
            f.ready(next)
            assertEquals(listOf(a.ownerUid, a.ownerUid), f.prepared.toList())
            assertFalse(f.root.collection.state.value.effectiveDesired)
            assertFalse(checkNotNull(f.settings[a.ownerUid]).collectionRequested)
        }
    }

    @Test fun uncertainAuthenticationDetachesAndNeverAutomaticallyRestarts() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            f.sessions.state.value = SessionState.Unavailable(AppError(AppCode.AUTH_STATE_UNAVAILABLE, true))
            f.until { f.root.collection.state.value.context == null }
            f.sessions.state.value = active(a)
            f.ready(a)
            assertFalse(f.root.collection.state.value.effectiveDesired)
            assertNull(f.root.collection.state.value.activeSessionId)
        }
    }

    @Test fun initializationFailureRequiresExplicitRetryWithoutResubmittingAuthentication() = runBlocking {
        val attempts = AtomicInteger()
        Fixture(active(a), beforePreparation = {
            if (attempts.incrementAndGet() == 1) throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
        }).use { f ->
            f.until { f.root.collection.state.value.initialization == InitializationState.FAILED }
            f.dispatcher.drain()
            assertEquals(1, attempts.get())
            assertEquals(0, f.accessReads.get())
            assertTrue(f.sessions.state.value is SessionState.Active)
            assertTrue(f.root.collection.retryInitialization(a).awaitResult() is CommandResult.Applied)
            f.ready(a)
            assertEquals(2, attempts.get())
        }
    }

    @Test fun environmentFailureIsNotAutoRetriedOrTreatedAsAuthFailure() = runBlocking {
        Fixture(active(a), accessFailure = true).use { f ->
            f.until { f.root.collection.state.value.environmentError != null }
            f.dispatcher.drain()
            assertEquals(1, f.accessReads.get())
            assertTrue(f.sessions.state.value is SessionState.Active)
            assertFalse(f.root.collection.state.value.effectiveDesired)
        }
    }

    @Test fun authOwnerMustStopSynchronouslyEvenWhenIntermediateFlowStatesAreConflated() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val stop = f.root.collection.requestStop(a)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            // No observer dispatch between these states: collecting the flow is not a logout command.
            f.sessions.state.value = SessionState.Unavailable(AppError(AppCode.AUTH_STATE_UNAVAILABLE, true))
            f.sessions.state.value = active(a)
            f.dispatcher.drain()
            assertFalse(f.root.collection.state.value.effectiveDesired)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun logoutPersistsOnlyTheOriginalUidAfterAuthenticationHasBeenGated() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val other = CollectionSettings(setOf("synthetic.other"), true, 7)
            f.settings[b.ownerUid] = other
            f.sessions.state.value = SessionState.SigningOut
            val stopped = f.root.stopForSignOut(a).awaitResult() as CommandResult.Applied
            assertTrue(stopped.value.stopPersisted)
            assertFalse(stopped.value.restartMayResume)
            assertFalse(checkNotNull(f.settings[a.ownerUid]).collectionRequested)
            assertEquals(other, f.settings[b.ownerUid])
            assertNull(f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun logoutQueueFailureDoesNotClaimOffWasPersistedOrReopenAdmission() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            f.root.commands.close()
            f.sessions.state.value = SessionState.SigningOut
            val stopped = f.root.stopForSignOut(a).awaitResult() as CommandResult.Applied
            assertFalse(stopped.value.stopPersisted)
            assertFalse(stopped.value.restartMayResume) // Independent BLOCK succeeded despite the closed DB queue.
            assertTrue(checkNotNull(f.settings[a.ownerUid]).collectionRequested)
            assertNull(f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
        }
    }

    @Test fun closeBlocksOldPermitsAndReleasesOnlyItsResources() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            val permit = checkNotNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            f.root.close(); f.root.close()
            assertNull(f.source.currentCapture(f.owner))
            assertTrue(f.source.connected.value)
            assertTrue(f.parent.isActive)
            assertFalse(f.root.commands.isAvailable)
            assertNull(f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("synthetic.external"))
            assertTrue(f.root.collection.offerPosted(permit, PostedObservation("synthetic-key", "synthetic.external",
                null, "Synthetic title", null, false, false, 100, 10)) is CaptureReceipt.Ignored)
            assertTrue(f.posted.isEmpty())
        }
    }

    @Test fun parentScopeCancellationAlsoReleasesTheServiceBinding() = runBlocking {
        Fixture(active(a)).use { f ->
            f.start(a)
            f.parent.cancel()
            f.until { f.source.currentCapture(f.owner) == null }
            assertFalse(f.root.commands.isAvailable)
            assertNull(f.root.collection.state.value.context)
        }
    }
}
