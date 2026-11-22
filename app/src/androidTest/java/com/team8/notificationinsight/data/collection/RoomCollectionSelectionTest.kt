package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.*
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCollectionSelectionTest {
    private lateinit var fixture: DatabaseFixtures
    private val context = UserContext("synthetic-a", "context-a")

    @Before fun setUp() { fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>()) }
    @After fun close() = fixture.close()

    @Test fun lastDeselectionCommitsOffAndPreservesCachedLabelsRulesRecordsAndOtherUid() = runBlocking {
        withTimeout(10_000) {
            val uid = context.ownerUid
            fixture.insert(UserPreferencesEntity(uid, false, 4, 9, 10, 30, 10))
            fixture.insert(AppPreferencesEntity(uid, "test.a", true, "synthetic A"))
            fixture.insert(AppPreferencesEntity(uid, "test.b", true, "synthetic B"))
            fixture.insert(AppImportanceEntity(uid, "test.a", AppImportance.HIGH))
            fixture.insert(KeywordRuleEntity(uid, "synthetic-key", "Phrase", "phrase"))
            fixture.insert(DatabaseFixtures.waitingRecord(ownerUid = uid))
            fixture.insert(UserPreferencesEntity("synthetic-b", true, 7, 11, 5, 10, 15))
            val dao = fixture.database.preferencesDao()
            val before = dao.readSnapshot(uid)!!
            val other = dao.readSnapshot("synthetic-b")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            try {
                val coordinator = CollectionCoordinator(RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao), ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore, TestResumeGuardStore()) { context }
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, false).awaitResult()
                coordinator.requestStart(context).awaitResult()
                coordinator.setSelectedApps(context, setOf("test.b")).awaitResult()
                assertTrue(coordinator.state.value.effectiveDesired)
                val save = coordinator.setSelectedApps(context, emptySet())
                assertFalse(coordinator.state.value.effectiveDesired)
                assertTrue(save.awaitResult() is CommandResult.Applied)
                val saved = dao.readSnapshot(uid)!!
                assertEquals(before.user.copy(collectionRequested = false, controlRevision = 7), saved.user)
                assertEquals(before.applications.map { it.copy(collectionEnabled = false) }, saved.applications)
                assertEquals(before.appImportance, saved.appImportance)
                assertEquals(other, dao.readSnapshot("synthetic-b"))
                assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid=?", uid))
                assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
                assertEquals(CollectionPrimaryState.APPS_REQUIRED, coordinator.state.value.primaryState)
                coordinator.setSelectedApps(context, setOf("test.a")).awaitResult()
                assertFalse(coordinator.state.value.effectiveDesired)
                assertFalse(dao.readSnapshot(uid)!!.user.collectionRequested)
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }

    @Test fun staleRevisionAndUnchangedSelectionDoNotAlterStoredSelection(): Unit = runBlocking {
        fixture.insert(UserPreferencesEntity(context.ownerUid, true, 3))
        fixture.insert(AppPreferencesEntity(context.ownerUid, "test.unlisted", true, "synthetic label"))
        val store = RoomCollectionControlStore(fixture.database.preferencesDao())
        assertEquals(ControlStoreResult.Conflict, store.writeSelected(context.ownerUid, 2, emptySet()))
        val expected = CollectionSettings(setOf("test.unlisted"), true, 3)
        assertEquals(ControlStoreResult.Saved(expected), store.writeSelected(context.ownerUid, 3, setOf("test.unlisted")))
        assertEquals(expected, store.readSettings(context.ownerUid))
        assertEquals(ControlStoreResult.Saved(CollectionSettings(emptySet(), false, 4)), store.writeSelected(context.ownerUid, 3, emptySet()))
    }

    @Test fun lastDeselectionFailureRollsBackBothSelectionAndOff(): Unit = runBlocking {
        fixture.insert(UserPreferencesEntity(context.ownerUid, true, Long.MAX_VALUE))
        fixture.insert(AppPreferencesEntity(context.ownerUid, "test.a", true, "synthetic label"))
        val dao = fixture.database.preferencesDao()
        val before = dao.readSnapshot(context.ownerUid)
        val store = RoomCollectionControlStore(dao)
        try {
            store.writeSelected(context.ownerUid, Long.MAX_VALUE, emptySet())
            fail("Revision overflow must not commit a partial selection")
        } catch (failure: CollectionControlException) {
            assertEquals(AppError(AppCode.WRITE_FAILED, true), failure.error)
            assertNull(failure.cause)
        }
        assertEquals(before, dao.readSnapshot(context.ownerUid))
    }
}
