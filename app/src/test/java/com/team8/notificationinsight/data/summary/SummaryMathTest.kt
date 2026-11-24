package com.team8.notificationinsight.data.summary

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.records.withActiveEvidence
import org.junit.Assert.*
import org.junit.Test

class SummaryMathTest {
    private val token = ObservationToken("context", "segment", 1)
    private fun row(id: String, manual: UserImportance? = null, excluded: Boolean = false) = NotificationRecord(
        RecordRef("synthetic-owner", id), NotificationContent("test.app", "Synthetic", "Title", null, 1_000, 1_000, 1, false, excluded),
        AnalysisProgress(if (excluded) AnalysisStatus.EXCLUDED else AnalysisStatus.WAITING, 0, null), null, manual, null,
        ProcessingObservation(ProcessingKind.UNOBSERVED_UNKNOWN, null, 1_000))
    private fun state(vararg records: NotificationRecord) = CurrentObservationState(token, records.map {
        ActiveRecordObservation(it.ref, "key-${it.ref.recordId}", 100, token)
    })
    private fun active(elapsed: Long, vararg records: NotificationRecord) = ActiveNotificationSnapshot(
        token, records.map { "key-${it.ref.recordId}" }.toSet(), 2_000, 100 + elapsed)

    @Test fun manualImportanceOnExcludedRowsOnlyChangesTheAllTypeArchiveCount() {
        val counts = valueCounts(listOf(row("i", UserImportance.IMPORTANT), row("g", UserImportance.NORMAL), row("u"), row("x", UserImportance.IMPORTANT, true)))
        assertEquals(ValueCounts(4, 1, 3, 1, 1, 0, 1, 2), counts)
        assertEquals(counts.t, counts.x + counts.i + counts.g + counts.r + counts.u)
    }

    @Test fun activeMonotonicEvidenceUsesTheInclusiveThirtyMinuteBoundary() {
        val row = row("active")
        assertEquals(ProcessingKind.PENDING, withActiveEvidence(row, state(row), active(1_799_999, row)).processing.kind)
        val long = withActiveEvidence(row, state(row), active(1_800_000, row))
        assertEquals(ProcessingKind.LONG_REMAINING, long.processing.kind)
        assertEquals(1_800_000L, long.processing.elapsedMillis)
    }

    @Test fun missingKeysOldSegmentsAndInvalidMonotonicStartsStayUnknown() {
        val row = row("active")
        val current = state(row)
        val evidence = active(2_000_000, row)
        val cases = listOf<Pair<CurrentObservationState?, ActiveNotificationSnapshot?>>(
            current to null, current to evidence.copy(activeKeys = emptySet()),
            current to evidence.copy(token = token.copy(observationRevision = 2)),
            current.copy(token = token.copy(activeSessionId = null)) to evidence,
            current.copy(activeRecords = current.activeRecords.map { it.copy(firstObservedMonotonicMillis = null) }) to evidence,
            current to evidence.copy(checkedAtMonotonic = 99))
        cases.forEach { (source, active) -> assertEquals(ProcessingKind.UNOBSERVED_UNKNOWN, withActiveEvidence(row, source, active).processing.kind) }
    }

    @Test fun storedRemovalCannotBeReclassifiedByAStaleActiveKey() {
        val row = row("removed").copy(removal = RemovalObservation(1, 2_000, 180_000),
            processing = ProcessingObservation(ProcessingKind.CLICK_IMMEDIATE, 180_000, 2_000))
        assertEquals(row, withActiveEvidence(row, state(row), active(2_000_000, row)))
    }

    @Test fun reportAppAndProcessingTotalsShareNAndLongListUsesMonotonicAge() {
        val rows = (1..7).map { index -> row("$index").copy(processing = ProcessingObservation(ProcessingKind.LONG_REMAINING, 1_800_000L + index, 3_000)) } + row("x", UserImportance.IMPORTANT, true)
        val scope = ResolvedScope("context", "synthetic-owner", "query", PeriodFilter.TODAY, CalendarContext("2026-11-21", "UTC", 1), null, null, TypeScope.BASIC, null, FinalFilter.ALL, "")
        val result = statistics(scope, rows, 3_000)
        assertEquals(7L, result.processingCounts.total)
        assertEquals(result.valueCounts.n, result.appStats.sumOf { it.basicCount })
        assertEquals(result.valueCounts.i, result.appStats.sumOf { it.importantCount })
        assertEquals(listOf("7", "6", "5", "4", "3"), result.longRemaining.map { it.ref.recordId })
        assertNull(result.reactionCounts.observedClickPercent)
        val later = rows.first().copy(ref = RecordRef("synthetic-owner", "a"))
        val earlier = later.copy(ref = RecordRef("synthetic-owner", "b"), content = later.content.copy(firstObservedAt = 500))
        assertEquals(listOf("b", "a"), statistics(scope, listOf(later, earlier), 3_000).longRemaining.map { it.ref.recordId })
    }
}
