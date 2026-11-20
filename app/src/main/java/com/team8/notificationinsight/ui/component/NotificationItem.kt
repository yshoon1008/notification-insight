package com.team8.notificationinsight.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.NotificationRecord
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 목록 공통 행(피그마 NotificationItem). 기록·보관함·홈 최근 중요·리포트 오래 남아 있는 알림에서 같이 쓴다.
 * 명세 1.1 3.3: 앱·제목·본문 요약·최초 관측 시각·최종 판정. 처리 방식은 supportingText로 붙인다.
 * 상태와 콜백만 받는다. 저장소·ViewModel을 직접 부르지 않는다.
 */
@Composable
fun NotificationItem(
    appLabel: String,
    title: String?,
    body: String?,
    timeText: String,
    badge: RecordBadge,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
) {
    val colors = AppTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppInitial(appLabel)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    appLabel, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(timeText, style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
            }
            Text(
                text = title ?: "제목 없음",
                style = MaterialTheme.typography.titleSmall,
                color = if (title == null) colors.textTertiary else colors.textPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (body != null) {
                Text(
                    body, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                JudgmentBadge(badge)
                if (supportingText != null) {
                    Text(supportingText, style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
                }
            }
        }
    }
}

/** 기록 한 건을 그대로 넘기는 편의 함수. 시각 문구는 공통 달력 기준으로 만든 값을 넘긴다. */
@Composable
fun NotificationItem(
    record: NotificationRecord,
    timeText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
) {
    val content = record.content
    NotificationItem(
        appLabel = content.appLabel ?: content.packageName,
        title = content.title,
        body = content.body,
        timeText = timeText,
        badge = record.badge(),
        onClick = onClick,
        modifier = modifier,
        supportingText = supportingText ?: if (record.userImportance != null) "직접 지정" else null,
    )
}

/** 앱 아이콘 자리. 실제 아이콘을 읽기 전까지 앱 이름 첫 글자를 쓴다. */
@Composable
private fun AppInitial(appLabel: String) {
    Box(
        modifier = Modifier.size(40.dp).background(AppTheme.colors.neutralIconSoft, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = appLabel.trim().take(1).ifEmpty { "?" },
            style = MaterialTheme.typography.titleMedium,
            color = AppTheme.colors.neutralIcon,
        )
    }
}
