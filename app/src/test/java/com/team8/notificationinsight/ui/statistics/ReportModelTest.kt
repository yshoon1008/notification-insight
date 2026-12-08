package com.team8.notificationinsight.ui.statistics

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.model.ProcessingKind.*
import org.junit.Assert.*
import org.junit.Test

/** 명세 1.1 3.4·10장 리포트 계산. 사례는 10.5 예시를 그대로 쓴다. */
class ReportModelTest {
    // 10.5: T=12, X=2, N=10, I=4, G=3, R=1, U=2, 수동 중요 X 1건 → A=5
    private val counts = ValueCounts(t = 12, x = 2, n = 10, i = 4, g = 3, r = 1, u = 2, a = 5)

    // 10.5: 바로 누름 1, 나중에 누름 1, 바로 지움 2, 나중에 지움 1, 기타 제거 1, 처리 전 1, 오래 남아 있음 2, 못 봄 1
    private val processing = processing(
        CLICK_IMMEDIATE to 1, CLICK_LATER to 1, DISMISS_IMMEDIATE to 2, DISMISS_LATER to 1,
        OTHER_REMOVED to 1, PENDING to 1, LONG_REMAINING to 2, UNOBSERVED_UNKNOWN to 1,
    )

    @Test fun distributionUsesNAndLeavesXOut() {
        val shares = judgmentShares(counts)
        assertEquals(listOf(JudgmentSlice.IMPORTANT, JudgmentSlice.REVIEW, JudgmentSlice.NORMAL, JudgmentSlice.UNCLASSIFIED), shares.map { it.key })
        assertEquals(listOf(4L, 1L, 3L, 2L), shares.map { it.count })
        assertEquals("40%", shares.first().percentText) // 리포트 중요는 I=4(A=5 아님)
        assertEquals(counts.n, shares.sumOf { it.count })
        assertEquals(1f, shares.map { it.fraction }.sum(), 0.0001f)
    }

    @Test fun emptyBaseShowsZeroPercentNotAnError() {
        val shares = judgmentShares(ValueCounts(t = 2, x = 2, n = 0, i = 0, g = 0, r = 0, u = 0, a = 1))
        assertTrue(shares.all { it.fraction == 0f && it.percentText == "0%" })
    }

    @Test fun processingRowsFollowTheSpecOrderAndSumToN() {
        val rows = processingShares(processing, counts.n)
        assertEquals(PROCESSING_ORDER, rows.map { it.key })
        assertEquals(ProcessingKind.entries.toSet(), rows.map { it.key }.toSet())
        assertEquals(counts.n, rows.sumOf { it.count })
        assertEquals(0.2f, rows.single { it.key == LONG_REMAINING }.fraction, 0.0001f)
    }

    @Test fun reportLabelsUseTheSpecNames() {
        assertEquals("못 봄", reportProcessingLabel(UNOBSERVED_UNKNOWN))
        assertEquals("기타 제거", reportProcessingLabel(OTHER_REMOVED))
        assertEquals(ProcessingKind.entries.size, ProcessingKind.entries.map(::reportProcessingLabel).toSet().size)
    }

    @Test fun familiesGroupClickDismissRemainingAndGreys() {
        val families = familyShares(processing, counts.n).associate { it.key to it.count }
        // C=2, D=3, O=1, M=4 (처리 전 1 + 오래 2 + 못 봄 1) → N = C + D + O + M
        assertEquals(2L, families[ProcessingFamily.CLICK])
        assertEquals(3L, families[ProcessingFamily.DISMISS])
        assertEquals(1L, families[ProcessingFamily.OTHER])
        assertEquals(3L, families[ProcessingFamily.REMAINING])
        assertEquals(1L, families[ProcessingFamily.UNSEEN])
        assertEquals(counts.n, families.values.sum())
    }

    @Test fun aFailureKeepsThePreviousResultAndBlocksNavigation() {
        val shown = reduceReport(ReportUiState(), LoadState.Content(snapshot(StatisticsPeriod.TODAY, nov29)), StatisticsPeriod.TODAY, nov29)
        assertTrue(shown.canOpen)
        val failed = reduceReport(shown, LoadState.Error(AppError(AppCode.READ_FAILED, true)), StatisticsPeriod.TODAY, nov29)
        assertEquals(ReportPhase.ERROR, failed.phase)
        assertNotNull(failed.content)
        assertFalse(failed.canOpen)
        assertNull(reduceReport(ReportUiState(), LoadState.Error(AppError(AppCode.READ_FAILED, true)), StatisticsPeriod.TODAY, nov29).content)
    }

    @Test fun switchingPeriodOrDayMarksTheOldResultStale() {
        val shown = reduceReport(ReportUiState(), LoadState.Content(snapshot(StatisticsPeriod.TODAY, nov29)), StatisticsPeriod.TODAY, nov29)
        val switching = reduceReport(shown, LoadState.Loading, StatisticsPeriod.LAST_7_DAYS, nov29)
        assertTrue(switching.isStale)
        assertFalse(switching.canOpen)
        val nextDay = reduceReport(shown, LoadState.Content(snapshot(StatisticsPeriod.TODAY, nov29)), StatisticsPeriod.TODAY, nov29.copy(referenceDate = "2026-11-30"))
        assertTrue(nextDay.isStale)
        val fresh = reduceReport(switching, LoadState.Content(snapshot(StatisticsPeriod.LAST_7_DAYS, nov29)), StatisticsPeriod.LAST_7_DAYS, nov29)
        assertFalse(fresh.isStale)
        assertTrue(fresh.canOpen)
    }

    // ---- 도우미 ----

    private val nov29 = CalendarContext("2026-11-29", "Asia/Seoul", 1)

    private fun processing(vararg pairs: Pair<ProcessingKind, Int>): ProcessingCounts {
        val given = pairs.toMap()
        return ProcessingCounts(ProcessingKind.entries.associateWith { (given[it] ?: 0).toLong() })
    }

    private fun snapshot(period: StatisticsPeriod, calendar: CalendarContext): StatisticsSnapshot {
        val scope = ResolvedScope("ctx", "owner", "q", PeriodFilter.valueOf(period.name), calendar, 0, 1,
            TypeScope.BASIC, null, FinalFilter.ALL, "")
        return StatisticsSnapshot(scope, counts, emptyList(), ReactionCounts(2, 3, 1, 4, null), null, 1, processing, null, emptyList())
    }
}
