package com.team8.notificationinsight.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 앱 중요도 화면(명세 1.1 7.2, T-18). 상태와 콜백만 받는다.
 * 앱마다 낮음·보통·높음을 고르고, 보통이 아니면 초기화를 둔다. 바꾸면 바로 저장한다.
 */
@Composable
fun AppImportanceScreen(
    state: AppImportanceUiState,
    onSetImportance: (packageName: String, AppImportance) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
) {
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader("앱 중요도", onBack, sampleNotice)
        if (state.phase != SettingsPhase.CONTENT) {
            SettingsLoadPlaceholder(
                state.phase,
                failureTitle = "앱 중요도를 불러오지 못했어요",
                failureDetail = "모두 보통으로 바꾸지 않아요. 다시 시도해 주세요.",
                onRetry = onRetry,
            )
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Intro(state, onRetry) }
            if (state.rows.isEmpty()) {
                item {
                    Text("표시할 앱이 없어요", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textTertiary,
                        modifier = Modifier.padding(vertical = 24.dp, horizontal = 4.dp))
                }
            }
            items(state.rows, key = { it.packageName }) { row -> AppRow(row, onSetImportance) }
        }
        if (state.failedLabel != null) {
            Text(
                "'${state.failedLabel}' 중요도 저장 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요.",
                style = MaterialTheme.typography.labelMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp),
            )
            TextButton(onClick = onRetry) { Text("다시 불러오기") }
        }
    }
}

@Composable
private fun Intro(state: AppImportanceUiState, onRetry: () -> Unit) {
    val points = state.appPoints
    Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (points != null) "높음은 +${points}점, 낮음은 −${points}점을 더해요. 보통은 그대로예요."
            else "높음은 판정 기준의 앱 점수만큼 더하고, 낮음은 빼요.",
            style = MaterialTheme.typography.bodyMedium,
            color = AppTheme.colors.textSecondary,
        )
        Text(
            "수집할 앱 선택과는 따로 저장돼요. 바꾼 값은 새로 들어오는 알림부터 적용돼요.",
            style = MaterialTheme.typography.bodySmall,
            color = AppTheme.colors.textTertiary,
        )
        if (state.catalogFailed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("앱 목록을 불러오지 못해 저장된 앱만 보여요.", style = MaterialTheme.typography.labelMedium,
                    color = AppTheme.colors.textSecondary, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
    }
}

@Composable
private fun AppRow(row: AppImportanceRow, onSetImportance: (String, AppImportance) -> Unit) {
    val colors = AppTheme.colors
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).background(colors.neutralIconSoft, CircleShape), contentAlignment = Alignment.Center) {
                    Text(row.label.trim().take(1).ifEmpty { "?" }, style = MaterialTheme.typography.titleSmall, color = colors.neutralIcon)
                }
                Column(Modifier.weight(1f)) {
                    Text(row.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (row.installed) row.packageName else "앱 목록에 없음 · 저장된 설정",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (row.saving) {
                    Text("저장 중", style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                } else if (row.importance != AppImportance.NORMAL) {
                    TextButton(onClick = { onSetImportance(row.packageName, AppImportance.NORMAL) }) { Text("초기화") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AppImportance.LOW to "낮음", AppImportance.NORMAL to "보통", AppImportance.HIGH to "높음").forEach { (value, text) ->
                    FilterChip(
                        selected = row.importance == value,
                        onClick = { onSetImportance(row.packageName, value) },
                        enabled = !row.saving,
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
