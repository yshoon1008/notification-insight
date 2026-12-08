package com.team8.notificationinsight.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.collection.stateLabel
import com.team8.notificationinsight.ui.home.*
import com.team8.notificationinsight.ui.statistics.*
import kotlinx.coroutines.launch

@Composable
internal fun CollectionSummaryStatus(context: UserContext, snapshot: CollectionSnapshot, onManage: () -> Unit) {
    val current = snapshot.takeIf { it.context == context }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(current?.primaryState?.let(::stateLabel) ?: "수집 준비 중", style = MaterialTheme.typography.bodySmall)
            if (current?.storageBlock != null) Text("알림 저장 오류가 있습니다.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            val notice = com.team8.notificationinsight.ui.common.collectionPersistenceNotice(context, snapshot)
            if (notice != null) Text(notice, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            else if (current?.controlWriteError != null) Text("수집 상태 저장을 다시 확인해 주세요.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onManage) { Text("수집 관리") }
    }
}

@Composable
internal fun HomeRoute(context: UserContext, runtime: CollectionAppRuntime, onOpenList: (HomeListTarget) -> Unit,
    onOpenRecord: (String) -> Unit, onKeywords: () -> Unit, onManage: () -> Unit, onSettings: () -> Unit = onManage) {
    val owner = routeOwner(context)
    val model: HomeViewModel = viewModel(viewModelStoreOwner = owner, factory = remember(context, runtime) {
        viewModelFactory { initializer { HomeViewModel(context, runtime.summaries, runtime.calendar) } }
    })
    LifecycleResumeEffect(model) { model.onScreenResumed(); onPauseOrDispose {} }
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    HomeScreen(state, { scope.launch { if (model.canOpen()) onOpenList(it) } }, { scope.launch { if (model.canOpen()) onOpenRecord(it) } },
        onKeywords, onManage, onSettings, model::retry)
}

@Composable
internal fun StatisticsRoute(context: UserContext, runtime: CollectionAppRuntime, onOpenList: (RecordQuery) -> Unit, onOpenRecord: (String) -> Unit,
    status: @Composable () -> Unit = {}) {
    var savedPeriod by rememberSaveable { mutableStateOf(StatisticsPeriod.TODAY.name) }
    val owner = routeOwner(context)
    val model: StatisticsViewModel = viewModel(viewModelStoreOwner = owner, factory = remember(context, runtime) {
        viewModelFactory { initializer { StatisticsViewModel(context, runtime.summaries, runtime.calendar, StatisticsPeriod.valueOf(savedPeriod)) } }
    })
    LifecycleResumeEffect(model) { model.onScreenResumed(); onPauseOrDispose {} }
    val period by model.period.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    StatisticsScreen(period, state, { savedPeriod = it.name; model.select(it) }, model::retry,
        { scope.launch { if (model.canOpen(period)) onOpenList(it) } },
        { scope.launch { if (model.canOpen(period)) onOpenRecord(it) } }, status)
}

@Composable
private fun routeOwner(context: UserContext): ViewModelStoreOwner {
    val store = remember(context) { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    return remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
}

internal fun listScopeLabel(query: RecordQuery): String {
    val period = when (query.period) { PeriodFilter.ALL -> "전체 기간"; PeriodFilter.TODAY -> "오늘"; PeriodFilter.LAST_7_DAYS -> "최근 7일"; PeriodFilter.LAST_30_DAYS -> "최근 30일" }
    val type = if (query.typeScope == TypeScope.BASIC) "기본 알림" else "전체 유형"
    val judgment = when (query.finalFilter) { FinalFilter.ALL -> "전체 판정"; FinalFilter.IMPORTANT -> "중요"; FinalFilter.NORMAL -> "일반"; FinalFilter.REVIEW -> "확인 필요"; FinalFilter.UNCLASSIFIED -> "미분류" }
    return "$period · $type · $judgment" + (query.packageName?.let { " · $it" } ?: "")
}
