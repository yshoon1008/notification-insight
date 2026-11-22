package com.team8.notificationinsight.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.ReactionState
import com.team8.notificationinsight.core.model.UserImportance
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.OWNER_A
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.advertisementRecord
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.scoredRecord
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.waitingRecord
import com.team8.notificationinsight.data.local.view.NotificationProjection
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationProjectionTest {
    private lateinit var fixture: DatabaseFixtures

    @Before fun openDatabase() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        fixture.insert(com.team8.notificationinsight.data.local.entity.UserPreferencesEntity(OWNER_A, rulesRevision = 99))
    }

    @After fun closeDatabase() = fixture.close()

    @Test fun manualImportanceOverridesAutomaticResultsAndExcludedTypes() = runBlocking {
        for ((index, record) in listOf(
            scoredRecord().copy(userImportance = UserImportance.NORMAL),
            advertisementRecord().copy(userImportance = UserImportance.IMPORTANT),
            waitingRecord().copy(isGroupSummary = true, userImportance = UserImportance.IMPORTANT),
            waitingRecord().copy(isOngoing = true, userImportance = UserImportance.IMPORTANT),
            waitingRecord().copy(isGroupSummary = true, isOngoing = true, userImportance = UserImportance.IMPORTANT),
        ).withIndex()) {
            val id = "manual-$index"
            fixture.insert(record.copy(recordId = id))
            val result = read(id)
            assertEquals(if (index == 0) AutoImportance.NORMAL else AutoImportance.IMPORTANT, result.effectiveImportance)
            assertEquals(index >= 2, result.isExcluded)
            if (index >= 2) assertFalse(result.hasValidAutoAnalysis)
        }
    }

    @Test fun scoredResultsAcceptOnlyTheInclusiveScoreRangeWithoutReclassifying() = runBlocking {
        listOf<Int?>(null, -1, 0, 100, 101).forEachIndexed { index, score ->
            val id = "score-$index"
            fixture.insert(scoredRecord(recordId = id).copy(analysisScore = score))
            val valid = score != null && score in 0..100
            val result = read(id)
            assertEquals(valid, result.hasValidAutoAnalysis)
            assertEquals(if (valid) AutoImportance.IMPORTANT else null, result.effectiveImportance)
            assertEquals(score, result.record.analysisScore)
        }
        fixture.insert(scoredRecord(recordId = "review").copy(autoImportance = AutoImportance.REVIEW))
        assertEquals(AutoImportance.REVIEW, read("review").effectiveImportance)
    }

    @Test fun advertisementCompletesNormallyWithNullScoreAndInputSnapshot() = runBlocking {
        fixture.insert(advertisementRecord())
        val result = read("synthetic-record")
        assertTrue(result.hasValidAutoAnalysis)
        assertEquals(AutoImportance.NORMAL, result.effectiveImportance)
        assertNull(result.record.analysisScore)
        assertEquals(advertisementRecord().analysisAppImportance, result.record.analysisAppImportance)
        assertFalse(result.isExcluded)
    }

    @Test fun invalidAdvertisementCombinationsDoNotBecomeConfirmedNormal() = runBlocking {
        val records = listOf(
            advertisementRecord().copy(analysisScore = 0),
            advertisementRecord().copy(autoImportance = AutoImportance.IMPORTANT),
            advertisementRecord().copy(autoImportance = AutoImportance.REVIEW),
            advertisementRecord().copy(autoImportance = null),
            advertisementRecord().copy(analysisAppImportance = null),
        )
        records.forEachIndexed { index, record ->
            val id = "invalid-ad-$index"
            fixture.insert(record.copy(recordId = id))
            assertFalse(read(id).hasValidAutoAnalysis)
            assertNull(read(id).effectiveImportance)
        }
    }

    @Test fun nonCompletedOrStaleOrExcludedAutomaticResultsRemainUnclassified() = runBlocking {
        val records = listOf(
            scoredRecord().copy(analysisStatus = AnalysisStatus.WAITING),
            scoredRecord().copy(analysisStatus = AnalysisStatus.RUNNING),
            scoredRecord().copy(analysisStatus = AnalysisStatus.FAILED),
            scoredRecord().copy(analysisStatus = AnalysisStatus.EXCLUDED),
            scoredRecord().copy(contentVersion = 2),
            scoredRecord().copy(isGroupSummary = true),
            scoredRecord().copy(isOngoing = true),
            waitingRecord(),
        )
        records.forEachIndexed { index, record ->
            val id = "unclassified-$index"
            fixture.insert(record.copy(recordId = id))
            assertFalse(read(id).hasValidAutoAnalysis)
            assertNull(read(id).effectiveImportance)
            assertEquals(0L, fixture.scalar("SELECT has_valid_auto_analysis FROM notification_projection WHERE owner_uid=? AND record_id=?", OWNER_A, id))
        }
    }

    @Test fun allRequiredSqlResultFieldsAreCheckedAndFlagsAreNeverNull() = runBlocking {
        val invalidValues = listOf(
            "content_version" to 0L,
            "analysis_content_version" to null,
            "analysis_rules_revision" to null,
            "analysis_rules_revision" to -1L,
            "analysis_algorithm_version" to null,
            "analysis_algorithm_version" to "   ",
            "analysis_decision_rule" to null,
            "auto_importance" to null,
            "analysis_app_importance" to null,
            "analysis_reason_json" to null,
            "analysis_reason_json" to "   ",
            "analysis_error_code" to "ANALYSIS_FAILED",
        )
        invalidValues.forEachIndexed { index, (column, value) ->
            val id = "missing-$index"
            fixture.insert(scoredRecord(recordId = id))
            fixture.changeRecord(OWNER_A, id, column, value)
            assertFalse("Invalid $column", read(id).hasValidAutoAnalysis)
            assertNull(read(id).effectiveImportance)
            assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_projection WHERE owner_uid=? AND record_id=? AND (has_valid_auto_analysis IS NULL OR is_excluded IS NULL OR has_valid_removal_elapsed IS NULL)", OWNER_A, id))
        }
    }

    @Test fun storedRuleAndAlgorithmVersionsRemainSnapshots() = runBlocking {
        fixture.insert(scoredRecord().copy(analysisRulesRevision = 3, analysisAlgorithmVersion = "older-synthetic-version"))
        val result = read("synthetic-record")
        assertTrue(result.hasValidAutoAnalysis)
        assertEquals(AutoImportance.IMPORTANT, result.effectiveImportance)
        assertEquals(3L, result.record.analysisRulesRevision)
    }

    @Test fun everyObservedRemovalReasonKeepsItsReactionRegardlessOfElapsedTime() = runBlocking {
        val reasons = mapOf(1 to ReactionState.CLICK, 2 to ReactionState.DISMISSED, 3 to ReactionState.DISMISSED, 8 to ReactionState.OTHER, -1 to ReactionState.OTHER, 999 to ReactionState.OTHER)
        var index = 0
        for ((reason, reaction) in reasons) for (elapsed in listOf<Long?>(null, -1, 0, 150)) {
            val id = "removal-${index++}"
            fixture.insert(waitingRecord(recordId = id).copy(removedObservedAt = 2_000, removalReason = reason, removalElapsedMs = elapsed))
            val result = read(id)
            assertEquals(reaction, result.reactionState)
            assertEquals(elapsed != null && elapsed >= 0, result.hasValidRemovalElapsed)
            assertEquals(elapsed, result.record.removalElapsedMs)
        }
    }

    @Test fun incompleteRemovalObservationIsUnobservedEvenWithAnElapsedValue() = runBlocking {
        listOf(null to null, 2_000L to null, null to 1).forEachIndexed { index, (observedAt, reason) ->
            val id = "unobserved-$index"
            fixture.insert(waitingRecord(recordId = id).copy(removedObservedAt = observedAt, removalReason = reason, removalElapsedMs = 0))
            val result = read(id)
            assertEquals(ReactionState.UNOBSERVED, result.reactionState)
            assertFalse(result.hasValidRemovalElapsed)
            assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_projection WHERE owner_uid=? AND record_id=? AND has_valid_removal_elapsed IS NULL", OWNER_A, id))
        }
    }

    @Test fun blankIdentifiersAreRejectedBeforeQuerying() = runBlocking {
        for ((owner, id) in listOf("" to "id", " " to "id", OWNER_A to "", OWNER_A to " ")) {
            try {
                fixture.database.notificationProjectionDao().findById(owner, id)
                fail("Blank identifiers must be rejected")
            } catch (_: IllegalArgumentException) {
                // Validation contains no raw identifier or SQL.
            }
        }
    }

    @Test fun unknownStoredEnumIdentifiersRaiseDataErrorsInsteadOfReturningDefaults() = runBlocking {
        val raw = "synthetic-unknown-enum"
        val columns = listOf("analysis_status", "analysis_decision_rule", "auto_importance", "analysis_app_importance", "analysis_error_code", "user_importance")
        columns.forEachIndexed { index, column ->
            val id = "unknown-enum-$index"
            fixture.insert(scoredRecord(recordId = id))
            fixture.changeRecord(OWNER_A, id, column, raw)
            try {
                read(id)
                fail("Unknown $column must remain a decoding error")
            } catch (error: DbEnumConversionException) {
                assertEquals(AppCode.DATA_INVALID, error.code)
                assertFalse(error.message.orEmpty().contains(raw))
            }
        }
    }

    @Test fun missingAndUnrecognizedCategoriesPreserveTheirOriginalNullableText() = runBlocking {
        listOf(null, "msg", " synthetic.unknown ", "synthetic'category").forEachIndexed { index, category ->
            val id = "category-$index"
            fixture.insert(waitingRecord(recordId = id).copy(notificationCategory = category, title = null, body = null))
            val result = read(id)
            assertEquals(category, result.record.notificationCategory)
            assertNull(result.record.title)
            assertNull(result.record.body)
        }
    }

    @Test fun advertisementsRequireTheSameSnapshotMetadataAsScoredResults() = runBlocking {
        val invalidValues = listOf(
            "analysis_content_version" to null,
            "analysis_content_version" to 0L,
            "analysis_rules_revision" to null,
            "analysis_rules_revision" to -1L,
            "analysis_algorithm_version" to null,
            "analysis_algorithm_version" to "",
            "analysis_decision_rule" to null,
            "analysis_app_importance" to null,
            "analysis_reason_json" to null,
            "analysis_reason_json" to "",
        )
        invalidValues.forEachIndexed { index, (column, value) ->
            val id = "ad-snapshot-$index"
            fixture.insert(advertisementRecord(recordId = id))
            fixture.changeRecord(OWNER_A, id, column, value)
            assertFalse(read(id).hasValidAutoAnalysis)
            assertNull(read(id).effectiveImportance)
            assertNull(read(id).record.analysisScore)
        }
    }

    @Test fun nonemptyInvalidReasonsCanSatisfySqlPresenceWithoutPassingAJsonCodec() = runBlocking {
        val invalidReasons = listOf("synthetic:not-json", "[]", """{"formatVersion":999}""")
        for ((index, reason) in invalidReasons.withIndex()) {
            for ((kind, base) in listOf("scored" to scoredRecord(), "ad" to advertisementRecord())) {
                val id = "json-boundary-$kind-$index"
                fixture.insert(base.copy(recordId = id, analysisReasonJson = reason))
                val result = read(id)
                assertTrue(result.hasValidAutoAnalysis)
                assertEquals(reason, result.record.analysisReasonJson)
                // This is an SQL-only projection. T-12/T-19 must reject invalid reasons before product use.
                assertEquals(base.autoImportance, result.effectiveImportance)
            }
        }
    }

    private suspend fun read(id: String): NotificationProjection =
        checkNotNull(fixture.database.notificationProjectionDao().findById(OWNER_A, id))
}
