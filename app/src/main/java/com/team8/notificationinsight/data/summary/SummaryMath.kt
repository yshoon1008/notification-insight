package com.team8.notificationinsight.data.summary

import com.team8.notificationinsight.core.model.*

internal fun List<NotificationRecord>.inScope(scope: ResolvedScope) = filter {
    (scope.startInclusive == null || it.content.firstObservedAt >= scope.startInclusive) &&
        (scope.endExclusive == null || it.content.firstObservedAt < scope.endExclusive)
}

internal fun valueCounts(records: List<NotificationRecord>): ValueCounts {
    val basic = records.filter { it.content.isBasic }
    fun count(value: AutoImportance?) = basic.count { it.finalImportance == value }.toLong()
    return ValueCounts(records.size.toLong(), (records.size - basic.size).toLong(), basic.size.toLong(),
        count(AutoImportance.IMPORTANT), count(AutoImportance.NORMAL), count(AutoImportance.REVIEW), count(null),
        records.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong())
}

internal fun processingCounts(records: List<NotificationRecord>) = ProcessingCounts(
    ProcessingKind.entries.associateWith { kind -> records.count { it.processing.kind == kind }.toLong() })

internal fun statistics(scope: ResolvedScope, records: List<NotificationRecord>, readAt: Long): StatisticsSnapshot {
    val basic = records.filter { it.content.isBasic }
    fun count(state: ReactionState) = basic.count { it.reactionState == state }.toLong()
    val apps = basic.groupBy { it.content.packageName }.map { (pkg, rows) ->
        AppStat(pkg, rows.firstNotNullOfOrNull { it.content.appLabel }, rows.size.toLong(),
            rows.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong(), processingCounts(rows))
    }.sortedWith(compareByDescending<AppStat> { it.basicCount }.thenBy { it.packageName })
    return StatisticsSnapshot(scope, valueCounts(records), apps,
        ReactionCounts(count(ReactionState.CLICK), count(ReactionState.DISMISSED), count(ReactionState.OTHER), count(ReactionState.UNOBSERVED), null),
        timing = null, readAt = readAt, processingCounts = processingCounts(basic), timingByKind = null,
        longRemaining = basic.filter { it.processing.kind == ProcessingKind.LONG_REMAINING }
            .sortedWith(compareByDescending<NotificationRecord> { it.processing.elapsedMillis }
                .thenBy { it.content.firstObservedAt }.thenBy { it.ref.recordId }).take(5))
}
