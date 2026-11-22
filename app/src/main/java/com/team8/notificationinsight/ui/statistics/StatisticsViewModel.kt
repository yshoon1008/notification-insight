package com.team8.notificationinsight.ui.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.SummaryRepository
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

@OptIn(ExperimentalCoroutinesApi::class)
class StatisticsViewModel(context: UserContext, summaries: SummaryRepository,
    private val calendar: CalendarRefreshSource, initialPeriod: StatisticsPeriod = StatisticsPeriod.TODAY) : ViewModel() {
    private val selected = MutableStateFlow(initialPeriod)
    val period = selected.asStateFlow()
    private val reload = MutableStateFlow(0)
    val state = combine(selected, reload) { p, _ -> p to UUID.randomUUID().toString() }
        .flatMapLatest { (p, id) -> summaries.observeStatistics(context, p, id).onStart { emit(LoadState.Loading) } }
        .combine(calendar.observe()) { load, day ->
            val scope = (load as? LoadState.Content)?.value?.scope
            if (scope != null && (scope.period.name != selected.value.name || scope.calendar.referenceDate != day.referenceDate ||
                scope.calendar.zoneId != day.zoneId)) LoadState.Loading else load
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoadState.Loading)
    fun select(period: StatisticsPeriod) { selected.value = period }
    fun retry() { reload.update { it + 1 } }
    fun onScreenResumed() = calendar.refreshNow()
    suspend fun canOpen(renderedPeriod: StatisticsPeriod): Boolean {
        calendar.refreshNow()
        val current = calendar.observe().first()
        val shown = (state.value as? LoadState.Content)?.value ?: return false
        return selected.value == renderedPeriod && shown.scope.period.name == renderedPeriod.name &&
            shown.scope.calendar.referenceDate == current.referenceDate && shown.scope.calendar.zoneId == current.zoneId
    }
}
