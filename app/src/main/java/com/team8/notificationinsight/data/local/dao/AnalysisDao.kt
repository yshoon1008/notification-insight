package com.team8.notificationinsight.data.local.dao

import androidx.room.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity
import com.team8.notificationinsight.data.rules.RuleStoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

internal data class PendingAnalysisRow(@ColumnInfo(name="record_id") val recordId: String,
    @ColumnInfo(name="content_version") val version: Long, @ColumnInfo(name="analysis_generation") val generation: Long)
internal class AnalysisSnapshotException(val attempt: AnalysisAttemptRef, val error: AppError) : IllegalStateException("Analysis snapshot unavailable")

@Dao
internal abstract class AnalysisDao {
    @Query("SELECT record_id, content_version, analysis_generation FROM notification_records WHERE owner_uid=:uid AND analysis_status='WAITING' AND is_group_summary=0 AND is_ongoing=0 ORDER BY first_observed_at ASC, record_id ASC")
    abstract fun observeWaiting(uid: String): Flow<List<PendingAnalysisRow>>
    @Query("SELECT * FROM notification_records WHERE owner_uid=:uid AND record_id=:id LIMIT 1")
    abstract suspend fun find(uid: String, id: String): NotificationRecordEntity?
    @Query("SELECT * FROM notification_records WHERE owner_uid=:uid AND analysis_status='RUNNING'")
    protected abstract suspend fun running(uid: String): List<NotificationRecordEntity>

    @Transaction
    open suspend fun prepare(ref: RecordRef, preferences: PreferencesDao, rules: RulesDao, algorithm: String, expectedWaiting: AnalysisAttemptRef?): AnalysisPreparation {
        val row = find(ref.ownerUid, ref.recordId) ?: return AnalysisPreparation.Skipped(AppCode.NOT_FOUND)
        if (expectedWaiting != null && (expectedWaiting.ref != ref || row.analysisStatus != AnalysisStatus.WAITING ||
            row.contentVersion != expectedWaiting.contentVersion || row.analysisGeneration != expectedWaiting.generation))
            return AnalysisPreparation.Skipped(AppCode.BUSY)
        if (row.isGroupSummary || row.isOngoing) return AnalysisPreparation.Skipped(AppCode.NOT_ANALYZABLE)
        if (row.analysisStatus == AnalysisStatus.RUNNING) return AnalysisPreparation.Skipped(AppCode.BUSY)
        val original = AnalysisAttemptRef(ref, row.contentVersion, row.analysisGeneration)
        try {
            val settings = preferences.readSnapshot(ref.ownerUid) ?: throw RuleStoreException(AppError(AppCode.NOT_INITIALIZED, true))
            val keywords = rules.read(ref.ownerUid)
            if (row.contentVersion < 1 || row.analysisGeneration < 0 || settings.user.rulesRevision != keywords.rulesRevision || algorithm.isBlank())
                throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
            val generation = Math.addExact(row.analysisGeneration, 1)
            if (start(ref.ownerUid, ref.recordId, row.contentVersion, row.analysisGeneration, generation) != 1)
                throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
            val content = NotificationContent(row.packageName, row.appLabel, row.title, row.body, row.firstObservedAt,
                row.lastContentUpdatedAt, row.contentVersion, row.isGroupSummary, row.isOngoing, row.notificationCategory)
            return AnalysisPreparation.Ready(AnalysisInput(AnalysisAttemptRef(ref, row.contentVersion, generation), content,
                settings.appImportance[row.packageName] ?: AppImportance.NORMAL, keywords.keywords.filter { it.enabled }.toList(),
                settings.effectiveScoring, settings.user.rulesRevision, algorithm))
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) {
            val error = when (failure) {
                is RuleStoreException -> failure.error
                is ArithmeticException, is PreferencesDataException, is DbEnumConversionException -> AppError(AppCode.DATA_INVALID, false)
                else -> AppError(AppCode.READ_FAILED, true)
            }
            throw AnalysisSnapshotException(original, error)
        }
    }

    @Transaction
    open suspend fun apply(input: AnalysisInput, output: AnalysisOutput, json: String, decision: DbAnalysisDecisionRule): ApplyOutcome {
        val attempt = input.attempt
        val changed = complete(attempt.ref.ownerUid, attempt.ref.recordId, attempt.contentVersion, attempt.generation,
            output.score, output.autoImportance, input.rulesRevision, input.algorithmVersion, decision, input.appImportance, json)
        return outcome(attempt.ref, changed)
    }
    @Transaction
    open suspend fun failure(attempt: AnalysisAttemptRef, code: AppCode, status: AnalysisStatus = AnalysisStatus.RUNNING): ApplyOutcome =
        outcome(attempt.ref, fail(attempt.ref.ownerUid, attempt.ref.recordId, attempt.contentVersion, attempt.generation, attempt.generation, code, status))
    @Transaction
    open suspend fun recover(uid: String) {
        running(uid).forEach { row ->
            fail(uid, row.recordId, row.contentVersion, row.analysisGeneration, Math.addExact(row.analysisGeneration, 1),
                AppCode.ANALYSIS_INTERRUPTED, AnalysisStatus.RUNNING)
        }
    }
    private suspend fun outcome(ref: RecordRef, changed: Int): ApplyOutcome = if (changed == 1) ApplyOutcome.APPLIED
        else if (find(ref.ownerUid, ref.recordId) == null) ApplyOutcome.IGNORED_MISSING else ApplyOutcome.IGNORED_STALE

    @Query("""UPDATE notification_records SET analysis_status='RUNNING', analysis_generation=:next,
        analysis_content_version=NULL, analysis_rules_revision=NULL, analysis_algorithm_version=NULL, analysis_decision_rule=NULL,
        analysis_score=NULL, auto_importance=NULL, analysis_app_importance=NULL, analysis_reason_json=NULL, analysis_error_code=NULL
        WHERE owner_uid=:uid AND record_id=:id AND content_version=:version AND analysis_generation=:generation
        AND analysis_status<>'RUNNING' AND is_group_summary=0 AND is_ongoing=0""")
    protected abstract suspend fun start(uid: String, id: String, version: Long, generation: Long, next: Long): Int
    @Query("""UPDATE notification_records SET analysis_status='COMPLETED', analysis_content_version=:version,
        analysis_rules_revision=:rulesRevision, analysis_algorithm_version=:algorithm, analysis_decision_rule=:decision,
        analysis_score=:score, auto_importance=:importance, analysis_app_importance=:app, analysis_reason_json=:json, analysis_error_code=NULL
        WHERE owner_uid=:uid AND record_id=:id AND content_version=:version AND analysis_generation=:generation
        AND analysis_status='RUNNING' AND is_group_summary=0 AND is_ongoing=0""")
    protected abstract suspend fun complete(uid: String, id: String, version: Long, generation: Long, score: Int?, importance: AutoImportance,
        rulesRevision: Long, algorithm: String, decision: DbAnalysisDecisionRule, app: AppImportance, json: String): Int
    @Query("""UPDATE notification_records SET analysis_status='FAILED', analysis_generation=:next,
        analysis_content_version=NULL, analysis_rules_revision=NULL, analysis_algorithm_version=NULL, analysis_decision_rule=NULL,
        analysis_score=NULL, auto_importance=NULL, analysis_app_importance=NULL, analysis_reason_json=NULL, analysis_error_code=:code
        WHERE owner_uid=:uid AND record_id=:id AND content_version=:version AND analysis_generation=:generation
        AND analysis_status=:status AND is_group_summary=0 AND is_ongoing=0""")
    protected abstract suspend fun fail(uid: String, id: String, version: Long, generation: Long, next: Long, code: AppCode, status: AnalysisStatus): Int
}
