package com.team8.notificationinsight.core.model

data class KeywordText(val phrase: String, val normalizedPhrase: String)
data class KeywordRule(
    val ref: KeywordRef,
    val phrase: String,
    val normalizedPhrase: String,
    val direction: KeywordDirection,
    val enabled: Boolean,
)
data class KeywordDraft(
    val phrase: String,
    val direction: KeywordDirection = KeywordDirection.INCREASE,
    val enabled: Boolean = true,
)
data class KeywordPatch(
    val phrase: String? = null,
    val direction: KeywordDirection? = null,
    val enabled: Boolean? = null,
)
data class AppRule(val packageName: String, val label: String?, val importance: AppImportance)

/**
 * 판정 기준 점수(명세 1.1 7.3). 항목마다 숫자 하나만 두고, 올리는 쪽은 +, 내리는 쪽은 −로 쓴다.
 * 출발점 30과 기준선 60·40은 고정이라 여기 두지 않는다.
 * UID별로 키워드·앱 중요도와 따로 저장한다(CFG-06). 저장한 적 없으면 DEFAULT를 쓰되, 조회 실패는 DEFAULT로 대체하지 않는다(CFG-05).
 */
data class ScoringSettings(
    val keywordPoints: Int,
    val appPoints: Int,
    val categoryPoints: Int,
) {
    /** CFG-01: 범위 안이고 5점 단위인지. 아니면 저장하지 않는다. */
    val isValid: Boolean get() =
        keywordPoints.isAllowedIn(KEYWORD_RANGE) && appPoints.isAllowedIn(APP_RANGE) && categoryPoints.isAllowedIn(CATEGORY_RANGE)

    companion object {
        const val STEP = 5
        val KEYWORD_RANGE = 0..50
        val APP_RANGE = 0..50
        val CATEGORY_RANGE = 0..20
        val DEFAULT = ScoringSettings(keywordPoints = 40, appPoints = 20, categoryPoints = 5)

        private fun Int.isAllowedIn(range: IntRange) = this in range && this % STEP == 0
    }
}
data class RuleCatalog(val keywords: List<KeywordRule>, val appRules: List<AppRule>, val rulesRevision: Long)
