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

/**
 * OPT-01(명세 1.1 10.3, 선택): 처리 방식별 경과 시간 평균. 기본 알림(N)만 넣는다.
 * 경과 시간을 잰 기록만 표본으로 세고, 재지 못한 기록은 시간 모름(excludedCount)으로 따로 센다.
 * 표본이 없으면 평균은 null이다. 0초로 채우지 않는다("관측 없음").
 */
internal fun timingByKind(records: List<NotificationRecord>): Map<ProcessingKind, TimingSummary> =
    ProcessingKind.entries.associateWith { kind ->
        val rows = records.filter { it.processing.kind == kind }
        val samples = rows.mapNotNull { it.processing.elapsedMillis?.takeIf { value -> value >= 0 } }
        val total = samples.fold(0L) { sum, value -> Math.addExact(sum, value) }
        TimingSummary(samples.size.toLong(), (rows.size - samples.size).toLong(), if (samples.isEmpty()) null else total / samples.size)
    }

internal fun statistics(scope: ResolvedScope, records: List<NotificationRecord>, readAt: Long): StatisticsSnapshot {
    val basic = records.filter { it.content.isBasic }
    fun count(state: ReactionState) = basic.count { it.reactionState == state }.toLong()
    val apps = basic.groupBy { it.content.packageName }.map { (pkg, rows) ->
        AppStat(pkg, rows.firstNotNullOfOrNull { it.content.appLabel }, rows.size.toLong(),
            rows.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong(), processingCounts(rows))
    }.sortedWith(compareByDescending<AppStat> { it.basicCount }.thenBy { it.packageName })
    return StatisticsSnapshot(scope, valueCounts(records), apps,
        ReactionCounts(count(ReactionState.CLICK), count(ReactionState.DISMISSED), count(ReactionState.OTHER), count(ReactionState.UNOBSERVED), null),
        timing = null, readAt = readAt, processingCounts = processingCounts(basic), timingByKind = timingByKind(basic),
        longRemaining = basic.filter { it.processing.kind == ProcessingKind.LONG_REMAINING }
            .sortedWith(compareByDescending<NotificationRecord> { it.processing.elapsedMillis }
                .thenBy { it.content.firstObservedAt }.thenBy { it.ref.recordId }).take(5))
}
