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
    val score: Int,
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
    val validClickElapsedMillis: DurationMillis? = null,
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
