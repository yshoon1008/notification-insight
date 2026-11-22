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
class RoomPostedCaptureTest {
    private lateinit var fixture: DatabaseFixtures
    private lateinit var store: RoomPostedNotificationStore
    private val uid = "synthetic-a"
    private val id = "synthetic-record"
    private fun event(title: String? = "synthetic title", body: String? = null, category: String? = null, at: Long = 1_000) =
        PostedObservation("synthetic-key", "test.app", "synthetic label", title, body, false, false, at, 100, category)
    private fun write(first: Boolean, observation: PostedObservation = event(), recordId: String = id, owner: String = uid) =
        PostedRecordWrite(RecordRef(owner, recordId), first, observation, 1)
    private suspend fun row(recordId: String = id) = fixture.database.notificationProjectionDao().findById(uid, recordId)?.record

    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(UserPreferencesEntity(uid))
        fixture.insert(UserPreferencesEntity("synthetic-b"))
        store = RoomPostedNotificationStore(fixture.database.notificationWriteDao())
    }
    @After fun close() = fixture.close()

    @Test fun insertsPreserveMissingTextAndCategoryAndExcludeOnlyTheTwoTypes(): Unit = runBlocking {
        assertEquals(PostedWriteResult.INSERTED, store.writePosted(write(true, event(null, null, "unknown-category"))))
        val first = row()!!
        assertNull(first.title)
        assertNull(first.body)
        assertEquals("unknown-category", first.notificationCategory)
        assertEquals(1L, first.contentVersion)
        assertEquals(0L, first.analysisGeneration)
        assertEquals(AnalysisStatus.WAITING, first.analysisStatus)
        assertEquals(first.firstObservedAt, first.lastContentUpdatedAt)
        store.writePosted(write(true, event("(광고) synthetic title"), "advertisement"))
        assertEquals(AnalysisStatus.WAITING, row("advertisement")!!.analysisStatus)
        for ((recordId, excluded) in listOf("summary" to event().copy(isGroupSummary = true), "ongoing" to event().copy(isOngoing = true), "both" to event().copy(isGroupSummary = true, isOngoing = true))) {
            store.writePosted(write(true, excluded, recordId))
            assertEquals(AnalysisStatus.EXCLUDED, row(recordId)!!.analysisStatus)
        }
        assertEquals(5L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
    }

    @Test fun contentChangeInvalidatesOnlyAutomaticFieldsAndPreservesManualAndRemovalData(): Unit = runBlocking {
        val original = DatabaseFixtures.scoredRecord(uid, id).copy(
            systemNotificationKey = "synthetic-key", packageName = "test.app", userImportance = UserImportance.IMPORTANT,
            removedObservedAt = 1_500, removalReason = 1, removalElapsedMs = 500,
        )
        fixture.insert(original)
        store.writePosted(write(false, event("changed title", "changed body", "event", 2_000)))
        val updated = row()!!
        assertEquals(2L, updated.contentVersion)
        assertEquals(original.analysisGeneration + 1, updated.analysisGeneration)
        assertEquals(AnalysisStatus.WAITING, updated.analysisStatus)
        assertEquals(original.firstObservedAt, updated.firstObservedAt)
        assertEquals(2_000L, updated.lastContentUpdatedAt)
        assertEquals(UserImportance.IMPORTANT, updated.userImportance)
        assertEquals(original.removedObservedAt, updated.removedObservedAt)
        assertEquals(original.removalReason, updated.removalReason)
        assertEquals(original.removalElapsedMs, updated.removalElapsedMs)
        listOf(updated.analysisContentVersion, updated.analysisRulesRevision, updated.analysisAlgorithmVersion,
            updated.analysisDecisionRule, updated.analysisScore, updated.autoImportance, updated.analysisAppImportance,
            updated.analysisReasonJson, updated.analysisErrorCode).forEach { assertNull(it) }
    }

    @Test fun identicalSnapshotAndLabelOnlyChangesPreserveAnalysisAndObservationTimes(): Unit = runBlocking {
        val original = DatabaseFixtures.scoredRecord(uid, id).copy(systemNotificationKey = "synthetic-key", packageName = "test.app", appLabel = "old label")
        fixture.insert(original)
        val renamed = event(original.title, original.body, original.notificationCategory, 9_000).copy(appLabel = "new label")
        assertEquals(PostedWriteResult.UPDATED, store.writePosted(write(false, renamed)))
        assertEquals(original.copy(appLabel = "new label"), row())
        assertEquals(PostedWriteResult.UNCHANGED, store.writePosted(write(false, renamed.copy(observedAt = 10_000))))
        assertEquals(original.copy(appLabel = "new label"), row())
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
    }

    @Test fun categoryAndAnalysisEligibilityChangeVersionsButEquivalentExcludedFlagsDoNot(): Unit = runBlocking {
        store.writePosted(write(true))
        store.writePosted(write(false, event(category = "msg", at = 2_000)))
        assertEquals(2L, row()!!.contentVersion)
        store.writePosted(write(false, event(category = "msg", at = 3_000).copy(isGroupSummary = true)))
        val excluded = row()!!
        assertEquals(AnalysisStatus.EXCLUDED, excluded.analysisStatus)
        assertEquals(3L, excluded.contentVersion)
        store.writePosted(write(false, event(category = "msg", at = 4_000).copy(isOngoing = true)))
        val switched = row()!!
        assertEquals(excluded.contentVersion, switched.contentVersion)
        assertEquals(excluded.analysisGeneration, switched.analysisGeneration)
        assertEquals(excluded.lastContentUpdatedAt, switched.lastContentUpdatedAt)
        assertFalse(switched.isGroupSummary)
        assertTrue(switched.isOngoing)
    }

    @Test fun missingOrForeignUpdateTargetsAreNeverInsertedAndSourceMismatchIsRejected(): Unit = runBlocking {
        assertEquals(PostedWriteResult.NOT_FOUND, store.writePosted(write(false)))
        store.writePosted(write(true))
        assertEquals(PostedWriteResult.NOT_FOUND, store.writePosted(write(false, owner = "synthetic-b")))
        val before = row()
        try {
            store.writePosted(write(false, event().copy(systemKey = "another-key")))
            fail("An active mapping must not be attached to another source")
        } catch (failure: PostedWriteException) {
            assertEquals(AppError(AppCode.DATA_INVALID, false), failure.error)
        }
        assertEquals(before, row())
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", "synthetic-b"))
        fixture.sqlite.execSQL("DELETE FROM notification_records WHERE owner_uid=? AND record_id=?", arrayOf(uid, id))
        assertEquals(PostedWriteResult.NOT_FOUND, store.writePosted(write(false, event("late update"))))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
    }

    @Test fun insertCollisionAndTransactionFailureDoNotReplaceOrPartiallyClearTheRow(): Unit = runBlocking {
        val original = DatabaseFixtures.scoredRecord(uid, id).copy(systemNotificationKey = "synthetic-key", packageName = "test.app", userImportance = UserImportance.IMPORTANT)
        fixture.insert(original)
        try {
            store.writePosted(write(true, event("collision")))
            fail("INSERT must abort on collision")
        } catch (failure: PostedWriteException) {
            assertEquals(AppCode.WRITE_FAILED, failure.error.code)
            assertNull(failure.cause)
        }
        assertEquals(original, row())
        fixture.sqlite.execSQL("CREATE TRIGGER synthetic_post_failure BEFORE UPDATE ON notification_records BEGIN SELECT RAISE(ABORT, 'synthetic write failure'); END")
        try {
            store.writePosted(write(false, event("changed")))
            fail("A failed content transaction must roll back")
        } catch (failure: PostedWriteException) {
            assertEquals(AppCode.WRITE_FAILED, failure.error.code)
        }
        assertEquals(original, row())
    }

    @Test fun overflowFailsBeforeAnyContentOrAnalysisMutation(): Unit = runBlocking {
        val original = DatabaseFixtures.scoredRecord(uid, id).copy(systemNotificationKey = "synthetic-key", packageName = "test.app", contentVersion = Long.MAX_VALUE)
        fixture.insert(original)
        try {
            store.writePosted(write(false, event("changed")))
            fail("Content version must not wrap")
        } catch (failure: PostedWriteException) {
            assertEquals(AppError(AppCode.DATA_INVALID, false), failure.error)
        }
        assertEquals(original, row())
    }

    @Test fun coordinatorPersistsInAdmissionOrderWithOneRecordAndOriginalFirstObservation(): Unit = runBlocking {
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
                val first = coordinator.offerPosted(permit, event()) as CaptureReceipt.Accepted
                val next = coordinator.offerPosted(permit, event("newer admission", at = 500)) as CaptureReceipt.Accepted
                val done = CompletableDeferred<Unit>()
                assertTrue(queue.trySubmit({ done.complete(Unit) }, {}))
                done.await()
                assertTrue(next.sequence > first.sequence)
                assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
                val recordId = fixture.sqlite.query("SELECT record_id FROM notification_records").use { cursor -> check(cursor.moveToFirst()); cursor.getString(0) }
                val saved = row(recordId)!!
                assertEquals("newer admission", saved.title)
                assertEquals(1_000L, saved.firstObservedAt)
                assertEquals(500L, saved.lastContentUpdatedAt)
                assertEquals(2L, saved.contentVersion)
                assertNull(coordinator.state.value.storageBlock)
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }
}
