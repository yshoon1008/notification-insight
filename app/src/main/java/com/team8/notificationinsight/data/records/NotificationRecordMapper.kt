package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule
import com.team8.notificationinsight.data.local.view.NotificationProjection

internal class NotificationRecordMapper(private val decodeReasons: (String) -> AnalysisReasons = AnalysisReasonsReader::decode) {
    fun map(projection: NotificationProjection, ownerUid: String, readAt: Long): NotificationRecord {
        val row = projection.record
        checkData(row.ownerUid == ownerUid && row.recordId.isNotBlank() && row.packageName.isNotBlank())
        checkData(row.contentVersion >= 1 && row.analysisGeneration >= 0)
        checkData(row.analysisContentVersion == null || row.analysisContentVersion >= 1)
        checkData(row.analysisRulesRevision == null || row.analysisRulesRevision >= 0)
        checkData((row.removedObservedAt == null) == (row.removalReason == null))
        val content = NotificationContent(row.packageName, row.appLabel, row.title, row.body, row.firstObservedAt,
            row.lastContentUpdatedAt, row.contentVersion, row.isGroupSummary, row.isOngoing, row.notificationCategory)
        // Even a manually classified record must not conceal corrupt persisted reason JSON.
        val reasons = row.analysisReasonJson?.let(decodeReasons)
        if (content.isBasic && row.analysisStatus == AnalysisStatus.COMPLETED) {
            checkData(row.analysisContentVersion != null)
            if (row.analysisContentVersion == row.contentVersion) checkData(projection.hasValidAutoAnalysis)
        }
        val automatic = if (!projection.hasValidAutoAnalysis) null else {
            val evidence = reasons ?: throw RecordDataException()
            checkData(evidence.category == content.category)
            val ad = AnalysisExceptionReason.AD_LABEL in evidence.exceptionReasons
            checkData((row.analysisDecisionRule == DbAnalysisDecisionRule.AD_LABEL) == ad)
            if (ad) {
                checkData(row.analysisScore == null && row.autoImportance == AutoImportance.NORMAL)
                checkData(evidence.exceptionReasons == setOf(AnalysisExceptionReason.AD_LABEL))
                checkData(evidence.appContribution == 0 && evidence.increaseContribution == 0 &&
                    evidence.decreaseContribution == 0 && evidence.categoryContribution == 0 && evidence.matchedKeywords.isEmpty())
            } else {
                checkData(row.analysisDecisionRule == DbAnalysisDecisionRule.SCORED && row.analysisScore in 0..100)
                val total = evidence.baseScore.toLong() + evidence.appContribution + evidence.increaseContribution +
                    evidence.decreaseContribution + evidence.categoryContribution
                checkData(total.coerceIn(0, 100).toInt() == row.analysisScore)
                if (evidence.exceptionReasons.isNotEmpty()) checkData(row.autoImportance == AutoImportance.REVIEW)
            }
            AutomaticAnalysis(row.analysisScore, row.autoImportance ?: throw RecordDataException(),
                row.analysisContentVersion ?: throw RecordDataException(), row.analysisGeneration,
                row.analysisRulesRevision ?: throw RecordDataException(), row.analysisAlgorithmVersion ?: throw RecordDataException(),
                row.analysisAppImportance ?: throw RecordDataException(), evidence)
        }
        val removal = row.removalReason?.let { RemovalObservation(it, row.removedObservedAt!!, row.removalElapsedMs?.takeIf { ms -> ms >= 0 }) }
        return NotificationRecord(RecordRef(ownerUid, row.recordId), content,
            AnalysisProgress(row.analysisStatus, row.analysisGeneration, row.analysisErrorCode), automatic,
            row.userImportance, removal, storedProcessing(removal, readAt))
    }
}
