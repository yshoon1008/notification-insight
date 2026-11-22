package com.team8.notificationinsight.core.model

data class MatchedKeyword(val keywordId: String, val phrase: String, val direction: KeywordDirection)

/**
 * 점수 구간보다 먼저 판정을 정한 이유(명세 1.1 8.1 판정 순서 2·4·5).
 * AD_LABEL은 점수를 계산하지 않고 일반으로 확정한다. 나머지 둘은 참고 점수를 함께 남기고 확인 필요다.
 */
enum class AnalysisExceptionReason { AD_LABEL, NO_USABLE_TEXT, CONFLICTING_KEYWORDS }

/**
 * 판정에 실제로 쓴 항목별 점수(명세 1.1 4.5·ANL-12).
 * 기여값은 부호가 있는 값이다(감소 키워드·낮음 앱·내리는 분류는 음수).
 * scoring은 분석 당시 판정 기준 점수라서, 나중에 설정을 바꿔도 이 기록의 근거는 그대로 보인다.
 */
data class AnalysisReasons(
    val formatVersion: Int = 2,
    val baseScore: Int,
    val scoring: ScoringSettings,
    val appContribution: Int,
    val increaseContribution: Int,
    val decreaseContribution: Int,
    /** 분석에 쓴 Notification.category 원래 값. 없으면 null. */
    val category: String?,
    val categoryContribution: Int,
    val matchedKeywords: List<MatchedKeyword>,
    val exceptionReasons: Set<AnalysisExceptionReason>,
)
data class AnalysisAttemptRef(val ref: RecordRef, val contentVersion: Long, val generation: Long)

/**
 * 분석 시작 때 고정하는 입력(명세 1.1 4.5). 알림 분류는 content.category로 들어온다.
 * scoring은 저장소에서 읽은 값만 넣는다. 조회 실패를 기본값으로 바꿔 넣지 않는다(CFG-05·ANL-02).
 */
data class AnalysisInput(
    val attempt: AnalysisAttemptRef,
    val content: NotificationContent,
    val appImportance: AppImportance,
    val activeKeywords: List<KeywordRule>,
    val scoring: ScoringSettings,
    val rulesRevision: Long,
    val algorithmVersion: String,
)

/** score는 "(광고)" 일반 확정처럼 점수를 계산하지 않은 경우 null이다(명세 1.1 8.3 표의 "−"). */
data class AnalysisOutput(
    val score: Int?,
    val autoImportance: AutoImportance,
    val reasons: AnalysisReasons,
    val algorithmVersion: String,
)
sealed interface AnalysisPreparation {
    data class Ready(val input: AnalysisInput) : AnalysisPreparation
    data class Skipped(val reason: AppCode) : AnalysisPreparation
    data class Failed(val error: AppError) : AnalysisPreparation
}
enum class ApplyOutcome { APPLIED, IGNORED_STALE, IGNORED_MISSING }
data class AnalysisIssue(val context: UserContext, val error: AppError)
