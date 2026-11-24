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

internal val recordFilters = listOf(FinalFilter.ALL to "전체", FinalFilter.IMPORTANT to "중요",
    FinalFilter.REVIEW to "확인 필요", FinalFilter.NORMAL to "일반", FinalFilter.UNCLASSIFIED to "미분류")
