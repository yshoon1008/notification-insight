package com.team8.notificationinsight.data.analysis

import com.team8.notificationinsight.core.contract.ImportanceAnalyzer
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule
import com.team8.notificationinsight.data.local.dao.*
import com.team8.notificationinsight.data.records.RecordDataException
import com.team8.notificationinsight.data.rules.RuleStoreException
import com.team8.notificationinsight.data.rules.storeError
import kotlinx.coroutines.CancellationException

internal class RoomAnalysisStore(private val dao: AnalysisDao, private val preferences: PreferencesDao, private val rules: RulesDao,
    private val algorithm: String, private val validator: ImportanceAnalyzer) : AnalysisStore {
    override suspend fun prepareAnalysis(ref: RecordRef, expectedWaiting: AnalysisAttemptRef?): AnalysisPreparation =
        try { dao.prepare(ref, preferences, rules, algorithm, expectedWaiting) }
        catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: AnalysisSnapshotException) {
            // The preparation transaction rolled back. Only the still-matching prior row can be marked.
            try {
                if (dao.failure(failure.attempt, failure.error.code, AnalysisStatus.WAITING) == ApplyOutcome.IGNORED_STALE)
                    dao.failure(failure.attempt, failure.error.code, AnalysisStatus.FAILED)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { /* Cannot claim the failure marker committed. */ }
            AnalysisPreparation.Failed(failure.error)
        } catch (failure: Exception) { AnalysisPreparation.Failed(storeError(failure, AppCode.READ_FAILED)) }

    override suspend fun applyAnalysis(input: AnalysisInput, output: AnalysisOutput): ApplyOutcome {
        // Reuse the pure analyzer to validate the original snapshot; never re-read current rules here.
        if (input.algorithmVersion != algorithm || output != validator.analyze(input)) throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
        val json = try { AnalysisReasonsWriter.encode(output.reasons) } catch (_: RecordDataException) {
            throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
        }
        val decision = if (AnalysisExceptionReason.AD_LABEL in output.reasons.exceptionReasons) DbAnalysisDecisionRule.AD_LABEL else DbAnalysisDecisionRule.SCORED
        return dao.apply(input, output, json, decision)
    }
    override suspend fun applyAnalysisFailure(attempt: AnalysisAttemptRef, errorCode: AppCode) = dao.failure(attempt, errorCode)
    override suspend fun recoverInterruptedAnalysis(context: UserContext) = dao.recover(context.ownerUid)
}
