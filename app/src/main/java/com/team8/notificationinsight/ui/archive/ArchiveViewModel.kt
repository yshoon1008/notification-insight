package com.team8.notificationinsight.ui.archive

import java.util.UUID
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.NotificationRepository
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/**
 * 보관함 ViewModel(T-15, ARC-01·05·10). 최종 판정으로 거른 기록 목록을 그대로 보여 준다.
 * 최종 판정은 직접 지정 우선, 없으면 유효한 자동 판정이다(NotificationRecord.finalImportance).
 * 그래서 제외 유형도 직접 중요로 지정하면 들어오고, 무효가 된 자동 중요는 빠진다. 거르는 일은 저장소가 한다.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArchiveViewModel(
    private val context: UserContext,
    private val records: NotificationRepository,
    initialArea: ArchiveArea = ArchiveArea.IMPORTANT,
) : ViewModel() {
    private val reloads = MutableStateFlow(0)
    val area = MutableStateFlow(initialArea)

    val list: StateFlow<LoadState<RecordListSnapshot>> = combine(area, reloads, ::Pair)
        .flatMapLatest { (a, _) -> records.observeRecords(context, archiveQuery(a)) }
        .map { load ->
            // ARC-10: 최초 관측 최신순. 저장소 정렬과 같아도 화면에서 한 번 더 고정한다.
            if (load is LoadState.Content) LoadState.Content(load.value.copy(records = load.value.records.sortedWith(compareByDescending<NotificationRecord> { it.content.firstObservedAt }.thenBy { it.ref.recordId })))
            else load
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoadState.Loading)

    fun select(next: ArchiveArea) { area.value = next }
    fun retry() = reloads.update { it + 1 }
}

/** 보관함 탭별 조회. 제외 유형도 포함해야 하므로 typeScope는 ALL이다(ARC-01). */
fun archiveQuery(area: ArchiveArea) = RecordQuery(
    queryId = UUID.randomUUID().toString(),
    typeScope = TypeScope.ALL,
    finalFilter = if (area == ArchiveArea.IMPORTANT) FinalFilter.IMPORTANT else FinalFilter.REVIEW,
)
