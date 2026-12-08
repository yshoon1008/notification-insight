package com.team8.notificationinsight.data.summary

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.record.durationText
import com.team8.notificationinsight.ui.statistics.ProcessingFamily
import com.team8.notificationinsight.ui.statistics.familyTiming
import com.team8.notificationinsight.ui.statistics.timingLine
import org.junit.Assert.*
import org.junit.Test

/** OPT-01 평균 경과 시간(명세 1.1 10.3 선택, 10.5 예시). 기록은 합성 자료다. */
class TimingSummaryTest {
    private fun row(id: String, kind: ProcessingKind, elapsed: Long?, excluded: Boolean = false) = NotificationRecord(
        RecordRef("synthetic-owner", id),
        NotificationContent("test.app", "Synthetic", "Title", null, 1_000, 1_000, 1, false, excluded),
        AnalysisProgress(AnalysisStatus.WAITING, 0, null), null, null, null,
        ProcessingObservation(kind, elapsed, 1_000),
    )
    private val scope = ResolvedScope("context", "synthetic-owner", "query", PeriodFilter.TODAY,
        CalendarContext("2026-11-30", "UTC", 1), null, null, TypeScope.BASIC, null, FinalFilter.ALL, "")

    @Test fun spec105ClickExampleIsTwelveSecondsOneSampleOneUnknown() {
        // 10.5: 누름 2건 중 1건만 시간이 유효하고 12초 → 평균 12초 · 표본 1 · 시간 모름 1
        val result = statistics(scope, listOf(row("a", ProcessingKind.CLICK_IMMEDIATE, 12_000), row("b", ProcessingKind.CLICK_TIME_UNKNOWN, null)), 2_000)
        val click = familyTiming(result.timingByKind, ProcessingFamily.CLICK)!!
        assertEquals(TimingSummary(1, 1, 12_000), click)
        assertEquals("누르기까지 걸린 시간 평균 12초 · 표본 1 · 시간 모름 1", timingLine(ProcessingFamily.CLICK, click, ::durationText))
    }

    @Test fun noValidSampleIsNotZeroSeconds() {
        val result = statistics(scope, listOf(row("a", ProcessingKind.DISMISS_TIME_UNKNOWN, null)), 2_000)
        val dismiss = familyTiming(result.timingByKind, ProcessingFamily.DISMISS)!!
        assertNull(dismiss.meanMillis)
        assertEquals("지우기까지 걸린 시간 · 관측 없음 · 시간 모름 1", timingLine(ProcessingFamily.DISMISS, dismiss, ::durationText))
    }

    @Test fun immediateAndLaterAreAveragedTogetherByWeight() {
        val rows = listOf(
            row("a", ProcessingKind.DISMISS_IMMEDIATE, 60_000), row("b", ProcessingKind.DISMISS_IMMEDIATE, 120_000),
            row("c", ProcessingKind.DISMISS_LATER, 600_000),
        )
        val dismiss = familyTiming(statistics(scope, rows, 2_000).timingByKind, ProcessingFamily.DISMISS)!!
        assertEquals(3L, dismiss.validSampleCount)
        assertEquals(260_000L, dismiss.meanMillis)
    }

    @Test fun excludedTypesAreNotSampled() {
        val result = statistics(scope, listOf(row("x", ProcessingKind.CLICK_IMMEDIATE, 5_000, excluded = true)), 2_000)
        assertEquals(TimingSummary(0, 0, null), familyTiming(result.timingByKind, ProcessingFamily.CLICK))
        assertEquals(ProcessingKind.entries.toSet(), result.timingByKind!!.keys)
    }

    @Test fun missingAggregationHidesTheLine() {
        assertNull(familyTiming(null, ProcessingFamily.CLICK))
    }
}
