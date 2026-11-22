package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.*
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomProcessRestoreTest {
    private val user = UserContext("synthetic-process-restore", "synthetic-context")
    private val access = object : NotificationAccessPort {
        override fun readAccessState() = AccessSnapshot(true)
        override fun openAccessSettings(): CommandResult<Unit> = error("No screen input")
    }

    private inner class Fixture : AutoCloseable {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(app.noBackupFilesDir, "restore-test-${UUID.randomUUID()}")
        val db = DatabaseFixtures(app)
        val scopes = mutableListOf<CoroutineScope>()
        val queues = mutableListOf<SerialCommandQueue>()
        val guards = mutableListOf<AtomicFileResumeGuardStore>()
        fun coordinator(): CollectionCoordinator {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
            val queue = SerialCommandQueue(scope).also { queues += it }
            val dao = db.database.preferencesDao()
            val guard = AtomicFileResumeGuardStore({ directory }).also { guards += it }
            return CollectionCoordinator(RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao), app.packageName,
                access, scope, UnusedPostedStore, guard) { user }
                .also { it.listenerConnectionChanged(true) }
        }
        suspend fun stopRuntime() {
            queues.forEach { it.close() }
            scopes.forEach { it.coroutineContext[Job]!!.cancelAndJoin() }
        }
        suspend fun seed() = withContext(Dispatchers.IO) {
            db.insert(UserPreferencesEntity(user.ownerUid, true, 7, 4, 5, 10, 15))
            db.insert(UserPreferencesEntity("synthetic-other", true, 12))
            db.insert(AppPreferencesEntity(user.ownerUid, "test.app", true, "synthetic app"))
            db.insert(KeywordRuleEntity(user.ownerUid, "synthetic-key", "Phrase", "phrase"))
            db.insert(DatabaseFixtures.waitingRecord(ownerUid = user.ownerUid))
        }
        override fun close() {
            db.close()
            check(directory.canonicalFile.parentFile == app.noBackupFilesDir.canonicalFile)
            check(directory.name.startsWith("restore-test-"))
            directory.deleteRecursively()
        }
    }

    private suspend fun fixture(block: suspend (Fixture) -> Unit) {
        val f = Fixture()
        try { withTimeout(15_000) { f.seed(); block(f) } } finally { f.stopRuntime(); f.close() }
    }

    @Test fun preservedRoomOnAndAtomicAllowRestoreAcrossRuntimeRecreation() = runBlocking {
        fixture { f ->
            val first = f.coordinator()
            first.attachContext(user, SessionEntryReason.SIGN_IN).awaitResult()
            assertTrue(first.requestStart(user).awaitResult() is CommandResult.Applied)
            val oldSegment = first.state.value.activeSessionId
            val before = f.db.database.preferencesDao().readSnapshot(user.ownerUid)
            f.stopRuntime()
            val second = f.coordinator()
            assertTrue(second.attachContext(user, SessionEntryReason.PROCESS_RESTORE).awaitResult() is CommandResult.Applied)
            assertTrue(second.state.value.effectiveDesired)
            assertNotNull(second.tryAcquirePermit("test.app"))
            assertNotEquals(oldSegment, second.state.value.activeSessionId)
            assertEquals(before, f.db.database.preferencesDao().readSnapshot(user.ownerUid))
            assertEquals(1L, withContext(Dispatchers.IO) { f.db.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", user.ownerUid) })
        }
    }

    @Test fun missingGuardKeepsStoredOnAndRulesButDoesNotAutomaticallyCollect() = runBlocking {
        fixture { f ->
            val before = f.db.database.preferencesDao().readSnapshot(user.ownerUid)
            val other = f.db.database.preferencesDao().readSnapshot("synthetic-other")
            val c = f.coordinator()
            c.attachContext(user, SessionEntryReason.PROCESS_RESTORE).awaitResult()
            assertFalse(c.state.value.effectiveDesired)
            assertEquals(before, f.db.database.preferencesDao().readSnapshot(user.ownerUid))
            assertEquals(other, f.db.database.preferencesDao().readSnapshot("synthetic-other"))
            assertTrue(c.requestStart(user).awaitResult() is CommandResult.Applied)
            assertNotNull(c.tryAcquirePermit("test.app"))
        }
    }

    @Test fun directAuthenticationDisablesStoredOnEvenWithAValidAllow() = runBlocking {
        fixture { f ->
            val guard = AtomicFileResumeGuardStore({ f.directory })
            guard.writeIfCurrent(ResumeGuardRecord(1, user.ownerUid, ResumeGuardState.ALLOW, 7, "synthetic-stored")) { true }
            val c = f.coordinator()
            c.attachContext(user, SessionEntryReason.SIGN_UP).awaitResult()
            assertFalse(c.state.value.effectiveDesired)
            assertFalse(f.db.database.preferencesDao().readSnapshot(user.ownerUid)!!.user.collectionRequested)
            withTimeout(3000) { while ((f.guards.last().read(user.ownerUid) as? ResumeGuardRead.Found)?.record?.state != ResumeGuardState.BLOCK) yield() }
        }
    }

    @Test fun restoreReaderLeavesExistingDataUntouchedAndCreatesOnlyANewDefaultUser() = runBlocking {
        fixture { f ->
            val dao = f.db.database.preferencesDao()
            val before = dao.readSnapshot(user.ownerUid)
            val store = RoomCollectionPreparationStore(dao)
            assertTrue(store.readForRestore(user.ownerUid).collectionRequested)
            assertEquals(before, dao.readSnapshot(user.ownerUid))
            val new = store.readForRestore("synthetic-new")
            assertFalse(new.collectionRequested)
            assertTrue(new.selectedPackages.isEmpty())
            assertEquals(0L, new.controlRevision)
        }
    }
}
