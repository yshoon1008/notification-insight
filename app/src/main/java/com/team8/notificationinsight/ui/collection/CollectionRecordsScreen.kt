package com.team8.notificationinsight.ui.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.R
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.component.NotificationItem
import com.team8.notificationinsight.ui.format.formatObservedTime
import com.team8.notificationinsight.ui.format.processingSummary
import com.team8.notificationinsight.ui.settings.SettingsLoadPlaceholder
import com.team8.notificationinsight.ui.settings.SettingsPhase
import com.team8.notificationinsight.ui.theme.AppTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Records only. Collection, account and destructive actions live in settings. */
@Composable
fun CollectionRecordsScreen(
    context: UserContext, records: LoadState<RecordListSnapshot>, query: RecordQuery, search: String,
    scopeLabel: String, onSearch: (String) -> Unit, onFilter: (FinalFilter) -> Unit,
    onRetryRecords: () -> Unit, onSettings: () -> Unit, onOpenRecord: (String) -> Unit,
    analysisIssue: AnalysisIssue?, listState: LazyListState = rememberLazyListState(),
    status: @Composable () -> Unit = {},
) {
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    val list = visibleRecordList(context, query, records)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("기록", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "설정") }
        }
        status()
        OutlinedTextField(value = search, onValueChange = {
            onSearch(it); scope.launch { listState.scrollToItem(0) }
        }, label = { Text("앱 이름·제목·본문 검색") }, singleLine = true,
            trailingIcon = if (search.isNotEmpty()) ({ TextButton(onClick = {
                onSearch(""); scope.launch { listState.scrollToItem(0) }
            }) { Text("지우기") } }) else null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recordFilters.forEach { (filter, label) ->
                FilterChip(selected = query.finalFilter == filter, onClick = {
                    if (query.finalFilter != filter) { onFilter(filter); scope.launch { listState.scrollToItem(0) } }
                }, label = { Text(label) })
            }
        }
        Text(scopeLabel, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (analysisIssue?.context == context) Text("분석을 마치지 못한 기록이 있습니다. 상세에서 다시 분석해 주세요.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        when (list) {
            LoadState.Loading -> SettingsLoadPlaceholder(SettingsPhase.LOADING, "", "", onRetryRecords)
            is LoadState.Error -> SettingsLoadPlaceholder(SettingsPhase.ERROR, "기록을 불러오지 못했어요",
                "저장된 기록은 그대로 있어요. 다시 시도해 주세요.", onRetryRecords)
            is LoadState.Content -> {
                val snapshot = list.value
                Text("${snapshot.records.size}개 기록", style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (snapshot.records.isEmpty()) Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("조건에 맞는 기록이 없어요", style = MaterialTheme.typography.titleSmall)
                    Text("검색어와 필터를 바꿔 보세요. 수집한 알림이 생기면 여기에 표시됩니다.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                } else {
                    val zone = ZoneId.of(snapshot.scope.calendar.zoneId)
                    val today = LocalDate.parse(snapshot.scope.calendar.referenceDate)
                    LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(snapshot.records, key = { it.ref.recordId }) { record ->
                            val analysis = if (record.userImportance == null) null else when (record.progress.status) {
                                AnalysisStatus.WAITING -> "분석 대기"; AnalysisStatus.RUNNING -> "분석 중"
                                AnalysisStatus.FAILED -> "분석 실패"; AnalysisStatus.EXCLUDED -> "분석 제외"
                                AnalysisStatus.COMPLETED -> null
                            }
                            NotificationItem(record, formatObservedTime(record.content.firstObservedAt, zone, today),
                                onClick = { onOpenRecord(record.ref.recordId) }, modifier = Modifier.clip(MaterialTheme.shapes.small),
                                supportingText = listOfNotNull(if (record.userImportance != null) "직접 지정" else null,
                                    analysis, processingSummary(record.processing.kind, record.removal)).joinToString(" · "))
                        }
                    }
                }
            }
        }
    }
}

internal fun stateLabel(state: CollectionPrimaryState): String = when (state) {
    CollectionPrimaryState.COLLECTING -> "알림 수집 중"
    CollectionPrimaryState.STOPPED -> "수집 중지됨"
    CollectionPrimaryState.PERMISSION_REQUIRED -> "알림 접근 권한이 필요합니다."
    CollectionPrimaryState.APPS_REQUIRED -> "수집할 앱을 선택해 주세요."
    CollectionPrimaryState.WAITING_CONNECTION -> "수집 시작을 요청했습니다. 리스너 연결을 기다립니다."
    CollectionPrimaryState.STORAGE_BLOCKED -> "저장 오류로 수집이 차단되었습니다."
    CollectionPrimaryState.ENVIRONMENT_UNAVAILABLE -> "수집 환경을 확인하지 못했습니다."
    CollectionPrimaryState.PREPARATION_FAILED -> "수집 준비에 실패했습니다."
    CollectionPrimaryState.AUTH_REQUIRED -> "로그인이 필요합니다."
    CollectionPrimaryState.CHECKING -> "수집 준비 중"
}
