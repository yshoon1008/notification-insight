package com.team8.notificationinsight.app

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource

/** UI dependencies only. A production container must be wired through the authenticated root. */
interface AppContainer {
    val sessionController: SessionController
    val collectionController: CollectionController
    val notifications: NotificationRepository
    val rules: RuleRepository
    val scoring: ScoringSettingsRepository
    val summaries: SummaryRepository
    val calendar: CalendarRefreshSource
}
