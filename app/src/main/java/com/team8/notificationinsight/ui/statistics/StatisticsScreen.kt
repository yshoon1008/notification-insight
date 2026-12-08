package com.team8.notificationinsight.ui.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.format.formatObservedTime
import com.team8.notificationinsight.ui.format.processingSummary
import com.team8.notificationinsight.ui.record.durationText
import com.team8.notificationinsight.ui.record.processingLine
import com.team8.notificationinsight.ui.theme.AppTheme
import java.time.LocalDate
import java.time.ZoneId

/**
 * 리포트(명세 1.1 3.4, T-20). 위에서부터 기간 → 수집 상태·마지막 집계 → 판정 분포 → 처리 방식 → 앱별 → 오래 남아 있는 알림.
 * 숫자를 늘어놓기보다 막대로 모양을 먼저 보이고 건수는 옆에 작게 붙인다. 화면 문구는 행동 이름만 쓴다.
 * 상태와 콜백만 받는다. 막대·비율 계산은 ReportModel.kt.
 *
 * @param status 수집 상태 한 줄(STAT-08). 앱 루트가 넘긴다.
 */
@Composable
fun StatisticsScreen(
    period: StatisticsPeriod,
    state: ReportUiState,
    onPeriod: (StatisticsPeriod) -> Unit,
    onRetry: () -> Unit,
    onOpenList: (RecordQuery) -> Unit,
    onOpenRecord: (String) -> Unit,
    status: @Composable () -> Unit = {},
) {
    val colors = AppTheme.colors
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("리포트", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatisticsPeriod.entries.forEach { value ->
                FilterChip(
                    selected = period == value,
                    onClick = { onPeriod(value) },
                    label = { Text(periodLabel(value)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }
        status()
        val content = state.content
        if (content == null) {
            Placeholder(state, onRetry)
            return@Column
        }
        Freshness(state, content, onRetry)
        val open = state.canOpen
        val counts = content.valueCounts
        val periodFilter = PeriodFilter.valueOf(content.scope.period.name)
        if (counts.t == 0L) {
            Section("이 기간에 저장한 기록이 없어요") {}
            return@Column
        }
        Section("판정 분포") {
            Distribution(counts, open) { slice ->
                onOpenList(RecordQuery("navigation", periodFilter, TypeScope.BASIC, finalFilter = slice.filter))
            }
        }
        if (counts.n == 0L) return@Column
        Section("처리 방식") {
            ProcessingList(content.processingCounts, counts.n)
            Text("바로 = 3분 이내, 오래 = 30분 이상", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            listOf(ProcessingFamily.CLICK, ProcessingFamily.DISMISS).forEach { family ->
                familyTiming(content.timingByKind, family)?.let { timing ->
                    Text(timingLine(family, timing, ::durationText), style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                }
            }
            Text("처리 전·오래 남아 있음은 마지막 집계 시각 기준이에요.", style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
        }
        Section("앱별") {
            FamilyLegend()
            content.appStats.forEach { app ->
                AppRow(app, open) {
                    onOpenList(RecordQuery("navigation", periodFilter, TypeScope.BASIC, packageName = app.packageName))
                }
            }
        }
        Section("오래 남아 있는 알림") {
            if (content.longRemaining.isEmpty()) {
                Text("30분 넘게 남아 있는 알림이 없어요", style = MaterialTheme.typography.bodyMedium, color = colors.textTertiary)
            } else {
                val zone = ZoneId.of(content.scope.calendar.zoneId)
                val today = LocalDate.parse(content.scope.calendar.referenceDate)
                Column(Modifier.clip(MaterialTheme.shapes.medium)) {
                    content.longRemaining.forEachIndexed { index, record ->
                        if (index > 0) HorizontalDivider(color = colors.borderSubtle)
                        NotificationItem(
                            record = record,
                            timeText = formatObservedTime(record.content.firstObservedAt, zone, today),
                            onClick = { onOpenRecord(record.ref.recordId) },
                            supportingText = processingLine(
                                processingSummary(record.processing.kind, record.removal),
                                record.processing.kind, record.processing.elapsedMillis,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** 처음 읽는 중이거나 읽기 실패로 보여 줄 결과가 없을 때. 실패를 0건으로 보이지 않는다. */
@Composable
private fun Placeholder(state: ReportUiState, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 80.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.phase == ReportPhase.ERROR) {
            Text("리포트를 불러오지 못했어요", style = MaterialTheme.typography.titleMedium)
            Text("저장된 기록은 그대로 있어요.", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
            Button(onClick = onRetry) { Text("다시 시도") }
        } else {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text("집계하는 중", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
        }
    }
}

/** 마지막 집계 시각(STAT-08)과, 지금 보이는 결과가 최신이 아니면 그 기준을 한 줄로. */
@Composable
private fun Freshness(state: ReportUiState, content: StatisticsSnapshot, onRetry: () -> Unit) {
    val colors = AppTheme.colors
    val calendar = content.scope.calendar
    val day = LocalDate.parse(calendar.referenceDate)
    val readAt = formatObservedTime(content.readAt, ZoneId.of(calendar.zoneId), day)
    val basis = "${day.monthValue}월 ${day.dayOfMonth}일 · ${periodLabel(content.scope.period)} 기준"
    val notice = when {
        state.phase == ReportPhase.ERROR -> "새로 불러오지 못했어요 · $basis 결과예요"
        state.isStale -> "$basis 결과예요 · 새로 집계하는 중"
        state.phase == ReportPhase.LOADING -> "새로 집계하는 중"
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("마지막 집계 $readAt", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            if (notice != null) Text(notice, style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
        }
        TextButton(onClick = onRetry) { Text(if (state.phase == ReportPhase.ERROR) "다시 시도" else "새로고침") }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** STAT-02: N 기준 가로 누적 막대 + 건수. 분석 제외 X는 아래 한 줄로 따로. */
@Composable
private fun Distribution(counts: ValueCounts, open: Boolean, onOpen: (JudgmentSlice) -> Unit) {
    val colors = AppTheme.colors
    val shares = judgmentShares(counts)
    fun colorOf(slice: JudgmentSlice) = when (slice) {
        JudgmentSlice.IMPORTANT -> colors.important.strong
        JudgmentSlice.REVIEW -> colors.review.strong
        JudgmentSlice.NORMAL -> colors.general.strong
        JudgmentSlice.UNCLASSIFIED -> colors.borderSubtle
    }
    if (counts.n == 0L) {
        Text("기본 집계 대상이 없어요", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    } else {
        StackedBar(shares.map { it.fraction to colorOf(it.key) }, height = 14.dp)
        shares.forEach { share ->
            LegendRow(colorOf(share.key), share.key.label, "${share.count}건 · ${share.percentText}",
                Modifier.clickable(enabled = open) { onOpen(share.key) })
        }
    }
    Text(
        "기본 알림 ${counts.n}건 기준 · 분석 제외(그룹 요약·지속 알림) ${counts.x}건은 따로 세요",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textTertiary,
    )
}

/** STAT-06: 처리 방식별 가로 막대 목록. 막대 길이는 N 대비 비율. */
@Composable
private fun ProcessingList(counts: ProcessingCounts, denominator: Long) {
    val colors = AppTheme.colors
    processingShares(counts, denominator).forEach { share ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(reportProcessingLabel(share.key), style = MaterialTheme.typography.bodySmall, color = colors.textPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(112.dp))
            // 바탕은 화면 배경색. 연회색 막대(기타 제거·못 봄)가 바탕에 묻히지 않게 한다.
            Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.background)) {
                if (share.fraction > 0f) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(share.fraction).background(kindColor(share.key)))
                }
            }
            Text("${share.count}건", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary,
                modifier = Modifier.widthIn(min = 36.dp))
        }
    }
}

@Composable
private fun FamilyLegend() {
    FlowRowLegend(ProcessingFamily.entries.map { familyColor(it) to it.label })
}

/** STAT-12: 앱 이름·알림 수·중요 수·처리 방식 비율 막대. 알림 많은 순은 저장소가 정한다. */
@Composable
private fun AppRow(app: AppStat, open: Boolean, onOpen: () -> Unit) {
    val colors = AppTheme.colors
    Column(Modifier.fillMaxWidth().clickable(enabled = open, onClick = onOpen).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(app.label ?: app.packageName, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("알림 ${app.basicCount}건 · 중요 ${app.importantCount}건", style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary)
        }
        StackedBar(familyShares(app.processingCounts, app.basicCount).map { it.fraction to familyColor(it.key) }, height = 8.dp)
    }
}

/** 앱별 막대·범례의 계열 색. 처리 방식 목록의 같은 계열 가장 진한 단계와 같다. */
@Composable
private fun familyColor(family: ProcessingFamily): Color {
    val report = AppTheme.colors.report
    return when (family) {
        ProcessingFamily.CLICK -> report.clickFamily
        ProcessingFamily.DISMISS -> report.dismissFamily
        ProcessingFamily.REMAINING -> report.remainingFamily
        ProcessingFamily.OTHER -> report.otherRemoved
        ProcessingFamily.UNSEEN -> report.unseen
    }
}

/** 처리 방식 목록의 종류별 색. 계열은 색상으로, 바로·나중에·시간 모름은 밝기 단계로 나눈다. */
@Composable
private fun kindColor(kind: ProcessingKind): Color {
    val report = AppTheme.colors.report
    return when (kind) {
        ProcessingKind.CLICK_IMMEDIATE -> report.clickImmediate
        ProcessingKind.CLICK_LATER -> report.clickLater
        ProcessingKind.CLICK_TIME_UNKNOWN -> report.clickTimeUnknown
        ProcessingKind.DISMISS_IMMEDIATE -> report.dismissImmediate
        ProcessingKind.DISMISS_LATER -> report.dismissLater
        ProcessingKind.DISMISS_TIME_UNKNOWN -> report.dismissTimeUnknown
        ProcessingKind.PENDING -> report.pending
        ProcessingKind.LONG_REMAINING -> report.longRemaining
        ProcessingKind.OTHER_REMOVED -> report.otherRemoved
        ProcessingKind.UNOBSERVED_UNKNOWN -> report.unseen
    }
}

/** 0인 칸은 그리지 않는다. 모두 0이면 빈 바탕만 보인다. 칸 사이 2dp 틈으로 이웃한 칸을 나눈다. */
@Composable
private fun StackedBar(parts: List<Pair<Float, Color>>, height: androidx.compose.ui.unit.Dp) {
    Row(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)).background(AppTheme.colors.primarySoft),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        parts.filter { it.first > 0f }.forEach { (fraction, color) ->
            Box(Modifier.weight(fraction).fillMaxHeight().background(color))
        }
        val rest = 1f - parts.sumOf { it.first.toDouble() }.toFloat()
        if (rest > 0.0001f) Spacer(Modifier.weight(rest))
    }
}

@Composable
private fun LegendRow(color: Color, label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
    }
}

@Composable
private fun FlowRowLegend(items: List<Pair<Color, String>>) {
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (color, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).background(color, CircleShape))
                Text(label, style = MaterialTheme.typography.labelSmall, color = AppTheme.colors.textSecondary)
            }
        }
    }
}
