package com.team8.notificationinsight.ui.settings

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.LoadState
import com.team8.notificationinsight.core.model.ScoringSettings

/** 판정 기준 화면의 세 항목(명세 1.1 7.3 표). 설명은 행동 이름만 쓴다. */
enum class ScoringItem(val title: String, val description: String, val range: IntRange) {
    KEYWORD("키워드 점수", "올리는 키워드가 있으면 +, 내리는 키워드가 있으면 −", ScoringSettings.KEYWORD_RANGE),
    APP("앱 점수", "중요도 높음 앱은 +, 낮음 앱은 −, 보통은 0", ScoringSettings.APP_RANGE),
    CATEGORY("알림 분류 점수", "메시지·부재중 전화·일정·리마인더는 +, 프로모션·추천은 −", ScoringSettings.CATEGORY_RANGE),
}

fun ScoringSettings.valueOf(item: ScoringItem): Int = when (item) {
    ScoringItem.KEYWORD -> keywordPoints
    ScoringItem.APP -> appPoints
    ScoringItem.CATEGORY -> categoryPoints
}

/** CFG-01: 5점 단위로만 움직이고 범위를 넘지 않는다. 끝에 닿으면 그대로 둔다. */
fun ScoringSettings.stepped(item: ScoringItem, up: Boolean): ScoringSettings {
    val next = (valueOf(item) + if (up) ScoringSettings.STEP else -ScoringSettings.STEP)
    if (next !in item.range) return this
    return when (item) {
        ScoringItem.KEYWORD -> copy(keywordPoints = next)
        ScoringItem.APP -> copy(appPoints = next)
        ScoringItem.CATEGORY -> copy(categoryPoints = next)
    }
}

fun ScoringSettings.canStep(item: ScoringItem, up: Boolean): Boolean = stepped(item, up) != this

enum class SettingsPhase { LOADING, CONTENT, ERROR }
enum class SaveNotice { SAVED, SAVE_FAILED, REJECTED }

/**
 * saved는 저장소가 알려 준 현재 값, draft는 화면에서 고치는 중인 값이다.
 * 읽기에 실패하면 saved·draft가 없고, 기본값을 대신 보여 주지 않는다(CFG-05).
 */
data class ScoringUiState(
    val phase: SettingsPhase = SettingsPhase.LOADING,
    val saved: ScoringSettings? = null,
    val draft: ScoringSettings? = null,
    val saving: Boolean = false,
    val notice: SaveNotice? = null,
) {
    val hasChanges: Boolean get() = draft != null && draft != saved
    val canSave: Boolean get() = hasChanges && !saving && saved != null
    val canResetToDefault: Boolean get() = draft != null && draft != ScoringSettings.DEFAULT && !saving
}

/** 저장소 값이 새로 오면 saved를 바꾸고, 사용자가 고치던 중이 아니면 draft도 따라간다. */
fun ScoringUiState.withLoad(load: LoadState<ScoringSettings>): ScoringUiState = when (load) {
    LoadState.Loading -> if (saved == null) copy(phase = SettingsPhase.LOADING) else this
    is LoadState.Error -> copy(phase = SettingsPhase.ERROR, saved = null, draft = null)
    is LoadState.Content -> copy(
        phase = SettingsPhase.CONTENT,
        saved = load.value,
        draft = if (draft == null || draft == saved) load.value else draft,
    )
}

fun ScoringUiState.withStep(item: ScoringItem, up: Boolean): ScoringUiState =
    if (draft == null || saving) this else copy(draft = draft.stepped(item, up), notice = null)

/** CFG-02: 기본값으로 바꾼 뒤 저장 버튼으로 확정한다. */
fun ScoringUiState.withDefaultDraft(): ScoringUiState =
    if (draft == null || saving) this else copy(draft = ScoringSettings.DEFAULT, notice = null)

fun ScoringUiState.withSaveResult(result: CommandResult<ScoringSettings>): ScoringUiState = when (result) {
    is CommandResult.Applied -> copy(saving = false, saved = result.value, draft = result.value, notice = SaveNotice.SAVED)
    is CommandResult.Rejected -> copy(saving = false, notice = SaveNotice.REJECTED)
    // 실패해도 고치던 값은 남겨 다시 저장할 수 있게 한다. 저장된 값은 바뀌지 않았다.
    is CommandResult.Failed, CommandResult.Superseded -> copy(saving = false, notice = SaveNotice.SAVE_FAILED)
}
