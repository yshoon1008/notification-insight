package com.team8.notificationinsight.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.app.navigation.AppRoute
import com.team8.notificationinsight.R
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.home.HomeScreen
import com.team8.notificationinsight.ui.home.HomeUiState
import com.team8.notificationinsight.ui.format.formatObservedTime
import java.time.LocalDate
import java.time.ZoneId

/** Development screen browser. Production auth gating and return-context routing are T-17. */
@Composable
fun AppShell(
    home: HomeUiState,
    records: LoadState<RecordListSnapshot>,
    statistics: LoadState<StatisticsSnapshot>,
    rules: LoadState<RuleCatalog>,
    scenario: String,
    commandStatus: String,
    onScenario: (String) -> Unit,
    onNextDate: () -> Unit,
    onCommand: (String) -> Unit,
    onRetryHome: () -> Unit = {},
    /** 실제 화면 컴포넌트로 그리는 설정 하위 화면. 인자는 뒤로 가기 콜백. */
    settingsScreens: Map<AppRoute, @Composable (onBack: () -> Unit) -> Unit> = emptyMap(),
    /** 실제 알림 상세 화면. 인자는 기록 ID와 뒤로 가기 콜백. 없으면 아래 예시 화면을 그린다. */
    detailScreen: (@Composable (recordId: String, onBack: () -> Unit) -> Unit)? = null,
    /** 실제 보관함 화면. 인자는 상세 열기 콜백. */
    archiveScreen: (@Composable (onOpenRecord: (String) -> Unit) -> Unit)? = null,
) {
    var stack by rememberSaveable { mutableStateOf(listOf(AppRoute.HOME.name)) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val route = AppRoute.valueOf(stack.last())
    fun open(next: AppRoute) { stack = stack + next.name }
    fun detail(record: NotificationRecord) { selectedId = record.ref.recordId; open(AppRoute.RECORD_DETAIL) }
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf(AppRoute.HOME, AppRoute.RECORDS, AppRoute.ARCHIVE, AppRoute.STATISTICS).forEach { tab ->
                    NavigationBarItem(
                        selected = route == tab,
                        onClick = { stack = listOf(tab.name) },
                        icon = { Icon(painterResource(tab.icon()), contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        if (route == AppRoute.HOME) {
            // 홈은 실제 화면 컴포넌트로 그린다. 위 줄은 샘플 상태를 바꾸는 개발용 막대다.
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("CONTENT" to "정상", "EMPTY" to "빈 결과", "LOADING" to "로딩", "ERROR" to "오류").forEach { (mode, label) ->
                        FilterChip(selected = scenario == mode, onClick = { onScenario(mode) }, label = { Text(label) })
                    }
                    TextButton(onClick = onNextDate) { Text("다음 날짜") }
                }
                HomeScreen(
                    state = home,
                    onOpenList = { target -> open(if (target.archiveArea != null) AppRoute.ARCHIVE else AppRoute.RECORDS) },
                    onOpenRecord = { id -> selectedId = id; open(AppRoute.RECORD_DETAIL) },
                    onOpenKeywords = { open(AppRoute.KEYWORDS) },
                    onSearch = { open(AppRoute.RECORDS) },
                    onSettings = { open(AppRoute.SETTINGS) },
                    onRetry = onRetryHome,
                    modifier = Modifier.weight(1f),
                    sampleNotice = "샘플 데이터 · 실제 수집 아님",
                )
            }
            return@Scaffold
        }
        val recordId = selectedId
        if (route == AppRoute.RECORD_DETAIL && detailScreen != null && recordId != null) {
            Box(Modifier.fillMaxSize().padding(padding)) { detailScreen(recordId) { stack = stack.dropLast(1) } }
            return@Scaffold
        }
        if (route == AppRoute.ARCHIVE && archiveScreen != null) {
            Box(Modifier.fillMaxSize().padding(padding)) { archiveScreen { id -> selectedId = id; open(AppRoute.RECORD_DETAIL) } }
            return@Scaffold
        }
        val settingsScreen = settingsScreens[route]
        if (settingsScreen != null) {
            Box(Modifier.fillMaxSize().padding(padding)) { settingsScreen { stack = stack.dropLast(1) } }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("NotificationInsight", style = MaterialTheme.typography.headlineSmall)
            Text("합성 데이터 샘플 · 실제 로그인/수집/저장 미연결", color = MaterialTheme.colorScheme.primary)
            Text("실제 수집 OFF · 고정 날짜에서 시작하는 읽기 전용 예시")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (stack.size > 1) TextButton(onClick = { stack = stack.dropLast(1) }) { Text("뒤로") }
                TextButton(onClick = { open(AppRoute.SETTINGS) }) { Text("설정·화면 경로") }
            }
            // Two rows fit narrow phones without clipping.
            listOf(listOf("CONTENT", "EMPTY"), listOf("LOADING", "ERROR")).forEach { modes ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { mode ->
                        FilterChip(selected = scenario == mode, onClick = { onScenario(mode) },
                            label = { Text(when (mode) { "CONTENT" -> "정상"; "EMPTY" -> "빈 결과"; "LOADING" -> "로딩"; else -> "오류" }) })
                    }
                }
            }
            HorizontalDivider()
            Text(route.label, style = MaterialTheme.typography.titleLarge)
            when (route) {
                AppRoute.RECORDS -> LoadPanel(records) { value ->
                    if (value.records.isEmpty()) Text("저장 기록 없음 · 샘플")
                    value.records.forEach { RecordCard(it, value.scope.calendar) { detail(it) } }
                }
                AppRoute.ARCHIVE -> LoadPanel(records) { value ->
                    val important = value.records.filter { it.finalImportance == AutoImportance.IMPORTANT }
                    val review = value.records.filter { it.finalImportance == AutoImportance.REVIEW }
                    Text("중요 ${important.size} · 수동 중요인 제외 유형 포함")
                    important.forEach { RecordCard(it, value.scope.calendar) { detail(it) } }
                    Text("확인 필요 ${review.size}")
                    review.forEach { RecordCard(it, value.scope.calendar) { detail(it) } }
                }
                AppRoute.STATISTICS -> LoadPanel(statistics) { value ->
                    val v = value.valueCounts
                    val r = value.reactionCounts
                    Text("${value.scope.calendar.referenceDate} · 오늘 기준")
                    Text("전체 T=${v.t} · 제외 X=${v.x} · 기본 N=${v.n}")
                    Text("기본 중요 ${v.i} · 일반 ${v.g} · 확인 필요 ${v.r} · 미분류 ${v.u}")
                    Text("클릭 ${r.c} · 사용자 삭제 ${r.d} · 기타 제거 ${r.o} · 제거 미관측 ${r.m}")
                    Text("관측 클릭 비중: " + (r.observedClickPercent?.let { "$it%" } ?: "관측 없음"))
                    value.appStats.forEach { Text("${it.label ?: it.packageName}: 기본 ${it.basicCount} / 중요 ${it.importantCount}") }
                    OutlinedButton(onClick = onNextDate) { Text("다음 날짜 예시") }
                }
                AppRoute.RECORD_DETAIL -> LoadPanel(records) { value ->
                    val record = value.records.find { it.ref.recordId == selectedId }
                    if (record == null) Text("대상 기록 없음 · 샘플") else {
                        Text(record.content.title ?: "제목 미제공")
                        Text(record.content.body ?: "본문 미제공")
                        Text("최종 판정: ${record.finalImportance ?: "미분류"}")
                        Text("분석 상태: ${record.progress.status}")
                        Text("판정 출처: " + if (record.userImportance != null) "사용자" else "자동/없음")
                        record.validAutomaticAnalysis?.let { Text("참고 점수 ${it.score ?: "없음"} · 규칙 ${it.algorithmVersion}") }
                        Text("반응: ${record.reactionState}")
                        Text("수동 판정·삭제·재분석 연결은 후속 작업입니다.")
                    }
                }
                AppRoute.KEYWORDS -> LoadPanel(rules) { value ->
                    value.keywords.forEach { Text("관심 문구: ${it.phrase} · ${it.direction}") }
                    value.appRules.forEach { Text("앱: ${it.label ?: it.packageName} · ${it.importance}") }
                    Text("읽기 전용 예시 · 실제 규칙 CRUD는 미연결")
                }
                AppRoute.SETTINGS -> {
                    Text("화면 경로 확인 · 개발용 브라우저")
                    AppRoute.entries.filter { it != AppRoute.SETTINGS }.forEach { destination ->
                        TextButton(onClick = { open(destination) }) {
                            Text("${destination.label} · ${destination.path} · ${destination.owner}")
                        }
                    }
                    Text(commandStatus)
                    listOf("Applied", "Rejected", "Superseded", "Failed").forEach { outcome ->
                        OutlinedButton(onClick = { onCommand(outcome) }) { Text("$outcome 결과 예시") }
                    }
                }
                else -> {
                    Text("담당: ${route.owner}")
                    Text("화면 경로: ${route.path}")
                    Text("진입점만 마련했습니다. 실제 인증·권한·수집·저장은 후속 구현입니다.")
                }
            }
        }
    }
}

@Composable
private fun <T> LoadPanel(state: LoadState<T>, content: @Composable (T) -> Unit) {
    when (state) {
        LoadState.Loading -> { CircularProgressIndicator(); Text("샘플 조회 중") }
        is LoadState.Error -> Text("샘플 조회 실패 · 상태 버튼으로 다시 선택할 수 있습니다.")
        is LoadState.Content -> content(state.value)
    }
}

private fun AppRoute.icon(): Int = when (this) {
    AppRoute.HOME -> R.drawable.ic_home
    AppRoute.RECORDS -> R.drawable.ic_list
    AppRoute.ARCHIVE -> R.drawable.ic_archive
    else -> R.drawable.ic_chart
}

@Composable
private fun RecordCard(record: NotificationRecord, calendar: CalendarContext, onClick: () -> Unit) {
    val time = formatObservedTime(
        record.content.firstObservedAt, ZoneId.of(calendar.zoneId), LocalDate.parse(calendar.referenceDate),
    )
    val supporting = if (record.content.isBasic) null else "기본 분석·통계 제외 유형"
    NotificationItem(record, time, onClick, Modifier.clip(MaterialTheme.shapes.small), supporting)
}
