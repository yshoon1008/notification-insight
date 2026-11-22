package com.team8.notificationinsight.core.model

data class CalendarContext(val referenceDate: String, val zoneId: String, val calendarRevision: Long)
data class RecordQuery(
    val queryId: String,
    val period: PeriodFilter = PeriodFilter.ALL,
    val typeScope: TypeScope = TypeScope.ALL,
    val packageName: String? = null,
    val finalFilter: FinalFilter = FinalFilter.ALL,
    val searchText: String = "",
)
data class ResolvedScope(
    val contextId: String,
    val ownerUid: String,
    val queryId: String,
    val period: PeriodFilter,
    val calendar: CalendarContext,
    val startInclusive: EpochMillis?,
    val endExclusive: EpochMillis?,
    val typeScope: TypeScope,
    val packageName: String?,
    val finalFilter: FinalFilter,
    val searchText: String,
)
data class RecordListSnapshot(val scope: ResolvedScope, val records: List<NotificationRecord>, val readAt: EpochMillis)
data class DeleteReceipt(val deletedCount: Long)
data class AppStat(
    val packageName: String,
    val label: String?,
    val basicCount: Long,
    val importantCount: Long,
    val processingCounts: ProcessingCounts,
)
data class ValueCounts(val t: Long, val x: Long, val n: Long, val i: Long, val g: Long, val r: Long, val u: Long, val a: Long)
data class ReactionCounts(val c: Long, val d: Long, val o: Long, val m: Long, val observedClickPercent: Double?)
data class TimingSummary(val validSampleCount: Long, val excludedCount: Long, val meanMillis: DurationMillis?)
data class StatisticsSnapshot(
    val scope: ResolvedScope,
    val valueCounts: ValueCounts,
    val appStats: List<AppStat>,
    val reactionCounts: ReactionCounts,
    val timing: TimingSummary?,
    val readAt: EpochMillis,
    val processingCounts: ProcessingCounts,
    val timingByKind: Map<ProcessingKind, TimingSummary>?,
    val longRemaining: List<NotificationRecord>,
)
data class OverallHomeSummary(
    val importantCount: Long,
    val reviewCount: Long,
    val totalCount: Long,
    val keywordCount: Long,
    val recentImportant: List<NotificationRecord>,
)
data class HomeSnapshot(
    val contextId: String,
    val queryId: String,
    val todayScope: ResolvedScope,
    val today: ValueCounts,
    val overall: OverallHomeSummary,
    val readAt: EpochMillis,
)
