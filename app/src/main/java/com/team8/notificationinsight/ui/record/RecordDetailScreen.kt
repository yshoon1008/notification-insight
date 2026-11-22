package com.team8.notificationinsight.ui.record

import com.team8.notificationinsight.ui.theme.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.LoadState
import com.team8.notificationinsight.core.model.NotificationRecord
import com.team8.notificationinsight.core.model.UserImportance
import com.team8.notificationinsight.ui.component.JudgmentBadge
import com.team8.notificationinsight.ui.component.badge
import com.team8.notificationinsight.ui.format.formatObservedTime
import com.team8.notificationinsight.ui.settings.SettingsHeader
import com.team8.notificationinsight.ui.settings.SettingsLoadPlaceholder
import com.team8.notificationinsight.ui.settings.SettingsPhase
import java.time.LocalDate
import java.time.ZoneId

data class RecordDetailActions(val retry: () -> Unit, val retryAnalysis: () -> Unit,
    val setUserImportance: (UserImportance?) -> Unit, val delete: () -> Unit, val dismissMessage: () -> Unit)

/**
 * 알림 상세(명세 1.1 3.3, T-14). 위에서부터 알림 내용 → 판정 근거 → 처리 기록 → 직접 지정 → 기록 삭제.
 * 판정 근거·처리 기록은 저장된 결과를 표시하며 [reasons]·[processing]으로 컴포넌트를 교체할 수 있다.
 */
@Composable
fun RecordDetailScreen(
    state: RecordDetailUiState,
    actions: RecordDetailActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
    reasons: @Composable (NotificationRecord) -> Unit = { AutomaticJudgment(it) },
    processing: @Composable (NotificationRecord) -> Unit = { ProcessingRecord(it) },
) {
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader("알림 상세", onBack, sampleNotice)
        val record = when (val load = state.record) {
            LoadState.Loading -> return@Column SettingsLoadPlaceholder(SettingsPhase.LOADING, "", "", actions.retry)
            is LoadState.Error -> return@Column SettingsLoadPlaceholder(
                SettingsPhase.ERROR, "기록을 불러오지 못했어요", "다시 불러와 현재 기록을 확인해 주세요.", actions.retry,
            )
            is LoadState.Content -> load.value
        }
        if (record == null) {
            // 다른 곳에서 지워졌거나 다른 계정의 기록. 되살리지 않는다(ARC-08, FLOW-23).
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("이 기록은 삭제됐어요", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onBack) { Text("돌아가기") }
            }
            return@Column
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Content(record, state)
            reasons(record)
            processing(record)
            if (record.content.isBasic && record.progress.status != AnalysisStatus.RUNNING) {
                OutlinedButton(onClick = actions.retryAnalysis, enabled = !state.busy) { Text("다시 분석") }
            }
            ManualJudgment(record.userImportance, enabled = !state.busy, onSelect = actions.setUserImportance)
            TextButton(onClick = { confirmDelete = true }, enabled = !state.busy, modifier = Modifier.padding(bottom = 16.dp)) {
                Text("이 기록 삭제", color = MaterialTheme.colorScheme.error)
            }
        }
        if (state.message != null) {
            Text(
                state.message,
                style = MaterialTheme.typography.labelMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                    .clickable(onClick = actions.dismissMessage).padding(16.dp),
            )
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("기록 삭제") },
            text = { Text("이 알림 기록과 직접 지정한 판정을 지워요. 되돌릴 수 없어요.") },
            confirmButton = { TextButton(onClick = { actions.delete(); confirmDelete = false }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun Content(record: NotificationRecord, state: RecordDetailUiState) {
    val c = record.content
    val time = state.calendar?.let { formatObservedTime(c.firstObservedAt, ZoneId.of(it.zoneId), LocalDate.parse(it.referenceDate)) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.appLabel ?: c.packageName, style = MaterialTheme.typography.labelMedium,
                    color = AppTheme.colors.textSecondary, modifier = Modifier.weight(1f))
                if (time != null) Text(time, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textTertiary)
            }
            Text(c.title ?: "제목 없음", style = MaterialTheme.typography.titleMedium,
                color = if (c.title == null) AppTheme.colors.textTertiary else MaterialTheme.colorScheme.onSurface)
            Text(c.body ?: "본문 없음", style = MaterialTheme.typography.bodyMedium,
                color = if (c.body == null) AppTheme.colors.textTertiary else AppTheme.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                JudgmentBadge(record.badge())
                Text(if (record.userImportance != null) "직접 지정" else "자동 판정 사용", style = MaterialTheme.typography.labelMedium,
                    color = AppTheme.colors.textTertiary)
            }
        }
    }
}

@Composable
private fun ManualJudgment(current: UserImportance?, enabled: Boolean, onSelect: (UserImportance?) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("직접 지정", style = MaterialTheme.typography.titleSmall)
            Text("직접 지정하면 자동 판정보다 우선해요", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(UserImportance.IMPORTANT to "중요", UserImportance.NORMAL to "일반", null to "자동 판정").forEach { (value, text) ->
                    FilterChip(
                        selected = current == value,
                        onClick = { if (current != value) onSelect(value) },
                        enabled = enabled,
                        label = { Text(text) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
        }
    }
}
