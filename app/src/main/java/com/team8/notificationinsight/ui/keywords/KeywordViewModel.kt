package com.team8.notificationinsight.ui.keywords

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.RuleRepository
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.settings.SettingsPhase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * 키워드 화면 ViewModel(T-16, KEY-01~10). RuleRepository만 부른다.
 * UserContext마다 새로 만든다. 계정이 바뀌면 입력 중이던 내용은 이 인스턴스와 함께 버려진다(KEY-09).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeywordViewModel(
    private val context: UserContext,
    private val rules: RuleRepository,
) : ViewModel() {
    private val reloads = MutableStateFlow(0)
    private val _state = MutableStateFlow(KeywordUiState())
    val state: StateFlow<KeywordUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            reloads.flatMapLatest { rules.observeRules(context) }.collect { load ->
                _state.update {
                    when (load) {
                        LoadState.Loading -> it.copy(phase = SettingsPhase.LOADING)
                        is LoadState.Error -> it.copy(phase = SettingsPhase.ERROR)
                        is LoadState.Content -> it.copy(phase = SettingsPhase.CONTENT, keywords = load.value.keywords)
                    }
                }
            }
        }
    }

    fun retry() = reloads.update { it + 1 }

    fun openNew() = _state.update { it.copy(editor = KeywordEditor(keywordId = null), message = null) }

    fun openEdit(keywordId: String) {
        val rule = _state.value.keywords.firstOrNull { it.ref.keywordId == keywordId } ?: return
        _state.update { it.copy(editor = KeywordEditor(keywordId, rule.phrase, rule.direction), message = null) }
    }

    fun editPhrase(phrase: String) = _state.update { s -> s.copy(editor = s.editor?.copy(phrase = phrase, error = null)) }
    fun editDirection(direction: KeywordDirection) = _state.update { s -> s.copy(editor = s.editor?.copy(direction = direction)) }
    fun cancelEdit() = _state.update { it.copy(editor = null) }

    /** 성공하면 닫는다. 거절·실패면 입력창을 열어 둔 채 이유를 보여 준다. 이미 삭제된 대상은 닫는다(KEY-09). */
    fun saveEdit() {
        val editor = _state.value.editor ?: return
        if (editor.saving) return
        _state.update { it.copy(editor = editor.copy(saving = true, error = null)) }
        val ticket = if (editor.keywordId == null) {
            rules.createKeyword(context, KeywordDraft(editor.phrase, editor.direction))
        } else {
            rules.updateKeyword(context, editor.keywordId, KeywordPatch(phrase = editor.phrase, direction = editor.direction))
        }
        viewModelScope.launch {
            val result = ticket.awaitResult()
            val gone = (result as? CommandResult.Rejected)?.reason?.code == AppCode.NOT_FOUND
            _state.update {
                if (result is CommandResult.Applied || gone) it.copy(editor = null, message = keywordMessage(result))
                else it.copy(editor = it.editor?.copy(saving = false, error = keywordMessage(result)))
            }
        }
    }

    fun setEnabled(keywordId: String, enabled: Boolean) = track(keywordId) { rules.setKeywordEnabled(context, keywordId, enabled) }

    /** 화면에서 확인을 받은 뒤 부른다(KEY-04). */
    fun delete(keywordId: String) = track(keywordId) { rules.deleteKeyword(context, keywordId) }

    fun addSuggestion(phrase: String, direction: KeywordDirection) = track(phrase) { rules.createKeyword(context, KeywordDraft(phrase, direction)) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** 같은 대상에 대한 요청이 끝나기 전에는 다시 보내지 않는다. 결과는 저장소 관측으로 다시 그려진다. */
    private fun track(key: String, send: () -> CommandTicket<*>) {
        if (key in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + key, message = null) }
        val ticket = send()
        viewModelScope.launch {
            val message = keywordMessage(ticket.awaitResult())
            _state.update { it.copy(busy = it.busy - key, message = message) }
        }
    }
}
