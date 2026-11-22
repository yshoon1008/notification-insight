package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionProcessRestoreTest {
    private val context = UserContext("synthetic-restore", "synthetic-process")
    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.app"), true, 7)
        val offCalls = AtomicInteger(); val reads = AtomicInteger(); val probes = AtomicInteger()
        var failRead = false
        var failOff = false
        var verify: suspend () -> CollectionSettings = { settings }
        override suspend fun initializeOff(ownerUid: String): CollectionSettings {
            offCalls.incrementAndGet()
            if (failOff) throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
            settings = settings.copy(collectionRequested = false, controlRevision = settings.controlRevision + 1)
            return settings
        }
        override suspend fun readForRestore(ownerUid: String): CollectionSettings {
            reads.incrementAndGet()
            if (failRead) throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
            return settings
        }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings { probes.incrementAndGet(); return verify() }
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            if (settings.controlRevision != expectedRevision) return ControlStoreResult.Conflict
            settings = settings.copy(collectionRequested = requested, controlRevision = settings.controlRevision + if (settings.collectionRequested == requested) 0 else 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Not used")
    }

    private class Access : NotificationAccessPort {
        val calls = AtomicInteger()
        var read: () -> AccessSnapshot = { AccessSnapshot(true) }
        override fun readAccessState(): AccessSnapshot { calls.incrementAndGet(); return read() }
        override fun openAccessSettings(): CommandResult<Unit> = error("No screen input")
    }

    private inner class Fixture : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope)
        val db = Store(); val guard = TestResumeGuardStore(); val access = Access()
        val auth = AtomicReference<UserContext?>(context)
        val gates = mutableListOf<CountDownLatch>()
        val c = CollectionCoordinator(db, queue, db, "self", access, scope, UnusedPostedStore, guard, auth::get)
        init {
            guard.records[context.ownerUid] = ResumeGuardRecord(1, context.ownerUid, ResumeGuardState.ALLOW, 7, "stored-operation")
            c.listenerConnectionChanged(true)
        }
        suspend fun restore() = c.attachContext(context, SessionEntryReason.PROCESS_RESTORE).awaitResult()
        override fun close() { gates.forEach { it.countDown() }; queue.close(); scope.cancel() }
    }

    private suspend fun fixture(block: suspend (Fixture) -> Unit) {
        val f = Fixture()
        try { withTimeout(10_000) { block(f) } } finally { f.close(); f.scope.coroutineContext[Job]!!.join() }
    }

    @Test fun matchingOnRestoresAfterVerificationWithoutRewritingTheStoredIntent() = runBlocking {
        fixture { f ->
            assertTrue(f.restore() is CommandResult.Applied)
            assertEquals(0, f.db.offCalls.get()); assertEquals(1, f.db.reads.get()); assertEquals(1, f.db.probes.get())
            assertEquals(7L, f.db.settings.controlRevision)
            assertTrue(f.db.settings.collectionRequested)
            assertTrue(f.c.state.value.effectiveDesired)
            assertNotNull(f.c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun directSignInSignUpAndAccountSwitchRemainOff() = runBlocking {
        for (reason in listOf(SessionEntryReason.SIGN_IN, SessionEntryReason.SIGN_UP, SessionEntryReason.ACCOUNT_SWITCH)) fixture { f ->
            assertTrue(f.c.attachContext(context, reason).awaitResult() is CommandResult.Applied)
            assertEquals(1, f.db.offCalls.get()); assertEquals(0, f.db.reads.get()); assertEquals(0, f.db.probes.get())
            assertFalse(f.db.settings.collectionRequested)
            assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun offOrUntrustedGuardNeverRunsTheAutomaticWriteProbe() = runBlocking {
        val invalid = listOf<ResumeGuardRead>(ResumeGuardRead.Missing, ResumeGuardRead.Invalid,
            ResumeGuardRead.Found(ResumeGuardRecord(1, context.ownerUid, ResumeGuardState.BLOCK, null, "blocked")),
            ResumeGuardRead.Found(ResumeGuardRecord(1, "other", ResumeGuardState.ALLOW, 7, "wrong-uid")),
            ResumeGuardRead.Found(ResumeGuardRecord(2, context.ownerUid, ResumeGuardState.ALLOW, 7, "unsupported")),
            ResumeGuardRead.Found(ResumeGuardRecord(1, context.ownerUid, ResumeGuardState.ALLOW, 8, "wrong-revision")))
        for (read in invalid) fixture { f ->
            f.guard.readResult = read
            assertTrue(f.restore() is CommandResult.Applied)
            assertEquals(0, f.db.probes.get()); assertEquals(0, f.db.offCalls.get())
            assertTrue(f.db.settings.collectionRequested)
            assertFalse(f.c.state.value.effectiveDesired)
        }
        fixture { f ->
            f.db.settings = f.db.settings.copy(collectionRequested = false)
            f.restore(); assertEquals(0, f.db.probes.get()); assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun guardReadFailureIsAnInitializationErrorAndDoesNotAdmitEvents() = runBlocking {
        fixture { f ->
            f.guard.readResult = ResumeGuardRead.Failed(AppError(AppCode.READ_FAILED, true))
            assertTrue(f.restore() is CommandResult.Failed)
            assertEquals(InitializationState.FAILED, f.c.state.value.initialization)
            assertNull(f.c.tryAcquirePermit("test.app"))
            assertEquals(0, f.db.offCalls.get())
        }
    }

    @Test fun permissionFailureEndsThisRestoreCandidateAndRefreshCannotStartIt() = runBlocking {
        fixture { f ->
            f.access.read = { error("synthetic permission lookup failure") }
            f.restore()
            assertEquals(InitializationState.READY, f.c.state.value.initialization)
            assertNotNull(f.c.state.value.environmentError)
            assertFalse(f.c.state.value.effectiveDesired)
            f.access.read = { AccessSnapshot(true) }
            f.c.refreshEnvironment(context).awaitResult()
            assertNull(f.c.state.value.environmentError)
            assertFalse(f.c.state.value.effectiveDesired)
            assertTrue(f.c.requestStart(context).awaitResult() is CommandResult.Applied)
        }
    }

    @Test fun missingPermissionPersistsStopAndRegrantDoesNotStart() = runBlocking {
        fixture { f ->
            f.access.read = { AccessSnapshot(false) }; f.restore()
            val barrier = CompletableDeferred<Unit>()
            check(f.queue.trySubmit({ barrier.complete(Unit) }, {})); barrier.await()
            assertFalse(f.db.settings.collectionRequested)
            assertFalse(f.c.state.value.effectiveDesired)
            f.c.environmentChanged(context, true, true).awaitResult()
            assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun noSelectedAppsCannotRestoreAndPersistsOff() = runBlocking {
        fixture { f ->
            f.db.settings = f.db.settings.copy(selectedPackages = emptySet()); f.restore()
            val barrier = CompletableDeferred<Unit>()
            check(f.queue.trySubmit({ barrier.complete(Unit) }, {})); barrier.await()
            assertFalse(f.db.settings.collectionRequested)
            assertEquals(0, f.db.probes.get()); assertNull(f.c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun writeVerificationFailureBlocksAndDoesNotRetryAutomatically() = runBlocking {
        fixture { f ->
            f.db.verify = { throw CollectionControlException(AppError(AppCode.WRITE_FAILED, true)) }
            assertTrue(f.restore() is CommandResult.Failed)
            assertEquals(1, f.db.probes.get())
            assertEquals(InitializationState.FAILED, f.c.state.value.initialization)
            assertNull(f.c.tryAcquirePermit("test.app"))
            withTimeout(3000) { while (f.guard.records[context.ownerUid]?.state != ResumeGuardState.BLOCK) yield() }
        }
    }

    @Test fun stopCanFinishWhileTheFirstPermissionReadIsStillBlocked() = runBlocking {
        fixture { f ->
            val entered = CountDownLatch(1); val release = CountDownLatch(1); f.gates += release
            f.access.read = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); AccessSnapshot(true) }
            val init = f.c.attachContext(context, SessionEntryReason.PROCESS_RESTORE)
            check(entered.await(5, TimeUnit.SECONDS))
            assertNull(f.c.tryAcquirePermit("test.app"))
            assertTrue(f.c.requestStop(context).awaitResult() is CommandResult.Applied)
            assertFalse(f.db.settings.collectionRequested)
            release.countDown(); init.awaitResult()
            assertFalse((f.c.state.value.settings as LoadState.Content).value.collectionRequested)
            assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun stopDuringFinalGuardReadInvalidatesTheLateCandidate() = runBlocking {
        fixture { f ->
            val reads = AtomicInteger(); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            f.guard.beforeRead = { if (reads.incrementAndGet() == 2) { entered.complete(Unit); release.await() } }
            val init = f.c.attachContext(context, SessionEntryReason.PROCESS_RESTORE); entered.await()
            f.c.requestStop(context).awaitResult()
            release.complete(Unit); init.awaitResult()
            assertFalse(f.c.state.value.effectiveDesired)
            assertFalse((f.c.state.value.settings as LoadState.Content).value.collectionRequested)
        }
    }

    @Test fun anAccountSwitchCannotReceiveTheOldAccountsLateResume() = runBlocking {
        fixture { f ->
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            f.guard.beforeRead = { entered.complete(Unit); release.await() }
            val init = f.c.attachContext(context, SessionEntryReason.PROCESS_RESTORE); entered.await()
            val other = UserContext("synthetic-b", "other-context")
            f.auth.set(other); f.c.detachContext(context)
            val next = f.c.attachContext(other, SessionEntryReason.ACCOUNT_SWITCH)
            assertEquals(CommandResult.Superseded, init.awaitResult())
            release.complete(Unit); next.awaitResult()
            assertEquals(other, f.c.state.value.context); assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun readyDuplicatesDoNotProbeAgainOrReplaceTheCollectionSegment() = runBlocking {
        fixture { f ->
            f.restore(); val segment = f.c.state.value.activeSessionId
            f.c.attachContext(context, SessionEntryReason.SIGN_IN).awaitResult()
            f.c.retryInitialization(context).awaitResult()
            assertEquals(segment, f.c.state.value.activeSessionId)
            assertEquals(1, f.db.probes.get()); assertEquals(1, f.access.calls.get())
        }
    }

    @Test fun failedReadRetriesTheOriginalRestoreReasonWithoutCallingInitializeOff() = runBlocking {
        fixture { f ->
            f.db.failRead = true; assertTrue(f.restore() is CommandResult.Failed)
            f.db.failRead = false
            assertTrue(f.c.retryInitialization(context).awaitResult() is CommandResult.Applied)
            assertTrue(f.c.state.value.effectiveDesired)
            assertEquals(0, f.db.offCalls.get()); assertEquals(2, f.db.reads.get())
        }
    }

    @Test fun onlyTheFirstAuthenticatedContextMayClaimProcessRestoration() = runBlocking {
        fixture { f ->
            f.restore(); f.c.detachContext(context)
            val next = context.copy(contextId = "later-context"); f.auth.set(next)
            f.c.attachContext(next, SessionEntryReason.PROCESS_RESTORE).awaitResult()
            assertFalse(f.c.state.value.effectiveDesired)
            assertEquals(1, f.db.offCalls.get())
        }
    }

    @Test fun restoredOnCanWaitForTheListenerWithoutInventingAPastSegment() = runBlocking {
        fixture { f ->
            f.c.listenerConnectionChanged(false); f.restore()
            assertTrue(f.c.state.value.effectiveDesired)
            assertNull(f.c.state.value.activeSessionId)
            assertEquals(CollectionPrimaryState.WAITING_CONNECTION, f.c.state.value.primaryState)
            f.c.listenerConnectionChanged(true)
            assertNotNull(f.c.state.value.activeSessionId)
        }
    }

    @Test fun newerPermissionFactsCannotBeOverwrittenByTheBootLookup() = runBlocking {
        fixture { f ->
            val entered = CountDownLatch(1); val release = CountDownLatch(1); f.gates += release
            f.access.read = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); AccessSnapshot(true) }
            val init = f.c.attachContext(context, SessionEntryReason.PROCESS_RESTORE)
            check(entered.await(5, TimeUnit.SECONDS))
            f.c.environmentChanged(context, false, true).awaitResult()
            f.c.environmentChanged(context, true, true).awaitResult()
            release.countDown(); init.awaitResult()
            assertTrue(f.c.state.value.permissionGranted)
            assertFalse(f.c.state.value.effectiveDesired)
            assertFalse(f.db.settings.collectionRequested)
        }
    }

    @Test fun changedRevisionAtWriteVerificationIsNotAcceptedWithTheOldAllow() = runBlocking {
        fixture { f ->
            f.db.verify = { f.db.settings.copy(controlRevision = 8).also { f.db.settings = it } }
            f.restore()
            assertTrue(f.db.settings.collectionRequested)
            assertEquals(8L, f.db.settings.controlRevision)
            assertFalse(f.c.state.value.effectiveDesired)
            assertNull(f.c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun finalGuardReadFailureIsNotAResumedOrSilentlyStoppedSuccess() = runBlocking {
        fixture { f ->
            val reads = AtomicInteger()
            f.guard.beforeRead = { if (reads.incrementAndGet() == 2) f.guard.readResult = ResumeGuardRead.Failed(AppError(AppCode.READ_FAILED, true)) }
            assertTrue(f.restore() is CommandResult.Failed)
            assertEquals(InitializationState.FAILED, f.c.state.value.initialization)
            assertFalse(f.c.state.value.effectiveDesired)
        }
    }

    @Test fun directAuthenticationOffFailureOnlyClearsRestartRiskWhenBlockIsConfirmed() = runBlocking {
        for (blockFails in listOf(false, true)) fixture { f ->
            f.db.failOff = true
            f.guard.fail = { blockFails }
            assertTrue(f.c.attachContext(context, SessionEntryReason.SIGN_IN).awaitResult() is CommandResult.Failed)
            assertTrue(f.db.settings.collectionRequested)
            assertFalse(f.c.state.value.effectiveDesired)
            if (!blockFails) withTimeout(3000) { while (f.c.state.value.controlWriteError?.restartMayResume != false) yield() }
            assertEquals(blockFails, f.c.state.value.controlWriteError!!.restartMayResume)
        }
    }

    @Test fun initializationRetryCannotHideAnUnconfirmedStopUntilOffIsSaved() = runBlocking {
        fixture { f ->
            f.guard.fail = { true }
            f.db.verify = { throw CollectionControlException(AppError(AppCode.WRITE_FAILED, true)) }
            assertTrue(f.restore() is CommandResult.Failed)
            assertTrue(f.c.state.value.controlWriteError!!.restartMayResume)
            f.db.verify = { f.db.settings }
            assertTrue(f.c.retryInitialization(context).awaitResult() is CommandResult.Applied)
            assertFalse(f.c.state.value.effectiveDesired)
            assertTrue(f.db.settings.collectionRequested)
            assertTrue(f.c.state.value.controlWriteError!!.restartMayResume)
            assertTrue(f.c.requestStop(context).awaitResult() is CommandResult.Applied)
            assertFalse(f.db.settings.collectionRequested)
            assertNull(f.c.state.value.controlWriteError)
        }
    }

    @Test fun retryMayClearTheWarningWhenTheIndependentBlockIsFinallyConfirmed() = runBlocking {
        fixture { f ->
            f.guard.fail = { true }
            f.db.verify = { throw CollectionControlException(AppError(AppCode.WRITE_FAILED, true)) }
            f.restore()
            f.guard.fail = { false }
            f.db.verify = { f.db.settings }
            f.c.retryInitialization(context).awaitResult()
            withTimeout(3000) { while (f.c.state.value.controlWriteError?.restartMayResume == true) yield() }
            assertFalse(f.c.state.value.effectiveDesired)
            assertEquals(ResumeGuardState.BLOCK, f.guard.records[context.ownerUid]!!.state)
        }
    }

    @Test fun aSecondFailedPreparationDoesNotResetAnEarlierRestartWarning() = runBlocking {
        fixture { f ->
            f.guard.fail = { true }
            f.db.verify = { throw CollectionControlException(AppError(AppCode.WRITE_FAILED, true)) }
            f.restore()
            f.db.failRead = true
            assertTrue(f.c.retryInitialization(context).awaitResult() is CommandResult.Failed)
            assertTrue(f.c.state.value.controlWriteError!!.restartMayResume)
        }
    }
}
