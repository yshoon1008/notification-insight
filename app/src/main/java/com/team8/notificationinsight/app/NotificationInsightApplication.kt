package com.team8.notificationinsight.app

import android.app.Application
import android.content.ComponentName
import com.team8.notificationinsight.data.auth.FirebaseSessionController
import com.team8.notificationinsight.data.local.DatabaseFactory
import com.team8.notificationinsight.analysis.RuleBasedImportanceAnalyzer
import com.team8.notificationinsight.data.analysis.AnalysisRunner
import com.team8.notificationinsight.data.analysis.RoomAnalysisStore
import com.team8.notificationinsight.data.rules.*
import com.team8.notificationinsight.data.settings.*
import com.team8.notificationinsight.data.records.RoomNotificationRepository
import com.team8.notificationinsight.platform.access.AndroidActiveNotificationPort
import com.team8.notificationinsight.platform.access.AndroidNotificationAccessPort
import com.team8.notificationinsight.platform.access.NotificationInsightListener
import com.team8.notificationinsight.platform.catalog.AndroidAppCatalogPort
import com.team8.notificationinsight.platform.time.AndroidCalendarSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map

class NotificationInsightApplication : Application() {
    internal val runtime by lazy { CollectionAppRuntime(this) }
}

/** One process owner. No screen creates or closes the collection queue or Room database. */
internal class CollectionAppRuntime(app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val database = DatabaseFactory.get(app)
    private lateinit var root: AuthenticatedCollectionRoot
    val sessions = FirebaseSessionController.create(scope) { root.stopForSignOut(it) }
    val calendar = AndroidCalendarSource(app, scope)
    private val component = ComponentName(app, NotificationInsightListener::class.java)
    init { root = AuthenticatedCollectionRoot.create(app, component, database, sessions, scope) }
    val collection get() = root.collection
    private val activeKeys = AndroidActiveNotificationPort(root.collection)
    private val reader = root.recordReader(database, calendar, activeKeys)
    val access = AndroidNotificationAccessPort(app, component)
    val apps = AndroidAppCatalogPort(app)
    private val ruleCommands = RuleCommands(root.commands, root::readyContext, root.readyContexts())
    private val importance = AppImportanceSettings(RoomAppImportanceStore(database.preferencesDao(), database.rulesDao()), ruleCommands)
    val rules = LocalRuleRepository(RoomKeywordStore(database.rulesDao()), importance, ruleCommands)
    val scoring = LocalScoringSettingsRepository(RoomScoringSettingsStore(database.preferencesDao(), database.rulesDao()), ruleCommands)
    private val analyzer = RuleBasedImportanceAnalyzer()
    private val analysisStore = RoomAnalysisStore(database.analysisDao(), database.preferencesDao(), database.rulesDao(),
        RuleBasedImportanceAnalyzer.ALGORITHM_VERSION, analyzer)
    val analysis = AnalysisRunner(analysisStore, database.analysisDao(), analyzer, ruleCommands, scope)
    val records = RoomNotificationRepository(reader, database.notificationWriteDao(), ruleCommands, root.collection, analysis)
    val summaries = com.team8.notificationinsight.data.summary.RoomSummaryRepository(database.summaryReadDao(), calendar,
        { (sessions.state.value as? com.team8.notificationinsight.core.model.SessionState.Active)?.context },
        sessions.state.map { (it as? com.team8.notificationinsight.core.model.SessionState.Active)?.context },
        root.collection, activeKeys)
}
