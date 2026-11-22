package com.team8.notificationinsight.ui.home

import com.team8.notificationinsight.ui.theme.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.R
import com.team8.notificationinsight.ui.component.CardTone
import com.team8.notificationinsight.ui.component.CategoryCard
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.format.formatObservedTime
import java.time.LocalDate
import java.time.ZoneId

/**
 * 홈(명세 1.1 3.2, T-20). 상태와 콜백만 받는다.
 * 오늘 T를 크게, 그 아래 "중요 N건 · 확인 필요 N건"(오늘 A·오늘 확인 필요), 전체 기간 카드 4개, 최근 중요 최대 5건.
 * 판정 분포는 리포트에만 둔다. 숫자를 누르면 같은 조건의 목록(HomeListTarget)으로 간다.
 *
 * @param sampleNotice 샘플 저장소로 그릴 때 보여 줄 안내(STAT-10). 실제 저장소면 null.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpenList: (HomeListTarget) -> Unit,
    onOpenRecord: (recordId: String) -> Unit,
    onOpenKeywords: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        TopActions(sampleNotice, onSearch, onSettings)
        val content = state.content
        if (content == null) {
            EmptyState(state, onRetry)
            return@Column
        }
        val open = state.canOpenLists
        Summary(content, open, onOpenList)
        StatusLine(state, onRetry)
        Spacer(Modifier.height(20.dp))
        Cards(content, open, onOpenList, onOpenKeywords)
        Spacer(Modifier.height(24.dp))
        RecentImportant(content, open, onOpenList, onOpenRecord)
    }
}

@Composable
private fun TopActions(sampleNotice: String?, onSearch: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (sampleNotice != null) {
            Text(
                sampleNotice,
                style = MaterialTheme.typography.labelMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier
                    .background(AppTheme.colors.primarySoft, MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSearch) { Icon(painterResource(R.drawable.ic_search), contentDescription = "검색") }
        IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "설정") }
    }
}

@Composable
private fun Summary(content: HomeContent, open: Boolean, onOpenList: (HomeListTarget) -> Unit) {
    val colors = AppTheme.colors
    Column(Modifier.padding(horizontal = 8.dp)) {
        Text("오늘 받은 알림", style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        Text(
            countText(content.todayTotal),
            style = MaterialTheme.typography.displaySmall,
            color = colors.textPrimary,
            modifier = Modifier.clickable(enabled = open) { onOpenList(HomeListTarget.TODAY_ALL) },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            SummaryLink("중요 ${countText(content.todayImportant)}", open) { onOpenList(HomeListTarget.TODAY_IMPORTANT) }
            Text(" · ", style = MaterialTheme.typography.bodyMedium, color = colors.textTertiary)
            SummaryLink("확인 필요 ${countText(content.todayReview)}", open) { onOpenList(HomeListTarget.TODAY_REVIEW) }
        }
    }
}

@Composable
private fun SummaryLink(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = AppTheme.colors.textSecondary,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
    )
}

/** 지금 보이는 숫자가 최신이 아닐 때 그 이유와 기준 날짜를 한 줄로 알린다(명세 1.1 10.5 "조회 실패"). */
@Composable
private fun StatusLine(state: HomeUiState, onRetry: () -> Unit) {
    val content = state.content ?: return
    val date = dateText(content)
    val message = when {
        state.phase == HomePhase.ERROR -> "새로 불러오지 못했어요 · $date 기준 숫자예요"
        state.isStale -> "$date 기준 숫자예요 · 오늘 기준으로 바꾸는 중"
        state.phase == HomePhase.LOADING -> "새로 불러오는 중"
        else -> return
    }
    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textTertiary, modifier = Modifier.weight(1f))
        if (state.phase == HomePhase.ERROR) TextButton(onClick = onRetry) { Text("다시 시도") }
    }
}

@Composable
private fun Cards(
    content: HomeContent,
    open: Boolean,
    onOpenList: (HomeListTarget) -> Unit,
    onOpenKeywords: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryCard(R.drawable.ic_star, CardTone.IMPORTANT, "중요 보관함", countText(content.allImportant),
                { onOpenList(HomeListTarget.ALL_IMPORTANT) }, Modifier.weight(1f), enabled = open)
            CategoryCard(R.drawable.ic_help, CardTone.REVIEW, "확인 필요", countText(content.allReview),
                { onOpenList(HomeListTarget.ALL_REVIEW) }, Modifier.weight(1f), enabled = open)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryCard(R.drawable.ic_bell, CardTone.NEUTRAL, "전체 기록", countText(content.allTotal),
                { onOpenList(HomeListTarget.ALL_RECORDS) }, Modifier.weight(1f), enabled = open)
            // 키워드 화면은 날짜와 관계없어서 막지 않는다.
            CategoryCard(R.drawable.ic_tag, CardTone.INK, "키워드 관리", "${content.keywordCount}개",
                onOpenKeywords, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecentImportant(
    content: HomeContent,
    open: Boolean,
    onOpenList: (HomeListTarget) -> Unit,
    onOpenRecord: (String) -> Unit,
) {
    val colors = AppTheme.colors
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("최근 중요 알림", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
        TextButton(onClick = { onOpenList(HomeListTarget.ALL_IMPORTANT) }, enabled = open) { Text("전체 보기") }
    }
    Spacer(Modifier.height(4.dp))
    if (content.recentImportant.isEmpty()) {
        Text(
            "아직 중요 알림이 없어요",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textTertiary,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)
                .padding(20.dp),
        )
        return
    }
    val zone = ZoneId.of(content.calendar.zoneId)
    val today = LocalDate.parse(content.calendar.referenceDate)
    Column(Modifier.clip(MaterialTheme.shapes.large)) {
        content.recentImportant.forEachIndexed { index, record ->
            if (index > 0) HorizontalDivider(color = colors.borderSubtle)
            NotificationItem(
                record = record,
                timeText = formatObservedTime(record.content.firstObservedAt, zone, today),
                onClick = { onOpenRecord(record.ref.recordId) },
            )
        }
    }
}

@Composable
private fun EmptyState(state: HomeUiState, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.phase == HomePhase.ERROR) {
            Text("홈 정보를 불러오지 못했어요", style = MaterialTheme.typography.titleMedium)
            Text("다시 불러와 현재 기록을 확인해 주세요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onRetry) { Text("다시 시도") }
        } else {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text("불러오는 중", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
        }
    }
}

private fun countText(count: Long) = "${count}건"

private fun dateText(content: HomeContent): String {
    val date = LocalDate.parse(content.calendar.referenceDate)
    return "${date.monthValue}월 ${date.dayOfMonth}일"
}
