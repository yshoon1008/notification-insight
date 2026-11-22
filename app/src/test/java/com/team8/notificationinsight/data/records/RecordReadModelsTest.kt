package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.model.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class RecordReadModelsTest {
    private val context = UserContext("synthetic-a", "context-a")

    @Test fun allTimeHasNoTimeBoundsAndPreservesTheLiteralQuery() {
        val query = RecordQuery("query-a", searchText = " !_% ", packageName = "synthetic.app", finalFilter = FinalFilter.IMPORTANT)
        val calendar = CalendarContext("2026-11-21", "Asia/Seoul", 3)
        val scope = resolveRecordScope(context, query, calendar)
        assertNull(scope.startInclusive); assertNull(scope.endExclusive)
        assertEquals(query.queryId, scope.queryId)
        assertEquals(query.searchText, scope.searchText)
        assertEquals(query.packageName, scope.packageName)
        assertEquals(context.ownerUid, scope.ownerUid)
        assertEquals(context.contextId, scope.contextId)
        assertEquals(calendar, scope.calendar)
    }

    @Test fun todayUsesLocalMidnightsAcrossAShortDay() {
        val scope = resolveRecordScope(context, RecordQuery("q", PeriodFilter.TODAY), CalendarContext("2026-03-08", "America/New_York", 1))
        assertEquals(23 * 60 * 60 * 1_000L, scope.endExclusive!! - scope.startInclusive!!)
    }

    @Test fun todayUsesLocalMidnightsAcrossALongDay() {
        val scope = resolveRecordScope(context, RecordQuery("q", PeriodFilter.TODAY), CalendarContext("2026-11-01", "America/New_York", 1))
        assertEquals(25 * 60 * 60 * 1_000L, scope.endExclusive!! - scope.startInclusive!!)
    }

    @Test fun rollingPeriodsIncludeTodayAndRecomputeTheirCalendarBounds() {
        val calendar = CalendarContext("2026-03-02", "Asia/Seoul", 4)
        for ((period, days) in listOf(PeriodFilter.LAST_7_DAYS to 7L, PeriodFilter.LAST_30_DAYS to 30L)) {
            val scope = resolveRecordScope(context, RecordQuery("q", period), calendar)
            val date = LocalDate.parse(calendar.referenceDate)
            val zone = ZoneId.of(calendar.zoneId)
            assertEquals(date.minusDays(days - 1).atStartOfDay(zone).toInstant().toEpochMilli(), scope.startInclusive)
            assertEquals(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), scope.endExclusive)
        }
    }

    @Test fun clickAndDismissBoundariesAreInclusiveAndKeepOneReadTime() {
        assertEquals(ProcessingKind.CLICK_IMMEDIATE, storedProcessing(RemovalObservation(1, 9, 180_000), 20).kind)
        assertEquals(ProcessingKind.CLICK_LATER, storedProcessing(RemovalObservation(1, 9, 180_001), 20).kind)
        assertEquals(ProcessingKind.DISMISS_IMMEDIATE, storedProcessing(RemovalObservation(2, 9, 0), 20).kind)
        assertEquals(ProcessingKind.DISMISS_LATER, storedProcessing(RemovalObservation(3, 9, 180_001), 20).kind)
        assertEquals(20L, storedProcessing(RemovalObservation(1, 9, 0), 20).asOf)
    }

    @Test fun missingOrInvalidDurationsDoNotBecomeImmediateReactions() {
        assertEquals(ProcessingKind.CLICK_TIME_UNKNOWN, storedProcessing(RemovalObservation(1, 9), 20).kind)
        assertEquals(ProcessingKind.DISMISS_TIME_UNKNOWN, storedProcessing(RemovalObservation(2, 9, -1), 20).kind)
        assertNull(storedProcessing(RemovalObservation(2, 9, -1), 20).elapsedMillis)
    }

    @Test fun unremovedRecordsNeverInventLiveEvidenceAndUnknownReasonsRemainOther() {
        assertEquals(ProcessingKind.UNOBSERVED_UNKNOWN, storedProcessing(null, 20).kind)
        assertEquals(ProcessingKind.OTHER_REMOVED, storedProcessing(RemovalObservation(987, 9, 3), 20).kind)
    }
}
