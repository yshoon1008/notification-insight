package com.team8.notificationinsight.ui.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class CollectionActionState(val busy: Boolean = false, val message: String? = null,
    val selectionSavedFor: UserContext? = null, val id: Long = 0, val setupCompletedFor: UserContext? = null)

/**
 * 기록 탭의 기본 조회는 기본 알림만 보여 준다. 그룹 요약·지속 알림(X)은 실기기에서 같은 알림이
 * 두 번 쌓인 것처럼 보여 기본 목록에서 뺐다. 홈 수집 수(N)와 건수가 같다(명세 3.2·STAT-01).
 */
fun defaultRecordsQuery(queryId: String): RecordQuery = RecordQuery(queryId, typeScope = TypeScope.BASIC)

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionRecordsViewModel(
    private val sessions: SessionController,
    private val collection: CollectionController,
    private val records: NotificationRepository,
    private val catalog: AppCatalogPort,
    private val access: NotificationAccessPort,
    private val calendar: CalendarRefreshSource,
    analysis: AnalysisController,
) : ViewModel() {
    val collectionState = collection.state
    val analysisFailure = analysis.failure
    private val query = MutableStateFlow(defaultRecordsQuery(UUID.randomUUID().toString()))
    val recordQuery = query.asStateFlow()
    fun openList(context: UserContext, request: RecordQuery) {
        if (active() == context) query.value = request.copy(queryId = UUID.randomUUID().toString())
    }
    fun selectFinalFilter(context: UserContext, filter: FinalFilter) {
        if (active() == context && query.value.finalFilter != filter)
            query.value = query.value.copy(queryId = UUID.randomUUID().toString(), finalFilter = filter)
    }
    val recordState = combine(sessions.state, query) { session, request -> (session as? SessionState.Active)?.context to request }
        .flatMapLatest { (context, request) -> if (context == null) flowOf(LoadState.Loading) else records.observeRecords(context, request) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoadState.Loading)
    private val mutableApps = MutableStateFlow<LoadState<List<AppDescriptor>>>(LoadState.Loading)
    val apps = mutableApps.asStateFlow()
    private val mutableAction = MutableStateFlow(CollectionActionState())
    val action = mutableAction.asStateFlow()
    private var actionId = 0L
    private var catalogJob: Job? = null
    private var catalogContext: UserContext? = null

    fun search(context: UserContext, text: String) {
        if (active() == context) query.value = query.value.copy(queryId = UUID.randomUUID().toString(), searchText = text)
    }
    fun visibleSearch(context: UserContext): String = if (catalogContext == context) query.value.searchText else ""
    fun retryRecords(context: UserContext) {
        if (active() == context) query.value = query.value.copy(queryId = UUID.randomUUID().toString())
    }
    fun deleteAll(context: UserContext) {
        if (active() != context || mutableAction.value.busy) return
        val id = ++actionId
        mutableAction.value = CollectionActionState(busy = true, id = id)
        val ticket = records.deleteAll(context)
        viewModelScope.launch {
            val result = ticket.awaitResult()
            if (active() != context || id != actionId) return@launch
            mutableAction.value = CollectionActionState(message = when (result) {
                is CommandResult.Applied -> "${result.value.deletedCount}개 기록을 삭제했습니다."
                is CommandResult.Failed -> "삭제 결과를 확인하지 못했습니다. 다시 불러와 확인해 주세요."
                is CommandResult.Rejected -> "현재 이 작업을 진행할 수 없습니다."
                CommandResult.Superseded -> null
            }, id = id)
        }
    }
    fun onForeground() {
        calendar.refreshNow()
        val context = active() ?: return
        if (catalogContext != context) {
            catalogContext = context
            catalogJob?.cancel(); catalogJob = null
            mutableApps.value = LoadState.Loading
            mutableAction.value = CollectionActionState(id = ++actionId)
            query.value = defaultRecordsQuery(UUID.randomUUID().toString())
        }
        loadApps(context)
        if (collection.state.value.context != context || collection.state.value.initialization != InitializationState.READY) return
        val ticket = collection.refreshEnvironment(context)
        viewModelScope.launch {
            val result = ticket.awaitResult()
            if (active() == context && result is CommandResult.Failed && !mutableAction.value.busy)
                mutableAction.value = CollectionActionState(message = "수집 환경을 확인하지 못했습니다. 다시 확인해 주세요.", id = ++actionId)
        }
    }

    fun loadApps(context: UserContext) {
        if (active() != context) return
        if (catalogJob?.isActive == true) return
        mutableApps.value = LoadState.Loading
        catalogJob = viewModelScope.launch {
            val state = try {
                when (val result = catalog.loadVisibleApps()) {
                    is CommandResult.Applied -> LoadState.Content(result.value)
                    is CommandResult.Failed -> LoadState.Error(result.error)
                    is CommandResult.Rejected -> LoadState.Error(AppError(result.reason.code, false))
                    CommandResult.Superseded -> return@launch
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { LoadState.Error(AppError(AppCode.READ_FAILED, true)) }
            if (active() == context) mutableApps.value = state
        }
    }

    fun start(context: UserContext) {
        if (active() == context && !mutableAction.value.busy) run(context, collection.requestStart(context), "수집을 시작했습니다.", finishSetup = true)
    }
    fun stop(context: UserContext) {
        if (active() == context) run(context, collection.requestStop(context), "수집을 중지했습니다.", finishSetup = true)
    }
    fun saveApps(context: UserContext, packages: Set<String>) {
        if (active() != context) return
        if (!mutableAction.value.busy) run(context, collection.setSelectedApps(context, packages.toSet()), "수집 앱을 저장했습니다.", true)
    }
    fun retryInitialization(context: UserContext) {
        if (active() == context) run(context, collection.retryInitialization(context), "수집 준비를 다시 확인했습니다.")
    }
    fun retryStorage(context: UserContext) {
        if (active() != context) return
        val block = collection.state.value.storageBlock ?: return
        run(context, collection.retryStorage(context, block.blockId), "저장 상태를 다시 확인했습니다.", finishSetup = true)
    }
    fun retryStop(context: UserContext) {
        if (active() != context) return
        val failure = collection.state.value.controlWriteError?.takeIf { it.kind == ControlWriteKind.STOP } ?: return
        run(context, collection.retryStopPersistence(context, failure.failedRequestId), "중지 설정을 저장했습니다.", finishSetup = true)
    }
    fun openSettings(context: UserContext) {
        if (active() != context) return
        if (access.openAccessSettings() !is CommandResult.Applied)
            mutableAction.value = CollectionActionState(message = "알림 접근 설정을 열 수 없습니다.", id = ++actionId)
    }
    private fun active() = (sessions.state.value as? SessionState.Active)?.context
    private fun run(context: UserContext, ticket: CommandTicket<CollectionSnapshot>, success: String, selection: Boolean = false, finishSetup: Boolean = false) {
        val id = ++actionId
        mutableAction.value = CollectionActionState(busy = true, id = id)
        viewModelScope.launch {
            val result = ticket.awaitResult()
            if (active() != context || id != actionId) return@launch
            val message = when (result) {
                is CommandResult.Applied -> success
                is CommandResult.Failed -> "설정을 적용하지 못했습니다. 현재 상태를 확인하고 다시 시도해 주세요."
                is CommandResult.Rejected -> "아직 이 작업을 진행할 수 없습니다. 수집 준비 상태를 확인해 주세요."
                CommandResult.Superseded -> null
            }
            mutableAction.value = CollectionActionState(message = message,
                selectionSavedFor = context.takeIf { selection && result is CommandResult.Applied }, id = id,
                setupCompletedFor = context.takeIf { finishSetup && result is CommandResult.Applied })
        }
    }
}
