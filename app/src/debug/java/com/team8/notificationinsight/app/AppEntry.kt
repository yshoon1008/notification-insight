package com.team8.notificationinsight.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.team8.notificationinsight.R
import com.team8.notificationinsight.probe.AndroidNotificationAccessPort
import com.team8.notificationinsight.platform.catalog.AndroidAppCatalogPort
import com.team8.notificationinsight.probe.AppCatalogProbeScreen
import com.team8.notificationinsight.probe.AppCatalogProbeViewModel
import com.team8.notificationinsight.probe.NotificationAccessProbeScreen
import com.team8.notificationinsight.probe.NotificationAccessProbeViewModel
import com.team8.notificationinsight.probe.ProbeConnectionState
import com.team8.notificationinsight.app.navigation.AppRoute
import com.team8.notificationinsight.sample.SampleBrowserViewModel
import com.team8.notificationinsight.sample.SampleContainer
import com.team8.notificationinsight.sample.SampleData
import com.team8.notificationinsight.core.model.ArchiveArea
import com.team8.notificationinsight.ui.archive.ArchiveScreen
import com.team8.notificationinsight.ui.archive.ArchiveViewModel
import com.team8.notificationinsight.ui.auth.AuthMode
import com.team8.notificationinsight.ui.auth.AuthScreen
import com.team8.notificationinsight.ui.auth.AuthViewModel
import com.team8.notificationinsight.ui.keywords.KeywordScreen
import com.team8.notificationinsight.ui.record.RecordDetailScreen
import com.team8.notificationinsight.ui.record.RecordDetailViewModel
import com.team8.notificationinsight.ui.keywords.KeywordViewModel
import com.team8.notificationinsight.ui.settings.AppImportanceScreen
import com.team8.notificationinsight.ui.settings.AppImportanceViewModel
import com.team8.notificationinsight.ui.settings.ScoringSettingsScreen
import com.team8.notificationinsight.ui.settings.ScoringSettingsViewModel

@Composable
fun AppEntry() {
    val model: SampleBrowserViewModel = viewModel()
    val home by model.homeUi.collectAsStateWithLifecycle()
    val records by model.records.collectAsStateWithLifecycle()
    val statistics by model.statistics.collectAsStateWithLifecycle()
    val rules by model.rules.collectAsStateWithLifecycle()
    val scenario by model.scenario.collectAsStateWithLifecycle()
    val command by model.commandStatus.collectAsStateWithLifecycle()
    var activeProbe by rememberSaveable { mutableStateOf<String?>(null) }
    val savedScreens = rememberSaveableStateHolder()
    BackHandler(enabled = activeProbe != null) { activeProbe = null }

    if (activeProbe == "access") {
        val appContext = LocalContext.current.applicationContext
        val factory = remember(appContext) {
            viewModelFactory {
                initializer {
                    NotificationAccessProbeViewModel(
                        AndroidNotificationAccessPort(appContext), ProbeConnectionState.process.connected,
                    )
                }
            }
        }
        val probe: NotificationAccessProbeViewModel = viewModel(factory = factory)
        val state by probe.state.collectAsStateWithLifecycle(initialValue = probe.currentState)
        LifecycleResumeEffect(probe) {
            probe.onForeground()
            onPauseOrDispose { }
        }
        NotificationAccessProbeScreen(state, probe::openAccessSettings, probe::onForeground) { activeProbe = null }
    } else if (activeProbe == "catalog") {
        val appContext = LocalContext.current.applicationContext
        val factory = remember(appContext) {
            viewModelFactory { initializer { AppCatalogProbeViewModel(AndroidAppCatalogPort(appContext)) } }
        }
        val probe: AppCatalogProbeViewModel = viewModel(factory = factory)
        val state by probe.state.collectAsStateWithLifecycle()
        LifecycleResumeEffect(probe) {
            probe.refresh()
            onPauseOrDispose { }
        }
        AppCatalogProbeScreen(state, probe::refresh) { activeProbe = null }
    } else {
        savedScreens.SaveableStateProvider("sample") {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                TextButton(onClick = { activeProbe = "access" }) { Text(stringResource(R.string.probe_entry)) }
                TextButton(onClick = { activeProbe = "catalog" }) { Text(stringResource(R.string.catalog_entry)) }
                Box(Modifier.weight(1f)) {
                    AppShell(home, records, statistics, rules, scenario.name, command,
                        model::selectScenario, model::nextDate, model::showCommandExample, model::retryHome,
                        settingsScreens = sampleSettingsScreens(model.container),
                        detailScreen = { id, onBack -> SampleDetail(model.container, id, onBack) },
                        archiveScreen = { onOpen -> SampleArchive(model.container, onOpen) })
                }
            }
        }
    }
}

private const val SAMPLE_NOTICE = "샘플 · 메모리 저장"

/** 판정 기준·앱 중요도·키워드를 실제 화면·ViewModel·저장소 코드로 그린다. 저장 경계만 메모리 샘플이다. */
private fun sampleSettingsScreens(container: SampleContainer): Map<AppRoute, @Composable (() -> Unit) -> Unit> = mapOf(
    AppRoute.SCORING_CRITERIA to { onBack ->
        val vm: ScoringSettingsViewModel = viewModel(
            factory = viewModelFactory { initializer { ScoringSettingsViewModel(SampleData.context, container.scoring) } },
        )
        val state by vm.state.collectAsStateWithLifecycle()
        ScoringSettingsScreen(state, vm::step, vm::useDefaults, vm::save, vm::retry, onBack, sampleNotice = SAMPLE_NOTICE)
    },
    AppRoute.APP_IMPORTANCE to { onBack ->
        val vm: AppImportanceViewModel = viewModel(
            factory = viewModelFactory {
                initializer { AppImportanceViewModel(SampleData.context, container.rules, container.appCatalog, container.scoring) }
            },
        )
        val state by vm.state.collectAsStateWithLifecycle()
        AppImportanceScreen(state, vm::setImportance, vm::retry, onBack, sampleNotice = SAMPLE_NOTICE)
    },
    AppRoute.KEYWORDS to { onBack ->
        val vm: KeywordViewModel = viewModel(
            factory = viewModelFactory { initializer { KeywordViewModel(SampleData.context, container.rules) } },
        )
        val state by vm.state.collectAsStateWithLifecycle()
        KeywordScreen(state, vm, onBack, sampleNotice = SAMPLE_NOTICE)
    },
    AppRoute.LOGIN to { onBack -> Auth(container, AuthMode.SIGN_IN, onBack) },
    AppRoute.SIGNUP to { onBack -> Auth(container, AuthMode.SIGN_UP, onBack) },
)

/** 로그인·가입은 샘플이 아니라 실제 Firebase에 붙는다. */
@Composable
private fun Auth(container: SampleContainer, mode: AuthMode, onBack: () -> Unit) {
    val vm: AuthViewModel = viewModel(key = "auth-$mode", factory = viewModelFactory { initializer { AuthViewModel(container.sessionController, mode) } })
    val form by vm.form.collectAsStateWithLifecycle()
    val session by vm.sessionState.collectAsStateWithLifecycle()
    AuthScreen(form, session, vm, onBack)
}

@Composable
private fun SampleDetail(container: SampleContainer, recordId: String, onBack: () -> Unit) {
    val vm: RecordDetailViewModel = viewModel(
        key = "detail-$recordId",
        factory = viewModelFactory { initializer { RecordDetailViewModel(SampleData.context, recordId, container.notifications, container.calendar) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    RecordDetailScreen(state, vm, onBack, sampleNotice = "샘플")
}

@Composable
private fun SampleArchive(container: SampleContainer, onOpen: (String) -> Unit) {
    val vm: ArchiveViewModel = viewModel(factory = viewModelFactory { initializer { ArchiveViewModel(SampleData.context, container.notifications) } })
    val area by vm.area.collectAsStateWithLifecycle()
    val list by vm.list.collectAsStateWithLifecycle()
    ArchiveScreen(area, list, vm::select, vm::retry, onOpen, sampleNotice = "샘플")
}
