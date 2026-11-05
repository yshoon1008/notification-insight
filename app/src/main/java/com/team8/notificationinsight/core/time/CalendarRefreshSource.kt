package com.team8.notificationinsight.core.time

import com.team8.notificationinsight.core.model.CalendarContext
import kotlinx.coroutines.flow.Flow

/** Production implementation must handle midnight, time-zone/time changes, and foreground catch-up. */
interface CalendarRefreshSource {
    fun observe(): Flow<CalendarContext>
    fun refreshNow()
}
