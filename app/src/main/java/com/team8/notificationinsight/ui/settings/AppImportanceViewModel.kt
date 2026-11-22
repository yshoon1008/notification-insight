package com.team8.notificationinsight.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.RuleRepository
import com.team8.notificationinsight.core.contract.ScoringSettingsRepository
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.LoadState
import com.team8.notificationinsight.core.model.UserContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * 앱 중요도 화면 ViewModel(T-18, APP-01~06). 공통 계약(RuleRepository·AppCatalogPort)만 부른다.
 * 앱 목록은 수집 앱 선택과 관계없이 런처에 보이는 앱 전체다(APP-04).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppImportanceViewModel(
    private val context: UserContext,
    private val rules: RuleRepository,
    private val catalog: AppCatalogPort,
    scoring: ScoringSettingsRepository? = null,
) : ViewModel() {
    private val sources = MutableStateFlow(AppImportanceSources())
    private val reloads = MutableStateFlow(0)
    private var catalogJob: Job? = null
    val state: StateFlow<AppImportanceUiState> = sources
        .map { it.toUiState() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppImportanceUiState())

    init {
        viewModelScope.launch {
            reloads.flatMapLatest { rules.observeRules(context) }.collect { load ->
                val appRules = when (load) {
                    LoadState.Loading -> LoadState.Loading
                    is LoadState.Error -> load
                    is LoadState.Content -> LoadState.Content(load.value.appRules)
                }
                sources.update { it.withRules(appRules) }
            }
        }
        if (scoring != null) {
            viewModelScope.launch {
                reloads.flatMapLatest { scoring.observeScoring(context) }.collect { load ->
                    sources.update { it.copy(appPoints = (load as? LoadState.Content)?.value?.appPoints) }
                }
            }
        }
        loadCatalog()
    }

    /** 저장소 읽기 실패와 앱 목록 실패를 함께 다시 시도한다. */
    fun retry() {
        reloads.update { it + 1 }
        loadCatalog()
    }

    /** 낮음·보통·높음 선택. 개별 초기화는 NORMAL(APP-03). 실패하면 이전 값으로 되돌리고 알린다. */
    fun setImportance(packageName: String, importance: AppImportance) {
        val row = sources.value.toUiState().rows.firstOrNull { it.packageName == packageName } ?: return
        if (row.saving || row.importance == importance) return
        sources.update { it.withRequest(packageName, importance) }
        val ticket = rules.setAppImportance(context, packageName, importance)
        viewModelScope.launch {
            val succeeded = ticket.awaitResult() is CommandResult.Applied
            sources.update { it.withResult(packageName, row.label, succeeded) }
        }
    }

    private fun loadCatalog() {
        catalogJob?.cancel()
        sources.update { it.copy(catalog = CatalogState.Loading) }
        catalogJob = viewModelScope.launch {
            val result = try { catalog.loadVisibleApps() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                sources.update { it.copy(catalog = CatalogState.Failed) }
                return@launch
            }
            sources.update {
                it.copy(catalog = if (result is CommandResult.Applied) CatalogState.Loaded(result.value) else CatalogState.Failed)
            }
        }
    }
}
