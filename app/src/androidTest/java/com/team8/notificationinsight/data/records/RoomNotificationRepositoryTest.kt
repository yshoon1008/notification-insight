package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.data.collection.TestResumeGuardStore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.collection.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.data.rules.RuleCommands
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomNotificationRepositoryTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private lateinit var fixture: DatabaseFixtures
    private lateinit var scope: CoroutineScope
    private lateinit var queue: SerialCommandQueue
    private lateinit var auth: MutableStateFlow<UserContext?>
    private lateinit var records: RoomNotificationRepository

    @Before fun setUp(): Unit = runBlocking {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(UserPreferencesEntity(a.ownerUid, false, 7, 9))
        fixture.insert(UserPreferencesEntity(b.ownerUid, false, 2, 3))
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        queue = SerialCommandQueue(scope)
        auth = MutableStateFlow(a)
        val database = fixture.database
        val calendar = object : CalendarRefreshSource {
            override fun observe() = flowOf(CalendarContext("2026-11-21", "UTC", 1))
            override fun refreshNow() = Unit
        }
        val access = object : NotificationAccessPort {
            override fun readAccessState(): AccessSnapshot = error("No OS access in storage tests")
            override fun openAccessSettings(): CommandResult<Unit> = error("No settings access")
        }
        val coordinator = CollectionCoordinator(RoomCollectionPreparationStore(database.preferencesDao()), queue,
            RoomCollectionControlStore(database.preferencesDao()), "test.own.app", access, scope,
            RoomPostedNotificationStore(database.notificationWriteDao()), TestResumeGuardStore()) { auth.value }
        withTimeout(10_000) { assertTrue(coordinator.attachContext(a).awaitResult() is CommandResult.Applied) }
        val analysis = object : AnalysisController {
            override val failure = MutableStateFlow<AnalysisIssue?>(null)
            override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> =
                error("Manual judgment and deletion must not start analysis")
        }
        records = RoomNotificationRepository(RoomRecordReader(database.notificationProjectionDao(), calendar, { auth.value }, auth),
            database.notificationWriteDao(), RuleCommands(queue, { auth.value }, auth), coordinator, analysis)
    }

    @After fun close(): Unit = runBlocking {
        queue.close()
        scope.coroutineContext[Job]!!.cancelAndJoin()
        fixture.close()
    }

    @Test fun manualChangeTouchesOnlyItsColumnAndClearRestoresTheStoredAutomaticResult(): Unit = runBlocking {
        val original = DatabaseFixtures.scoredRecord(a.ownerUid).copy(removedObservedAt = 2_000, removalReason = 1, removalElapsedMs = 1_000)
        fixture.insert(original)
        val settings = fixture.database.preferencesDao().readSnapshot(a.ownerUid)
        assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, original.recordId, UserImportance.NORMAL).awaitResult())
        val changed = fixture.database.notificationProjectionDao().findById(a.ownerUid, original.recordId)!!
        assertEquals(original.copy(userImportance = UserImportance.NORMAL), changed.record)
        assertEquals(AutoImportance.NORMAL, changed.effectiveImportance)
        assertEquals(settings, fixture.database.preferencesDao().readSnapshot(a.ownerUid))
        assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, original.recordId, null).awaitResult())
        assertEquals(original, fixture.database.notificationProjectionDao().findById(a.ownerUid, original.recordId)!!.record)
        assertEquals(AutoImportance.IMPORTANT, detail(original.recordId)!!.finalImportance)
    }

    @Test fun excludedNotificationCanBeManuallyArchivedWithoutCreatingAnAutomaticJudgment(): Unit = runBlocking {
        val row = DatabaseFixtures.waitingRecord(a.ownerUid).copy(isOngoing = true, analysisStatus = AnalysisStatus.EXCLUDED)
        fixture.insert(row)
        assertTrue(list(FinalFilter.IMPORTANT).isEmpty())
        assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, row.recordId, UserImportance.IMPORTANT).awaitResult())
        assertEquals(listOf(row.recordId), list(FinalFilter.IMPORTANT).map { it.ref.recordId })
        assertNull(detail(row.recordId)!!.validAutomaticAnalysis)
        assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, row.recordId, null).awaitResult())
        assertNull(detail(row.recordId)!!.finalImportance)
        assertTrue(list(FinalFilter.IMPORTANT).isEmpty())
    }

    @Test fun clearingAnOverrideDoesNotTurnAnOutdatedAutomaticResultIntoNormalOrImportant(): Unit = runBlocking {
        val row = DatabaseFixtures.scoredRecord(a.ownerUid).copy(contentVersion = 2, userImportance = UserImportance.IMPORTANT)
        fixture.insert(row)
        assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, row.recordId, null).awaitResult())
        assertNull(detail(row.recordId)!!.finalImportance)
        assertTrue(list(FinalFilter.IMPORTANT).isEmpty())
        assertTrue(list(FinalFilter.NORMAL).isEmpty())
        assertEquals(1, list(FinalFilter.UNCLASSIFIED).size)
    }

    @Test fun missingForeignAndOldContextCommandsCannotModifyAnotherOwnersRecord(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.waitingRecord(b.ownerUid, "foreign-id"))
        val notFound = CommandResult.Rejected(Rejection(AppCode.NOT_FOUND))
        assertEquals(notFound, records.setUserImportance(a, "foreign-id", UserImportance.NORMAL).awaitResult())
        assertEquals(notFound, records.setUserImportance(a, "absent", null).awaitResult())
        auth.value = b
        assertEquals(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)), records.setUserImportance(a, "foreign-id", UserImportance.IMPORTANT).awaitResult())
        assertNull(fixture.database.notificationProjectionDao().findById(b.ownerUid, "foreign-id")!!.record.userImportance)
    }

    @Test fun aQueuedManualCommandIsSupersededBeforeWritingAfterContextChanges(): Unit = runBlocking {
        fixture.insert(DatabaseFixtures.waitingRecord(a.ownerUid, "same-id"))
        fixture.insert(DatabaseFixtures.waitingRecord(b.ownerUid, "same-id"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        check(queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
        try {
            withTimeout(10_000) { entered.await() }
            val ticket = records.setUserImportance(a, "same-id", UserImportance.IMPORTANT)
            auth.value = b
            release.complete(Unit)
            assertEquals(CommandResult.Superseded, withTimeout(10_000) { ticket.awaitResult() })
            for (owner in listOf(a, b)) assertNull(fixture.database.notificationProjectionDao().findById(owner.ownerUid, "same-id")!!.record.userImportance)
        } finally { release.complete(Unit) }
    }

    @Test fun failedManualWriteDoesNotReportAppliedOrChangeAnyRecordFields(): Unit = runBlocking {
        val row = DatabaseFixtures.scoredRecord(a.ownerUid)
        fixture.insert(row)
        fixture.sqlite.execSQL("CREATE TRIGGER synthetic_manual_failure BEFORE UPDATE OF user_importance ON notification_records BEGIN SELECT RAISE(ABORT, 'synthetic failure'); END")
        val result = records.setUserImportance(a, row.recordId, UserImportance.NORMAL).awaitResult()
        assertTrue(result is CommandResult.Failed)
        assertEquals(AppCode.WRITE_FAILED, (result as CommandResult.Failed).error.code)
        assertEquals(row, fixture.database.notificationProjectionDao().findById(a.ownerUid, row.recordId)!!.record)
    }

    @Test fun manualChangeAndDeletionRefreshExistingListArchiveAndDetailSubscriptions(): Unit = runBlocking {
        val id = "live-record"
        fixture.insert(DatabaseFixtures.scoredRecord(a.ownerUid, id))
        fixture.insert(DatabaseFixtures.waitingRecord(b.ownerUid, id))
        val settings = fixture.database.preferencesDao().readSnapshot(a.ownerUid)
        val all = Channel<List<NotificationRecord>>(Channel.UNLIMITED)
        val archive = Channel<List<NotificationRecord>>(Channel.UNLIMITED)
        val detail = Channel<NotificationRecord?>(Channel.UNLIMITED)
        val jobs = listOf(
            scope.launch { records.observeRecords(a, RecordQuery("all")).collect { if (it is LoadState.Content) all.send(it.value.records) } },
            scope.launch { records.observeRecords(a, RecordQuery("archive", finalFilter = FinalFilter.IMPORTANT)).collect { if (it is LoadState.Content) archive.send(it.value.records) } },
            scope.launch { records.observeRecord(a, id).collect { if (it is LoadState.Content) detail.send(it.value) } },
        )
        try {
            withTimeout(10_000) {
                assertEquals(AutoImportance.IMPORTANT, all.receive().single().finalImportance)
                assertEquals(1, archive.receive().size)
                assertNotNull(detail.receive())
                assertEquals(CommandResult.Applied(Unit), records.setUserImportance(a, id, UserImportance.NORMAL).awaitResult())
                while (all.receive().single().finalImportance != AutoImportance.NORMAL) { }
                while (archive.receive().isNotEmpty()) { }
                while (detail.receive()?.userImportance != UserImportance.NORMAL) { }
                assertEquals(CommandResult.Applied(DeleteReceipt(1)), records.deleteRecord(a, id).awaitResult())
                while (all.receive().isNotEmpty()) { }
                while (detail.receive() != null) { }
                assertEquals(CommandResult.Applied(DeleteReceipt(0)), records.deleteAll(a).awaitResult())
            }
            assertNotNull(fixture.database.notificationProjectionDao().findById(b.ownerUid, id))
            assertEquals(settings, fixture.database.preferencesDao().readSnapshot(a.ownerUid))
        } finally { jobs.forEach { it.cancelAndJoin() } }
    }

    private suspend fun detail(id: String): NotificationRecord? = withTimeout(10_000) {
        (records.observeRecord(a, id).first { it is LoadState.Content } as LoadState.Content).value
    }
    private suspend fun list(filter: FinalFilter): List<NotificationRecord> = withTimeout(10_000) {
        (records.observeRecords(a, RecordQuery("query-${filter.name}", finalFilter = filter))
            .first { it is LoadState.Content } as LoadState.Content).value.records
    }
}
