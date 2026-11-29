package com.team8.notificationinsight.ui.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.SummaryRepository
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/**
 * 리포트 ViewModel(T-20, 명세 1.1 3.4). 기간을 바꾸거나 다시 시도하면 새 조회 ID로 다시 구독한다(STAT-09).
 * 상태 계산은 [reduceReport]가 한다. 이전 결과는 기준 기간·날짜와 함께 남기고, 최신일 때만 이동을 허락한다.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StatisticsViewModel(context: UserContext, summaries: SummaryRepository,
    private val calendar: CalendarRefreshSource, initialPeriod: StatisticsPeriod = StatisticsPeriod.TODAY) : ViewModel() {
    private val selected = MutableStateFlow(initialPeriod)
    val period = selected.asStateFlow()
    private val reload = MutableStateFlow(0)
    val state: StateFlow<ReportUiState> = combine(selected, reload) { p, _ -> p to UUID.randomUUID().toString() }
        .flatMapLatest { (p, id) -> summaries.observeStatistics(context, p, id).onStart { emit(LoadState.Loading) } }
        .combine(calendar.observe(), ::Pair)
        .scan(ReportUiState()) { previous, (load, day) -> reduceReport(previous, load, selected.value, day) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportUiState())

    fun select(period: StatisticsPeriod) { selected.value = period }
    fun retry() { reload.update { it + 1 } }
    fun onScreenResumed() = calendar.refreshNow()

    /** 지금 보이는 결과가 화면에 그린 기간·현재 날짜와 같을 때만 목록·상세로 간다(인터페이스 설계 10.3). */
    suspend fun canOpen(renderedPeriod: StatisticsPeriod): Boolean {
        calendar.refreshNow()
        val current = calendar.observe().first()
        val shown = state.value.takeIf { it.canOpen }?.content ?: return false
        return selected.value == renderedPeriod && shown.scope.period.name == renderedPeriod.name &&
            shown.scope.calendar.referenceDate == current.referenceDate && shown.scope.calendar.zoneId == current.zoneId
    }
}
