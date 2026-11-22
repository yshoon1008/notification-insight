package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity
import com.team8.notificationinsight.data.local.view.NotificationProjection
import org.junit.Assert.*
import org.junit.Test

class NotificationRecordMapperTest {
    private val uid = "synthetic-a"
    private fun row() = NotificationRecordEntity(uid, "record-a", "key-a", "synthetic.app", 100, 110, AnalysisStatus.WAITING)
    private fun reasons() = AnalysisReasons(2, 30, ScoringSettings.DEFAULT, 0, 40, 0, null, 0,
        listOf(MatchedKeyword("synthetic-keyword", "Synthetic", KeywordDirection.INCREASE)), emptySet())
    private val mapper = NotificationRecordMapper { reasons() }
    private fun completed() = row().copy(analysisStatus = AnalysisStatus.COMPLETED, analysisGeneration = 1,
        analysisContentVersion = 1, analysisRulesRevision = 0, analysisAlgorithmVersion = "synthetic-v1",
        analysisDecisionRule = DbAnalysisDecisionRule.SCORED, analysisScore = 70, autoImportance = AutoImportance.IMPORTANT,
        analysisAppImportance = AppImportance.NORMAL, analysisReasonJson = "synthetic-fixture")
    private fun project(row: NotificationRecordEntity, valid: Boolean = false) = NotificationProjection(row,
        row.isGroupSummary || row.isOngoing, valid, row.userImportance?.let {
            if (it == UserImportance.IMPORTANT) AutoImportance.IMPORTANT else AutoImportance.NORMAL
        } ?: row.autoImportance.takeIf { valid }, ReactionState.UNOBSERVED, false)
    private fun invalid(block: () -> Unit) {
        try { block(); fail("Expected invalid data") } catch (_: RecordDataException) { }
    }

    @Test fun waitingRecordPreservesContentAndDoesNotInventAnAnalysisOrCurrentPresence() {
        val mapped = mapper.map(project(row().copy(title = "Synthetic title", notificationCategory = "vendor-unknown")), uid, 200)
        assertEquals("Synthetic title", mapped.content.title)
        assertEquals("vendor-unknown", mapped.content.category)
        assertNull(mapped.automaticAnalysis)
        assertNull(mapped.finalImportance)
        assertEquals(ProcessingKind.UNOBSERVED_UNKNOWN, mapped.processing.kind)
        assertEquals(200L, mapped.processing.asOf)
    }

    @Test fun manualImportanceOverridesButPreservesValidAutomaticEvidence() {
        val mapped = mapper.map(project(completed().copy(userImportance = UserImportance.NORMAL), true), uid, 200)
        assertEquals(AutoImportance.NORMAL, mapped.finalImportance)
        assertEquals(70, mapped.automaticAnalysis?.score)
        assertEquals(AutoImportance.IMPORTANT, mapped.automaticAnalysis?.importance)
    }

    @Test fun staleAnalysisCannotClassifyTheCurrentContent() {
        val mapped = mapper.map(project(completed().copy(contentVersion = 2)), uid, 200)
        assertNull(mapped.automaticAnalysis)
        assertNull(mapped.finalImportance)
    }

    @Test fun excludedRecordStillAllowsManualImportance() {
        val mapped = mapper.map(project(completed().copy(isOngoing = true, userImportance = UserImportance.IMPORTANT)), uid, 200)
        assertFalse(mapped.content.isBasic)
        assertNull(mapped.automaticAnalysis)
        assertEquals(AutoImportance.IMPORTANT, mapped.finalImportance)
    }

    @Test fun advertisementRetainsNullScoreAndNormalImportance() {
        val ad = completed().copy(analysisDecisionRule = DbAnalysisDecisionRule.AD_LABEL,
            analysisScore = null, autoImportance = AutoImportance.NORMAL)
        val adMapper = NotificationRecordMapper { reasons().copy(increaseContribution = 0,
            matchedKeywords = emptyList(), exceptionReasons = setOf(AnalysisExceptionReason.AD_LABEL)) }
        val mapped = adMapper.map(project(ad, true), uid, 200)
        assertNull(mapped.automaticAnalysis!!.score)
        assertEquals(AutoImportance.NORMAL, mapped.finalImportance)
    }

    @Test fun invalidAdvertisementCannotMasqueradeAsAScoredResult() {
        invalid { mapper.map(project(completed().copy(analysisDecisionRule = DbAnalysisDecisionRule.AD_LABEL), true), uid, 200) }
    }

    @Test fun corruptReasonsAreNotHiddenByAManualImportance() {
        val broken = NotificationRecordMapper { throw RecordDataException() }
        invalid { broken.map(project(completed().copy(userImportance = UserImportance.NORMAL), true), uid, 200) }
    }

    @Test fun storedUnknownRemovalPreservesItsReasonAndDuration() {
        val mapped = mapper.map(project(row().copy(removalReason = 987, removedObservedAt = 150, removalElapsedMs = 50)), uid, 200)
        assertEquals(987, mapped.removal?.rawReason)
        assertEquals(50L, mapped.removal?.elapsedMillis)
        assertEquals(ProcessingKind.OTHER_REMOVED, mapped.processing.kind)
    }

    @Test fun negativeElapsedTimePreservesTheClickButMarksItsTimeUnknown() {
        val mapped = mapper.map(project(row().copy(removalReason = 1, removedObservedAt = 150, removalElapsedMs = -1)), uid, 200)
        assertEquals(ReactionState.CLICK, mapped.reactionState)
        assertNull(mapped.removal?.elapsedMillis)
        assertEquals(ProcessingKind.CLICK_TIME_UNKNOWN, mapped.processing.kind)
    }

    @Test fun partialRemovalAndForeignOwnerAreDataErrors() {
        invalid { mapper.map(project(row().copy(removalReason = 1)), uid, 200) }
        invalid { mapper.map(project(row()), "synthetic-b", 200) }
    }

    @Test fun incompleteCurrentCompletedAnalysisIsADataError() {
        invalid { mapper.map(project(completed().copy(analysisReasonJson = null)), uid, 200) }
    }

    @Test fun mismatchedEvidenceCategoryAndScoreAreDataErrors() {
        invalid { mapper.map(project(completed().copy(notificationCategory = "message"), true), uid, 200) }
        invalid { mapper.map(project(completed().copy(analysisScore = 69), true), uid, 200) }
    }
}
