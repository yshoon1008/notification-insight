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
class RoomNotificationDeletionTest {
    private lateinit var fixture: DatabaseFixtures
    private lateinit var store: RoomPostedNotificationStore
    private val uid = "synthetic-a"
    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(UserPreferencesEntity(uid, false, 7, 9, 10, 30, 10))
        fixture.insert(UserPreferencesEntity("synthetic-b", false, 3, 5))
        fixture.insert(AppPreferencesEntity(uid, "test.app", true, "synthetic label"))
        fixture.insert(AppImportanceEntity(uid, "test.app", AppImportance.HIGH))
        fixture.insert(KeywordRuleEntity(uid, "synthetic-keyword", "Phrase", "phrase"))
        store = RoomPostedNotificationStore(fixture.database.notificationWriteDao())
    }
    @After fun close() = fixture.close()

    @Test fun singleAndAllDeletionTouchOnlyTheOwnersRecordsAndPreserveSettingsAndRules(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.scoredRecord(uid, "shared-id"))
        fixture.insert(DatabaseFixtures.waitingRecord(uid, "another-id"))
        fixture.insert(DatabaseFixtures.scoredRecord("synthetic-b", "shared-id"))
        val preferences = fixture.database.preferencesDao()
        val beforeA = preferences.readSnapshot(uid)
        val beforeB = preferences.readSnapshot("synthetic-b")
        assertEquals(1L, store.deleteRecords(uid, "shared-id"))
        assertNull(fixture.database.notificationProjectionDao().findById(uid, "shared-id"))
        assertNotNull(fixture.database.notificationProjectionDao().findById("synthetic-b", "shared-id"))
        assertEquals(1L, store.deleteRecords(uid, null))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", "synthetic-b"))
        assertEquals(beforeA, preferences.readSnapshot(uid))
        assertEquals(beforeB, preferences.readSnapshot("synthetic-b"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid=?", uid))
    }

    @Test fun absentAndLiteralIdsCannotBroadenTheDeletionScope(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.waitingRecord(uid, "kept-id"))
        assertEquals(0L, store.deleteRecords(uid, "absent"))
        assertEquals(0L, store.deleteRecords(uid, "%' OR 1=1 --"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
        assertEquals(0L, store.deleteRecords("synthetic-b", null))
        for ((owner, id) in listOf(" " to null, uid to " ")) {
            try {
                store.deleteRecords(owner, id)
                fail("Blank deletion scope must be rejected")
            } catch (failure: PostedWriteException) {
                assertEquals(AppError(AppCode.DATA_INVALID, false), failure.error)
            }
        }
    }

    @Test fun failedAllDeletionRollsBackAndDoesNotReportAPartialCount(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.waitingRecord(uid, "a-record"))
        fixture.insert(DatabaseFixtures.waitingRecord(uid, "fail-record"))
        fixture.sqlite.execSQL("CREATE TRIGGER synthetic_delete_failure BEFORE DELETE ON notification_records WHEN OLD.record_id = 'fail-record' BEGIN SELECT RAISE(ABORT, 'synthetic deletion failure'); END")
        try {
            store.deleteRecords(uid, null)
            fail("Deletion must fail instead of returning a partial count")
        } catch (failure: PostedWriteException) {
            assertEquals(AppCode.WRITE_FAILED, failure.error.code)
            assertNull(failure.cause)
        }
        assertEquals(2L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
        fixture.sqlite.execSQL("DROP TRIGGER synthetic_delete_failure")
        assertEquals(2L, store.deleteRecords(uid, null))
    }

    private suspend fun withCoordinator(block: suspend (CollectionCoordinator, SerialCommandQueue, UserContext) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = SerialCommandQueue(scope)
        val context = UserContext(uid, "synthetic-context")
        val preferences = fixture.database.preferencesDao()
        val coordinator = CollectionCoordinator(
            RoomCollectionPreparationStore(preferences), queue, RoomCollectionControlStore(preferences),
            ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, store,
        TestResumeGuardStore()) { context }
        try {
            withTimeout(10_000) {
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, true).awaitResult()
                coordinator.requestStart(context).awaitResult()
                block(coordinator, queue, context)
            }
        } finally { queue.close(); scope.coroutineContext[Job]!!.cancelAndJoin() }
    }
    private fun post(key: String = "synthetic-key") = PostedObservation(key, "test.app", null, "synthetic title", null, false, false, 1_000, 100)
    private suspend fun drain(queue: SerialCommandQueue) {
        val done = CompletableDeferred<Unit>()
        check(queue.trySubmit({ done.complete(Unit) }, {}))
        done.await()
    }
    private fun onlyRecordId(): String = fixture.sqlite.query("SELECT record_id FROM notification_records WHERE owner_uid=?", arrayOf(uid)).use { cursor -> check(cursor.moveToFirst()); cursor.getString(0) }

    @Test fun deletedActiveKeyStaysSuppressedUntilRealRemovalThenGetsANewRecord(): Unit = runBlocking {
        withCoordinator { coordinator, queue, context ->
            val permit = checkNotNull(coordinator.tryAcquirePermit("test.app"))
            coordinator.offerPosted(permit, post())
            drain(queue)
            val oldId = onlyRecordId()
            val settings = fixture.database.preferencesDao().readSnapshot(uid)
            assertEquals(CommandResult.Applied(DeleteReceipt(1)), coordinator.deleteRecord(context, oldId).awaitResult())
            assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
            assertEquals(CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED), coordinator.offerPosted(permit, post().copy(title = "synthetic update")))
            assertEquals(CaptureReceipt.SuppressionReleased, coordinator.offerRemoved(permit, RemovedObservation("synthetic-key", "test.app", 1, 2_000, 600)))
            assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
            coordinator.offerPosted(permit, post())
            drain(queue)
            val newId = onlyRecordId()
            assertNotEquals(oldId, newId)
            assertNull(fixture.database.notificationProjectionDao().findById(uid, newId)!!.record.removalReason)
            assertEquals(settings, fixture.database.preferencesDao().readSnapshot(uid))
            assertTrue(coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun deleteAllCountsPriorQueuedInsertsAndAllowsNewKeysAfterItsBarrier(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.waitingRecord("synthetic-b", "other-record"))
        withCoordinator { coordinator, queue, context ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            queue.trySubmit({ entered.complete(Unit); release.await() }, {})
            entered.await()
            val permit = checkNotNull(coordinator.tryAcquirePermit("test.app"))
            coordinator.offerPosted(permit, post("key-a"))
            coordinator.offerPosted(permit, post("key-b"))
            val delete = coordinator.deleteAll(context)
            coordinator.offerPosted(permit, post("key-c"))
            release.complete(Unit)
            assertEquals(CommandResult.Applied(DeleteReceipt(2)), delete.awaitResult())
            drain(queue)
            assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
            val saved = fixture.database.notificationProjectionDao().findById(uid, onlyRecordId())!!.record
            assertEquals("key-c", saved.systemNotificationKey)
            assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", "synthetic-b"))
            assertTrue(coordinator.state.value.effectiveDesired)
        }
    }

    @Test fun lateUpdatesAndRemovalsOfADeletedIdNeverRecreateIt(): Unit = runBlocking {
        val ref = RecordRef(uid, "deleted-id")
        store.writePosted(PostedRecordWrite(ref, true, post(), 1))
        store.deleteRecords(uid, ref.recordId)
        assertEquals(PostedWriteResult.NOT_FOUND, store.writePosted(PostedRecordWrite(ref, false, post().copy(title = "late update"), 2)))
        assertEquals(RemovedWriteResult.NOT_FOUND, store.writeRemoved(RemovedRecordWrite(ref, RemovedObservation("synthetic-key", "test.app", 1, 2_000, 600), 500, 3)))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
    }

    @Test fun liveObservationTokensRemainStableOnReadAndCloseWithTheCurrentSegment(): Unit = runBlocking {
        withCoordinator { coordinator, queue, context ->
            val permit = checkNotNull(coordinator.tryAcquirePermit("test.app"))
            coordinator.offerPosted(permit, post())
            drain(queue)
            val first = (coordinator.readCurrent(context) as CommandResult.Applied).value
            assertEquals(1, first.activeRecords.size)
            assertEquals(100L, first.activeRecords.single().firstObservedMonotonicMillis)
            assertEquals(first, (coordinator.readCurrent(context) as CommandResult.Applied).value)
            coordinator.offerPosted(permit, post().copy(title = "updated", monotonicMillis = 500))
            drain(queue)
            assertEquals(first, (coordinator.readCurrent(context) as CommandResult.Applied).value)
            coordinator.deleteRecord(context, first.activeRecords.single().ref.recordId).awaitResult()
            val deleted = (coordinator.readCurrent(context) as CommandResult.Applied).value
            assertTrue(deleted.activeRecords.isEmpty())
            assertNotEquals(first.token, deleted.token)
            coordinator.requestStop(context).awaitResult()
            assertNull((coordinator.readCurrent(context) as CommandResult.Applied).value.token.activeSessionId)
        }
    }
}
