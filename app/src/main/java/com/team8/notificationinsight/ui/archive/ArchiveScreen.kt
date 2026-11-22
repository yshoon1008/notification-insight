package com.team8.notificationinsight.ui.archive

import com.team8.notificationinsight.ui.theme.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.ArchiveArea
import com.team8.notificationinsight.core.model.LoadState
import com.team8.notificationinsight.core.model.RecordListSnapshot
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.format.formatObservedTime
import com.team8.notificationinsight.ui.settings.SettingsLoadPlaceholder
import com.team8.notificationinsight.ui.settings.SettingsPhase
import java.time.LocalDate
import java.time.ZoneId

/** 보관함 탭(T-15). 중요 / 확인 필요 두 칸. 행은 공통 NotificationItem을 써서 다른 목록과 표시가 같다. */
@Composable
fun ArchiveScreen(
    area: ArchiveArea,
    list: LoadState<RecordListSnapshot>,
    onSelect: (ArchiveArea) -> Unit,
    onRetry: () -> Unit,
    onOpenRecord: (recordId: String) -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("보관함", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (sampleNotice != null) Text(sampleNotice, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
        }
        val areas = listOf(ArchiveArea.IMPORTANT to "중요", ArchiveArea.REVIEW to "확인 필요")
        TabRow(selectedTabIndex = areas.indexOfFirst { it.first == area }) {
            areas.forEach { (value, text) -> Tab(selected = area == value, onClick = { onSelect(value) }, text = { Text(text) }) }
        }
        when (list) {
            LoadState.Loading -> SettingsLoadPlaceholder(SettingsPhase.LOADING, "", "", onRetry)
            is LoadState.Error -> SettingsLoadPlaceholder(
                SettingsPhase.ERROR, "보관함을 불러오지 못했어요", "저장된 기록은 그대로 있어요. 다시 시도해 주세요.", onRetry,
            )
            is LoadState.Content -> {
                val snapshot = list.value
                if (snapshot.records.isEmpty()) {
                    Text(
                        if (area == ArchiveArea.IMPORTANT) "중요 알림이 아직 없어요" else "확인이 필요한 알림이 없어요",
                        style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textTertiary,
                        modifier = Modifier.padding(24.dp),
                    )
                    return@Column
                }
                val zone = ZoneId.of(snapshot.scope.calendar.zoneId)
                val today = LocalDate.parse(snapshot.scope.calendar.referenceDate)
                LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(snapshot.records, key = { it.ref.recordId }) { record ->
                        NotificationItem(
                            record, formatObservedTime(record.content.firstObservedAt, zone, today),
                            onClick = { onOpenRecord(record.ref.recordId) },
                            modifier = Modifier.clip(MaterialTheme.shapes.small),
                        )
                    }
                }
            }
        }
    }
}
