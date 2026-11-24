package com.team8.notificationinsight.ui.collection

import android.service.notification.NotificationListenerService.REASON_GROUP_SUMMARY_CANCELED
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.format.processingSummary
import org.junit.Assert.*
import org.junit.Test

class RecordsPresentationTest {
    private val context = UserContext("synthetic-a", "synthetic-context")
    private val query = RecordQuery("query", PeriodFilter.LAST_7_DAYS, TypeScope.BASIC, "test.app", FinalFilter.IMPORTANT, "phrase")
    private fun snapshot() = RecordListSnapshot(ResolvedScope(context.contextId, context.ownerUid, query.queryId, query.period,
        CalendarContext("2026-11-23", "UTC", 1), 0, 100, query.typeScope, query.packageName, query.finalFilter, query.searchText), emptyList(), 100)

    @Test fun matchingQueryCanBeShown() {
        val data = LoadState.Content(snapshot())
        assertSame(data, visibleRecordList(context, query, data))
    }

    @Test fun previousAccountContextOrRequestCannotBeShown() {
        val data = LoadState.Content(snapshot())
        assertEquals(LoadState.Loading, visibleRecordList(context.copy(ownerUid = "other"), query, data))
        assertEquals(LoadState.Loading, visibleRecordList(context.copy(contextId = "other"), query, data))
        assertEquals(LoadState.Loading, visibleRecordList(context, query.copy(queryId = "new-query"), data))
    }

    @Test fun oldFilterSearchPeriodTypeOrAppContentIsHiddenWhileTheNextRequestLoads() {
        val data = LoadState.Content(snapshot())
        for (next in listOf(query.copy(finalFilter = FinalFilter.ALL), query.copy(searchText = "new"),
            query.copy(period = PeriodFilter.ALL), query.copy(typeScope = TypeScope.ALL), query.copy(packageName = null)))
            assertEquals(LoadState.Loading, visibleRecordList(context, next, data))
    }

    @Test fun loadingAndErrorsAreNotConvertedToAnEmptySuccessfulList() {
        val error = LoadState.Error(AppError(AppCode.READ_FAILED, true))
        assertSame(error, visibleRecordList(context, query, error))
        assertEquals(LoadState.Loading, visibleRecordList(context, query, LoadState.Loading))
    }

    @Test fun processingLabelsKeepUnknownTimingAndObservationDistinct() {
        assertEquals("누름 · 시간 모름", processingSummary(ProcessingKind.CLICK_TIME_UNKNOWN))
        assertEquals("지움 · 시간 모름", processingSummary(ProcessingKind.DISMISS_TIME_UNKNOWN))
        assertEquals("못 봄 · 현재 상태 모름", processingSummary(ProcessingKind.UNOBSERVED_UNKNOWN))
        assertEquals("처리 전", processingSummary(ProcessingKind.PENDING))
        assertEquals("오래 남아 있음", processingSummary(ProcessingKind.LONG_REMAINING))
        assertEquals(ProcessingKind.entries.size, ProcessingKind.entries.map { processingSummary(it) }.toSet().size)
    }

    @Test fun groupRemovalShowsItsEvidenceWithoutCountingAsUserDismissal() {
        val removal = RemovalObservation(REASON_GROUP_SUMMARY_CANCELED, 100, 50)
        assertEquals(ReactionState.OTHER, removal.reactionState)
        assertEquals("묶음과 함께 제거됨", processingSummary(ProcessingKind.OTHER_REMOVED, removal))
        assertEquals("기타 제거", processingSummary(ProcessingKind.OTHER_REMOVED))
    }
}
