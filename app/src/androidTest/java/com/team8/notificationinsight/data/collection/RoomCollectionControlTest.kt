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
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCollectionControlTest {
    private lateinit var fixture: DatabaseFixtures
    private val context = UserContext("synthetic-a", "context-a")

    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
    }

    @After fun close() = fixture.close()

    @Test fun coordinatorCommitsStartAndStopToOnlyTheAuthenticatedUid() = runBlocking {
        withTimeout(10_000) {
            fixture.insert(UserPreferencesEntity(context.ownerUid, true, 5, 8, 10, 30, 10))
            fixture.insert(AppPreferencesEntity(context.ownerUid, "test.app", true, "synthetic label"))
            fixture.insert(UserPreferencesEntity("synthetic-b", true, 7, 11, 5, 10, 15))
            val dao = fixture.database.preferencesDao()
            val before = dao.readSnapshot(context.ownerUid)!!
            val other = dao.readSnapshot("synthetic-b")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            try {
                val coordinator = CollectionCoordinator(RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao), ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore, TestResumeGuardStore()) { context }
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, false).awaitResult()
                val started = coordinator.requestStart(context).awaitResult() as CommandResult.Applied
                assertTrue(started.value.effectiveDesired)
                assertEquals(CollectionPrimaryState.WAITING_CONNECTION, started.value.primaryState)
                assertEquals(7L, dao.readSnapshot(context.ownerUid)!!.user.controlRevision)
                assertTrue(coordinator.requestStop(context).awaitResult() is CommandResult.Applied)
                assertEquals(before.copy(user = before.user.copy(collectionRequested = false, controlRevision = 8)), dao.readSnapshot(context.ownerUid))
                assertEquals(other, dao.readSnapshot("synthetic-b"))
                assertFalse(coordinator.state.value.effectiveDesired)
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }

    @Test fun staleRevisionIsAConflictAndUnchangedOffDoesNotIncrementRevision(): Unit = runBlocking {
        fixture.insert(UserPreferencesEntity(context.ownerUid, false, 3))
        fixture.insert(AppPreferencesEntity(context.ownerUid, "test.app", true))
        val store = RoomCollectionControlStore(fixture.database.preferencesDao())
        assertEquals(ControlStoreResult.Conflict, store.writeRequested(context.ownerUid, 2, true))
        assertEquals(ControlStoreResult.Saved(CollectionSettings(setOf("test.app"), false, 3)), store.writeRequested(context.ownerUid, 3, false))
        assertEquals(3L, store.readSettings(context.ownerUid).controlRevision)
    }

    @Test fun corruptOrMissingParentReturnsSafeDataErrorInsteadOfDefaults(): Unit = runBlocking {
        fixture.insert(UserPreferencesEntity(context.ownerUid, keywordPoints = 999))
        val store = RoomCollectionControlStore(fixture.database.preferencesDao())
        for (uid in listOf(context.ownerUid, "synthetic-missing")) {
            try {
                store.readSettings(uid)
                fail("Invalid settings must not become default collection settings")
            } catch (failure: CollectionControlException) {
                assertEquals(AppError(AppCode.DATA_INVALID, false), failure.error)
                assertNull(failure.cause)
                assertFalse(failure.message.orEmpty().contains(uid))
            }
        }
        assertEquals(0L, fixture.scalar("SELECT collection_requested FROM user_preferences WHERE owner_uid=?", context.ownerUid))
    }
}
