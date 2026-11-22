package com.team8.notificationinsight.data.analysis

import com.team8.notificationinsight.core.model.*

/** Internal persistence boundary; Room and the runner share version/identity guards. */
internal interface AnalysisStore {
    suspend fun prepareAnalysis(ref: RecordRef, expectedWaiting: AnalysisAttemptRef? = null): AnalysisPreparation
    suspend fun applyAnalysis(input: AnalysisInput, output: AnalysisOutput): ApplyOutcome
    suspend fun applyAnalysisFailure(attempt: AnalysisAttemptRef, errorCode: AppCode): ApplyOutcome
    suspend fun recoverInterruptedAnalysis(context: UserContext)
}
