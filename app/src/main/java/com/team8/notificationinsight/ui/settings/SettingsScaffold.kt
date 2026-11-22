package com.team8.notificationinsight.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class SettingsPhase { LOADING, CONTENT, ERROR }

@Composable
internal fun SettingsHeader(title: String, onBack: () -> Unit, sampleNotice: String?) {
    Row(Modifier.fillMaxWidth().padding(8.dp)) {
        TextButton(onClick = onBack) { Text("뒤로") }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        sampleNotice?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
    }
}
@Composable
internal fun SettingsLoadPlaceholder(phase: SettingsPhase, failureTitle: String, failureDetail: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (phase == SettingsPhase.ERROR) {
            Text(failureTitle); Text(failureDetail)
            Button(onClick = onRetry) { Text("다시 시도") }
        } else { CircularProgressIndicator(); Text("불러오는 중") }
    }
}
