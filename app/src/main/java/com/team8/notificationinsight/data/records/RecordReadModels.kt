package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.model.*
import java.time.LocalDate
import java.time.ZoneId

/** Safe marker only; never include stored JSON, content, IDs or underlying exception messages. */
internal class RecordDataException : IllegalArgumentException("Invalid record data")

internal fun resolveRecordScope(context: UserContext, query: RecordQuery, calendar: CalendarContext): ResolvedScope {
    val date = LocalDate.parse(calendar.referenceDate)
    val zone = ZoneId.of(calendar.zoneId)
    if (calendar.calendarRevision < 0) throw RecordDataException()
    val days = when (query.period) {
        PeriodFilter.ALL -> null
        PeriodFilter.TODAY -> 1L
        PeriodFilter.LAST_7_DAYS -> 7L
        PeriodFilter.LAST_30_DAYS -> 30L
    }
    return ResolvedScope(context.contextId, context.ownerUid, query.queryId, query.period, calendar,
        days?.let { date.minusDays(it - 1).atStartOfDay(zone).toInstant().toEpochMilli() },
        days?.let { date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() },
        query.typeScope, query.packageName, query.finalFilter, query.searchText)
}

/** Without current OS/key evidence, an unremoved record has unknown current state. */
internal fun storedProcessing(removal: RemovalObservation?, readAt: Long): ProcessingObservation {
    val elapsed = removal?.elapsedMillis?.takeIf { it >= 0 }
    val kind = when (removal?.reactionState) {
        ReactionState.CLICK -> when {
            elapsed == null -> ProcessingKind.CLICK_TIME_UNKNOWN
            elapsed <= 180_000 -> ProcessingKind.CLICK_IMMEDIATE
            else -> ProcessingKind.CLICK_LATER
        }
        ReactionState.DISMISSED -> when {
            elapsed == null -> ProcessingKind.DISMISS_TIME_UNKNOWN
            elapsed <= 180_000 -> ProcessingKind.DISMISS_IMMEDIATE
            else -> ProcessingKind.DISMISS_LATER
        }
        ReactionState.OTHER -> ProcessingKind.OTHER_REMOVED
        else -> ProcessingKind.UNOBSERVED_UNKNOWN
    }
    return ProcessingObservation(kind, elapsed, readAt)
}
