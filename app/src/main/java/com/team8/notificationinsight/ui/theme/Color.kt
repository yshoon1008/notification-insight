package com.team8.notificationinsight.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/*
 * 피그마 색 변수(파일 "알림 분석 앱 디자인", 컬렉션 Color, 모드 Light)를 옮긴 유일한 곳이다.
 * 모노톤 + 포인트: 판정 색(중요 로즈·확인 필요 옐로·일반 회색)만 색이 있고 나머지는 회색 단계다.
 * 화면 코드는 hex를 쓰지 말고 MaterialTheme.colorScheme 또는 AppTheme.colors를 쓴다.
 */
internal object Palette {
    val BrandPrimary = Color(0xFF1A1A1A)
    val BrandPrimarySoft = Color(0xFFECECEC)

    val Important = Color(0xFFE0245E)
    val ImportantSoft = Color(0xFFFCE6EC)
    val ImportantText = Color(0xFFB0174A)
    val Review = Color(0xFFD49A00)
    val ReviewSoft = Color(0xFFFBF2D6)
    val ReviewText = Color(0xFF8A6400)
    val General = Color(0xFFCFCFCF)

    val Graphite = Color(0xFF4A4A4A)
    val GraphiteSoft = Color(0xFFEEEEEE)
    val Ink = Color(0xFF2B2B2B)
    val InkSoft = Color(0xFFE6E6E6)

    val TextPrimary = Color(0xFF111111)
    val TextSecondary = Color(0xFF5C5C5C)
    val TextTertiary = Color(0xFF8A8A8A)
    val BgBase = Color(0xFFF6F6F6)
    val Surface = Color(0xFFFFFFFF)
    val BorderSubtle = Color(0xFFE4E4E4)
    val White = Color(0xFFFFFFFF)
}

/** 판정 하나의 색 묶음. strong은 막대·점·아이콘, soft는 배지·아이콘 배경, text는 soft 위 글자. */
@Immutable
data class JudgmentTone(val strong: Color, val soft: Color, val text: Color)

/**
 * Material ColorScheme에 없는 토큰. 판정 색은 이 객체로만 쓴다.
 * 처리 방식 막대는 판정 색과 섞이지 않도록 회색 단계만 쓴다(design.md, 명세 1.1 3.4).
 */
@Immutable
data class AppColors(
    val important: JudgmentTone,
    val review: JudgmentTone,
    val general: JudgmentTone,
    val primarySoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val borderSubtle: Color,
    val neutralIcon: Color,
    val neutralIconSoft: Color,
    val inkIcon: Color,
    val inkIconSoft: Color,
    /** 처리 방식: 누름·지움·남아 있음은 진한 회색 단계, 앱이 거둬감·못 봄은 연회색. */
    val processingClick: Color,
    val processingDismiss: Color,
    val processingRemaining: Color,
    val processingAppRemoved: Color,
    val processingUnseen: Color,
)

internal val LightAppColors = AppColors(
    important = JudgmentTone(Palette.Important, Palette.ImportantSoft, Palette.ImportantText),
    review = JudgmentTone(Palette.Review, Palette.ReviewSoft, Palette.ReviewText),
    general = JudgmentTone(Palette.General, Palette.GraphiteSoft, Palette.TextSecondary),
    primarySoft = Palette.BrandPrimarySoft,
    textPrimary = Palette.TextPrimary,
    textSecondary = Palette.TextSecondary,
    textTertiary = Palette.TextTertiary,
    borderSubtle = Palette.BorderSubtle,
    neutralIcon = Palette.Graphite,
    neutralIconSoft = Palette.GraphiteSoft,
    inkIcon = Palette.Ink,
    inkIconSoft = Palette.InkSoft,
    processingClick = Palette.BrandPrimary,
    processingDismiss = Palette.Graphite,
    processingRemaining = Palette.TextTertiary,
    processingAppRemoved = Palette.General,
    processingUnseen = Palette.BorderSubtle,
)
