package com.team8.notificationinsight.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.R
import com.team8.notificationinsight.ui.theme.AppTheme

enum class SettingsPhase { LOADING, CONTENT, ERROR }

/**
 * 하위 화면 공통 머리줄: 뒤로 가기 아이콘 + 제목 + (샘플이면) 샘플 표시(STAT-10).
 * 설정·알림 상세·키워드·수집 관리가 같이 쓴다.
 */
@Composable
internal fun SettingsHeader(title: String, onBack: () -> Unit, sampleNotice: String?) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = "뒤로") }
        Text(title, style = MaterialTheme.typography.titleLarge, color = AppTheme.colors.textPrimary, modifier = Modifier.weight(1f))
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
    }
}

/** 처음 읽는 중이거나 읽기에 실패해 보여 줄 값이 없을 때. 실패를 기본값·0건으로 바꿔 보여 주지 않는다. */
@Composable
internal fun SettingsLoadPlaceholder(phase: SettingsPhase, failureTitle: String, failureDetail: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 96.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (phase == SettingsPhase.ERROR) {
            Text(failureTitle, style = MaterialTheme.typography.titleMedium, color = AppTheme.colors.textPrimary)
            if (failureDetail.isNotEmpty()) {
                Text(failureDetail, style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
            }
            Button(onClick = onRetry) { Text("다시 시도") }
        } else {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text("불러오는 중", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
        }
    }
}
