package com.team8.notificationinsight.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.UserImportance
import com.team8.notificationinsight.data.collection.PostedRecordWrite
import com.team8.notificationinsight.data.collection.PostedWriteResult
import com.team8.notificationinsight.data.collection.RemovedRecordWrite
import com.team8.notificationinsight.data.collection.RemovedWriteResult
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity

internal class InvalidPostedDataException : IllegalStateException("Invalid posted notification data")

@Dao
internal abstract class NotificationWriteDao {
    @Transaction
    open suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult {
        val (ownerUid, recordId) = write.ref
        val event = write.observation
        if (ownerUid.isBlank() || recordId.isBlank() || event.systemKey.isBlank() || event.packageName.isBlank() || write.sequence <= 0) invalid()
        val status = if (event.isGroupSummary || event.isOngoing) AnalysisStatus.EXCLUDED else AnalysisStatus.WAITING
        if (write.first) {
            insert(NotificationRecordEntity(
                ownerUid = ownerUid, recordId = recordId, systemNotificationKey = event.systemKey,
                packageName = event.packageName, firstObservedAt = event.observedAt, lastContentUpdatedAt = event.observedAt,
                analysisStatus = status, appLabel = event.appLabel, title = event.title, body = event.body,
                notificationCategory = event.category, isGroupSummary = event.isGroupSummary, isOngoing = event.isOngoing,
            ))
            return PostedWriteResult.INSERTED
        }
        val current = find(ownerUid, recordId) ?: return PostedWriteResult.NOT_FOUND
        if (current.packageName != event.packageName || current.systemNotificationKey != event.systemKey ||
            current.contentVersion < 1 || current.analysisGeneration < 0) invalid()
        val wasExcluded = current.isGroupSummary || current.isOngoing
        val inputChanged = current.title != event.title || current.body != event.body ||
            current.notificationCategory != event.category || wasExcluded != (event.isGroupSummary || event.isOngoing)
        if (inputChanged) {
            val version = Math.addExact(current.contentVersion, 1)
            val generation = Math.addExact(current.analysisGeneration, 1)
            requireOne(updateContent(ownerUid, recordId, event.appLabel, event.title, event.body, event.category,
                event.isGroupSummary, event.isOngoing, event.observedAt, version, generation, status))
            return PostedWriteResult.UPDATED
        }
        if (current.appLabel == event.appLabel && current.isGroupSummary == event.isGroupSummary && current.isOngoing == event.isOngoing) {
            return PostedWriteResult.UNCHANGED
        }
        requireOne(updateMetadata(ownerUid, recordId, event.appLabel, event.isGroupSummary, event.isOngoing))
        return PostedWriteResult.UPDATED
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insert(record: NotificationRecordEntity)

    /** Only the manual override changes; automatic evidence, versions and reaction fields remain. */
    @Query("UPDATE notification_records SET user_importance=:importance WHERE owner_uid=:ownerUid AND record_id=:recordId")
    abstract suspend fun setUserImportance(ownerUid: String, recordId: String, importance: UserImportance?): Int

    @Transaction
    open suspend fun deleteRecords(ownerUid: String, recordId: String?): Long {
        if (ownerUid.isBlank() || (recordId != null && recordId.isBlank())) invalid()
        val count = if (recordId == null) deleteAllOwned(ownerUid) else deleteOneOwned(ownerUid, recordId)
        if (count < 0) invalid()
        return count.toLong()
    }

    @Query("DELETE FROM notification_records WHERE owner_uid = :ownerUid AND record_id = :recordId")
    protected abstract suspend fun deleteOneOwned(ownerUid: String, recordId: String): Int

    @Query("DELETE FROM notification_records WHERE owner_uid = :ownerUid")
    protected abstract suspend fun deleteAllOwned(ownerUid: String): Int

    @Transaction
    open suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult {
        val (ownerUid, recordId) = write.ref
        val event = write.observation
        if (ownerUid.isBlank() || recordId.isBlank() || event.systemKey.isBlank() || event.packageName.isBlank() ||
            write.sequence <= 0 || (write.elapsedMillis != null && write.elapsedMillis < 0)) invalid()
        val current = find(ownerUid, recordId) ?: return RemovedWriteResult.NOT_FOUND
        if (current.packageName != event.packageName || current.systemNotificationKey != event.systemKey ||
            (current.removedObservedAt == null) != (current.removalReason == null) ||
            (current.removalElapsedMs != null && (current.removedObservedAt == null || current.removalElapsedMs < 0))) invalid()
        if (current.removedObservedAt != null) return RemovedWriteResult.ALREADY_REMOVED
        requireOne(updateRemoval(ownerUid, recordId, event.observedAt, event.rawReason, write.elapsedMillis))
        return RemovedWriteResult.UPDATED
    }

    @Query("""UPDATE notification_records SET removed_observed_at = :observedAt,
        removal_reason = :reason, removal_elapsed_ms = :elapsed
        WHERE owner_uid = :ownerUid AND record_id = :recordId
        AND removed_observed_at IS NULL AND removal_reason IS NULL""")
    protected abstract suspend fun updateRemoval(ownerUid: String, recordId: String, observedAt: Long, reason: Int, elapsed: Long?): Int

    @Query("SELECT * FROM notification_records WHERE owner_uid = :ownerUid AND record_id = :recordId LIMIT 1")
    protected abstract suspend fun find(ownerUid: String, recordId: String): NotificationRecordEntity?

    @Query("UPDATE notification_records SET app_label = :label, is_group_summary = :summary, is_ongoing = :ongoing WHERE owner_uid = :ownerUid AND record_id = :recordId")
    protected abstract suspend fun updateMetadata(ownerUid: String, recordId: String, label: String?, summary: Boolean, ongoing: Boolean): Int

    @Query("""UPDATE notification_records SET
        app_label = :label, title = :title, body = :body, notification_category = :category,
        is_group_summary = :summary, is_ongoing = :ongoing, last_content_updated_at = :observedAt,
        content_version = :version, analysis_generation = :generation, analysis_status = :status,
        analysis_content_version = NULL, analysis_rules_revision = NULL, analysis_algorithm_version = NULL,
        analysis_decision_rule = NULL, analysis_score = NULL, auto_importance = NULL,
        analysis_app_importance = NULL, analysis_reason_json = NULL, analysis_error_code = NULL
        WHERE owner_uid = :ownerUid AND record_id = :recordId""")
    protected abstract suspend fun updateContent(
        ownerUid: String, recordId: String, label: String?, title: String?, body: String?, category: String?,
        summary: Boolean, ongoing: Boolean, observedAt: Long, version: Long, generation: Long, status: AnalysisStatus,
    ): Int

    private fun invalid(): Nothing = throw InvalidPostedDataException()
    private fun requireOne(count: Int) { if (count != 1) invalid() }
}
