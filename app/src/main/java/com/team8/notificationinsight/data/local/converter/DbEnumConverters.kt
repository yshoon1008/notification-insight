package com.team8.notificationinsight.data.local.converter

import androidx.room.TypeConverter
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.KeywordDirection
import com.team8.notificationinsight.core.model.ReactionState
import com.team8.notificationinsight.core.model.UserImportance

/** Persistence-only discriminator; public analysis models do not depend on this type. */
internal enum class DbAnalysisDecisionRule { SCORED, AD_LABEL }

/** Stored identifiers are deliberately omitted from errors to keep raw data out of logs. */
internal class DbEnumConversionException(typeName: String) :
    IllegalArgumentException("Invalid database enum identifier ($typeName)") {
    val code: AppCode = AppCode.DATA_INVALID
}

internal class DbEnumConverters {
    @TypeConverter
    fun reactionStateToText(value: ReactionState?): String? = when (value) {
        null -> null
        ReactionState.CLICK -> "CLICK"
        ReactionState.DISMISSED -> "DISMISSED"
        ReactionState.OTHER -> "OTHER"
        ReactionState.UNOBSERVED -> "UNOBSERVED"
    }

    @TypeConverter
    fun textToReactionState(value: String?): ReactionState? = when (value) {
        null -> null
        "CLICK" -> ReactionState.CLICK
        "DISMISSED" -> ReactionState.DISMISSED
        "OTHER" -> ReactionState.OTHER
        "UNOBSERVED" -> ReactionState.UNOBSERVED
        else -> throw DbEnumConversionException("ReactionState")
    }

    @TypeConverter
    fun appImportanceToText(value: AppImportance?): String? = when (value) {
        null -> null
        AppImportance.LOW -> "LOW"
        AppImportance.NORMAL -> "NORMAL"
        AppImportance.HIGH -> "HIGH"
    }

    @TypeConverter
    fun textToAppImportance(value: String?): AppImportance? = when (value) {
        null -> null
        "LOW" -> AppImportance.LOW
        "NORMAL" -> AppImportance.NORMAL
        "HIGH" -> AppImportance.HIGH
        else -> throw DbEnumConversionException("AppImportance")
    }

    @TypeConverter
    fun keywordDirectionToText(value: KeywordDirection?): String? = when (value) {
        null -> null
        KeywordDirection.INCREASE -> "INCREASE"
        KeywordDirection.DECREASE -> "DECREASE"
    }

    @TypeConverter
    fun textToKeywordDirection(value: String?): KeywordDirection? = when (value) {
        null -> null
        "INCREASE" -> KeywordDirection.INCREASE
        "DECREASE" -> KeywordDirection.DECREASE
        else -> throw DbEnumConversionException("KeywordDirection")
    }

    @TypeConverter
    fun autoImportanceToText(value: AutoImportance?): String? = when (value) {
        null -> null
        AutoImportance.IMPORTANT -> "IMPORTANT"
        AutoImportance.NORMAL -> "NORMAL"
        AutoImportance.REVIEW -> "REVIEW"
    }

    @TypeConverter
    fun textToAutoImportance(value: String?): AutoImportance? = when (value) {
        null -> null
        "IMPORTANT" -> AutoImportance.IMPORTANT
        "NORMAL" -> AutoImportance.NORMAL
        "REVIEW" -> AutoImportance.REVIEW
        else -> throw DbEnumConversionException("AutoImportance")
    }

    @TypeConverter
    fun userImportanceToText(value: UserImportance?): String? = when (value) {
        null -> null
        UserImportance.IMPORTANT -> "IMPORTANT"
        UserImportance.NORMAL -> "NORMAL"
    }

    @TypeConverter
    fun textToUserImportance(value: String?): UserImportance? = when (value) {
        null -> null
        "IMPORTANT" -> UserImportance.IMPORTANT
        "NORMAL" -> UserImportance.NORMAL
        else -> throw DbEnumConversionException("UserImportance")
    }

    @TypeConverter
    fun analysisStatusToText(value: AnalysisStatus?): String? = when (value) {
        null -> null
        AnalysisStatus.WAITING -> "WAITING"
        AnalysisStatus.RUNNING -> "RUNNING"
        AnalysisStatus.COMPLETED -> "COMPLETED"
        AnalysisStatus.FAILED -> "FAILED"
        AnalysisStatus.EXCLUDED -> "EXCLUDED"
    }

    @TypeConverter
    fun textToAnalysisStatus(value: String?): AnalysisStatus? = when (value) {
        null -> null
        "WAITING" -> AnalysisStatus.WAITING
        "RUNNING" -> AnalysisStatus.RUNNING
        "COMPLETED" -> AnalysisStatus.COMPLETED
        "FAILED" -> AnalysisStatus.FAILED
        "EXCLUDED" -> AnalysisStatus.EXCLUDED
        else -> throw DbEnumConversionException("AnalysisStatus")
    }

    @TypeConverter
    fun decisionRuleToText(value: DbAnalysisDecisionRule?): String? = when (value) {
        null -> null
        DbAnalysisDecisionRule.SCORED -> "SCORED"
        DbAnalysisDecisionRule.AD_LABEL -> "AD_LABEL"
    }

    @TypeConverter
    fun textToDecisionRule(value: String?): DbAnalysisDecisionRule? = when (value) {
        null -> null
        "SCORED" -> DbAnalysisDecisionRule.SCORED
        "AD_LABEL" -> DbAnalysisDecisionRule.AD_LABEL
        else -> throw DbEnumConversionException("DbAnalysisDecisionRule")
    }

    @TypeConverter
    fun appCodeToText(value: AppCode?): String? = when (value) {
        null -> null
        AppCode.INVALID_INPUT -> "INVALID_INPUT"
        AppCode.DUPLICATE_KEYWORD -> "DUPLICATE_KEYWORD"
        AppCode.NOT_FOUND -> "NOT_FOUND"
        AppCode.BUSY -> "BUSY"
        AppCode.STALE_CONTEXT -> "STALE_CONTEXT"
        AppCode.NOT_INITIALIZED -> "NOT_INITIALIZED"
        AppCode.PERMISSION_REQUIRED -> "PERMISSION_REQUIRED"
        AppCode.NO_SELECTED_APPS -> "NO_SELECTED_APPS"
        AppCode.NOT_ANALYZABLE -> "NOT_ANALYZABLE"
        AppCode.AUTHENTICATION_FAILED -> "AUTHENTICATION_FAILED"
        AppCode.AUTH_STATE_UNAVAILABLE -> "AUTH_STATE_UNAVAILABLE"
        AppCode.READ_FAILED -> "READ_FAILED"
        AppCode.SETTINGS_UNAVAILABLE -> "SETTINGS_UNAVAILABLE"
        AppCode.WRITE_FAILED -> "WRITE_FAILED"
        AppCode.START_PERSIST_FAILED -> "START_PERSIST_FAILED"
        AppCode.STOP_PERSIST_FAILED -> "STOP_PERSIST_FAILED"
        AppCode.INITIALIZATION_FAILED -> "INITIALIZATION_FAILED"
        AppCode.ANALYSIS_FAILED -> "ANALYSIS_FAILED"
        AppCode.ANALYSIS_INTERRUPTED -> "ANALYSIS_INTERRUPTED"
        AppCode.COMMAND_QUEUE_UNAVAILABLE -> "COMMAND_QUEUE_UNAVAILABLE"
        AppCode.CAPTURE_QUEUE_UNAVAILABLE -> "CAPTURE_QUEUE_UNAVAILABLE"
        AppCode.DATA_INVALID -> "DATA_INVALID"
        AppCode.IMPLEMENTATION_UNAVAILABLE -> throw DbEnumConversionException("AppCode")
    }

    @TypeConverter
    fun textToAppCode(value: String?): AppCode? = when (value) {
        null -> null
        "INVALID_INPUT" -> AppCode.INVALID_INPUT
        "DUPLICATE_KEYWORD" -> AppCode.DUPLICATE_KEYWORD
        "NOT_FOUND" -> AppCode.NOT_FOUND
        "BUSY" -> AppCode.BUSY
        "STALE_CONTEXT" -> AppCode.STALE_CONTEXT
        "NOT_INITIALIZED" -> AppCode.NOT_INITIALIZED
        "PERMISSION_REQUIRED" -> AppCode.PERMISSION_REQUIRED
        "NO_SELECTED_APPS" -> AppCode.NO_SELECTED_APPS
        "NOT_ANALYZABLE" -> AppCode.NOT_ANALYZABLE
        "AUTHENTICATION_FAILED" -> AppCode.AUTHENTICATION_FAILED
        "AUTH_STATE_UNAVAILABLE" -> AppCode.AUTH_STATE_UNAVAILABLE
        "READ_FAILED" -> AppCode.READ_FAILED
        "SETTINGS_UNAVAILABLE" -> AppCode.SETTINGS_UNAVAILABLE
        "WRITE_FAILED" -> AppCode.WRITE_FAILED
        "START_PERSIST_FAILED" -> AppCode.START_PERSIST_FAILED
        "STOP_PERSIST_FAILED" -> AppCode.STOP_PERSIST_FAILED
        "INITIALIZATION_FAILED" -> AppCode.INITIALIZATION_FAILED
        "ANALYSIS_FAILED" -> AppCode.ANALYSIS_FAILED
        "ANALYSIS_INTERRUPTED" -> AppCode.ANALYSIS_INTERRUPTED
        "COMMAND_QUEUE_UNAVAILABLE" -> AppCode.COMMAND_QUEUE_UNAVAILABLE
        "CAPTURE_QUEUE_UNAVAILABLE" -> AppCode.CAPTURE_QUEUE_UNAVAILABLE
        "DATA_INVALID" -> AppCode.DATA_INVALID
        else -> throw DbEnumConversionException("AppCode")
    }
}
