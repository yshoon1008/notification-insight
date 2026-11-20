package com.team8.notificationinsight.analysis

import com.team8.notificationinsight.core.contract.ImportanceAnalyzer
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.text.matchesKeyword

/**
 * 규칙 점수 분석기(T-11, 명세 1.1 8장). 순수 Kotlin이고 입력 하나만 보고 계산한다.
 * 같은 입력이면 항상 같은 결과다(ANL-03). 누름·지움 같은 반응은 입력에 없고 점수에 쓰지 않는다(ANL-11).
 *
 * 판정 순서(8.1)
 * 1. 그룹 요약·지속 알림 → 분석 제외. AnalysisRunner가 이 함수를 부르기 전에 거른다(인터페이스 설계 9.1).
 * 2. 제목 또는 본문이 "(광고)"로 시작 → 점수 없이 일반 확정
 * 3·4. 제목·본문 모두 분석할 텍스트가 없음 → 확인 필요(참고 점수 함께)
 * 5. 올리는·내리는 키워드가 함께 일치 → 확인 필요(참고 점수 함께)
 * 6. 점수 60~100 중요, 40~59 확인 필요, 0~39 일반
 */
class RuleBasedImportanceAnalyzer : ImportanceAnalyzer {

    override fun analyze(input: AnalysisInput): AnalysisOutput {
        val content = input.content
        require(content.isBasic) { "Group summaries and ongoing notifications are excluded before analysis." }
        require(input.scoring.isValid) { "Scoring settings must be validated before they are stored." }
        require(input.algorithmVersion == ALGORITHM_VERSION) { "Unexpected algorithm version." }

        // 8.1-2: "(광고)" 표기는 다른 항목과 관계없이 일반 확정. 점수는 계산하지 않는다(8.3 표의 "−").
        if (startsWithAdLabel(content.title) || startsWithAdLabel(content.body)) {
            return AnalysisOutput(
                score = null,
                autoImportance = AutoImportance.NORMAL,
                reasons = reasons(input, matched = emptyList(), app = 0, increase = 0, decrease = 0, category = 0,
                    exceptions = setOf(AnalysisExceptionReason.AD_LABEL)),
                algorithmVersion = input.algorithmVersion,
            )
        }

        val scoring = input.scoring
        val matched = matchedKeywords(content, input.activeKeywords, scoring)
        val increase = if (matched.any { it.direction == KeywordDirection.INCREASE }) scoring.keywordPoints else 0
        val decrease = if (matched.any { it.direction == KeywordDirection.DECREASE }) -scoring.keywordPoints else 0
        val app = appContribution(input.appImportance, scoring)
        val category = categoryContribution(content.category, scoring)
        val score = (BASE_SCORE + app + increase + decrease + category).coerceIn(MIN_SCORE, MAX_SCORE)

        // 8.1-3·4: 제목·본문 중 하나라도 텍스트가 있으면 그것으로 계산한다. 둘 다 없을 때만 확인 필요.
        val exception = when {
            !hasUsableText(content.title) && !hasUsableText(content.body) -> AnalysisExceptionReason.NO_USABLE_TEXT
            // 8.1-5: 같은 알림에 올리는·내리는 키워드가 함께 있으면 점수와 관계없이 확인 필요.
            increase != 0 && decrease != 0 -> AnalysisExceptionReason.CONFLICTING_KEYWORDS
            else -> null
        }
        return AnalysisOutput(
            score = score,
            autoImportance = if (exception != null) AutoImportance.REVIEW else importanceOf(score),
            reasons = reasons(input, matched, app, increase, decrease, category, setOfNotNull(exception)),
            algorithmVersion = input.algorithmVersion,
        )
    }

    private fun reasons(
        input: AnalysisInput,
        matched: List<MatchedKeyword>,
        app: Int,
        increase: Int,
        decrease: Int,
        category: Int,
        exceptions: Set<AnalysisExceptionReason>,
    ) = AnalysisReasons(
        baseScore = BASE_SCORE,
        scoring = input.scoring,
        appContribution = app,
        increaseContribution = increase,
        decreaseContribution = decrease,
        category = input.content.category,
        categoryContribution = category,
        matchedKeywords = matched,
        exceptionReasons = exceptions,
    )

    companion object {
        /** 규칙이 바뀌면 올린다. AnalysisRunner는 이 값을 입력에 넣는다. */
        const val ALGORITHM_VERSION = "rules-1.1"

        /** 명세 1.1 8.1: 출발점 30, 기준선 60·40은 고정(사용자 설정 아님). */
        const val BASE_SCORE = 30
        const val IMPORTANT_FROM = 60
        const val REVIEW_FROM = 40
        private const val MIN_SCORE = 0
        private const val MAX_SCORE = 100
        private const val AD_LABEL = "(광고)"

        /** 8.1-6: 60~100 중요, 40~59 확인 필요, 0~39 일반. */
        fun importanceOf(score: Int): AutoImportance = when {
            score >= IMPORTANT_FROM -> AutoImportance.IMPORTANT
            score >= REVIEW_FROM -> AutoImportance.REVIEW
            else -> AutoImportance.NORMAL
        }

        /** 8.1-2: 앞뒤 공백을 지운 뒤 "(광고)"로 시작하는지. */
        fun startsWithAdLabel(field: String?): Boolean = field?.trim()?.startsWith(AD_LABEL) == true

        /** null·빈 문자열·공백뿐인 필드는 분석할 텍스트로 치지 않는다(인터페이스 설계 4.1). */
        private fun hasUsableText(field: String?): Boolean = !field.isNullOrBlank()

        /**
         * 7.1·8.1: 제목·본문 각각 단순 포함. 같은 방향 키워드가 여러 개·여러 번 일치해도 점수는 방향마다 한 번.
         * 키워드 점수가 0이면 키워드는 근거에도 충돌 판정에도 쓰지 않는다(CFG-06).
         * 결과 순서를 고정해 같은 입력이면 같은 근거가 나오게 한다(ANL-03).
         */
        private fun matchedKeywords(
            content: NotificationContent,
            keywords: List<KeywordRule>,
            scoring: ScoringSettings,
        ): List<MatchedKeyword> {
            if (scoring.keywordPoints == 0) return emptyList()
            return keywords
                .filter { it.enabled && matchesKeyword(content.title, content.body, it.normalizedPhrase) }
                .distinctBy { it.ref.keywordId }
                .sortedWith(compareBy({ it.direction }, { it.normalizedPhrase }, { it.ref.keywordId }))
                .map { MatchedKeyword(it.ref.keywordId, it.phrase, it.direction) }
        }

        /** 8.1: 앱 중요도 높음 +앱 점수, 보통 0, 낮음 −앱 점수. */
        private fun appContribution(importance: AppImportance, scoring: ScoringSettings): Int = when (importance) {
            AppImportance.HIGH -> scoring.appPoints
            AppImportance.NORMAL -> 0
            AppImportance.LOW -> -scoring.appPoints
        }

        /** 8.1: 올리는 분류 +분류 점수, 내리는 분류 −분류 점수, 그 외 0. */
        private fun categoryContribution(category: String?, scoring: ScoringSettings): Int =
            when (NotificationCategories.signalOf(category)) {
                CategorySignal.RAISE -> scoring.categoryPoints
                CategorySignal.LOWER -> -scoring.categoryPoints
                CategorySignal.NONE -> 0
            }
    }
}
