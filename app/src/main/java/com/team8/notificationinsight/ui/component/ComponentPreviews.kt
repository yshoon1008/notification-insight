package com.team8.notificationinsight.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.R
import com.team8.notificationinsight.ui.theme.NotificationInsightTheme

/* Android Studio 미리보기 전용. 문구는 모두 합성 자료다. */

@Preview(name = "판정 배지", widthDp = 360)
@Composable
private fun JudgmentBadgePreview() = PreviewFrame {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordBadge.entries.forEach { JudgmentBadge(it) }
    }
}

@Preview(name = "알림 행", widthDp = 360)
@Composable
private fun NotificationItemPreview() = PreviewFrame {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        NotificationItem("샘플 학교", "과제 제출 안내", "12월 1일 23:59까지 보고서를 제출해 주세요", "오후 3:42", RecordBadge.IMPORTANT, {})
        NotificationItem("샘플 대화", "모임 장소 변경", "내일 모임은 2층에서 해요", "오전 9:05", RecordBadge.REVIEW, {}, supportingText = "바로 누름")
        NotificationItem("샘플 쇼핑", null, null, "11월 5일", RecordBadge.FAILED, {})
    }
}

@Preview(name = "홈 카드", widthDp = 360)
@Composable
private fun CategoryCardPreview() = PreviewFrame {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryCard(R.drawable.ic_star, CardTone.IMPORTANT, "중요 보관함", "12개", {}, Modifier.weight(1f))
            CategoryCard(R.drawable.ic_help, CardTone.REVIEW, "확인 필요", "6개", {}, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryCard(R.drawable.ic_bell, CardTone.NEUTRAL, "전체 기록", "48개", {}, Modifier.weight(1f))
            CategoryCard(R.drawable.ic_tag, CardTone.INK, "키워드 관리", "—", {}, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PreviewFrame(content: @Composable () -> Unit) {
    NotificationInsightTheme {
        Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) { content() }
    }
}
