package com.team8.notificationinsight.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.app.navigation.AppRoute
import com.team8.notificationinsight.core.model.*

/** Debug-only screen browser backed by synthetic sample data. */
@Composable
fun AppShell(
    home: LoadState<HomeSnapshot>,
    records: LoadState<RecordListSnapshot>,
    statistics: LoadState<StatisticsSnapshot>,
    rules: LoadState<RuleCatalog>,
    scenario: String,
    commandStatus: String,
    onScenario: (String) -> Unit,
    onNextDate: () -> Unit,
    onCommand: (String) -> Unit,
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
                        icon = { Text(tab.label.take(1)) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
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
                AppRoute.HOME -> LoadPanel(home) { value ->
                    Text("${value.todayScope.calendar.referenceDate} · ${value.todayScope.calendar.zoneId}")
                    Text("오늘 전체 ${value.today.t} · 전체 중요 ${value.today.a}")
                    Text("기본 대상 ${value.today.n} · 중요 ${value.today.i} · 제외 ${value.today.x}")
                    Text("전체 기간 중요 ${value.overall.importantCount} · 키워드 ${value.overall.keywordCount}")
                    Text("최근 중요", style = MaterialTheme.typography.titleMedium)
                    value.overall.recentImportant.forEach { RecordCard(it) { detail(it) } }
                    OutlinedButton(onClick = onNextDate) { Text("다음 날짜 예시") }
                }
                AppRoute.RECORDS -> LoadPanel(records) { value ->
                    if (value.records.isEmpty()) Text("저장 기록 없음 · 샘플")
                    value.records.forEach { RecordCard(it) { detail(it) } }
                }
                AppRoute.ARCHIVE -> LoadPanel(records) { value ->
                    val important = value.records.filter { it.finalImportance == AutoImportance.IMPORTANT }
                    val review = value.records.filter { it.finalImportance == AutoImportance.REVIEW }
                    Text("중요 ${important.size} · 수동 중요인 제외 유형 포함")
                    important.forEach { RecordCard(it) { detail(it) } }
                    Text("확인 필요 ${review.size}")
                    review.forEach { RecordCard(it) { detail(it) } }
                }
                AppRoute.STATISTICS -> LoadPanel(statistics) { value ->
                    val v = value.valueCounts
                    val r = value.reactionCounts
                    Text("${value.scope.calendar.referenceDate} · 오늘 기준")
                    Text("전체 T=${v.t} · 제외 X=${v.x} · 기본 N=${v.n}")
                    Text("기본 중요 ${v.i} · 일반 ${v.g} · 확인 필요 ${v.r} · 미분류 ${v.u}")
                    Text("누름 ${r.c} · 지움 ${r.d} · 앱이 거둬감 ${r.o} · 제거 미관측 ${r.m}")
                    ProcessingKind.entries.forEach { kind ->
                        Text("${kind.displayLabel()}: ${value.processingCounts[kind]}건")
                    }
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
                        record.validAutomaticAnalysis?.let { analysis ->
                            if (AnalysisExceptionReason.AD_LABEL in analysis.reasons.exceptionReasons) {
                                Text("광고 표기로 일반 분류")
                            } else {
                                analysis.score?.let { Text("참고 점수 $it · 규칙 ${analysis.algorithmVersion}") }
                            }
                        }
                        Text("반응: ${record.reactionState}")
                        Text("처리 방식: ${record.processing.kind.displayLabel()}")
                        Text("수동 판정·삭제·재분석 연결은 후속 작업입니다.")
                    }
                }
                AppRoute.KEYWORDS, AppRoute.APP_IMPORTANCE -> LoadPanel(rules) { value ->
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

private fun ProcessingKind.displayLabel(): String = when (this) {
    ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"
    ProcessingKind.CLICK_LATER -> "나중에 누름"
    ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
    ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"
    ProcessingKind.DISMISS_LATER -> "나중에 지움"
    ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
    ProcessingKind.PENDING -> "처리 전"
    ProcessingKind.LONG_REMAINING -> "오래 남아 있음"
    ProcessingKind.UNOBSERVED_UNKNOWN -> "못 봄"
    ProcessingKind.OTHER_REMOVED -> "앱이 거둬감"
}

@Composable
private fun <T> LoadPanel(state: LoadState<T>, content: @Composable (T) -> Unit) {
    when (state) {
        LoadState.Loading -> { CircularProgressIndicator(); Text("샘플 조회 중") }
        is LoadState.Error -> Text("샘플 조회 실패 · 상태 버튼으로 다시 선택할 수 있습니다.")
        is LoadState.Content -> content(state.value)
    }
}

@Composable
private fun RecordCard(record: NotificationRecord, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(record.content.appLabel ?: record.content.packageName, style = MaterialTheme.typography.labelMedium)
            Text(record.content.title ?: "제목 미제공")
            Text("${record.finalImportance ?: "미분류"} · ${record.progress.status}")
            if (!record.content.isBasic) Text("기본 분석·통계 제외 유형")
        }
    }
}
