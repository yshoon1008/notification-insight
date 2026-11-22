package com.team8.notificationinsight.data.local.fixture

import android.content.Context
import androidx.room.Room
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.data.local.NotificationInsightDatabase
import com.team8.notificationinsight.data.local.converter.DbAnalysisDecisionRule
import com.team8.notificationinsight.data.local.converter.DbEnumConverters
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity

/** Owns an in-memory DB, or borrows a test owner's file DB without taking its close responsibility. */
internal class DatabaseFixtures(context: Context, borrowedDatabase: NotificationInsightDatabase? = null) : AutoCloseable {
    val database = borrowedDatabase ?: Room.inMemoryDatabaseBuilder(context.applicationContext, NotificationInsightDatabase::class.java).build()
    private val ownsDatabase = borrowedDatabase == null
    private val converters = DbEnumConverters()
    val sqlite get() = database.openHelper.writableDatabase

    fun insert(user: UserPreferencesEntity) = insertRow("user_preferences", linkedMapOf(
        "owner_uid" to user.ownerUid,
        "collection_requested" to user.collectionRequested,
        "control_revision" to user.controlRevision,
        "rules_revision" to user.rulesRevision,
        "keyword_points" to user.keywordPoints,
        "app_points" to user.appPoints,
        "category_points" to user.categoryPoints,
    ))

    fun insert(app: AppPreferencesEntity) = insertRow("app_preferences", linkedMapOf(
        "owner_uid" to app.ownerUid,
        "package_name" to app.packageName,
        "collection_enabled" to app.collectionEnabled,
        "app_label_cache" to app.appLabelCache,
    ))

    fun insert(app: AppImportanceEntity) = insertRow("app_importance", linkedMapOf(
        "owner_uid" to app.ownerUid,
        "package_name" to app.packageName,
        "importance" to converters.appImportanceToText(app.importance),
    ))

    fun insert(rule: KeywordRuleEntity) = insertRow("keyword_rules", linkedMapOf(
        "owner_uid" to rule.ownerUid,
        "keyword_id" to rule.keywordId,
        "phrase" to rule.phrase,
        "normalized_phrase" to rule.normalizedPhrase,
        "direction" to converters.keywordDirectionToText(rule.direction),
        "enabled" to rule.enabled,
    ))

    fun insert(record: NotificationRecordEntity) = insertRow("notification_records", linkedMapOf(
        "owner_uid" to record.ownerUid,
        "record_id" to record.recordId,
        "system_notification_key" to record.systemNotificationKey,
        "package_name" to record.packageName,
        "app_label" to record.appLabel,
        "title" to record.title,
        "body" to record.body,
        "notification_category" to record.notificationCategory,
        "first_observed_at" to record.firstObservedAt,
        "last_content_updated_at" to record.lastContentUpdatedAt,
        "content_version" to record.contentVersion,
        "is_group_summary" to record.isGroupSummary,
        "is_ongoing" to record.isOngoing,
        "analysis_status" to converters.analysisStatusToText(record.analysisStatus),
        "analysis_generation" to record.analysisGeneration,
        "analysis_content_version" to record.analysisContentVersion,
        "analysis_rules_revision" to record.analysisRulesRevision,
        "analysis_algorithm_version" to record.analysisAlgorithmVersion,
        "analysis_decision_rule" to converters.decisionRuleToText(record.analysisDecisionRule),
        "analysis_score" to record.analysisScore,
        "auto_importance" to converters.autoImportanceToText(record.autoImportance),
        "analysis_app_importance" to converters.appImportanceToText(record.analysisAppImportance),
        "analysis_reason_json" to record.analysisReasonJson,
        "analysis_error_code" to converters.appCodeToText(record.analysisErrorCode),
        "user_importance" to converters.userImportanceToText(record.userImportance),
        "removed_observed_at" to record.removedObservedAt,
        "removal_reason" to record.removalReason,
        "removal_elapsed_ms" to record.removalElapsedMs,
    ))

    fun changeRecord(ownerUid: String, recordId: String, column: String, value: Any?) {
        require(column in recordColumns)
        sqlite.execSQL(
            "UPDATE notification_records SET `$column` = ? WHERE owner_uid = ? AND record_id = ?",
            arrayOf(binding(value), ownerUid, recordId),
        )
    }

    fun scalar(sql: String, vararg args: Any?): Long = sqlite.query(sql, args).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    /** Schema names are controlled by this fixture; all data values use bindings. */
    private fun insertRow(table: String, values: LinkedHashMap<String, Any?>) {
        val columns = values.keys.joinToString(", ") { "`$it`" }
        val placeholders = values.keys.joinToString(", ") { "?" }
        sqlite.execSQL("INSERT INTO `$table` ($columns) VALUES ($placeholders)", values.values.map(::binding).toTypedArray())
    }

    private fun binding(value: Any?): Any? = if (value is Boolean) if (value) 1 else 0 else value

    /** Forces a statement failure only in this test DB; no product DAO branches are needed. */
    fun failUserUpdate(column: String, afterUpdate: Boolean = false) {
        require(column in setOf("control_revision", "rules_revision", "keyword_points"))
        val timing = if (afterUpdate) "AFTER" else "BEFORE"
        sqlite.execSQL("CREATE TRIGGER synthetic_write_failure $timing UPDATE OF `$column` ON user_preferences BEGIN SELECT RAISE(ABORT, 'synthetic failure'); END")
    }

    override fun close() {
        if (ownsDatabase) database.close()
    }

    companion object {
        const val OWNER_A = "synthetic-owner-a"
        const val OWNER_B = "synthetic-owner-b"
        const val PACKAGE = "test.synthetic.app"
        private val recordColumns = setOf(
            "content_version", "is_group_summary", "is_ongoing", "analysis_status", "analysis_content_version",
            "analysis_rules_revision", "analysis_algorithm_version", "analysis_decision_rule", "analysis_score",
            "auto_importance", "analysis_app_importance", "analysis_reason_json", "analysis_error_code",
            "user_importance", "removed_observed_at", "removal_reason", "removal_elapsed_ms", "notification_category",
        )

        fun waitingRecord(ownerUid: String = OWNER_A, recordId: String = "synthetic-record") = NotificationRecordEntity(
            ownerUid = ownerUid,
            recordId = recordId,
            systemNotificationKey = "synthetic-system-key",
            packageName = PACKAGE,
            firstObservedAt = 1_000,
            lastContentUpdatedAt = 1_000,
            analysisStatus = AnalysisStatus.WAITING,
            title = "synthetic title",
        )

        fun scoredRecord(ownerUid: String = OWNER_A, recordId: String = "synthetic-record") = waitingRecord(ownerUid, recordId).copy(
            analysisStatus = AnalysisStatus.COMPLETED,
            analysisGeneration = 1,
            analysisContentVersion = 1,
            analysisRulesRevision = 0,
            analysisAlgorithmVersion = "synthetic-v1",
            analysisDecisionRule = DbAnalysisDecisionRule.SCORED,
            analysisScore = 70,
            autoImportance = AutoImportance.IMPORTANT,
            analysisAppImportance = AppImportance.NORMAL,
            analysisReasonJson = """{"formatVersion":2,"baseScore":30,"scoring":{"keywordPoints":40,"appPoints":20,"categoryPoints":5},"appContribution":0,"increaseContribution":40,"decreaseContribution":0,"categoryContribution":0,"category":null,"matchedKeywords":[{"keywordId":"synthetic-keyword","phrase":"synthetic","direction":"INCREASE"}],"exceptionReasons":[]}""",
        )

        fun advertisementRecord(ownerUid: String = OWNER_A, recordId: String = "synthetic-record") = scoredRecord(ownerUid, recordId).copy(
            title = "(광고) synthetic title",
            analysisDecisionRule = DbAnalysisDecisionRule.AD_LABEL,
            analysisScore = null,
            autoImportance = AutoImportance.NORMAL,
            analysisReasonJson = """{"formatVersion":2,"baseScore":30,"scoring":{"keywordPoints":40,"appPoints":20,"categoryPoints":5},"appContribution":0,"increaseContribution":0,"decreaseContribution":0,"categoryContribution":0,"category":null,"matchedKeywords":[],"exceptionReasons":["AD_LABEL"]}""",
        )
    }
}
