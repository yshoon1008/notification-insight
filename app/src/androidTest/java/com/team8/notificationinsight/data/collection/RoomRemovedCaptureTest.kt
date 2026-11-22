package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
class RoomRemovedCaptureTest {
    private lateinit var fixture: DatabaseFixtures
    private lateinit var store: RoomPostedNotificationStore
    private val uid = "synthetic-a"
    private val id = "synthetic-record"
    private fun seed(recordId: String = id) = DatabaseFixtures.scoredRecord(uid, recordId).copy(
        packageName = "test.app", systemNotificationKey = "synthetic-key", userImportance = UserImportance.IMPORTANT,
    )
    private fun write(recordId: String = id, reason: Int = 1, elapsed: Long? = 500, at: Long = 2_000, owner: String = uid) =
        RemovedRecordWrite(RecordRef(owner, recordId), RemovedObservation("synthetic-key", "test.app", reason, at, 600), elapsed, 1)
    private suspend fun row(recordId: String = id) = fixture.database.notificationProjectionDao().findById(uid, recordId)!!.record
    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(UserPreferencesEntity(uid))
        fixture.insert(UserPreferencesEntity("synthetic-b"))
        store = RoomPostedNotificationStore(fixture.database.notificationWriteDao())
    }
    @After fun close() = fixture.close()

    @Test fun removalChangesOnlyItsThreeColumnsAndPreservesAllAnalysisAndManualData(): Unit = runBlocking {
        val original = seed()
        fixture.insert(original)
        assertEquals(RemovedWriteResult.UPDATED, store.writeRemoved(write()))
        assertEquals(original.copy(removedObservedAt = 2_000, removalReason = 1, removalElapsedMs = 500), row())
        val projection = fixture.database.notificationProjectionDao().findById(uid, id)!!
        assertEquals(ReactionState.CLICK, projection.reactionState)
        assertTrue(projection.hasValidRemovalElapsed)
    }

    @Test fun allReasonsAndExcludedTypesKeepTheirRawReasonAndElapsedTime(): Unit = runBlocking {
        for (reason in listOf(1, 2, 3, 999)) {
            val recordId = "synthetic-$reason"
            fixture.insert(DatabaseFixtures.waitingRecord(uid, recordId).copy(
                packageName = "test.app", systemNotificationKey = "synthetic-key", isOngoing = true, analysisStatus = AnalysisStatus.EXCLUDED,
            ))
            store.writeRemoved(write(recordId, reason))
            val projection = fixture.database.notificationProjectionDao().findById(uid, recordId)!!
            assertEquals(reason, projection.record.removalReason)
            assertEquals(500L, projection.record.removalElapsedMs)
            assertEquals(AnalysisStatus.EXCLUDED, projection.record.analysisStatus)
            assertEquals(when (reason) { 1 -> ReactionState.CLICK; 2, 3 -> ReactionState.DISMISSED; else -> ReactionState.OTHER }, projection.reactionState)
        }
    }

    @Test fun duplicateRemovalCannotReplaceOrBackfillTheFirstObservation(): Unit = runBlocking {
        fixture.insert(seed())
        store.writeRemoved(write(elapsed = null))
        val first = row()
        assertEquals(RemovedWriteResult.ALREADY_REMOVED, store.writeRemoved(write(reason = 3, elapsed = 9_000, at = 99_000)))
        assertEquals(first, row())
        assertNull(row().removalElapsedMs)
        assertEquals(1, row().removalReason)
    }

    @Test fun missingForeignOrMismatchedSourceNeverCreatesOrChangesARecord(): Unit = runBlocking {
        assertEquals(RemovedWriteResult.NOT_FOUND, store.writeRemoved(write()))
        val original = seed()
        fixture.insert(original)
        assertEquals(RemovedWriteResult.NOT_FOUND, store.writeRemoved(write(owner = "synthetic-b")))
        try {
            val bad = write()
            store.writeRemoved(bad.copy(observation = bad.observation.copy(systemKey = "another-key")))
            fail("Removal source must match the original record")
        } catch (failure: PostedWriteException) {
            assertEquals(AppError(AppCode.DATA_INVALID, false), failure.error)
        }
        assertEquals(original, row())
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", "synthetic-b"))
        fixture.sqlite.execSQL("DELETE FROM notification_records WHERE owner_uid=? AND record_id=?", arrayOf(uid, id))
        assertEquals(RemovedWriteResult.NOT_FOUND, store.writeRemoved(write()))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
    }

    @Test fun writeFailureAndInvalidElapsedDoNotPartiallyConfirmRemoval(): Unit = runBlocking {
        val original = seed()
        fixture.insert(original)
        try {
            store.writeRemoved(write(elapsed = -1))
            fail("Negative elapsed time is invalid")
        } catch (failure: PostedWriteException) {
            assertEquals(AppCode.DATA_INVALID, failure.error.code)
        }
        assertEquals(original, row())
        fixture.sqlite.execSQL("CREATE TRIGGER synthetic_remove_failure BEFORE UPDATE ON notification_records BEGIN SELECT RAISE(ABORT, 'synthetic removal failure'); END")
        try {
            store.writeRemoved(write())
            fail("Removal transaction must fail")
        } catch (failure: PostedWriteException) {
            assertEquals(AppCode.WRITE_FAILED, failure.error.code)
            assertNull(failure.cause)
        }
        assertEquals(original, row())
    }

    @Test fun unknownElapsedIsNullAndZeroElapsedIsValidWithoutChangingReactionCounts(): Unit = runBlocking {
        for ((recordId, elapsed) in listOf("unknown" to null, "zero" to 0L)) {
            fixture.insert(seed(recordId))
            store.writeRemoved(write(recordId, elapsed = elapsed))
            val projection = fixture.database.notificationProjectionDao().findById(uid, recordId)!!
            assertEquals(elapsed, projection.record.removalElapsedMs)
            assertEquals(ReactionState.CLICK, projection.reactionState)
            assertEquals(elapsed != null, projection.hasValidRemovalElapsed)
        }
    }

    @Test fun coordinatorStoresFirstLifetimeRemovalAndCreatesAFreshRepostedRecord(): Unit = runBlocking {
        withTimeout(10_000) {
            fixture.insert(AppPreferencesEntity(uid, "test.app", true))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            val context = UserContext(uid, "synthetic-context")
            try {
                val dao = fixture.database.preferencesDao()
                val coordinator = CollectionCoordinator(
                    RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao),
                    ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, store,
                TestResumeGuardStore()) { context }
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, true).awaitResult()
                coordinator.requestStart(context).awaitResult()
                val permit = checkNotNull(coordinator.tryAcquirePermit("test.app"))
                val original = PostedObservation("synthetic-key", "test.app", null, "synthetic first", null, false, false, 1_000, 100)
                coordinator.offerPosted(permit, original)
                coordinator.offerPosted(permit, original.copy(title = "synthetic updated", observedAt = 1_500, monotonicMillis = 400))
                val removed = coordinator.offerRemoved(permit, RemovedObservation("synthetic-key", "test.app", 999, 900, 600)) as CaptureReceipt.Accepted
                val reposted = coordinator.offerPosted(permit, original.copy(observedAt = 3_000, monotonicMillis = 900)) as CaptureReceipt.Accepted
                val done = CompletableDeferred<Unit>()
                assertTrue(queue.trySubmit({ done.complete(Unit) }, {}))
                done.await()
                assertTrue(reposted.sequence > removed.sequence)
                val ids = fixture.sqlite.query("SELECT record_id FROM notification_records").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
                val records = ids.map { row(it) }
                assertEquals(2, records.size)
                val first = records.single { it.firstObservedAt == 1_000L }
                assertEquals("synthetic updated", first.title)
                assertEquals(900L, first.removedObservedAt)
                assertEquals(999, first.removalReason)
                assertEquals(500L, first.removalElapsedMs)
                val next = records.single { it.firstObservedAt == 3_000L }
                assertNotEquals(first.recordId, next.recordId)
                assertNull(next.removedObservedAt)
                assertNull(next.removalReason)
                assertNull(next.removalElapsedMs)
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }
}
