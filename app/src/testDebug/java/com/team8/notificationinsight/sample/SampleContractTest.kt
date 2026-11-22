package com.team8.notificationinsight.sample

import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SampleContractTest {
    private val mode = MutableStateFlow(SampleScenario.CONTENT)
    private val calendar = FakeCalendarRefreshSource()
    private val summaries = FakeSummaryRepository(mode, calendar)
    private val notifications = FakeNotificationRepository(mode, calendar)

    @Test fun advertisementPreservesNullScoreAndVersionTwoInputReasons() {
        val record = SampleData.records.single { it.ref.recordId == "sample-2" }
        val automatic = checkNotNull(record.validAutomaticAnalysis)
        assertNull(automatic.score)
        assertEquals(AutoImportance.NORMAL, record.finalImportance)
        assertEquals(2, automatic.reasons.formatVersion)
        assertEquals(ScoringSettings.DEFAULT, automatic.reasons.scoring)
        assertEquals(setOf(AnalysisExceptionReason.AD_LABEL), automatic.reasons.exceptionReasons)
        assertEquals(0, automatic.reasons.appContribution + automatic.reasons.increaseContribution + automatic.reasons.decreaseContribution + automatic.reasons.categoryContribution)
        assertTrue(automatic.reasons.matchedKeywords.isEmpty())
    }

    @Test fun processingDistributionsAndRecordsShareTheSameReadScope() = runBlocking {
        val snapshot = statistics(StatisticsPeriod.TODAY)
        val counts = snapshot.processingCounts
        assertEquals(snapshot.valueCounts.n, counts.total)
        for (reaction in ReactionState.entries) {
            val sum = ProcessingKind.entries.filter { it.reactionState == reaction }.sumOf { counts[it] }
            val expected = when (reaction) {
                ReactionState.CLICK -> snapshot.reactionCounts.c
                ReactionState.DISMISSED -> snapshot.reactionCounts.d
                ReactionState.OTHER -> snapshot.reactionCounts.o
                ReactionState.UNOBSERVED -> snapshot.reactionCounts.m
            }
            assertEquals(expected, sum)
        }
        snapshot.appStats.forEach { assertEquals(it.basicCount, it.processingCounts.total) }
        ProcessingKind.entries.forEach { kind -> assertEquals(counts[kind], snapshot.appStats.sumOf { it.processingCounts[kind] }) }
        val rows = (notifications.observeRecords(SampleData.context, RecordQuery("list")).first() as LoadState.Content).value
        assertTrue(rows.records.all { it.processing.asOf == rows.readAt })
        calendar.nextDay()
        val refreshed = (notifications.observeRecords(SampleData.context, RecordQuery("list")).first() as LoadState.Content).value
        assertTrue(refreshed.records.all { it.processing.asOf == refreshed.readAt })
    }

    @Test fun scoringReadErrorsAndUnavailableWritesAreNotReportedAsDefaultsOrSuccess() = runBlocking {
        val scoring = FakeScoringSettingsRepository(mode)
        val initial = scoring.observeScoring(SampleData.context).first() as LoadState.Content
        assertEquals(ScoringSettings.DEFAULT, initial.value)
        mode.value = SampleScenario.ERROR
        assertTrue(scoring.observeScoring(SampleData.context).first() is LoadState.Error)
        mode.value = SampleScenario.LOADING
        assertEquals(LoadState.Loading, scoring.observeScoring(SampleData.context).first())
        mode.value = SampleScenario.CONTENT
        assertTrue(scoring.observeScoring(SampleData.context.copy(contextId = "stale")).first() is LoadState.Error)
        assertTrue(scoring.setScoring(SampleData.context, ScoringSettings.DEFAULT).awaitResult() is com.team8.notificationinsight.core.contract.CommandResult.Failed)
    }

    @Test fun excludedManualImportantAIsSeparateFromBasicImportantI() = runBlocking {
        val snapshot = statistics(StatisticsPeriod.TODAY)
        val v = snapshot.valueCounts
        val r = snapshot.reactionCounts
        assertEquals(5L, v.t)
        assertEquals(1L, v.x)
        assertEquals(4L, v.n)
        assertEquals(2L, v.a)
        assertEquals(1L, v.i)
        assertEquals(v.t, v.x + v.i + v.g + v.r + v.u)
        assertEquals(v.n, r.c + r.d + r.o + r.m)
        assertEquals(25.0, r.observedClickPercent!!, 0.001)
        assertEquals(v.n, snapshot.appStats.sumOf { it.basicCount })
        assertNull(snapshot.timing)
    }

    @Test fun noDatabaseWriteIsNeededForTheFakeCalendarToChangeThePeriod() = runBlocking {
        val before = statistics(StatisticsPeriod.TODAY)
        calendar.nextDay()
        val today = statistics(StatisticsPeriod.TODAY)
        val week = statistics(StatisticsPeriod.LAST_7_DAYS)
        assertEquals(before.scope.queryId, today.scope.queryId)
        assertTrue(today.scope.calendar.calendarRevision > before.scope.calendar.calendarRevision)
        assertTrue(today.readAt > before.readAt)
        assertEquals(0L, today.valueCounts.t)
        assertEquals(5L, week.valueCounts.t)
        val all = notifications.observeRecords(SampleData.context, RecordQuery("all")).first() as LoadState.Content
        assertEquals(5, all.value.records.size)
        assertEquals(SampleData.observedAt, all.value.records.first().content.firstObservedAt)
    }

    @Test fun emptyAndFailedReadsHaveDifferentResults() = runBlocking {
        mode.value = SampleScenario.EMPTY
        assertEquals(0L, statistics(StatisticsPeriod.TODAY).valueCounts.t)
        mode.value = SampleScenario.ERROR
        assertTrue(summaries.observeHome(SampleData.context, "home").first() is LoadState.Error)
        mode.value = SampleScenario.LOADING
        assertEquals(LoadState.Loading, summaries.observeHome(SampleData.context, "home").first())
    }

    @Test fun aDifferentOwnerOrContextCannotReadTheFixtures() = runBlocking {
        val wrongOwner = UserContext("other", SampleData.context.contextId)
        val wrongContext = SampleData.context.copy(contextId = "new-context")
        listOf(wrongOwner, wrongContext).forEach {
            assertTrue(notifications.observeRecords(it, RecordQuery("wrong")).first() is LoadState.Error)
        }
    }

    private suspend fun statistics(period: StatisticsPeriod): StatisticsSnapshot =
        (summaries.observeStatistics(SampleData.context, period, "stats-query").first() as LoadState.Content).value
}
