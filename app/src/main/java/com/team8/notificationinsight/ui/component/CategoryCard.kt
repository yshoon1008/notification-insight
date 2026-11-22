package com.team8.notificationinsight.ui.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.ui.theme.AppTheme

/** 카드 아이콘 색. 판정과 관계있는 카드만 판정 색을 쓰고 나머지는 회색 단계다. */
enum class CardTone { IMPORTANT, REVIEW, NEUTRAL, INK }

/**
 * 홈 2×2 카드(피그마 CategoryCard). 명세 1.1 3.2: 중요 보관함·확인 필요·전체 기록·키워드 관리.
 * valueText는 화면이 만든다. 조회 실패를 "0개"로 넘기지 말고 "—" 같은 값을 넘긴다.
 */
@Composable
fun CategoryCard(
    @DrawableRes icon: Int,
    tone: CardTone,
    label: String,
    valueText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = AppTheme.colors
    val (iconTint: Color, iconBackground: Color) = when (tone) {
        CardTone.IMPORTANT -> colors.important.strong to colors.important.soft
        CardTone.REVIEW -> colors.review.strong to colors.review.soft
        CardTone.NEUTRAL -> colors.neutralIcon to colors.neutralIconSoft
        CardTone.INK -> colors.inkIcon to colors.inkIconSoft
    }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        // 이동만 막고 모양은 그대로 둔다. 숫자가 흐려지면 값이 틀린 것처럼 보여서.
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            disabledContainerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.size(40.dp).background(iconBackground, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            Text(valueText, style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
        }
    }
}
