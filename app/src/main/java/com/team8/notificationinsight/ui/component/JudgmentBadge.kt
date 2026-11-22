package com.team8.notificationinsight.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 판정 배지. 색이 있는 건 중요(로즈)·확인 필요(옐로)뿐이고, 일반과 분석 상태는 회색이다.
 * 확인 필요 옐로는 글자에 쓰지 않고 review.text(진한 옐로)를 쓴다(design.md 대비 기준).
 */
@Composable
fun JudgmentBadge(badge: RecordBadge, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val (background: Color, content: Color) = when (badge) {
        RecordBadge.IMPORTANT -> colors.important.soft to colors.important.text
        RecordBadge.REVIEW -> colors.review.soft to colors.review.text
        RecordBadge.NORMAL -> colors.general.soft to colors.general.text
        else -> colors.primarySoft to colors.textSecondary
    }
    Text(
        text = badge.text,
        style = MaterialTheme.typography.labelMedium,
        color = content,
        modifier = modifier
            .background(background, RoundedCornerShape(percent = 50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
