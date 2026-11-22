package com.team8.notificationinsight.ui.statistics

import com.team8.notificationinsight.ui.theme.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.format.formatObservedTime
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun StatisticsScreen(period: StatisticsPeriod, state: LoadState<StatisticsSnapshot>, onPeriod: (StatisticsPeriod) -> Unit,
    onRetry: () -> Unit, onOpenList: (RecordQuery) -> Unit, onOpenRecord: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("리포트", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatisticsPeriod.entries.forEach { value -> FilterChip(period == value, { onPeriod(value) }, label = { Text(periodLabel(value)) }) }
        }
        val content = when (state) {
            LoadState.Loading -> { CircularProgressIndicator(); Text("집계 중"); return@Column }
            is LoadState.Error -> { Text("집계를 불러오지 못했습니다."); TextButton(onClick = onRetry) { Text("다시 시도") }; return@Column }
            is LoadState.Content -> state.value
        }
        if (content.scope.period.name != period.name) { Text("기간 변경 중"); return@Column }
        val counts = content.valueCounts
        val zone = ZoneId.of(content.scope.calendar.zoneId)
        val today = LocalDate.parse(content.scope.calendar.referenceDate)
        Text("${content.scope.calendar.referenceDate} · ${zone.id}", style = MaterialTheme.typography.bodySmall)
        Text("마지막 집계 ${DateTimeFormatter.ofPattern("MM.dd HH:mm:ss").withZone(zone).format(Instant.ofEpochMilli(content.readAt))}", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onRetry) { Text("집계 새로고침") }
        Text("전체 ${counts.t}건 · 기본 ${counts.n}건 · 분석 제외 ${counts.x}건")
        if (counts.t == 0L) Text("이 기간에 수집한 기록이 없습니다.")
        Text("가치 판정 · 기본 알림 기준", style = MaterialTheme.typography.titleMedium)
        listOf(Triple("중요", counts.i, FinalFilter.IMPORTANT), Triple("일반", counts.g, FinalFilter.NORMAL),
            Triple("확인 필요", counts.r, FinalFilter.REVIEW), Triple("미분류", counts.u, FinalFilter.UNCLASSIFIED)).forEach { (label, count, filter) ->
            TextButton(onClick = { onOpenList(RecordQuery("navigation", PeriodFilter.valueOf(period.name), TypeScope.BASIC, finalFilter = filter)) }) {
                Text("$label ${count}건 · ${percent(count, counts.n)}")
            }
        }
        Text("분석 제외 알림의 직접 중요 지정은 보관함에 포함되며 위 중요 건수에서는 제외됩니다.", style = MaterialTheme.typography.bodySmall)
        Text("처리 방식", style = MaterialTheme.typography.titleMedium)
        Text("바로 = 3분 이내, 오래 = 30분 이상", style = MaterialTheme.typography.bodySmall)
        ProcessingDistribution(content.processingCounts, counts.n)
        Text("시스템에서 관측한 반응입니다. 실제 내용 열람을 확정하지 않습니다. 모두 지우기는 개별 지움과 함께 집계합니다.", style = MaterialTheme.typography.bodySmall)
        Text("앱별 알림", style = MaterialTheme.typography.titleMedium)
        if (content.appStats.isEmpty()) Text("기본 알림 대상 없음")
        content.appStats.forEach { app ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { onOpenList(RecordQuery("navigation", PeriodFilter.valueOf(period.name), TypeScope.BASIC, packageName = app.packageName)) }) {
                        Text(app.label ?: app.packageName)
                    }
                    Text("알림 ${app.basicCount}건 · ${percent(app.basicCount, counts.n)} · 중요 ${app.importantCount}건")
                    ProcessingDistribution(app.processingCounts, app.basicCount)
                }
            }
        }
        Text("오래 남아 있는 알림 · 오래된 순 최대 5건", style = MaterialTheme.typography.titleMedium)
        if (content.longRemaining.isEmpty()) Text("현재 확인된 오래 남은 알림이 없습니다.")
        content.longRemaining.forEach { record ->
            NotificationItem(record, formatObservedTime(record.content.firstObservedAt, zone, today), { onOpenRecord(record.ref.recordId) })
        }
    }
}

@Composable
private fun ProcessingDistribution(counts: ProcessingCounts, denominator: Long) {
    if (denominator == 0L) { Text("대상 없음 · 0%"); return }
    val colors = AppTheme.colors
    Row(Modifier.fillMaxWidth().height(8.dp)) {
        ProcessingKind.entries.forEach { kind ->
            val color = when (kind) {
                ProcessingKind.CLICK_IMMEDIATE, ProcessingKind.CLICK_LATER, ProcessingKind.CLICK_TIME_UNKNOWN -> colors.processingClick
                ProcessingKind.DISMISS_IMMEDIATE, ProcessingKind.DISMISS_LATER, ProcessingKind.DISMISS_TIME_UNKNOWN -> colors.processingDismiss
                ProcessingKind.PENDING, ProcessingKind.LONG_REMAINING -> colors.processingRemaining
                ProcessingKind.OTHER_REMOVED -> colors.processingAppRemoved
                ProcessingKind.UNOBSERVED_UNKNOWN -> colors.processingUnseen
            }
            if (counts[kind] > 0) Box(Modifier.weight((counts[kind].toDouble() / denominator).toFloat()).fillMaxHeight().background(color))
        }
    }
    ProcessingKind.entries.forEach { kind -> Text("${processingLabel(kind)} ${counts[kind]}건 · ${percent(counts[kind], denominator)}", style = MaterialTheme.typography.bodySmall) }
}

private fun percent(count: Long, total: Long) = if (total == 0L) "0%" else String.format(Locale.getDefault(), "%.1f%%", count.toDouble() * 100 / total)
private fun periodLabel(period: StatisticsPeriod) = when (period) { StatisticsPeriod.TODAY -> "오늘"; StatisticsPeriod.LAST_7_DAYS -> "7일"; StatisticsPeriod.LAST_30_DAYS -> "30일" }
private fun processingLabel(kind: ProcessingKind) = when (kind) {
    ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"; ProcessingKind.CLICK_LATER -> "나중에 누름"; ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
    ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"; ProcessingKind.DISMISS_LATER -> "나중에 지움"; ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
    ProcessingKind.PENDING -> "처리 전"; ProcessingKind.LONG_REMAINING -> "오래 남아 있음"
    ProcessingKind.UNOBSERVED_UNKNOWN -> "못 봄 · 현재 상태 모름"; ProcessingKind.OTHER_REMOVED -> "앱·시스템이 거둬감"
}
