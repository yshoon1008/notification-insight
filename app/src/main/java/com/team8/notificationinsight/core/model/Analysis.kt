package com.team8.notificationinsight.core.model

data class MatchedKeyword(val keywordId: String, val phrase: String, val direction: KeywordDirection)
enum class AnalysisExceptionReason { NO_USABLE_TEXT, CONFLICTING_KEYWORDS }
data class AnalysisReasons(
    val formatVersion: Int = 1,
    val baseScore: Int,
    val appContribution: Int,
    val increaseContribution: Int,
    val decreaseContribution: Int,
    val matchedKeywords: List<MatchedKeyword>,
    val exceptionReasons: Set<AnalysisExceptionReason>,
)
data class AnalysisAttemptRef(val ref: RecordRef, val contentVersion: Long, val generation: Long)
data class AnalysisInput(
    val attempt: AnalysisAttemptRef,
    val content: NotificationContent,
    val appImportance: AppImportance,
    val activeKeywords: List<KeywordRule>,
    val rulesRevision: Long,
    val algorithmVersion: String,
)
data class AnalysisOutput(
    val score: Int,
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
