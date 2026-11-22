package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.PostedObservation
import com.team8.notificationinsight.core.model.RecordRef
import com.team8.notificationinsight.core.model.RemovedObservation

/** Frozen at admission; the consumer must not substitute the current UID or active key mapping. */
internal data class PostedRecordWrite(val ref: RecordRef, val first: Boolean, val observation: PostedObservation, val sequence: Long) {
    override fun toString(): String = "PostedRecordWrite(first=$first, sequence=$sequence, data=REDACTED)"
}

internal enum class PostedWriteResult { INSERTED, UPDATED, UNCHANGED, NOT_FOUND }

internal data class RemovedRecordWrite(val ref: RecordRef, val observation: RemovedObservation, val elapsedMillis: Long?, val sequence: Long) {
    override fun toString(): String = "RemovedRecordWrite(sequence=$sequence, data=REDACTED)"
}

internal enum class RemovedWriteResult { UPDATED, ALREADY_REMOVED, NOT_FOUND }

internal interface PostedNotificationStore {
    suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult
    suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult
    /** Null recordId deletes this UID's records only; settings and other owners are preserved. */
    suspend fun deleteRecords(ownerUid: String, recordId: String?): Long
}

internal class PostedWriteException(val error: AppError) : IllegalStateException("Notification event write failed")

/** Memory only. A failed predecessor prevents dependent updates from becoming replacement inserts. */
internal class PostedConnection(val recordId: String, val firstMonotonicMillis: Long?) {
    enum class Status { PENDING, COMMITTED, FAILED }
    var status = Status.PENDING // Same command admission gate for all reads/writes.
}
