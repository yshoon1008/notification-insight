package com.team8.notificationinsight.core.model

data class NotificationContent(
    val packageName: String,
    val appLabel: String?,
    val title: String?,
    val body: String?,
    val firstObservedAt: EpochMillis,
    val lastContentUpdatedAt: EpochMillis,
    val contentVersion: Long,
    val isGroupSummary: Boolean,
    val isOngoing: Boolean,
    /** 발신 앱이 붙인 Notification.category 원래 값. 없으면 null. 바뀌면 분석 입력이 바뀌므로 contentVersion을 올린다(명세 1.1 8.1·COL-06). */
    val category: String? = null,
) {
    val isBasic: Boolean get() = !isGroupSummary && !isOngoing
    override fun toString(): String = "NotificationContent(contentVersion=$contentVersion, text=REDACTED)"
}

data class AnalysisProgress(
    val status: AnalysisStatus,
    val generation: Long,
    val errorCode: AppCode? = null,
)

data class AutomaticAnalysis(
    /** "(광고)" 일반 확정처럼 점수를 계산하지 않은 결과는 null(명세 1.1 8.3). */
    val score: Int?,
    val importance: AutoImportance,
    val contentVersion: Long,
    val generation: Long,
    val rulesRevision: Long,
    val algorithmVersion: String,
    val appImportanceUsed: AppImportance,
    val reasons: AnalysisReasons,
)

data class RemovalObservation(
    val rawReason: Int,
    val observedAt: EpochMillis,
    /**
     * 최초 관측부터 제거 관측까지 걸린 시간(명세 1.1 6.3·10.3). 사유와 관계없이 남긴다.
     * 같은 수집 구간에서 단조 시계로 잰 값만 넣고, 확인할 수 없으면 null(시간 모름).
     */
    val elapsedMillis: DurationMillis? = null,
) {
    // NotificationListenerService constants; all other values remain OTHER.
    val reactionState: ReactionState get() = when (rawReason) {
        1 -> ReactionState.CLICK
        2, 3 -> ReactionState.DISMISSED
        else -> ReactionState.OTHER
    }
}

data class NotificationRecord(
    val ref: RecordRef,
    val content: NotificationContent,
    val progress: AnalysisProgress,
    val automaticAnalysis: AutomaticAnalysis?,
    val userImportance: UserImportance?,
    val removal: RemovalObservation?,
    val processing: ProcessingObservation,
) {
    val validAutomaticAnalysis: AutomaticAnalysis? get() = automaticAnalysis?.takeIf {
        content.isBasic && progress.status == AnalysisStatus.COMPLETED &&
            it.contentVersion == content.contentVersion && it.generation == progress.generation
    }
    val finalImportance: AutoImportance? get() = when (userImportance) {
        UserImportance.IMPORTANT -> AutoImportance.IMPORTANT
        UserImportance.NORMAL -> AutoImportance.NORMAL
        null -> validAutomaticAnalysis?.importance
    }
    val reactionState: ReactionState get() = removal?.reactionState ?: ReactionState.UNOBSERVED
}
