package com.team8.notificationinsight.data.analysis

import com.team8.notificationinsight.core.model.*

/** Internal persistence boundary; no Room implementation or analysis scheduling exists yet. */
internal interface AnalysisStore {
    suspend fun prepareAnalysis(ref: RecordRef): AnalysisPreparation
    suspend fun applyAnalysis(attempt: AnalysisAttemptRef, output: AnalysisOutput): ApplyOutcome
    suspend fun applyAnalysisFailure(attempt: AnalysisAttemptRef, errorCode: AppCode): ApplyOutcome
    suspend fun recoverInterruptedAnalysis(context: UserContext)
}
