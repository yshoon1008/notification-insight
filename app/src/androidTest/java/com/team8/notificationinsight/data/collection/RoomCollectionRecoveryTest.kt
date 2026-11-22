package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.CollectionController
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
class RoomCollectionRecoveryTest {
    private lateinit var fixture: DatabaseFixtures
    private val context = UserContext("synthetic-a", "context-a")
    @Before fun setUp() { fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>()) }
    @After fun close() = fixture.close()

    @Test fun writeProbePreservesAllSettingsVersionsAndOtherUidEvenAtMaxRevision(): Unit = runBlocking {
        val uid = context.ownerUid
        fixture.insert(UserPreferencesEntity(uid, true, Long.MAX_VALUE, 9, 10, 30, 10))
        fixture.insert(AppPreferencesEntity(uid, "test.app", true, "synthetic label"))
        fixture.insert(AppImportanceEntity(uid, "test.app", AppImportance.HIGH))
        fixture.insert(KeywordRuleEntity(uid, "synthetic-key", "Phrase", "phrase"))
        fixture.insert(DatabaseFixtures.waitingRecord(ownerUid = uid))
        fixture.insert(UserPreferencesEntity("synthetic-b", true, 7, 8))
        val dao = fixture.database.preferencesDao()
        val before = dao.readSnapshot(uid)!!
        val other = dao.readSnapshot("synthetic-b")
        val verified = RoomCollectionControlStore(dao).verifyStorage(uid)
        assertEquals(CollectionSettings(setOf("test.app"), true, Long.MAX_VALUE), verified)
        assertEquals(before, dao.readSnapshot(uid))
        assertEquals(other, dao.readSnapshot("synthetic-b"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid=?", uid))
    }

    @Test fun successfulReadsCannotHideAWriteFailureAndRetryDoesNotRewriteSettings(): Unit = runBlocking {
        fixture.insert(UserPreferencesEntity(context.ownerUid, true, 3))
        fixture.insert(AppPreferencesEntity(context.ownerUid, "test.app", true))
        val dao = fixture.database.preferencesDao()
        val before = dao.readSnapshot(context.ownerUid)
        val store = RoomCollectionControlStore(dao)
        fixture.sqlite.execSQL("CREATE TRIGGER synthetic_fail_recovery BEFORE UPDATE ON user_preferences BEGIN SELECT RAISE(ABORT, 'synthetic write failure'); END")
        assertNotNull(dao.readSnapshot(context.ownerUid))
        try {
            store.verifyStorage(context.ownerUid)
            fail("SELECT success is not proof that writes can commit")
        } catch (failure: CollectionControlException) {
            assertEquals(AppError(AppCode.WRITE_FAILED, true), failure.error)
            assertNull(failure.cause)
        }
        assertEquals(before, dao.readSnapshot(context.ownerUid))
        fixture.sqlite.execSQL("DROP TRIGGER synthetic_fail_recovery")
        assertEquals(CollectionSettings(setOf("test.app"), true, 3), store.verifyStorage(context.ownerUid))
        assertEquals(before, dao.readSnapshot(context.ownerUid))
    }

    @Test fun controllerRecoveryNeverReplaysOnOrChangesAStoppedUsersIntent() = runBlocking {
        withTimeout(10_000) {
            fixture.insert(UserPreferencesEntity(context.ownerUid))
            fixture.insert(AppPreferencesEntity(context.ownerUid, "test.app", true))
            val dao = fixture.database.preferencesDao()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            try {
                val coordinator = CollectionCoordinator(
                    RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao),
                    ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore,
                TestResumeGuardStore()) { context }
                val controller: CollectionController = coordinator
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, false).awaitResult()
                controller.requestStart(context).awaitResult()
                val on = dao.readSnapshot(context.ownerUid)
                val first = (coordinator.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true)) as CommandResult.Applied).value
                assertTrue(controller.retryStorage(context, first.blockId).awaitResult() is CommandResult.Applied)
                assertEquals(on, dao.readSnapshot(context.ownerUid))
                assertNull(controller.state.value.storageBlock)
                assertTrue(controller.state.value.effectiveDesired)
                controller.requestStop(context).awaitResult()
                val off = dao.readSnapshot(context.ownerUid)
                val late = (coordinator.reportStorageFailure(context, AppError(AppCode.WRITE_FAILED, true)) as CommandResult.Applied).value
                controller.retryStorage(context, late.blockId).awaitResult()
                assertEquals(off, dao.readSnapshot(context.ownerUid))
                assertFalse(controller.state.value.effectiveDesired)
                assertEquals(CollectionPrimaryState.STOPPED, controller.state.value.primaryState)
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }
}
