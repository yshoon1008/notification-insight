package com.team8.notificationinsight.ui.collection

import com.team8.notificationinsight.core.model.*

/** A cached result must belong to this account, request and every visible list condition. */
internal fun visibleRecordList(context: UserContext, query: RecordQuery, list: LoadState<RecordListSnapshot>): LoadState<RecordListSnapshot> {
    if (list !is LoadState.Content) return list
    val scope = list.value.scope
    return if (scope.ownerUid == context.ownerUid && scope.contextId == context.contextId && scope.queryId == query.queryId &&
        scope.period == query.period && scope.typeScope == query.typeScope && scope.packageName == query.packageName &&
        scope.finalFilter == query.finalFilter && scope.searchText == query.searchText) list else LoadState.Loading
}

internal fun processingSummary(kind: ProcessingKind): String = when (kind) {
    ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"
    ProcessingKind.CLICK_LATER -> "나중에 누름"
    ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
    ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"
    ProcessingKind.DISMISS_LATER -> "나중에 지움"
    ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
    ProcessingKind.PENDING -> "처리 전"
    ProcessingKind.LONG_REMAINING -> "오래 남아 있음"
    ProcessingKind.UNOBSERVED_UNKNOWN -> "못 봄 · 현재 상태 모름"
    ProcessingKind.OTHER_REMOVED -> "앱·시스템이 거둬감"
}

internal val recordFilters = listOf(FinalFilter.ALL to "전체", FinalFilter.IMPORTANT to "중요",
    FinalFilter.REVIEW to "확인 필요", FinalFilter.NORMAL to "일반", FinalFilter.UNCLASSIFIED to "미분류")
