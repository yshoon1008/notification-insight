package com.team8.notificationinsight.data.records

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomRecordReaderTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private val base = LocalDate.parse("2026-11-21").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private lateinit var fixture: DatabaseFixtures
    private lateinit var auth: MutableStateFlow<UserContext?>
    private lateinit var calendar: Calendar
    private class Calendar : CalendarRefreshSource {
        val state = MutableStateFlow(CalendarContext("2026-11-21", "UTC", 1))
        override fun observe(): Flow<CalendarContext> = state
        override fun refreshNow() { state.value = state.value.copy(calendarRevision = state.value.calendarRevision + 1) }
    }
    @Before fun setup(): Unit = runBlocking {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        auth = MutableStateFlow(a)
        calendar = Calendar()
        withContext(Dispatchers.IO) { fixture.insert(UserPreferencesEntity(a.ownerUid)); fixture.insert(UserPreferencesEntity(b.ownerUid)) }
    }
    @After fun close() { fixture.close() }
    private fun reader(mapper: NotificationRecordMapper = NotificationRecordMapper()) = RoomRecordReader(
        fixture.database.notificationProjectionDao(), calendar, { auth.value }, auth, { base + 1_000 }, mapper)
    private fun row(id: String, offset: Long = 0) = DatabaseFixtures.waitingRecord(a.ownerUid, id)
        .copy(packageName = "synthetic.app", firstObservedAt = base + offset, lastContentUpdatedAt = base + offset)
    private suspend fun seed(vararg rows: NotificationRecordEntity) = withContext(Dispatchers.IO) { rows.forEach { fixture.insert(it) } }
    private suspend fun <T> firstResult(flow: Flow<LoadState<T>>): LoadState<T> = withTimeout(10_000) { flow.first { it !is LoadState.Loading } }
    private suspend fun list(query: RecordQuery = RecordQuery("query-a")): RecordListSnapshot =
        (firstResult(reader().observeRecords(a, query)) as LoadState.Content).value
    private suspend fun <T> watching(flow: Flow<LoadState<T>>, block: suspend (Channel<LoadState<T>>) -> Unit) = coroutineScope {
        val channel = Channel<LoadState<T>>(Channel.UNLIMITED)
        val job = launch { flow.collect { channel.send(it) } }
        try { block(channel) } finally { job.cancelAndJoin(); channel.cancel() }
    }
    private suspend fun <T> nextResult(channel: Channel<LoadState<T>>): LoadState<T> = withTimeout(10_000) {
        var value = channel.receive()
        while (value is LoadState.Loading) value = channel.receive()
        value
    }

    @Test fun emptyListAndMissingDetailAreSuccessfulDistinctValues(): Unit = runBlocking {
        assertTrue(list().records.isEmpty())
        assertEquals(LoadState.Content<NotificationRecord?>(null), firstResult(reader().observeRecord(a, "missing")))
    }

    @Test fun ownerIsolationAndStableOrderingApplyToListAndDetail(): Unit = runBlocking {
        seed(row("b"), row("a"), row("new", 1), row("foreign", 2).copy(ownerUid = b.ownerUid))
        assertEquals(listOf("new", "a", "b"), list().records.map { it.ref.recordId })
        assertEquals(LoadState.Content<NotificationRecord?>(null), firstResult(reader().observeRecord(a, "foreign")))
        assertEquals(a.ownerUid, (firstResult(reader().observeRecord(a, "a")) as LoadState.Content).value!!.ref.ownerUid)
    }

    @Test fun searchTreatsWildcardsLiterallyAndIgnoresAsciiCase(): Unit = runBlocking {
        seed(row("literal").copy(title = "A!B_100%"), row("ordinary").copy(title = "AxBz100q"))
        for (search in listOf("!", "_", "%", "a!b")) {
            assertEquals(listOf("literal"), list(RecordQuery("q", searchText = search)).records.map { it.ref.recordId })
        }
        assertEquals(2, list().records.size)
    }

    @Test fun periodTypeAppAndImportanceFiltersIntersectWithoutChangingOriginalTimes(): Unit = runBlocking {
        seed(row("match").copy(userImportance = UserImportance.IMPORTANT),
            row("excluded").copy(isOngoing = true, userImportance = UserImportance.IMPORTANT),
            row("other-app").copy(packageName = "synthetic.other", userImportance = UserImportance.IMPORTANT),
            row("previous", -1).copy(userImportance = UserImportance.IMPORTANT), row("waiting"),
            row("next-day", 86_400_000).copy(userImportance = UserImportance.IMPORTANT))
        val result = list(RecordQuery("q", PeriodFilter.TODAY, TypeScope.BASIC, "synthetic.app", FinalFilter.IMPORTANT))
        assertEquals(listOf("match"), result.records.map { it.ref.recordId })
        assertEquals(base, result.records.single().content.firstObservedAt)
        assertEquals(base, result.scope.startInclusive)
        assertEquals(base + 86_400_000, result.scope.endExclusive)
        assertEquals(result.readAt, result.records.single().processing.asOf)
    }

    @Test fun unclassifiedExcludesAnalysisExcludedButManualImportantCanIncludeIt(): Unit = runBlocking {
        seed(row("waiting"), row("excluded").copy(isGroupSummary = true),
            row("manual").copy(isOngoing = true, userImportance = UserImportance.IMPORTANT))
        assertEquals(listOf("waiting"), list(RecordQuery("q", finalFilter = FinalFilter.UNCLASSIFIED)).records.map { it.ref.recordId })
        assertEquals(listOf("manual"), list(RecordQuery("q", finalFilter = FinalFilter.IMPORTANT)).records.map { it.ref.recordId })
    }

    @Test fun calendarChangeRequeriesUnchangedDatabaseWithTheSameQueryId(): Unit = runBlocking {
        seed(row("today"), row("tomorrow", 86_400_000))
        watching(reader().observeRecords(a, RecordQuery("stable-query", PeriodFilter.TODAY))) { channel ->
            val initial = (nextResult(channel) as LoadState.Content).value
            assertEquals(listOf("today"), initial.records.map { it.ref.recordId })
            calendar.state.value = CalendarContext("2026-11-22", "UTC", 2)
            val next = (nextResult(channel) as LoadState.Content).value
            assertEquals(listOf("tomorrow"), next.records.map { it.ref.recordId })
            assertEquals(initial.scope.queryId, next.scope.queryId)
            assertEquals(2L, next.scope.calendar.calendarRevision)
        }
    }

    @Test fun actualDaoDeletionRefreshesBothListAndMissingDetail(): Unit = runBlocking {
        seed(row("target"))
        watching(reader().observeRecords(a, RecordQuery("q"))) { lists ->
            assertEquals(1, (nextResult(lists) as LoadState.Content).value.records.size)
            watching(reader().observeRecord(a, "target")) { details ->
                assertNotNull((nextResult(details) as LoadState.Content).value)
                fixture.database.notificationWriteDao().deleteRecords(a.ownerUid, "target")
                assertNull((nextResult(details) as LoadState.Content).value)
                assertTrue((nextResult(lists) as LoadState.Content).value.records.isEmpty())
            }
        }
    }

    @Test fun listAndDetailShareCurrentEvidenceAndRefreshOnCollectionStopWithoutDbWrite(): Unit = runBlocking {
        seed(row("active"), row("past", -1))
        val token = ObservationToken(a.contextId, "active-segment", 1)
        val observations = MutableStateFlow(CurrentObservationState(token, listOf(
            ActiveRecordObservation(RecordRef(a.ownerUid, "active"), "current-key", 100, token)
        )))
        val live = object : LiveObservationSource {
            override fun observe(context: UserContext) = observations.map { LoadState.Content(it) }
            override fun readCurrent(context: UserContext) = CommandResult.Applied(observations.value)
        }
        val port = object : ActiveNotificationPort {
            override suspend fun queryActiveKeys(request: ActiveKeysRequest): CommandResult<ActiveNotificationSnapshot> {
                assertEquals(a, request.context)
                assertEquals(setOf("current-key"), request.keys)
                return CommandResult.Applied(ActiveNotificationSnapshot(request.token, request.keys, base + 2_000, 1_100))
            }
        }
        val reader = RoomRecordReader(fixture.database.notificationProjectionDao(), calendar, { auth.value }, auth,
            now = { base + 1_000 }, liveProcessing = LiveRecordProcessing(live, port) { flowOf(Unit) })
        watching(reader.observeRecords(a, RecordQuery("current"))) { lists ->
            watching(reader.observeRecord(a, "active")) { details ->
                val list = (nextResult(lists) as LoadState.Content).value
                val active = list.records.first { it.ref.recordId == "active" }
                assertEquals(ProcessingKind.PENDING, active.processing.kind)
                assertEquals(list.readAt, active.processing.asOf)
                assertEquals(ProcessingKind.UNOBSERVED_UNKNOWN, list.records.first { it.ref.recordId == "past" }.processing.kind)
                assertEquals(active.processing, (nextResult(details) as LoadState.Content).value!!.processing)

                observations.value = CurrentObservationState(token.copy(activeSessionId = null, observationRevision = 2), emptyList())
                val stopped = (nextResult(lists) as LoadState.Content).value.records.first { it.ref.recordId == "active" }
                assertEquals(ProcessingKind.UNOBSERVED_UNKNOWN, stopped.processing.kind)
                assertEquals(stopped.processing, (nextResult(details) as LoadState.Content).value!!.processing)
            }
        }
    }

    @Test fun oldContextNeverReceivesTheNewOwnersRows(): Unit = runBlocking {
        seed(row("owned"), row("foreign").copy(ownerUid = b.ownerUid))
        watching(reader().observeRecords(a, RecordQuery("q"))) { channel ->
            assertEquals(listOf("owned"), (nextResult(channel) as LoadState.Content).value.records.map { it.ref.recordId })
            auth.value = b
            assertEquals(AppCode.STALE_CONTEXT, (nextResult(channel) as LoadState.Error).error.code)
        }
        assertEquals(AppCode.STALE_CONTEXT, (firstResult(reader().observeRecord(a, "owned")) as LoadState.Error).error.code)
    }

    @Test fun delayedReasonDecodingCannotPublishContentAfterAnAuthSwitch(): Unit = runBlocking {
        seed(DatabaseFixtures.scoredRecord(a.ownerUid, "scored"))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mapper = NotificationRecordMapper { json ->
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            AnalysisReasonsReader.decode(json)
        }
        try {
            watching(reader(mapper).observeRecord(a, "scored")) { channel ->
                withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                auth.value = b
                release.countDown()
                assertEquals(AppCode.STALE_CONTEXT, (nextResult(channel) as LoadState.Error).error.code)
            }
        } finally { release.countDown() }
    }

    @Test fun validScoredAndAdvertisementReasonsAreDecodedWithoutInventingAScore(): Unit = runBlocking {
        seed(DatabaseFixtures.scoredRecord(a.ownerUid, "scored"), DatabaseFixtures.advertisementRecord(a.ownerUid, "ad"))
        val scored = (firstResult(reader().observeRecord(a, "scored")) as LoadState.Content).value!!
        val ad = (firstResult(reader().observeRecord(a, "ad")) as LoadState.Content).value!!
        assertEquals(70, scored.automaticAnalysis!!.score)
        assertNull(ad.automaticAnalysis!!.score)
        assertEquals(AutoImportance.NORMAL, ad.finalImportance)
        assertEquals(setOf(AnalysisExceptionReason.AD_LABEL), ad.automaticAnalysis!!.reasons.exceptionReasons)
    }

    @Test fun corruptJsonAndInvalidStoredEnumsAreDataErrors(): Unit = runBlocking {
        seed(DatabaseFixtures.scoredRecord(a.ownerUid, "broken").copy(analysisReasonJson = "{synthetic malformed}"), row("bad-enum"))
        withContext(Dispatchers.IO) {
            fixture.sqlite.execSQL("UPDATE notification_records SET analysis_status = 'BROKEN' WHERE record_id = ?", arrayOf("bad-enum"))
        }
        for (id in listOf("broken", "bad-enum")) {
            val error = (firstResult(reader().observeRecord(a, id)) as LoadState.Error).error
            assertEquals(AppCode.DATA_INVALID, error.code)
            assertFalse(error.retryable)
        }
    }

    @Test fun failedSqlReadIsAnErrorInsteadOfAnEmptyList(): Unit = runBlocking {
        // Deterministic SQL failure; closing Room can instead cancel its observation scope.
        withContext(Dispatchers.IO) { fixture.sqlite.execSQL("DROP VIEW notification_projection") }
        assertEquals(AppCode.READ_FAILED, (firstResult(reader().observeRecords(a, RecordQuery("q"))) as LoadState.Error).error.code)
    }

    @Test fun strictReasonFormatRejectsCoercionDuplicateKeysAndTrailingData() {
        val json = DatabaseFixtures.scoredRecord().analysisReasonJson!!
        val invalid = listOf(json.replace("\"formatVersion\":2", "\"formatVersion\":1"),
            json.replace("\"keywordPoints\":40", "\"keywordPoints\":\"40\""),
            json.replaceFirst("{", "{\"formatVersion\":2,"), json + " true")
        for (value in invalid) {
            try { AnalysisReasonsReader.decode(value); fail("Expected invalid reasons") } catch (_: RecordDataException) { }
        }
    }

    @Test fun invalidInputIsNotAQueryOrEmptySuccess(): Unit = runBlocking {
        assertEquals(AppCode.INVALID_INPUT, (firstResult(reader().observeRecords(a, RecordQuery(""))) as LoadState.Error).error.code)
        assertEquals(AppCode.INVALID_INPUT, (firstResult(reader().observeRecord(a, "")) as LoadState.Error).error.code)
    }
}
