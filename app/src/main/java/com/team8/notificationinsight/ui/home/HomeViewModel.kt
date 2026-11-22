package com.team8.notificationinsight.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.SummaryRepository
import com.team8.notificationinsight.core.model.UserContext
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/**
 * 홈 상태 흐름. queryIds가 바뀔 때마다(처음 진입·다시 시도) 새 구독을 시작하고, 이전 구독 결과는 버린다(STAT-09).
 * 달력 기준이 바뀌면 저장소가 새 범위로 다시 읽기 전이라도 화면을 "이전 날짜 기준"으로 표시한다.
 * ViewModel 밖에 둔 이유: Main 디스패처 없이 단위 테스트하려고.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun observeHomeUi(
    context: UserContext,
    summaries: SummaryRepository,
    calendar: CalendarRefreshSource,
    queryIds: Flow<String>,
): Flow<HomeUiState> =
    queryIds
        .flatMapLatest { queryId -> combine(summaries.observeHome(context, queryId), calendar.observe(), ::Pair) }
        .scan(HomeUiState()) { previous, (load, current) -> reduceHome(previous, load, current) }
        .distinctUntilChanged()

/** 홈 ViewModel. 저장소 인터페이스만 부른다. 사용자 문맥은 인증 루트가 넘겨준다. */
class HomeViewModel(
    context: UserContext,
    summaries: SummaryRepository,
    private val calendar: CalendarRefreshSource,
) : ViewModel() {
    private val queryIds = MutableStateFlow(newQueryId())

    val state: StateFlow<HomeUiState> = observeHomeUi(context, summaries, calendar, queryIds)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun retry() {
        queryIds.value = newQueryId()
    }

    /** 화면 복귀·전경 전환 때 부른다. DB 변경이 없어도 자정·시간대 변경을 반영한다(CHECK-16). */
    fun onScreenResumed() = calendar.refreshNow()

    /**
     * 숫자를 눌렀을 때. 날짜 기준을 다시 확인하고, 지금 보이는 숫자가 최신 기준일 때만 이동을 허락한다.
     * false면 화면은 그대로 두고 갱신된 숫자를 기다린다.
     */
    suspend fun canOpen(): Boolean {
        calendar.refreshNow()
        val current = calendar.observe().first()
        val shown = state.value
        return shown.canOpenLists && shown.content?.calendar?.let {
            it.referenceDate == current.referenceDate && it.zoneId == current.zoneId
        } == true
    }

    private companion object {
        fun newQueryId() = "home-" + UUID.randomUUID()
    }
}
