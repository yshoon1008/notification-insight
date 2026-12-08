package com.team8.notificationinsight.ui.home

import com.team8.notificationinsight.core.model.*

/**
 * 홈 숫자를 눌렀을 때 여는 목록 조건(명세 1.1 3.2·STAT-01). 표시한 숫자와 목록 건수가 같아야 한다.
 * 오늘 중요는 A라서 분석 제외 유형의 직접 지정 중요도 포함한다(typeScope ALL). 리포트의 I와 다르다(10.4).
 */
enum class HomeListTarget(
    val period: PeriodFilter,
    val typeScope: TypeScope,
    val finalFilter: FinalFilter,
    val archiveArea: ArchiveArea?,
) {
    // 수집 수·전체 기록은 기본 알림 N이다. 그룹 요약이 실기기에서 중복처럼 보여 T에서 바꿨다(명세 3.2).
    TODAY_ALL(PeriodFilter.TODAY, TypeScope.BASIC, FinalFilter.ALL, null),
    TODAY_IMPORTANT(PeriodFilter.TODAY, TypeScope.ALL, FinalFilter.IMPORTANT, null),
    TODAY_REVIEW(PeriodFilter.TODAY, TypeScope.ALL, FinalFilter.REVIEW, null),
    ALL_IMPORTANT(PeriodFilter.ALL, TypeScope.ALL, FinalFilter.IMPORTANT, ArchiveArea.IMPORTANT),
    ALL_REVIEW(PeriodFilter.ALL, TypeScope.ALL, FinalFilter.REVIEW, ArchiveArea.REVIEW),
    ALL_RECORDS(PeriodFilter.ALL, TypeScope.BASIC, FinalFilter.ALL, null);

    fun toQuery(queryId: String): RecordQuery =
        RecordQuery(queryId = queryId, period = period, typeScope = typeScope, finalFilter = finalFilter)
}

/** 화면에 그릴 홈 숫자. HomeSnapshot에서 홈에 쓰는 값만 꺼냈다. 판정 분포는 홈에 두지 않는다(명세 1.1 3.2). */
data class HomeContent(
    val calendar: CalendarContext,
    /** 오늘 최초 관측한 기본 알림 N (그룹 요약·지속 알림 X 제외) */
    val todayTotal: Long,
    /** 오늘 최종 중요 A (분석 제외 유형의 직접 지정 중요 포함) */
    val todayImportant: Long,
    /** 오늘 최종 확인 필요 */
    val todayReview: Long,
    val allImportant: Long,
    val allReview: Long,
    val allTotal: Long,
    /** 비활성 포함 키워드 수 */
    val keywordCount: Long,
    /** 전체 기간 최종 중요, 최초 관측 최신순 최대 5건 */
    val recentImportant: List<NotificationRecord>,
    val readAt: EpochMillis,
)

enum class HomePhase { LOADING, CONTENT, ERROR }

/**
 * 홈 화면 상태. 새로 불러오는 중이거나 실패해도 이전 숫자는 남기되, 그 숫자가 몇 일 기준인지 함께 보여 준다.
 * 조회 실패를 0건으로 바꾸지 않는다(명세 1.1 10.5, AC-17).
 */
data class HomeUiState(
    val phase: HomePhase = HomePhase.LOADING,
    val content: HomeContent? = null,
    val error: AppError? = null,
    /** 보여 주는 숫자의 날짜 기준이 지금 달력 기준과 다르다(자정이 지났거나 시간대가 바뀜). */
    val isStale: Boolean = false,
) {
    /** 최신 기준의 정상 결과일 때만 숫자를 눌러 목록으로 간다(인터페이스 설계 10.3, T-20 "갱신 전 과거 지표로 이동 없음"). */
    val canOpenLists: Boolean get() = phase == HomePhase.CONTENT && content != null && !isStale
}

/** 최근 중요 알림 개수(명세 1.1 3.2). */
const val RECENT_IMPORTANT_LIMIT = 5

fun HomeSnapshot.toHomeContent(): HomeContent = HomeContent(
    calendar = todayScope.calendar,
    todayTotal = today.n,
    todayImportant = today.a,
    // 확인 필요는 자동 판정에서만 나오고 분석 제외 유형은 자동 판정이 없으므로 기본 대상의 R과 같다.
    todayReview = today.r,
    allImportant = overall.importantCount,
    allReview = overall.reviewCount,
    allTotal = overall.totalCount,
    keywordCount = overall.keywordCount,
    recentImportant = overall.recentImportant
        .sortedWith(compareByDescending<NotificationRecord> { it.content.firstObservedAt }.thenBy { it.ref.recordId })
        .take(RECENT_IMPORTANT_LIMIT),
    readAt = readAt,
)

/**
 * 저장소 결과 하나와 현재 달력 기준으로 다음 홈 상태를 만든다. 순수 함수라 단위 테스트로 확인한다.
 * - Loading: 이전 숫자를 남기고 불러오는 중으로 표시
 * - Error: 이전 숫자를 남기고 오류를 함께 표시. 숫자가 없으면 오류 화면
 * - Content: 새 숫자로 바꾸고 오류를 지움
 */
fun reduceHome(previous: HomeUiState, load: LoadState<HomeSnapshot>, current: CalendarContext?): HomeUiState {
    val next = when (load) {
        LoadState.Loading -> previous.copy(phase = HomePhase.LOADING)
        is LoadState.Error -> previous.copy(phase = HomePhase.ERROR, error = load.error)
        is LoadState.Content -> HomeUiState(phase = HomePhase.CONTENT, content = load.value.toHomeContent())
    }
    return next.copy(isStale = next.content != null && current != null && next.content.calendar.isDifferentDay(current))
}

private fun CalendarContext.isDifferentDay(other: CalendarContext): Boolean =
    referenceDate != other.referenceDate || zoneId != other.zoneId
