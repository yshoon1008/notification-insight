package com.team8.notificationinsight.ui

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.component.RecordBadge
import com.team8.notificationinsight.ui.component.badge
import com.team8.notificationinsight.ui.format.formatObservedTime
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** 화면 문구의 순수 계산 부분. 기록은 모두 합성 자료다. */
class UiTextTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.parse("2026-11-20")

    @Test fun todayShowsKoreanClockTime() {
        assertEquals("오후 3:42", formatObservedTime(at(2026, 11, 20, 15, 42), seoul, today))
        assertEquals("오전 12:05", formatObservedTime(at(2026, 11, 20, 0, 5), seoul, today))
        assertEquals("오후 12:00", formatObservedTime(at(2026, 11, 20, 12, 0), seoul, today))
        assertEquals("오후 11:59", formatObservedTime(at(2026, 11, 20, 23, 59), seoul, today))
    }

    @Test fun earlierDaysShowTheDate() {
        assertEquals("11월 19일", formatObservedTime(at(2026, 11, 19, 23, 59), seoul, today))
        assertEquals("2025. 12. 31.", formatObservedTime(at(2025, 12, 31, 10, 0), seoul, today))
    }

    @Test fun theDeviceZoneDecidesWhichDayItIs() {
        // 서울 11/20 00:30은 UTC로는 11/19 15:30이다.
        val millis = at(2026, 11, 20, 0, 30)
        assertEquals("오전 12:30", formatObservedTime(millis, seoul, today))
        assertEquals("11월 19일", formatObservedTime(millis, ZoneId.of("UTC"), today))
    }

    @Test fun finalJudgmentWinsAndManualChoiceBeatsAutomatic() {
        assertEquals(RecordBadge.IMPORTANT, record(auto = AutoImportance.IMPORTANT).badge())
        assertEquals(RecordBadge.REVIEW, record(auto = AutoImportance.REVIEW).badge())
        assertEquals(RecordBadge.NORMAL, record(auto = AutoImportance.IMPORTANT, manual = UserImportance.NORMAL).badge())
        assertEquals(RecordBadge.IMPORTANT, record(status = AnalysisStatus.FAILED, manual = UserImportance.IMPORTANT).badge())
    }

    @Test fun withoutAJudgmentTheBadgeSaysWhy() {
        assertEquals(RecordBadge.WAITING, record(status = AnalysisStatus.WAITING).badge())
        assertEquals(RecordBadge.RUNNING, record(status = AnalysisStatus.RUNNING).badge())
        assertEquals(RecordBadge.FAILED, record(status = AnalysisStatus.FAILED).badge())
        assertEquals(RecordBadge.EXCLUDED, record(status = AnalysisStatus.EXCLUDED, ongoing = true).badge())
        // 완료됐지만 내용 버전이 바뀐 결과는 판정으로 쓰지 않는다.
        assertEquals(RecordBadge.UNCLASSIFIED, record(auto = AutoImportance.IMPORTANT, autoVersion = 1, contentVersion = 2).badge())
    }

    @Test fun excludedTypesCanStillBeMarkedImportantByHand() {
        assertEquals(RecordBadge.IMPORTANT, record(status = AnalysisStatus.EXCLUDED, ongoing = true, manual = UserImportance.IMPORTANT).badge())
    }

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = ZonedDateTime.of(y, m, d, h, min, 0, 0, seoul).toInstant().toEpochMilli()

    private fun record(
        auto: AutoImportance? = null,
        status: AnalysisStatus = if (auto != null) AnalysisStatus.COMPLETED else AnalysisStatus.WAITING,
        manual: UserImportance? = null,
        ongoing: Boolean = false,
        autoVersion: Long = 1,
        contentVersion: Long = 1,
    ) = NotificationRecord(
        RecordRef("synthetic-owner", "r"),
        NotificationContent("sample.app", "샘플", "제목", null, 1, 1, contentVersion, false, ongoing),
        AnalysisProgress(status, 1),
        auto?.let {
            AutomaticAnalysis(70, it, autoVersion, 1, 1, "test", AppImportance.NORMAL,
                AnalysisReasons(2, 30, ScoringSettings.DEFAULT, 0, 40, 0, null, 0, emptyList(), emptySet()))
        },
        manual,
        null,
    )
}
