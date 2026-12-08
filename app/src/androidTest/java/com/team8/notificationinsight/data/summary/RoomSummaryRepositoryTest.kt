package com.team8.notificationinsight.data.summary

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.local.entity.*
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomSummaryRepositoryTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private val day = CalendarContext("2026-11-21", "UTC", 1)
    private lateinit var fixture: DatabaseFixtures
    private lateinit var auth: MutableStateFlow<UserContext?>
    private lateinit var calendar: MutableStateFlow<CalendarContext>
    private lateinit var observation: MutableStateFlow<CurrentObservationState>
    private lateinit var repository: RoomSummaryRepository
    private var lookup: suspend (ActiveKeysRequest) -> CommandResult<ActiveNotificationSnapshot> = { CommandResult.Failed(AppError(AppCode.READ_FAILED, true)) }
    private val requests = mutableListOf<ActiveKeysRequest>()

    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(UserPreferencesEntity(a.ownerUid, false))
        fixture.insert(UserPreferencesEntity(b.ownerUid, false))
        auth = MutableStateFlow(a)
        calendar = MutableStateFlow(day)
        observation = MutableStateFlow(CurrentObservationState(ObservationToken(a.contextId, null, 1), emptyList()))
        requests.clear()
        val live = object : LiveObservationSource {
            override fun observe(context: UserContext): Flow<LoadState<CurrentObservationState>> = observation.map { LoadState.Content(it) }
            override fun readCurrent(context: UserContext): CommandResult<CurrentObservationState> =
                if (auth.value == context) CommandResult.Applied(observation.value) else CommandResult.Superseded
        }
        repository = RoomSummaryRepository(fixture.database.summaryReadDao(), object : CalendarRefreshSource {
            override fun observe() = calendar
            override fun refreshNow() = Unit
        }, { auth.value }, auth, live, object : ActiveNotificationPort {
            override suspend fun queryActiveKeys(request: ActiveKeysRequest): CommandResult<ActiveNotificationSnapshot> {
                synchronized(requests) { requests.add(request) }
                return lookup(request)
            }
        }, { instant("2026-11-21T12:00:00Z") }, { flowOf(Unit) })
    }
    @After fun close() = fixture.close()
    private fun instant(value: String) = Instant.parse(value).toEpochMilli()
    private fun row(id: String, at: String = "2026-11-21T00:00:00Z", uid: String = a.ownerUid) =
        DatabaseFixtures.scoredRecord(uid, id).copy(firstObservedAt = instant(at), lastContentUpdatedAt = instant(at))
    private suspend fun home(): HomeSnapshot = withTimeout(10_000) {
        (repository.observeHome(a, "home").first { it is LoadState.Content } as LoadState.Content).value
    }
    private suspend fun report(period: StatisticsPeriod = StatisticsPeriod.TODAY): StatisticsSnapshot = withTimeout(10_000) {
        (repository.observeStatistics(a, period, "report").first { it is LoadState.Content } as LoadState.Content).value
    }

    @Test fun homeSeparatesTodayAllTypesFromTheReportAndCountsInactiveKeywords(): Unit = runBlocking {
        fixture.insert(row("i"))
        fixture.insert(row("g").copy(userImportance = UserImportance.NORMAL))
        fixture.insert(row("x").copy(isOngoing = true, analysisStatus = AnalysisStatus.EXCLUDED, userImportance = UserImportance.IMPORTANT))
        fixture.insert(row("past", "2026-11-20T23:59:59Z"))
        fixture.insert(row("foreign", uid = b.ownerUid))
        fixture.insert(KeywordRuleEntity(a.ownerUid, "disabled", "Synthetic", "synthetic", enabled = false))
        val home = home()
        assertEquals(ValueCounts(3, 1, 2, 1, 1, 0, 0, 2), home.today)
        assertEquals(3L, home.overall.totalCount) // 전체 기록 수는 N: 지속 알림 x를 세지 않는다.
        assertEquals(3L, home.overall.importantCount)
        assertEquals(1L, home.overall.keywordCount)
        assertEquals(listOf("i", "x", "past"), home.overall.recentImportant.map { it.ref.recordId })
        val report = report()
        assertEquals(home.today, report.valueCounts)
        assertEquals(2L, report.processingCounts.total)
        assertEquals(1L, report.appStats.single().importantCount)
    }

    @Test fun periodsUseFirstObservationAndIncludeDeselectedAppsAndAllRemovalReasons(): Unit = runBlocking {
        fixture.insert(row("today"))
        fixture.insert(row("seven-edge", "2026-11-15T00:00:00Z").copy(removedObservedAt = instant("2026-11-21T10:00:00Z"), removalReason = 1, removalElapsedMs = 180_000))
        fixture.insert(row("before-seven", "2026-11-14T23:59:59Z").copy(removedObservedAt = instant("2026-11-21T11:00:00Z"), removalReason = 99, removalElapsedMs = null))
        fixture.insert(row("outside", "2026-10-22T23:59:59Z"))
        assertEquals(1L, report().valueCounts.t)
        val seven = report(StatisticsPeriod.LAST_7_DAYS)
        assertEquals(2L, seven.valueCounts.t)
        assertEquals(1L, seven.processingCounts[ProcessingKind.CLICK_IMMEDIATE])
        val month = report(StatisticsPeriod.LAST_30_DAYS)
        assertEquals(3L, month.valueCounts.t)
        assertEquals(1L, month.reactionCounts.o)
        assertEquals(month.valueCounts.n, month.reactionCounts.c + month.reactionCounts.d + month.reactionCounts.o + month.reactionCounts.m)
        assertEquals(month.valueCounts.n, month.appStats.sumOf { it.basicCount })
    }

    @Test fun existingSubscriptionsRefreshAfterManualJudgmentAndDeletion(): Unit = runBlocking {
        fixture.insert(row("live"))
        val homes = Channel<HomeSnapshot>(Channel.UNLIMITED)
        val reports = Channel<StatisticsSnapshot>(Channel.UNLIMITED)
        val jobs = listOf(
            launch { repository.observeHome(a, "home-live").collect { if (it is LoadState.Content) homes.send(it.value) } },
            launch { repository.observeStatistics(a, StatisticsPeriod.TODAY, "report-live").collect { if (it is LoadState.Content) reports.send(it.value) } })
        try {
            withTimeout(10_000) {
                assertEquals(1L, homes.receive().today.a)
                assertEquals(1L, reports.receive().valueCounts.i)
                fixture.database.notificationWriteDao().setUserImportance(a.ownerUid, "live", UserImportance.NORMAL)
                while (homes.receive().today.a != 0L) { }
                while (reports.receive().valueCounts.g != 1L) { }
                fixture.database.notificationWriteDao().deleteRecords(a.ownerUid, null)
                while (homes.receive().today.t != 0L) { }
                while (reports.receive().valueCounts.n != 0L) { }
            }
        } finally { jobs.forEach { it.cancelAndJoin() } }
    }

    @Test fun dateAndTimezoneChangesRefreshWithoutAnyNotificationWrite(): Unit = runBlocking {
        fixture.insert(row("midnight", "2026-11-21T00:30:00Z"))
        val results = Channel<HomeSnapshot>(Channel.UNLIMITED)
        val job = launch { repository.observeHome(a, "calendar").collect { if (it is LoadState.Content) results.send(it.value) } }
        try {
            withTimeout(10_000) {
                assertEquals(1L, results.receive().today.t)
                calendar.value = CalendarContext("2026-11-21", "America/Los_Angeles", 2)
                var next = results.receive()
                while (next.todayScope.calendar.calendarRevision != 2L) next = results.receive()
                assertEquals(0L, next.today.t)
                assertEquals(1L, next.overall.totalCount)
                calendar.value = CalendarContext("2026-11-22", "UTC", 3)
                while (results.receive().todayScope.calendar.calendarRevision != 3L) { }
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun currentKeyLookupRefinesMButNeverRequestsForeignOrExcludedRecords(): Unit = runBlocking {
        fixture.insert(row("active"))
        fixture.insert(row("foreign", uid = b.ownerUid))
        fixture.insert(row("excluded").copy(isOngoing = true, analysisStatus = AnalysisStatus.EXCLUDED))
        val token = ObservationToken(a.contextId, "segment", 2)
        observation.value = CurrentObservationState(token, listOf(
            ActiveRecordObservation(RecordRef(a.ownerUid, "active"), "active-key", 100, token),
            ActiveRecordObservation(RecordRef(b.ownerUid, "foreign"), "foreign-key", 100, token),
            ActiveRecordObservation(RecordRef(a.ownerUid, "excluded"), "excluded-key", 100, token)))
        lookup = { CommandResult.Applied(ActiveNotificationSnapshot(it.token, it.keys, instant("2026-11-21T12:00:00Z"), 1_800_100)) }
        val report = report()
        assertEquals(setOf("active-key"), synchronized(requests) { requests.single().keys })
        assertEquals(1L, report.processingCounts[ProcessingKind.LONG_REMAINING])
        assertEquals(listOf("active"), report.longRemaining.map { it.ref.recordId })
        assertEquals(report.readAt, report.longRemaining.single().processing.asOf)
        lookup = { CommandResult.Failed(AppError(AppCode.READ_FAILED, true)) }
        assertEquals(1L, report().processingCounts[ProcessingKind.UNOBSERVED_UNKNOWN])
    }

    @Test fun corruptStoredReasonsProduceAnErrorAndOldContextCannotReadTheNewOwnersSummary(): Unit = runBlocking {
        fixture.insert(row("corrupt").copy(analysisReasonJson = "invalid"))
        val broken = withTimeout(10_000) { repository.observeHome(a, "broken").first { it is LoadState.Error } } as LoadState.Error
        assertEquals(AppCode.DATA_INVALID, broken.error.code)
        auth.value = b
        val stale = repository.observeStatistics(a, StatisticsPeriod.TODAY, "stale").first() as LoadState.Error
        assertEquals(AppCode.STALE_CONTEXT, stale.error.code)
    }

    @Test fun aRecordOutsideTheSelectedPeriodCannotFailThatPeriodsReasonDecoding(): Unit = runBlocking {
        fixture.insert(row("valid"))
        fixture.insert(row("old-corrupt", "2026-10-01T00:00:00Z").copy(analysisReasonJson = "invalid"))
        assertEquals(1L, report().valueCounts.i)
    }

    @Test fun anActiveKeyResultFromAClosedSegmentCannotClassifyTheNextRead(): Unit = runBlocking {
        fixture.insert(row("active"))
        val token = ObservationToken(a.contextId, "segment", 2)
        observation.value = CurrentObservationState(token, listOf(ActiveRecordObservation(RecordRef(a.ownerUid, "active"), "key", 100, token)))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        lookup = { request ->
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            CommandResult.Applied(ActiveNotificationSnapshot(request.token, request.keys, instant("2026-11-21T12:00:00Z"), 1_800_100))
        }
        val results = Channel<StatisticsSnapshot>(Channel.UNLIMITED)
        val job = launch { repository.observeStatistics(a, StatisticsPeriod.TODAY, "late").collect { if (it is LoadState.Content) results.send(it.value) } }
        try {
            withTimeout(10_000) {
                entered.await()
                observation.value = CurrentObservationState(token.copy(activeSessionId = null, observationRevision = 3), emptyList())
                release.complete(Unit)
                val result = results.receive()
                assertEquals(0L, result.processingCounts[ProcessingKind.LONG_REMAINING])
                assertEquals(1L, result.processingCounts[ProcessingKind.UNOBSERVED_UNKNOWN])
            }
        } finally { release.complete(Unit); job.cancelAndJoin() }
    }
}
