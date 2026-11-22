package com.team8.notificationinsight.ui.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.NotificationRepository
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class RecordDetailUiState(
    val record: LoadState<NotificationRecord?> = LoadState.Loading,
    val calendar: CalendarContext? = null,
    /** 저장 중인 동작. 끝나기 전에는 같은 화면의 다른 명령도 막는다. */
    val busy: Boolean = false,
    val message: String? = null,
    val deleted: Boolean = false,
)

/** 기록 명령 결과를 화면 문구로. 확인되지 않은 저장 결과를 성공이나 롤백으로 단정하지 않는다. */
fun recordCommandMessage(result: CommandResult<*>): String? = when (result) {
    is CommandResult.Applied, CommandResult.Superseded -> null
    is CommandResult.Rejected ->
        if (result.reason.code == AppCode.NOT_FOUND) "이미 삭제된 기록이에요." else "처리 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요."
    is CommandResult.Failed ->
        if (result.error.code == AppCode.IMPLEMENTATION_UNAVAILABLE) "아직 기록 저장소가 연결되지 않았어요."
        else "저장 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요."
}

/** 알림 상세 ViewModel(T-14, ARC-02~09). NotificationRepository만 부른다. 열람만으로 판정을 바꾸지 않는다(ARC-03). */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordDetailViewModel(
    private val context: UserContext,
    private val recordId: String,
    private val records: NotificationRepository,
    calendar: CalendarRefreshSource,
) : ViewModel() {
    private val reloads = MutableStateFlow(0)
    private val _state = MutableStateFlow(RecordDetailUiState())
    val state: StateFlow<RecordDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            reloads.flatMapLatest { records.observeRecord(context, recordId) }.collect { load -> _state.update { it.copy(record = load) } }
        }
        viewModelScope.launch { calendar.observe().collect { c -> _state.update { it.copy(calendar = c) } } }
    }

    fun retry() = reloads.update { it + 1 }

    /** null은 직접 지정을 지우고 자동 판정을 쓴다(ARC-02). */
    fun setUserImportance(importance: UserImportance?) = run { records.setUserImportance(context, recordId, importance) }

    fun retryAnalysis() = run { records.retryAnalysis(context, recordId) }

    /** 화면에서 확인을 받은 뒤 부른다. 성공하면 deleted로 표시해 화면이 돌아가게 한다. */
    fun delete() = run(onApplied = { it.copy(deleted = true) }) { records.deleteRecord(context, recordId) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private fun run(
        onApplied: (RecordDetailUiState) -> RecordDetailUiState = { it },
        send: () -> CommandTicket<*>,
    ) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        val ticket = send()
        viewModelScope.launch {
            val result = ticket.awaitResult()
            _state.update {
                val next = it.copy(busy = false, message = recordCommandMessage(result))
                if (result is CommandResult.Applied) onApplied(next) else next
            }
        }
    }
}
