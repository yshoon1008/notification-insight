package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppError

/** Internal persistence only. Authentication, DB intent and capture remain the coordinator's responsibility. */
internal interface ResumeGuardStore {
    suspend fun read(ownerUid: String): ResumeGuardRead

    /**
     * The predicate must be a short, thread-safe memory check without I/O or suspending work.
     * Superseded/failed/cancelled writes do not imply rollback. The caller must also validate
     * the current request before publishing collection state, even after Confirmed.
     */
    suspend fun writeIfCurrent(record: ResumeGuardRecord, isCurrent: () -> Boolean): ResumeGuardWrite
}

internal enum class ResumeGuardState { ALLOW, BLOCK }

internal data class ResumeGuardRecord(
    val formatVersion: Int,
    val ownerUid: String,
    val state: ResumeGuardState,
    val controlRevision: Long?,
    val operationId: String,
) {
    internal fun isValid(): Boolean = formatVersion == 1 && ownerUid.isNotBlank() &&
        operationId.isNotBlank() && when (state) {
            ResumeGuardState.ALLOW -> controlRevision != null && controlRevision >= 0
            ResumeGuardState.BLOCK -> controlRevision == null
        }
}

internal sealed interface ResumeGuardRead {
    data class Found(val record: ResumeGuardRecord) : ResumeGuardRead
    data object Missing : ResumeGuardRead
    data object Invalid : ResumeGuardRead
    data class Failed(val error: AppError) : ResumeGuardRead
}

internal sealed interface ResumeGuardWrite {
    data object Confirmed : ResumeGuardWrite
    data object Superseded : ResumeGuardWrite
    data class Failed(val error: AppError) : ResumeGuardWrite
}
