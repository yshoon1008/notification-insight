package com.team8.notificationinsight.sample

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.home.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 홈 상태 흐름을 샘플 저장소에 붙여 확인한다. 실제 저장소가 생기면 같은 사례를 그쪽에도 돌린다. */
class HomeFlowTest {
    private val mode = MutableStateFlow(SampleScenario.CONTENT)
    private val calendar = FakeCalendarRefreshSource()
    private val summaries = FakeSummaryRepository(mode, calendar)
    private val notifications = FakeNotificationRepository(mode, calendar)
    private val queryIds = MutableStateFlow("home-1")

    @Test fun everyHomeNumberMatchesTheListItOpens() = runBlocking {
        // STAT-01: 표시 수와 이동 목록 건수가 같아야 한다.
        val content = awaitState { it.phase == HomePhase.CONTENT }.content!!
        val expected = mapOf(
            HomeListTarget.TODAY_ALL to content.todayTotal,
            HomeListTarget.TODAY_IMPORTANT to content.todayImportant,
            HomeListTarget.TODAY_REVIEW to content.todayReview,
            HomeListTarget.ALL_IMPORTANT to content.allImportant,
            HomeListTarget.ALL_REVIEW to content.allReview,
            HomeListTarget.ALL_RECORDS to content.allTotal,
        )
        expected.forEach { (target, shown) ->
            val list = notifications.observeRecords(SampleData.context, target.toQuery("list-$target")).first() as LoadState.Content
            assertEquals(target.name, shown, list.value.records.size.toLong())
        }
        // 샘플의 수동 중요 지속 알림 1건이 A에는 들어간다.
        assertEquals(2, content.todayImportant)
    }

    @Test fun anErrorAfterContentKeepsTheNumbersAndARetryRecovers() = runBlocking {
        awaitState { it.phase == HomePhase.CONTENT }
        mode.value = SampleScenario.ERROR
        val failed = awaitState { it.phase == HomePhase.ERROR }
        assertEquals(5, failed.content!!.todayTotal)
        mode.value = SampleScenario.CONTENT
        queryIds.value = "home-2"
        assertTrue(awaitState { it.phase == HomePhase.CONTENT }.canOpenLists)
    }

    @Test fun theNextDayIsReadWithoutAnyDatabaseChange() = runBlocking {
        assertEquals(5, awaitState { it.phase == HomePhase.CONTENT }.content!!.todayTotal)
        calendar.nextDay()
        val nextDay = awaitState { it.content?.calendar?.referenceDate == "2026-11-06" }
        assertFalse(nextDay.isStale)
        assertEquals(0, nextDay.content!!.todayTotal)
        assertEquals(5, nextDay.content!!.allTotal)
    }

    // 화면처럼 한 구독을 계속 유지한다. 이전 숫자 보존은 같은 구독 안에서만 의미가 있다.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = observeHomeUi(SampleData.context, summaries, calendar, queryIds)
        .stateIn(scope, SharingStarted.Eagerly, HomeUiState())

    @After fun stop() = scope.cancel()

    private suspend fun awaitState(predicate: (HomeUiState) -> Boolean): HomeUiState =
        withTimeout(2_000) { state.first(predicate) }
}
