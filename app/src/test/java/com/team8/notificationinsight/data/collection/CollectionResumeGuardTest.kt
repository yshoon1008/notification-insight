package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CollectionResumeGuardTest {
    private val context = UserContext("synthetic-a", "synthetic-context")
    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.app"), false, 0)
        var failStop = false
        var beforeWrite: suspend (Boolean) -> Unit = {}
        override suspend fun readForRestore(ownerUid: String): com.team8.notificationinsight.core.model.CollectionSettings =
            error("This fixture exercises direct authentication only")
        override suspend fun initializeOff(ownerUid: String) = settings.copy(collectionRequested = false).also { settings = it }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String) = settings
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult {
            beforeWrite(requested)
            if (!requested && failStop) throw CollectionControlException(AppError(AppCode.WRITE_FAILED, true))
            if (expectedRevision != settings.controlRevision) return ControlStoreResult.Conflict
            settings = settings.copy(collectionRequested = requested,
                controlRevision = settings.controlRevision + if (settings.collectionRequested == requested) 0 else 1)
            return ControlStoreResult.Saved(settings)
        }
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult {
            if (expectedRevision != settings.controlRevision) return ControlStoreResult.Conflict
            settings = settings.copy(selectedPackages = packages, collectionRequested = settings.collectionRequested && packages.isNotEmpty(),
                controlRevision = settings.controlRevision + 1)
            return ControlStoreResult.Saved(settings)
        }
    }

    private suspend fun fixture(access: NotificationAccessPort = UnusedAccessPort, block: suspend (CollectionCoordinator, Store, TestResumeGuardStore, SerialCommandQueue, AtomicReference<UserContext?>) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope, 1)
        val store = Store()
        val guards = TestResumeGuardStore()
        val auth = AtomicReference<UserContext?>(context)
        val coordinator = CollectionCoordinator(store, queue, store, "self", access, scope, UnusedPostedStore, guards, auth::get)
        try {
            assertTrue(coordinator.attachContext(context).awaitResult() is CommandResult.Applied)
            coordinator.environmentChanged(context, true, true).awaitResult()
            withTimeout(10_000) { block(coordinator, store, guards, queue, auth) }
        } finally { queue.close(); scope.coroutineContext[Job]!!.cancelAndJoin() }
    }

    @Test fun startWaitsForTheMatchingAllowAfterDbOn() = runBlocking {
        fixture { c, db, guards, _, _ ->
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.ALLOW) { entered.complete(Unit); release.await() } }
            val start = c.requestStart(context)
            entered.await()
            assertTrue(db.settings.collectionRequested)
            assertFalse(c.state.value.effectiveDesired)
            assertNull(c.tryAcquirePermit("test.app"))
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Applied)
            assertNotNull(c.tryAcquirePermit("test.app"))
            assertEquals(db.settings.controlRevision, guards.records[context.ownerUid]!!.controlRevision)
        }
    }

    @Test fun failedAllowNeverOpensCollectionAndLeavesABlock() = runBlocking {
        fixture { c, _, guards, _, _ ->
            guards.fail = { it.state == ResumeGuardState.ALLOW }
            assertTrue(c.requestStart(context).awaitResult() is CommandResult.Failed)
            assertFalse(c.state.value.effectiveDesired)
            assertTrue((c.state.value.settings as LoadState.Content).value.collectionRequested)
            assertNull(c.tryAcquirePermit("test.app"))
            withTimeout(3000) { while (guards.records[context.ownerUid]?.state != ResumeGuardState.BLOCK) yield() }
        }
    }

    @Test fun stopClosesImmediatelyAndDbOffDoesNotWaitForTheBlockFile() = runBlocking {
        fixture { c, db, guards, queue, _ ->
            c.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.BLOCK) { entered.complete(Unit); release.await() } }
            val stop = c.requestStop(context)
            assertNull(c.tryAcquirePermit("test.app"))
            entered.await()
            val passedDb = CompletableDeferred<Unit>()
            while (!queue.trySubmit({ passedDb.complete(Unit) }, {})) yield()
            passedDb.await()
            assertFalse(db.settings.collectionRequested)
            release.complete(Unit)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
        }
    }

    @Test fun dbOffFailureWithConfirmedBlockDoesNotClaimDbSuccessOrRestartRisk() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult(); db.failStop = true
            assertTrue(c.requestStop(context).awaitResult() is CommandResult.Failed)
            assertTrue(db.settings.collectionRequested)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
            assertFalse(c.state.value.controlWriteError!!.restartMayResume)
        }
    }

    @Test fun failedBlockWithConfirmedDbOffStillGuaranteesStoppedRestart() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult(); guards.fail = { it.state == ResumeGuardState.BLOCK }
            assertTrue(c.requestStop(context).awaitResult() is CommandResult.Applied)
            assertFalse(db.settings.collectionRequested)
            assertFalse(c.state.value.effectiveDesired)
        }
    }

    @Test fun bothStopWritesFailExposeRestartRiskAndRetryCanClearIt() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult(); db.failStop = true; guards.fail = { true }
            val stop = c.requestStop(context)
            assertTrue(stop.awaitResult() is CommandResult.Failed)
            assertTrue(c.state.value.controlWriteError!!.restartMayResume)
            db.failStop = false; guards.fail = { false }
            assertTrue(c.retryStopPersistence(context, stop.requestId).awaitResult() is CommandResult.Applied)
            assertNull(c.state.value.controlWriteError)
        }
    }

    @Test fun fullQueueStillWritesBlockAndStopsImmediately() = runBlocking {
        fixture { c, _, guards, queue, _ ->
            c.requestStart(context).awaitResult()
            val running = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            check(queue.trySubmit({ running.complete(Unit); release.await() }, {})); running.await()
            check(queue.trySubmit({}, {}))
            try {
                val stop = c.requestStop(context)
                assertNull(c.tryAcquirePermit("test.app"))
                assertTrue(stop.awaitResult() is CommandResult.Failed)
                assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
                assertFalse(c.state.value.controlWriteError!!.restartMayResume)
            } finally { release.complete(Unit) }
        }
    }

    @Test fun lateAllowCannotUndoANewerStop() = runBlocking {
        fixture { c, _, guards, _, _ ->
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.ALLOW) { entered.complete(Unit); release.await() } }
            val start = c.requestStart(context); entered.await()
            val stop = c.requestStop(context)
            assertEquals(CommandResult.Superseded, start.awaitResult())
            release.complete(Unit)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
            assertNull(c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun selectedAppsOnRefreshTheAllowRevisionAndLastAppRemovalBlocks() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult()
            assertTrue(c.setSelectedApps(context, setOf("test.app", "test.second")).awaitResult() is CommandResult.Applied)
            assertEquals(db.settings.controlRevision, guards.records[context.ownerUid]!!.controlRevision)
            assertNotNull(c.tryAcquirePermit("test.second"))
            assertTrue(c.setSelectedApps(context, emptySet()).awaitResult() is CommandResult.Applied)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
            assertFalse(db.settings.collectionRequested)
        }
    }

    @Test fun permissionRevocationWritesBlockAndRestorationDoesNotStart() = runBlocking {
        fixture { c, _, guards, _, _ ->
            c.requestStart(context).awaitResult()
            c.environmentChanged(context, false, true).awaitResult()
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
            c.environmentChanged(context, true, true).awaitResult()
            assertFalse(c.state.value.effectiveDesired)
        }
    }

    @Test fun storageErrorBlocksAndOnlyMatchingRecoveryRestoresAllow() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult()
            val failure = c.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true)) as CommandResult.Applied
            assertNull(c.tryAcquirePermit("test.app"))
            assertTrue(c.retryStorage(context, failure.value.blockId).awaitResult() is CommandResult.Applied)
            assertEquals(ResumeGuardState.ALLOW, guards.records[context.ownerUid]!!.state)
            assertEquals(db.settings.controlRevision, guards.records[context.ownerUid]!!.controlRevision)
            assertNotNull(c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun logoutProtectsTheOriginalUidAfterAuthHasAlreadyBeenGated() = runBlocking {
        fixture { c, db, guards, _, auth ->
            c.requestStart(context).awaitResult(); auth.set(null)
            val result = c.stopForSignOut(context).awaitResult() as CommandResult.Applied
            assertTrue(result.value.stopPersisted)
            assertFalse(result.value.restartMayResume)
            assertFalse(db.settings.collectionRequested)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
            assertNull(c.state.value.context)
        }
    }

    @Test fun logoutBothFailuresRemainDistinguishableFromAuthenticationEnding() = runBlocking {
        fixture { c, _, guards, queue, auth ->
            c.requestStart(context).awaitResult(); guards.fail = { true }; queue.close(); auth.set(null)
            val result = c.stopForSignOut(context).awaitResult() as CommandResult.Applied
            assertFalse(result.value.stopPersisted)
            assertTrue(result.value.restartMayResume)
            assertNotNull(result.value.error)
        }
    }

    @Test fun delayedOldBlockCannotOverwriteANewerExplicitStart() = runBlocking {
        fixture { c, _, guards, _, _ ->
            c.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.BLOCK) { entered.complete(Unit); release.await() } }
            val stop = c.requestStop(context); entered.await()
            val start = c.requestStart(context)
            assertEquals(CommandResult.Superseded, stop.awaitResult())
            release.complete(Unit)
            assertTrue(start.awaitResult() is CommandResult.Applied)
            assertEquals(ResumeGuardState.ALLOW, guards.records[context.ownerUid]!!.state)
            assertNotNull(c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun stopDuringSelectionAllowDoesNotInventANewStorageFailure() = runBlocking {
        fixture { c, _, guards, _, _ ->
            c.requestStart(context).awaitResult()
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.ALLOW) { entered.complete(Unit); release.await() } }
            val selection = c.setSelectedApps(context, setOf("test.app", "test.second")); entered.await()
            val stop = c.requestStop(context)
            release.complete(Unit)
            assertTrue(selection.awaitResult() is CommandResult.Applied)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertNull(c.state.value.storageBlock)
            assertFalse(c.state.value.effectiveDesired)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
        }
    }

    @Test fun stopDuringRecoveryAllowKeepsOffAndCanStillFinishTheWriteProbe() = runBlocking {
        fixture { c, _, guards, _, _ ->
            c.requestStart(context).awaitResult()
            val error = c.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true)) as CommandResult.Applied
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.ALLOW) { entered.complete(Unit); release.await() } }
            val recovery = c.retryStorage(context, error.value.blockId); entered.await()
            val stop = c.requestStop(context)
            release.complete(Unit)
            assertTrue(recovery.awaitResult() is CommandResult.Applied)
            assertTrue(stop.awaitResult() is CommandResult.Applied)
            assertFalse(c.state.value.effectiveDesired)
            assertNull(c.state.value.storageBlock)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
        }
    }

    @Test fun failedAllowForNewSelectionClosesCaptureUntilAnExplicitVerifiedRecovery() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult()
            guards.fail = { it.state == ResumeGuardState.ALLOW }
            assertTrue(c.setSelectedApps(context, setOf("test.app", "test.second")).awaitResult() is CommandResult.Failed)
            assertNull(c.tryAcquirePermit("test.app"))
            assertEquals(db.settings, (c.state.value.settings as LoadState.Content).value)
            val error = checkNotNull(c.state.value.storageBlock)
            guards.fail = { false }
            assertTrue(c.retryStorage(context, error.blockId).awaitResult() is CommandResult.Applied)
            assertEquals(db.settings.controlRevision, guards.records[context.ownerUid]!!.controlRevision)
            assertNotNull(c.tryAcquirePermit("test.second"))
        }
    }

    @Test fun selectionDuringEnvironmentFailureCannotLeaveAnOnRevisionWithoutProtection() = runBlocking {
        val access = object : NotificationAccessPort {
            var reads = 0
            override fun readAccessState(): AccessSnapshot = if (++reads == 1) AccessSnapshot(true) else error("synthetic lookup failure")
            override fun openAccessSettings(): CommandResult<Unit> = error("No screen input")
        }
        fixture(access) { c, db, _, _, _ ->
            c.requestStart(context).awaitResult()
            assertTrue(c.refreshEnvironment(context).awaitResult() is CommandResult.Failed)
            assertTrue(c.setSelectedApps(context, setOf("test.app", "test.second")).awaitResult() is CommandResult.Failed)
            assertEquals(db.settings, (c.state.value.settings as LoadState.Content).value)
            assertNotNull(c.state.value.storageBlock)
            assertNull(c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun lateStorageFailureSharesThePendingStopBlockWithoutLosingProtection() = runBlocking {
        fixture { c, db, guards, _, _ ->
            c.requestStart(context).awaitResult(); db.failStop = true
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            guards.beforeWrite = { if (it.state == ResumeGuardState.BLOCK) { entered.complete(Unit); release.await() } }
            val stop = c.requestStop(context); entered.await()
            c.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true))
            release.complete(Unit)
            assertTrue(stop.awaitResult() is CommandResult.Failed)
            assertFalse(c.state.value.controlWriteError!!.restartMayResume)
            assertEquals(ResumeGuardState.BLOCK, guards.records[context.ownerUid]!!.state)
        }
    }
}
