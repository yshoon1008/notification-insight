package com.team8.notificationinsight.ui.collection

import com.team8.notificationinsight.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** 기록 탭 기본 조회는 기본 알림만 보여 준다(명세 3.2·STAT-01). */
class DefaultRecordsQueryTest {
    @Test fun recordsTabHidesGroupSummariesAndOngoingByDefault() {
        val query = defaultRecordsQuery("q")
        assertEquals(RecordQuery("q", PeriodFilter.ALL, TypeScope.BASIC, null, FinalFilter.ALL, ""), query)
    }

    @Test fun changingTheJudgmentChipKeepsTheBasicScope() {
        // CollectionRecordsViewModel.selectFinalFilter는 copy로 판정만 바꾼다.
        val chip = defaultRecordsQuery("q").copy(queryId = "next", finalFilter = FinalFilter.IMPORTANT)
        assertEquals(TypeScope.BASIC, chip.typeScope)
    }
}
