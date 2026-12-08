package com.team8.notificationinsight.ui.statistics

import com.team8.notificationinsight.core.model.*
import kotlin.math.roundToInt

/*
 * 리포트 화면(명세 1.1 3.4·10장, T-20)의 순수 계산. 막대 길이·비율·순서를 여기서 정하고 단위 테스트로 확인한다.
 * 비율은 화면 표시용 반올림이라 합이 100%가 아닐 수 있다. 건수 합은 항상 N이다(10.1).
 */

/** 판정 분포 한 칸. 순서는 중요 → 확인 필요 → 일반 → 미분류(3.4). */
enum class JudgmentSlice(val label: String, val filter: FinalFilter) {
    IMPORTANT("중요", FinalFilter.IMPORTANT),
    REVIEW("확인 필요", FinalFilter.REVIEW),
    NORMAL("일반", FinalFilter.NORMAL),
    UNCLASSIFIED("미분류", FinalFilter.UNCLASSIFIED),
}

/** 처리 방식 색 계열(3.4). 누름 파랑·지움 주황·남아 있음 노랑·기타 제거 청록·못 봄 회색(색은 ReportPalette). 판정 색은 쓰지 않는다. */
enum class ProcessingFamily(val label: String) { CLICK("누름"), DISMISS("지움"), REMAINING("남아 있음"), OTHER("기타 제거"), UNSEEN("못 봄") }

fun ProcessingKind.family(): ProcessingFamily = when (this) {
    ProcessingKind.CLICK_IMMEDIATE, ProcessingKind.CLICK_LATER, ProcessingKind.CLICK_TIME_UNKNOWN -> ProcessingFamily.CLICK
    ProcessingKind.DISMISS_IMMEDIATE, ProcessingKind.DISMISS_LATER, ProcessingKind.DISMISS_TIME_UNKNOWN -> ProcessingFamily.DISMISS
    ProcessingKind.PENDING, ProcessingKind.LONG_REMAINING -> ProcessingFamily.REMAINING
    ProcessingKind.OTHER_REMOVED -> ProcessingFamily.OTHER
    ProcessingKind.UNOBSERVED_UNKNOWN -> ProcessingFamily.UNSEEN
}

/** 처리 방식 목록 순서(10.2 표): 누름 → 지움 → 처리 전·오래 남아 있음 → 기타 제거 → 못 봄. */
val PROCESSING_ORDER: List<ProcessingKind> = listOf(
    ProcessingKind.CLICK_IMMEDIATE, ProcessingKind.CLICK_LATER, ProcessingKind.CLICK_TIME_UNKNOWN,
    ProcessingKind.DISMISS_IMMEDIATE, ProcessingKind.DISMISS_LATER, ProcessingKind.DISMISS_TIME_UNKNOWN,
    ProcessingKind.PENDING, ProcessingKind.LONG_REMAINING,
    ProcessingKind.OTHER_REMOVED, ProcessingKind.UNOBSERVED_UNKNOWN,
)

data class Share<K>(val key: K, val count: Long, val fraction: Float) {
    val percentText: String get() = "${(fraction * 100).roundToInt()}%"
}

private fun fraction(count: Long, total: Long): Float = if (total <= 0) 0f else (count.toDouble() / total).toFloat()

/** STAT-02: N 기준 I·R·G·U. 분석 제외 X는 여기 넣지 않고 따로 한 줄로 보인다. N=0이면 모두 0%. */
fun judgmentShares(counts: ValueCounts): List<Share<JudgmentSlice>> = listOf(
    JudgmentSlice.IMPORTANT to counts.i,
    JudgmentSlice.REVIEW to counts.r,
    JudgmentSlice.NORMAL to counts.g,
    JudgmentSlice.UNCLASSIFIED to counts.u,
).map { (slice, count) -> Share(slice, count, fraction(count, counts.n)) }

/** STAT-06: 처리 방식 열 가지. 분모는 N(또는 앱별이면 그 앱의 N 내 건수). */
fun processingShares(counts: ProcessingCounts, denominator: Long): List<Share<ProcessingKind>> =
    PROCESSING_ORDER.map { kind -> Share(kind, counts[kind], fraction(counts[kind], denominator)) }

/** STAT-12: 앱별 처리 방식 비율 막대. 다섯 계열로 묶는다. */
fun familyShares(counts: ProcessingCounts, denominator: Long): List<Share<ProcessingFamily>> =
    ProcessingFamily.entries.map { family ->
        val count = ProcessingKind.entries.filter { it.family() == family }.sumOf { counts[it] }
        Share(family, count, fraction(count, denominator))
    }

/** 리포트 막대 목록의 이름. 기록·상세의 "못 봄 · 현재 상태 모름"은 리포트에서 명세 이름 "못 봄"으로 줄인다(10.2). */
fun reportProcessingLabel(kind: ProcessingKind): String = when (kind) {
    ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"
    ProcessingKind.CLICK_LATER -> "나중에 누름"
    ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
    ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"
    ProcessingKind.DISMISS_LATER -> "나중에 지움"
    ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
    ProcessingKind.PENDING -> "처리 전"
    ProcessingKind.LONG_REMAINING -> "오래 남아 있음"
    ProcessingKind.OTHER_REMOVED -> "기타 제거"
    ProcessingKind.UNOBSERVED_UNKNOWN -> "못 봄"
}

/**
 * OPT-01: 누름·지움 계열의 평균 경과 시간. 바로·나중에 둘을 합친 가중 평균이고, "시간 모름"은 표본에서 빼고 따로 센다.
 * 집계가 없으면(timingByKind == null) null을 돌려 화면에서 줄 자체를 숨긴다.
 */
fun familyTiming(timingByKind: Map<ProcessingKind, TimingSummary>?, family: ProcessingFamily): TimingSummary? {
    if (timingByKind == null) return null
    val parts = ProcessingKind.entries.filter { it.family() == family }.mapNotNull { timingByKind[it] }
    val samples = parts.sumOf { it.validSampleCount }
    val excluded = parts.sumOf { it.excludedCount }
    val weighted = parts.sumOf { (it.meanMillis ?: 0L) * it.validSampleCount }
    return TimingSummary(samples, excluded, if (samples == 0L) null else weighted / samples)
}

/** 명세 10.3·10.5: "누르기까지 걸린 시간 평균 12초 · 표본 1 · 시간 모름 1". 표본이 없으면 "관측 없음". */
fun timingLine(family: ProcessingFamily, timing: TimingSummary, duration: (Long) -> String): String {
    val name = if (family == ProcessingFamily.CLICK) "누르기까지 걸린 시간" else "지우기까지 걸린 시간"
    val mean = timing.meanMillis
    return if (mean == null) "$name · 관측 없음 · 시간 모름 ${timing.excludedCount}"
    else "$name 평균 ${duration(mean)} · 표본 ${timing.validSampleCount} · 시간 모름 ${timing.excludedCount}"
}

enum class ReportPhase { LOADING, CONTENT, ERROR }

/**
 * 리포트 화면 상태. 다시 읽는 중이거나 실패해도 이전 결과를 남기되, 몇 일·어느 기간 기준인지 함께 보인다.
 * 실패를 0건으로 바꾸지 않는다(10.5 "조회 실패"). 최신 기준의 정상 결과에서만 목록·상세로 이동한다.
 */
data class ReportUiState(
    val phase: ReportPhase = ReportPhase.LOADING,
    val content: StatisticsSnapshot? = null,
    val error: AppError? = null,
    /** 보이는 결과의 기간·날짜가 지금 선택·달력과 다르다. */
    val isStale: Boolean = false,
) {
    val canOpen: Boolean get() = phase == ReportPhase.CONTENT && content != null && !isStale
}

fun reduceReport(
    previous: ReportUiState,
    load: LoadState<StatisticsSnapshot>,
    selected: StatisticsPeriod,
    current: CalendarContext?,
): ReportUiState {
    val next = when (load) {
        LoadState.Loading -> previous.copy(phase = ReportPhase.LOADING)
        is LoadState.Error -> previous.copy(phase = ReportPhase.ERROR, error = load.error)
        is LoadState.Content -> ReportUiState(ReportPhase.CONTENT, load.value)
    }
    val shown = next.content?.scope
    val stale = shown != null && (shown.period.name != selected.name ||
        (current != null && (shown.calendar.referenceDate != current.referenceDate || shown.calendar.zoneId != current.zoneId)))
    return next.copy(isStale = stale)
}

fun periodLabel(period: StatisticsPeriod): String = when (period) {
    StatisticsPeriod.TODAY -> "오늘"
    StatisticsPeriod.LAST_7_DAYS -> "7일"
    StatisticsPeriod.LAST_30_DAYS -> "30일"
}

fun periodLabel(period: PeriodFilter): String = when (period) {
    PeriodFilter.TODAY -> "오늘"
    PeriodFilter.LAST_7_DAYS -> "7일"
    PeriodFilter.LAST_30_DAYS -> "30일"
    PeriodFilter.ALL -> "전체 기간"
}
