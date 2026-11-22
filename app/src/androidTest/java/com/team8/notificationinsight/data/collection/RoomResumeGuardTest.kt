package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomResumeGuardTest {
    private val context = UserContext("synthetic-resume-a", "synthetic-context")

    private suspend fun fixture(block: suspend (CollectionCoordinator, DatabaseFixtures, AtomicFileResumeGuardStore, SerialCommandQueue, AtomicReference<UserContext?>) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(app.noBackupFilesDir, "resume-control-test-${UUID.randomUUID()}")
        val database = DatabaseFixtures(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope)
        val auth = AtomicReference<UserContext?>(context)
        val guard = AtomicFileResumeGuardStore({ directory })
        val preferences = database.database.preferencesDao()
        try {
            withContext(Dispatchers.IO) {
                database.insert(UserPreferencesEntity(context.ownerUid))
                database.insert(UserPreferencesEntity("synthetic-resume-b", collectionRequested = true, controlRevision = 9))
                database.insert(AppPreferencesEntity(context.ownerUid, "test.app", true, "synthetic app"))
            }
            val c = CollectionCoordinator(RoomCollectionPreparationStore(preferences), queue, RoomCollectionControlStore(preferences),
                app.packageName, UnusedAccessPort, scope, UnusedPostedStore, guard, auth::get)
            withTimeout(10_000) {
                c.attachContext(context).awaitResult()
                c.environmentChanged(context, true, true).awaitResult()
                assertTrue(c.requestStart(context).awaitResult() is CommandResult.Applied)
                block(c, database, guard, queue, auth)
            }
        } finally {
            queue.close()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            database.close()
            check(directory.canonicalFile.parentFile == app.noBackupFilesDir.canonicalFile)
            check(directory.name.startsWith("resume-control-test-"))
            directory.deleteRecursively()
        }
    }

    @Test fun realRoomOnAndAtomicAllowMatchThenClosedDbQueueStillPersistsBlock() = runBlocking {
        fixture { c, database, guard, queue, _ ->
            val db = database.database.preferencesDao().readSnapshot(context.ownerUid)!!
            val allow = guard.read(context.ownerUid) as ResumeGuardRead.Found
            assertTrue(db.user.collectionRequested)
            assertEquals(db.user.controlRevision, allow.record.controlRevision)
            assertEquals(ResumeGuardState.ALLOW, allow.record.state)
            assertNotNull(c.tryAcquirePermit("test.app"))
            queue.close()
            val stop = c.requestStop(context)
            assertNull(c.tryAcquirePermit("test.app"))
            assertTrue(stop.awaitResult() is CommandResult.Failed)
            assertTrue(database.database.preferencesDao().readSnapshot(context.ownerUid)!!.user.collectionRequested)
            assertEquals(ResumeGuardState.BLOCK, (guard.read(context.ownerUid) as ResumeGuardRead.Found).record.state)
            assertFalse(c.state.value.controlWriteError!!.restartMayResume)
        }
    }

    @Test fun realLogoutOffAndBlockRemainScopedToTheOriginalUid() = runBlocking {
        fixture { c, database, guard, _, auth ->
            val other = database.database.preferencesDao().readSnapshot("synthetic-resume-b")
            auth.set(null)
            val result = c.stopForSignOut(context).awaitResult() as CommandResult.Applied
            assertTrue(result.value.stopPersisted)
            assertFalse(result.value.restartMayResume)
            assertFalse(database.database.preferencesDao().readSnapshot(context.ownerUid)!!.user.collectionRequested)
            assertEquals(other, database.database.preferencesDao().readSnapshot("synthetic-resume-b"))
            assertEquals(ResumeGuardState.BLOCK, (guard.read(context.ownerUid) as ResumeGuardRead.Found).record.state)
            assertEquals(ResumeGuardRead.Missing, guard.read("synthetic-resume-b"))
        }
    }
}
