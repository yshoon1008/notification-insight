package com.team8.notificationinsight.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.UserImportance
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule

@Entity(
    tableName = "notification_records",
    primaryKeys = ["owner_uid", "record_id"],
    foreignKeys = [ForeignKey(
        entity = UserPreferencesEntity::class,
        parentColumns = ["owner_uid"],
        childColumns = ["owner_uid"],
        onDelete = ForeignKey.RESTRICT,
        onUpdate = ForeignKey.NO_ACTION,
    )],
    indices = [
        Index(value = ["owner_uid", "first_observed_at", "record_id"]),
        Index(value = ["owner_uid", "package_name", "first_observed_at", "record_id"]),
    ],
)
internal data class NotificationRecordEntity(
    @ColumnInfo(name = "owner_uid")
    val ownerUid: String,
    @ColumnInfo(name = "record_id")
    val recordId: String,
    @ColumnInfo(name = "system_notification_key")
    val systemNotificationKey: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "first_observed_at")
    val firstObservedAt: Long,
    @ColumnInfo(name = "last_content_updated_at")
    val lastContentUpdatedAt: Long,
    // Initial WAITING/EXCLUDED selection belongs to the notification write boundary.
    @ColumnInfo(name = "analysis_status")
    val analysisStatus: AnalysisStatus,
    @ColumnInfo(name = "app_label", defaultValue = "NULL")
    val appLabel: String? = null,
    @ColumnInfo(name = "title", defaultValue = "NULL")
    val title: String? = null,
    @ColumnInfo(name = "body", defaultValue = "NULL")
    val body: String? = null,
    @ColumnInfo(name = "notification_category", defaultValue = "NULL")
    val notificationCategory: String? = null,
    @ColumnInfo(name = "content_version", defaultValue = "1")
    val contentVersion: Long = 1,
    @ColumnInfo(name = "is_group_summary", defaultValue = "0")
    val isGroupSummary: Boolean = false,
    @ColumnInfo(name = "is_ongoing", defaultValue = "0")
    val isOngoing: Boolean = false,
    @ColumnInfo(name = "analysis_generation", defaultValue = "0")
    val analysisGeneration: Long = 0,
    @ColumnInfo(name = "analysis_content_version", defaultValue = "NULL")
    val analysisContentVersion: Long? = null,
    @ColumnInfo(name = "analysis_rules_revision", defaultValue = "NULL")
    val analysisRulesRevision: Long? = null,
    @ColumnInfo(name = "analysis_algorithm_version", defaultValue = "NULL")
    val analysisAlgorithmVersion: String? = null,
    @ColumnInfo(name = "analysis_decision_rule", defaultValue = "NULL")
    val analysisDecisionRule: DbAnalysisDecisionRule? = null,
    @ColumnInfo(name = "analysis_score", defaultValue = "NULL")
    val analysisScore: Int? = null,
    @ColumnInfo(name = "auto_importance", defaultValue = "NULL")
    val autoImportance: AutoImportance? = null,
    @ColumnInfo(name = "analysis_app_importance", defaultValue = "NULL")
    val analysisAppImportance: AppImportance? = null,
    @ColumnInfo(name = "analysis_reason_json", defaultValue = "NULL")
    val analysisReasonJson: String? = null,
    @ColumnInfo(name = "analysis_error_code", defaultValue = "NULL")
    val analysisErrorCode: AppCode? = null,
    @ColumnInfo(name = "user_importance", defaultValue = "NULL")
    val userImportance: UserImportance? = null,
    @ColumnInfo(name = "removed_observed_at", defaultValue = "NULL")
    val removedObservedAt: Long? = null,
    @ColumnInfo(name = "removal_reason", defaultValue = "NULL")
    val removalReason: Int? = null,
    @ColumnInfo(name = "removal_elapsed_ms", defaultValue = "NULL")
    val removalElapsedMs: Long? = null,
) {
    override fun toString(): String =
        "NotificationRecordEntity(contentVersion=$contentVersion, analysisStatus=$analysisStatus, text=REDACTED)"
}
