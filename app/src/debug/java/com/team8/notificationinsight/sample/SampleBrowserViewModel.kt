package com.team8.notificationinsight.sample

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.home.HomeUiState
import com.team8.notificationinsight.ui.home.observeHomeUi
import java.util.UUID
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class SampleBrowserViewModel : ViewModel() {
    private val container = SampleContainer()
    private val queryPrefix = UUID.randomUUID().toString()
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    val scenario = container.scenario.asStateFlow()
    val home = container.summaries.observeHome(SampleData.context, "$queryPrefix-home")
        .stateIn(viewModelScope, sharing, LoadState.Loading)
    private val homeQueryIds = MutableStateFlow("$queryPrefix-home-0")
    val homeUi = observeHomeUi(SampleData.context, container.summaries, container.calendar, homeQueryIds)
        .stateIn(viewModelScope, sharing, HomeUiState())
    val records = container.notifications.observeRecords(SampleData.context, RecordQuery("$queryPrefix-records"))
        .stateIn(viewModelScope, sharing, LoadState.Loading)
    val statistics = container.summaries.observeStatistics(SampleData.context, StatisticsPeriod.TODAY, "$queryPrefix-statistics")
        .stateIn(viewModelScope, sharing, LoadState.Loading)
    val rules = container.rules.observeRules(SampleData.context)
        .stateIn(viewModelScope, sharing, LoadState.Loading)
    private val lastCommand = MutableStateFlow("명령 결과 예시 · 실제 저장 아님")
    val commandStatus = lastCommand.asStateFlow()

    fun retryHome() { homeQueryIds.value = "$queryPrefix-home-" + UUID.randomUUID() }
    fun selectScenario(name: String) { container.scenario.value = SampleScenario.valueOf(name) }
    fun nextDate() = container.calendar.nextDay()
    fun showCommandExample(name: String) {
        val result: CommandResult<Unit> = when (name) {
            "Applied" -> CommandResult.Applied(Unit)
            "Rejected" -> CommandResult.Rejected(Rejection(AppCode.BUSY))
            "Superseded" -> CommandResult.Superseded
            else -> CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
        }
        val ticket = completedTicket(result)
        viewModelScope.launch {
            lastCommand.value = when (ticket.awaitResult()) {
                is CommandResult.Applied -> "Applied · 예시 처리 완료"
                is CommandResult.Rejected -> "Rejected · 현재 조건으로 거절"
                CommandResult.Superseded -> "Superseded · 최신 요청으로 대체"
                is CommandResult.Failed -> "Failed · 예시 접수 실패"
            }
        }
    }
}
