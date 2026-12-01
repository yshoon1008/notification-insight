package com.team8.notificationinsight.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.team8.notificationinsight.core.contract.NotificationRepository
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.ui.archive.*
import com.team8.notificationinsight.ui.record.*
import com.team8.notificationinsight.ui.collection.*
import com.team8.notificationinsight.ui.settings.settingsParent
import kotlinx.coroutines.launch
import com.team8.notificationinsight.ui.home.HomeListTarget

/** Only small return-state is saved. Records and credentials are always read from their owners. */
@Composable
internal fun AuthenticatedRecordRoutes(context: UserContext, runtime: CollectionAppRuntime, model: CollectionRecordsViewModel,
    snapshot: CollectionSnapshot, records: LoadState<RecordListSnapshot>, apps: LoadState<List<AppDescriptor>>,
    action: CollectionActionState, analysisIssue: AnalysisIssue?, onSignOut: () -> Unit) {
    var savedContext by rememberSaveable { mutableStateOf(context.contextId) }
    var tab by rememberSaveable { mutableStateOf("home") }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailOrigin by rememberSaveable { mutableStateOf("records") }
    var keywords by rememberSaveable { mutableStateOf(false) }
    var ruleSettingsPage by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionFromSettings by rememberSaveable { mutableStateOf(false) }
    var recordsEpoch by rememberSaveable { mutableIntStateOf(0) }
    var archiveEpoch by rememberSaveable { mutableIntStateOf(0) }
    var homeEpoch by rememberSaveable { mutableIntStateOf(0) }
    var reportEpoch by rememberSaveable { mutableIntStateOf(0) }
    var listParent by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveParent by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveInitialArea by rememberSaveable { mutableStateOf(ArchiveArea.IMPORTANT.name) }
    // A new process/login never restores another authentication context's return state.
    if (savedContext != context.contextId) {
        savedContext = context.contextId; tab = "home"; detailId = null; detailOrigin = "records"
        keywords = false; recordsEpoch = 0; archiveEpoch = 0; homeEpoch = 0; reportEpoch = 0
        ruleSettingsPage = null; collectionFromSettings = false
        listParent = null; archiveParent = null; archiveInitialArea = ArchiveArea.IMPORTANT.name
    }
    val saved = rememberSaveableStateHolder()
    val recordsKey = "records:${context.contextId}:$recordsEpoch"
    val archiveKey = "archive:${context.contextId}:$archiveEpoch"
    val homeKey = "home:${context.contextId}:$homeEpoch"
    val reportKey = "report:${context.contextId}:$reportEpoch"
    val query by model.recordQuery.collectAsStateWithLifecycle()
    fun isActive() = (runtime.sessions.state.value as? SessionState.Active)?.context == context
    fun openRuleSettings() { if (isActive()) ruleSettingsPage = "menu" }
    fun openCollection(fromSettings: Boolean = false) {
        if (isActive()) { collectionFromSettings = fromSettings; ruleSettingsPage = "collection" }
    }
    fun selectSetting(page: String) {
        if (!isActive()) return
        when (page) {
            "collection" -> openCollection(true)
            "keywords" -> keywords = true
            else -> ruleSettingsPage = page
        }
    }
    fun backFromRuleSettings() { if (isActive()) ruleSettingsPage = settingsParent(ruleSettingsPage, collectionFromSettings) }
    fun backFromDetail() { detailId = null; tab = detailOrigin.takeIf { it in setOf("home", "records", "archive", "report") } ?: "records" }
    fun openRecord(id: String) {
        if (isActive()) { detailOrigin = tab; detailId = id }
    }
    fun openList(request: RecordQuery, parent: String?) {
        if (!isActive()) return
        saved.removeState(recordsKey); recordsEpoch++; listParent = parent
        model.openList(context, request); tab = "records"
    }
    fun openHomeTarget(target: HomeListTarget) {
        if (!isActive()) return
        if (target.archiveArea != null) {
            saved.removeState(archiveKey); archiveEpoch++; archiveParent = "home"
            archiveInitialArea = target.archiveArea.name; tab = "archive"
        } else openList(target.toQuery("navigation"), "home")
    }
    fun backFromTab() { tab = when (tab) { "records" -> listParent ?: "home"; "archive" -> archiveParent ?: "home"; else -> "home" } }
    BackHandler(enabled = detailId != null || keywords || ruleSettingsPage != null || tab != "home") {
        when {
            detailId != null -> backFromDetail()
            keywords -> keywords = false
            ruleSettingsPage != null -> backFromRuleSettings()
            else -> backFromTab()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            val id = detailId
            when {
                id != null -> DetailRoute(context, id, runtime.records, runtime.calendar, ::backFromDetail)
                keywords -> KeywordsRoute(context, runtime.rules) { keywords = false }
                ruleSettingsPage == "collection" || ruleSettingsPage == "app_selection" -> CollectionSetupScreen(
                    context, snapshot, apps, action, { model.start(context) }, { model.stop(context) },
                    { model.openSettings(context) }, { if (isActive()) model.onForeground() },
                    { model.loadApps(context) }, { model.saveApps(context, it) }, { model.retryInitialization(context) },
                    { model.retryStorage(context) }, { model.retryStop(context) }, ::backFromRuleSettings,
                    appsOnly = ruleSettingsPage == "app_selection")
                ruleSettingsPage != null -> saved.SaveableStateProvider("settings:${context.contextId}:$ruleSettingsPage") {
                    RuleSettingsRoute(context, runtime, ruleSettingsPage!!,
                        snapshot.context == context && snapshot.initialization == InitializationState.READY,
                        ::selectSetting, ::backFromRuleSettings, { model.deleteAll(context) }, onSignOut, action.busy, action.message)
                }
                tab == "home" -> saved.SaveableStateProvider(homeKey) {
                    Column {
                        CollectionSummaryStatus(context, snapshot) { openCollection() }
                        HomeRoute(context, runtime, ::openHomeTarget, ::openRecord, { keywords = true },
                            { openList(defaultRecordsQuery("navigation"), "home") }, ::openRuleSettings)
                    }
                }
                tab == "report" -> saved.SaveableStateProvider(reportKey) {
                    Column {
                        // 명세 3.4: 기간 선택 아래에 수집 상태를 둔다.
                        StatisticsRoute(context, runtime, { openList(it, "report") }, ::openRecord,
                            status = { CollectionSummaryStatus(context, snapshot) { openCollection() } })
                    }
                }
                tab == "archive" -> saved.SaveableStateProvider(archiveKey) {
                    Column {
                        if (archiveParent != null) TextButton(onClick = ::backFromTab) { Text("홈으로 돌아가기") }
                        ArchiveRoute(context, runtime.records, ::openRecord, ArchiveArea.valueOf(archiveInitialArea))
                    }
                }
                else -> saved.SaveableStateProvider(recordsKey) {
                    Column {
                    if (listParent != null) TextButton(onClick = ::backFromTab) { Text(if (listParent == "report") "리포트로 돌아가기" else "홈으로 돌아가기") }
                    val currentSearch = query.searchText.takeIf { it == model.visibleSearch(context) } ?: ""
                    CollectionRecordsScreen(context, records, query, currentSearch, listScopeLabel(query),
                        { model.search(context, it) }, { model.selectFinalFilter(context, it) },
                        { model.retryRecords(context) }, ::openRuleSettings, ::openRecord, analysisIssue,
                        status = { CollectionSummaryStatus(context, snapshot) { openCollection() } })
                    }
                }
            }
        }
        if (detailId == null && !keywords && ruleSettingsPage == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            FilterChip(selected = tab == "home", onClick = {
                saved.removeState(homeKey); homeEpoch++; listParent = null; archiveParent = null; tab = "home"
            }, label = { Text("홈") })
            FilterChip(selected = tab == "records", onClick = {
                openList(defaultRecordsQuery("navigation"), null); archiveParent = null
            }, label = { Text("기록") })
            FilterChip(selected = tab == "archive", onClick = {
                saved.removeState(archiveKey); archiveEpoch++; listParent = null; archiveParent = null
                archiveInitialArea = ArchiveArea.IMPORTANT.name; tab = "archive"
            }, label = { Text("보관함") })
            FilterChip(selected = tab == "report", onClick = {
                saved.removeState(reportKey); reportEpoch++; listParent = null; archiveParent = null; tab = "report"
            }, label = { Text("리포트") })
        }
    }
}

@Composable
private fun ArchiveRoute(context: UserContext, records: NotificationRepository, onOpenRecord: (String) -> Unit, initialArea: ArchiveArea = ArchiveArea.IMPORTANT) {
    var savedArea by rememberSaveable { mutableStateOf(initialArea.name) }
    val store = remember(context) { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    val owner = remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
    val model: ArchiveViewModel = viewModel(viewModelStoreOwner = owner, factory = remember(context, records) {
        viewModelFactory { initializer { ArchiveViewModel(context, records, ArchiveArea.valueOf(savedArea)) } }
    })
    val area by model.area.collectAsStateWithLifecycle()
    val list by model.list.collectAsStateWithLifecycle()
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val content = (list as? LoadState.Content)?.value
    val expectedFilter = if (area == ArchiveArea.IMPORTANT) FinalFilter.IMPORTANT else FinalFilter.REVIEW
    val guarded = if (content != null && (content.scope.ownerUid != context.ownerUid ||
        content.scope.contextId != context.contextId || content.scope.finalFilter != expectedFilter)) LoadState.Loading else list
    ArchiveScreen(area, guarded, onSelect = {
        savedArea = it.name; model.select(it); scope.launch { scroll.scrollToItem(0) }
    }, onRetry = model::retry, onOpenRecord = onOpenRecord, listState = scroll)
}

@Composable
private fun DetailRoute(context: UserContext, recordId: String, records: NotificationRepository, calendar: CalendarRefreshSource, onBack: () -> Unit) {
    val store = remember(context, recordId) { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    val owner = remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
    val model: RecordDetailViewModel = viewModel(viewModelStoreOwner = owner, factory = remember(context, recordId, records, calendar) {
        viewModelFactory { initializer { RecordDetailViewModel(context, recordId, records, calendar) } }
    })
    val state by model.state.collectAsStateWithLifecycle()
    val actions = remember(model) { RecordDetailActions(model::retry, model::retryAnalysis, model::setUserImportance, model::delete, model::dismissMessage) }
    RecordDetailScreen(state, actions, onBack)
}
