package com.team8.notificationinsight.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 피그마는 Noto Sans KR이지만 앱에 넣을지는 아직 정하지 않았다(decisions.md). 정해지면 이 값만 바꾼다.
 */
val AppFontFamily: FontFamily = FontFamily.Default

private fun style(size: Int, weight: FontWeight, lineHeight: Int) =
    TextStyle(fontFamily = AppFontFamily, fontSize = size.sp, fontWeight = weight, lineHeight = lineHeight.sp)

/** 피그마 시안의 글자 크기를 Material 3 역할에 맞췄다. 큰 숫자(오늘 받은 알림)는 displaySmall. */
internal val AppTypography = Typography(
    displaySmall = style(40, FontWeight.Bold, 48),
    headlineSmall = style(22, FontWeight.Bold, 30),
    titleLarge = style(20, FontWeight.Bold, 28),
    titleMedium = style(16, FontWeight.Bold, 22),
    titleSmall = style(15, FontWeight.Medium, 21),
    bodyLarge = style(15, FontWeight.Normal, 22),
    bodyMedium = style(14, FontWeight.Normal, 20),
    bodySmall = style(13, FontWeight.Normal, 18),
    labelLarge = style(14, FontWeight.Medium, 20),
    labelMedium = style(12, FontWeight.Medium, 16),
    labelSmall = style(11, FontWeight.Medium, 14),
)
