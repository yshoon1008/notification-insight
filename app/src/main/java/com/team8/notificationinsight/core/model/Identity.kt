package com.team8.notificationinsight.core.model

typealias EpochMillis = Long
typealias DurationMillis = Long
typealias MonotonicMillis = Long

/** A value is trusted only when it matches the context issued by SessionController. */
data class UserContext(val ownerUid: String, val contextId: String)
data class RecordRef(val ownerUid: String, val recordId: String)
data class KeywordRef(val ownerUid: String, val keywordId: String)

enum class AppImportance { LOW, NORMAL, HIGH }
enum class KeywordDirection { INCREASE, DECREASE }
enum class AutoImportance { IMPORTANT, NORMAL, REVIEW }
enum class UserImportance { IMPORTANT, NORMAL }
enum class AnalysisStatus { WAITING, RUNNING, COMPLETED, FAILED, EXCLUDED }
enum class ReactionState { CLICK, DISMISSED, OTHER, UNOBSERVED }
enum class PeriodFilter { ALL, TODAY, LAST_7_DAYS, LAST_30_DAYS }
enum class StatisticsPeriod { TODAY, LAST_7_DAYS, LAST_30_DAYS }
enum class TypeScope { ALL, BASIC }
enum class FinalFilter { ALL, IMPORTANT, NORMAL, REVIEW, UNCLASSIFIED }
enum class ArchiveArea { IMPORTANT, REVIEW }
enum class SetupOrigin { AFTER_AUTH, HOME, SETTINGS }
