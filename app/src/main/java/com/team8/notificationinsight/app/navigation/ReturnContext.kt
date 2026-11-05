package com.team8.notificationinsight.app.navigation

import com.team8.notificationinsight.core.model.*

data class ScrollAnchor(val firstVisibleItemIndex: Int = 0, val offsetPixels: Int = 0)
data class StatisticsReturnContext(val period: StatisticsPeriod, val scroll: ScrollAnchor)
data class ListReturnContext(
    val period: PeriodFilter,
    val typeScope: TypeScope,
    val packageName: String?,
    val finalFilter: FinalFilter,
    val searchText: String,
    val archiveArea: ArchiveArea?,
    val scroll: ScrollAnchor,
    val parentStatistics: StatisticsReturnContext? = null,
)
data class DetailReturnContext(
    val ownerUid: String,
    val origin: AppRoute,
    val list: ListReturnContext? = null,
)
data class SetupReturnContext(val ownerUid: String, val origin: SetupOrigin)
