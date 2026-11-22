package com.team8.notificationinsight.ui.keywords

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.KeywordDirection
import com.team8.notificationinsight.core.model.KeywordRule
import com.team8.notificationinsight.ui.settings.SettingsPhase

/** 키워드 목록이 비었을 때만 보여 주는 추천 칩(KEY-10). 누를 때만 등록하고 자동으로 넣지 않는다. */
val SUGGESTED_KEYWORDS: List<Pair<String, KeywordDirection>> =
    listOf("과제", "마감", "결제", "배송").map { it to KeywordDirection.INCREASE } +
        listOf("할인", "이벤트").map { it to KeywordDirection.DECREASE }

/** 추가·수정 입력창. keywordId가 null이면 새 키워드다. 취소하면 버려져 저장된 값은 그대로다(KEY-03). */
data class KeywordEditor(
    val keywordId: String?,
    val phrase: String = "",
    val direction: KeywordDirection = KeywordDirection.INCREASE,
    val saving: Boolean = false,
    val error: String? = null,
)

data class KeywordUiState(
    val phase: SettingsPhase = SettingsPhase.LOADING,
    val keywords: List<KeywordRule> = emptyList(),
    val editor: KeywordEditor? = null,
    /** 저장 중인 키워드(활성 전환·삭제·추천 등록 중). 추천 칩은 문구로 표시한다. */
    val busy: Set<String> = emptySet(),
    val message: String? = null,
) {
    val showSuggestions: Boolean get() = phase == SettingsPhase.CONTENT && keywords.isEmpty()
}

/** 명령 결과를 화면 문구로. 성공·Superseded는 null. 실패는 기존 값을 보존했다고 알린다(KEY-08). */
fun keywordMessage(result: CommandResult<*>): String? = when (result) {
    is CommandResult.Applied, CommandResult.Superseded -> null
    is CommandResult.Rejected -> when (result.reason.code) {
        AppCode.INVALID_INPUT -> "문구를 입력해 주세요."
        AppCode.DUPLICATE_KEYWORD -> "이미 등록된 문구예요."
        AppCode.NOT_FOUND -> "이미 삭제된 키워드예요."
        else -> "저장 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요."
    }
    is CommandResult.Failed -> "저장 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요."
}

/** 저장 뒤 입력창을 닫을지. 성공이나 이미 삭제된 대상이면 닫고, 거절·실패면 입력을 지키려고 열어 둔다(KEY-03·09). */
fun closesEditor(result: CommandResult<*>): Boolean =
    result is CommandResult.Applied || (result as? CommandResult.Rejected)?.reason?.code == AppCode.NOT_FOUND
