package com.team8.notificationinsight.app

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource

/** UI dependencies only. Reuse AuthenticatedCollectionRoot.collection for collectionController. */
interface AppContainer {
    val sessionController: SessionController
    val collectionController: CollectionController
    val notifications: NotificationRepository
    val rules: RuleRepository
    val scoringSettings: ScoringSettingsRepository
    val summaries: SummaryRepository
    val calendar: CalendarRefreshSource
}
