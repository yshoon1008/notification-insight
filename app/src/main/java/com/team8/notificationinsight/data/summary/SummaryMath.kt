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

/** Only the current segment + OS key + monotonic start can refine M. Stored C/D/O always win. */
internal fun withActiveEvidence(record: NotificationRecord, state: CurrentObservationState?, active: ActiveNotificationSnapshot?): NotificationRecord {
    if (record.removal != null || state == null || active == null || state.token != active.token ||
        state.token.activeSessionId == null) return record
    val link = state.activeRecords.singleOrNull { it.ref == record.ref && it.token == state.token } ?: return record
    val start = link.firstObservedMonotonicMillis ?: return record
    if (link.systemKey !in active.activeKeys || start < 0 || active.checkedAtMonotonic < start) return record
    val elapsed = active.checkedAtMonotonic - start
    return record.copy(processing = ProcessingObservation(
        if (elapsed >= 1_800_000) ProcessingKind.LONG_REMAINING else ProcessingKind.PENDING, elapsed, active.checkedAt))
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
        timing = null, readAt = readAt, processingCounts = processingCounts(basic), timingByKind = null,
        longRemaining = basic.filter { it.processing.kind == ProcessingKind.LONG_REMAINING }
            .sortedWith(compareByDescending<NotificationRecord> { it.processing.elapsedMillis }
                .thenBy { it.content.firstObservedAt }.thenBy { it.ref.recordId }).take(5))
}
