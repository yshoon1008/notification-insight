package com.team8.notificationinsight.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.ui.theme.AppTheme

@Composable
fun RuleSettingsMenuScreen(
    enabled: Boolean,
    onAppImportance: () -> Unit,
    onScoring: () -> Unit,
    onBack: () -> Unit,
    onCollection: () -> Unit,
    onSelectedApps: () -> Unit,
    onKeywords: () -> Unit,
    onDeleteAll: () -> Unit,
    onSignOut: () -> Unit,
    busy: Boolean,
    message: String?,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        SettingsHeader("설정", onBack, null)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("알림 수집", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onCollection, modifier = Modifier.fillMaxWidth()) { Text("수집 관리") }
            OutlinedButton(onClick = onSelectedApps, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()) { Text("수집할 앱") }
            HorizontalDivider()
            Text("알림 판정 설정", style = MaterialTheme.typography.titleMedium)
            Text("변경한 설정은 저장 후 새로 시작하는 분석부터 적용돼요.",
                style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
            OutlinedButton(onClick = onAppImportance, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text("앱 중요도")
            }
            OutlinedButton(onClick = onScoring, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text("판정 기준")
            }
            OutlinedButton(onClick = onKeywords, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("키워드") }
            if (!enabled) Text("설정을 준비하고 있어요. 계속 열리지 않으면 수집 관리에서 상태를 확인해 주세요.",
                style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            HorizontalDivider()
            Text("기록 관리", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { confirmDelete = true }, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()) {
                Text("모든 기록 삭제", color = MaterialTheme.colorScheme.error)
            }
            HorizontalDivider()
            Text("계정", style = MaterialTheme.typography.titleMedium)
            Text("로그인된 계정의 알림과 설정을 관리합니다.", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("로그아웃") }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("모든 기록 삭제") },
        text = { Text("현재 계정의 모든 알림 기록과 직접 지정 판정을 삭제합니다. 휴대폰 알림창의 알림과 수집 앱·키워드·중요도 설정은 유지됩니다. 수집 중이면 이후 새 알림은 다시 기록됩니다.") },
        confirmButton = { TextButton(onClick = { onDeleteAll(); confirmDelete = false }, enabled = enabled && !busy) { Text("모두 삭제") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } })
}
