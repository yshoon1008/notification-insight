package com.team8.notificationinsight.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.ScoringSettingsRepository
import com.team8.notificationinsight.core.model.UserContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** 판정 기준 화면 ViewModel(CFG-01~06). 저장소 인터페이스만 부른다. 계산은 ScoringSettingsUi.kt의 순수 함수. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScoringSettingsViewModel(
    private val context: UserContext,
    private val repository: ScoringSettingsRepository,
) : ViewModel() {
    private val reloads = MutableStateFlow(0)
    private val mutableState = MutableStateFlow(ScoringUiState())
    val state: StateFlow<ScoringUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            reloads.flatMapLatest { repository.observeScoring(context) }
                .collect { load -> mutableState.update { it.withLoad(load) } }
        }
    }

    fun step(item: ScoringItem, up: Boolean) = mutableState.update { it.withStep(item, up) }

    fun useDefaults() = mutableState.update { it.withDefaultDraft() }

    fun retry() = reloads.update { it + 1 }

    fun save() {
        val draft = mutableState.value.takeIf { it.canSave }?.draft ?: return
        mutableState.update { it.copy(saving = true, notice = null) }
        val ticket = repository.setScoring(context, draft)
        viewModelScope.launch {
            val result = ticket.awaitResult()
            mutableState.update { it.withSaveResult(result) }
        }
    }
}
