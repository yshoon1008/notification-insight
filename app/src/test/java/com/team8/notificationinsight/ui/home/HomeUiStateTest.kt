package com.team8.notificationinsight.ui.home

import com.team8.notificationinsight.core.model.*
import org.junit.Assert.*
import org.junit.Test

/** 명세 1.1 3.2·10.4·10.5의 홈 규칙. 기록은 모두 합성 자료다. */
class HomeUiStateTest {
    private val nov20 = CalendarContext("2026-11-20", "Asia/Seoul", 1)
    private val nov21 = CalendarContext("2026-11-21", "Asia/Seoul", 2)

    @Test fun homeUsesTodayAAndReviewButNotTheDistribution() {
        // 명세 10.5: T=12, X=2, N=10, I=4, G=3, R=1, U=2, X의 수동 중요 1건 → 오늘 A=5
        val content = snapshot(nov20, today = ValueCounts(12, 2, 10, 4, 3, 1, 2, a = 5)).toHomeContent()
        // 수집 수는 기본 알림 N이다. 그룹 요약·지속 알림 X는 세지 않는다(명세 3.2).
        assertEquals(10, content.todayTotal)
        assertEquals(5, content.todayImportant)
        assertEquals(1, content.todayReview)
    }

    @Test fun recentImportantIsNewestFirstAndAtMostFive() {
        val records = (1..7).map { record("r$it", observedAt = it * 1_000L) }.shuffled()
        val content = snapshot(nov20, recent = records).toHomeContent()
        assertEquals(listOf("r7", "r6", "r5", "r4", "r3"), content.recentImportant.map { it.ref.recordId })
    }

    @Test fun contentAllowsOpeningLists() {
        val state = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20)), nov20)
        assertEquals(HomePhase.CONTENT, state.phase)
        assertFalse(state.isStale)
        assertTrue(state.canOpenLists)
    }

    @Test fun aFailedReadKeepsTheOldNumbersButNeverTurnsThemIntoZero() {
        val shown = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20, today = counts(t = 9))), nov20)
        val failed = reduceHome(shown, LoadState.Error(AppError(AppCode.READ_FAILED, true)), nov20)
        assertEquals(HomePhase.ERROR, failed.phase)
        assertEquals(9, failed.content!!.todayTotal)
        assertFalse(failed.canOpenLists)
        val firstFailure = reduceHome(HomeUiState(), LoadState.Error(AppError(AppCode.READ_FAILED, true)), nov20)
        assertNull(firstFailure.content)
    }

    @Test fun reloadingKeepsTheOldNumbersAndBlocksNavigation() {
        val shown = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20)), nov20)
        val loading = reduceHome(shown, LoadState.Loading, nov20)
        assertEquals(HomePhase.LOADING, loading.phase)
        assertNotNull(loading.content)
        assertFalse(loading.canOpenLists)
    }

    @Test fun afterMidnightYesterdaysNumbersAreMarkedAndCannotOpenTodaysList() {
        val shown = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20)), nov20)
        val afterMidnight = reduceHome(shown, LoadState.Content(snapshot(nov20)), nov21)
        assertTrue(afterMidnight.isStale)
        assertFalse(afterMidnight.canOpenLists)
        val refreshed = reduceHome(afterMidnight, LoadState.Content(snapshot(nov21)), nov21)
        assertFalse(refreshed.isStale)
        assertTrue(refreshed.canOpenLists)
    }

    @Test fun aClockChangeOnTheSameDayIsNotStale() {
        val state = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20)), nov20.copy(calendarRevision = 9))
        assertFalse(state.isStale)
    }

    @Test fun aTimeZoneChangeIsStale() {
        val state = reduceHome(HomeUiState(), LoadState.Content(snapshot(nov20)), nov20.copy(zoneId = "UTC"))
        assertTrue(state.isStale)
    }

    @Test fun todayImportantIncludesExcludedTypesWhileArchiveTargetsPointToArchiveAreas() {
        assertEquals(TypeScope.ALL, HomeListTarget.TODAY_IMPORTANT.typeScope)
        assertEquals(FinalFilter.IMPORTANT, HomeListTarget.TODAY_IMPORTANT.finalFilter)
        assertEquals(PeriodFilter.TODAY, HomeListTarget.TODAY_REVIEW.period)
        assertEquals(ArchiveArea.IMPORTANT, HomeListTarget.ALL_IMPORTANT.archiveArea)
        assertEquals(ArchiveArea.REVIEW, HomeListTarget.ALL_REVIEW.archiveArea)
        assertEquals(PeriodFilter.ALL, HomeListTarget.ALL_RECORDS.period)
        assertEquals(RecordQuery("q", PeriodFilter.TODAY, TypeScope.ALL, null, FinalFilter.REVIEW, ""), HomeListTarget.TODAY_REVIEW.toQuery("q"))
    }

    @Test fun collectedAndAllRecordTargetsOpenBasicListsSoCountsMatchN() {
        // 홈 수집 수·전체 기록 수는 N이라 이동한 목록도 기본 알림만 보여야 건수가 같다(STAT-01).
        assertEquals(RecordQuery("q", PeriodFilter.TODAY, TypeScope.BASIC, null, FinalFilter.ALL, ""), HomeListTarget.TODAY_ALL.toQuery("q"))
        assertEquals(RecordQuery("q", PeriodFilter.ALL, TypeScope.BASIC, null, FinalFilter.ALL, ""), HomeListTarget.ALL_RECORDS.toQuery("q"))
    }

    private fun counts(t: Long = 0) = ValueCounts(t, 0, t, 0, 0, 0, t, 0)

    private fun snapshot(
        calendar: CalendarContext,
        today: ValueCounts = counts(),
        recent: List<NotificationRecord> = emptyList(),
    ): HomeSnapshot {
        val scope = ResolvedScope("ctx", "owner", "q", PeriodFilter.TODAY, calendar, 0, 1,
            TypeScope.ALL, null, FinalFilter.ALL, "")
        return HomeSnapshot("ctx", "q", scope, today,
            OverallHomeSummary(recent.size.toLong(), 0, recent.size.toLong(), 0, recent), readAt = 1)
    }

    private fun record(id: String, observedAt: Long) = NotificationRecord(
        RecordRef("owner", id),
        NotificationContent("sample.app", "샘플", "합성 제목", null, observedAt, observedAt, 1, false, false),
        AnalysisProgress(AnalysisStatus.WAITING, 1),
        null,
        UserImportance.IMPORTANT,
        null,
        ProcessingObservation(ProcessingKind.UNOBSERVED_UNKNOWN, null, 1),
    )
}
