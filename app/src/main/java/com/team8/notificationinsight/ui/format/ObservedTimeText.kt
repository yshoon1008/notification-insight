package com.team8.notificationinsight.ui.format

import com.team8.notificationinsight.core.model.EpochMillis
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 목록에 쓰는 최초 관측 시각 문구. 기기 언어와 관계없이 같은 결과가 나오도록 직접 만든다.
 * 오늘: "오후 3:42" · 올해: "11월 5일" · 그 전: "2025. 11. 5."
 * today는 공통 달력 기준(CalendarContext.referenceDate)을 넘겨 화면의 "오늘"과 맞춘다.
 */
fun formatObservedTime(observedAt: EpochMillis, zone: ZoneId, today: LocalDate): String {
    val time = Instant.ofEpochMilli(observedAt).atZone(zone)
    val date = time.toLocalDate()
    return when {
        date == today -> {
            val period = if (time.hour < 12) "오전" else "오후"
            val hour = (time.hour % 12).let { if (it == 0) 12 else it }
            "$period $hour:${time.minute.toString().padStart(2, '0')}"
        }
        date.year == today.year -> "${date.monthValue}월 ${date.dayOfMonth}일"
        else -> "${date.year}. ${date.monthValue}. ${date.dayOfMonth}."
    }
}
