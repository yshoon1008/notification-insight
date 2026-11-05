package com.team8.notificationinsight.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AppEntry() {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("NotificationInsight", style = MaterialTheme.typography.headlineMedium)
            Text("공유 프로젝트 준비 중")
            Text("실제 인증·저장·알림 수집은 아직 연결되지 않았습니다.")
        }
    }
}
