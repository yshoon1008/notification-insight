package com.team8.notificationinsight.sample

import com.team8.notificationinsight.app.AppContainer
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.auth.FirebaseSessionController
import com.team8.notificationinsight.data.rules.LocalRuleRepository
import com.team8.notificationinsight.data.settings.AppImportanceSettings
import com.team8.notificationinsight.data.settings.LocalScoringSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*

/** The only injected implementation in debug. No listener or Room DB exists; auth is the real Firebase adapter. */
class SampleContainer : AppContainer {
    val scenario = MutableStateFlow(SampleScenario.CONTENT)
    override val calendar = FakeCalendarRefreshSource()
    override val notifications = FakeNotificationRepository(scenario, calendar)
    /** 메모리 저장 경계 위에 실제 저장소 코드를 올린다. 실제 Room 대신 쓰는 것만 다르다. */
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val appImportance = AppImportanceSettings(InMemoryAppImportanceStore(scenario, SampleData.appImportance), storeScope)
    val appCatalog = SampleAppCatalogPort(scenario)
    override val rules = LocalRuleRepository(InMemoryKeywordStore(scenario, listOf(SampleData.keyword)), appImportance, storeScope)
    override val scoring = LocalScoringSettingsRepository(InMemoryScoringSettingsStore(scenario), storeScope)
    override val summaries = FakeSummaryRepository(scenario, calendar)
    /** 실제 Firebase 인증. 처음 쓸 때 만든다(단위 테스트는 Firebase를 건드리지 않게). */
    override val sessionController: SessionController by lazy { FirebaseSessionController.create() }
    override val collectionController: CollectionController = object : CollectionController {
        override val state: StateFlow<CollectionSnapshot> = MutableStateFlow(CollectionSnapshot())
        override fun requestStart(context: UserContext): CommandTicket<CollectionSnapshot> = unconnected()
        override fun requestStop(context: UserContext): CommandTicket<CollectionSnapshot> = unconnected()
        override fun retryInitialization(context: UserContext): CommandTicket<CollectionSnapshot> = unconnected()
        override fun retryStorage(context: UserContext, blockId: String): CommandTicket<CollectionSnapshot> = unconnected()
        override fun retryStopPersistence(context: UserContext, failedRequestId: String): CommandTicket<CollectionSnapshot> = unconnected()
        override fun refreshEnvironment(context: UserContext): CommandTicket<CollectionSnapshot> = unconnected()
        override fun setSelectedApps(context: UserContext, packages: Set<String>): CommandTicket<CollectionSnapshot> = unconnected()
    }
}
