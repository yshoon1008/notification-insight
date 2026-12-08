package com.team8.notificationinsight.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/*
 * 피그마 색 변수(파일 "알림 분석 앱 디자인", 컬렉션 Color, 모드 Light)를 옮긴 유일한 곳이다.
 * 모노톤 + 포인트: 판정 색(중요 로즈·확인 필요 옐로·일반 회색)과 리포트 처리 방식 막대 색(ReportPalette)만 색이 있고
 * 나머지는 회색 단계다.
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

    // 리포트 처리 방식 막대(명세 3.4). 같은 계열은 같은 색상, 단계는 밝기로 나눈다.
    // 파랑(누름)↔주황(지움)은 색각 이상에서도 갈리는 짝이고, 빨강·초록만으로 나누는 곳은 없다.
    val ClickStrong = Color(0xFF1F5FBF)
    val ClickMid = Color(0xFF5B95E3)
    val ClickLight = Color(0xFFA9CBF2)
    val DismissStrong = Color(0xFFD9480F)
    val DismissMid = Color(0xFFF08A45)
    val DismissLight = Color(0xFFF8C39C)
    val RemainingPending = Color(0xFFF2CC4F)
    val RemainingLong = Color(0xFFB98900)
    val OtherRemoved = Color(0xFF12867F)
    val Unseen = Color(0xFFA6A6A6)
}

/**
 * 리포트 처리 방식 색. 처리 방식 목록(종류별)과 앱별 비율 막대(계열별)가 같은 계열에 같은 색상을 쓴다.
 * 누름 = 파랑, 지움 = 주황, 처리 전·오래 남아 있음 = 노랑, 기타 제거 = 청록, 못 봄 = 회색.
 * strong/mid/light는 바로 → 나중에 → 시간 모름 순서의 밝기 단계다.
 */
@Immutable
data class ReportPalette(
    val clickImmediate: Color,
    val clickLater: Color,
    val clickTimeUnknown: Color,
    val dismissImmediate: Color,
    val dismissLater: Color,
    val dismissTimeUnknown: Color,
    val pending: Color,
    val longRemaining: Color,
    val otherRemoved: Color,
    val unseen: Color,
    /** 앱별 막대·범례의 계열 대표색. */
    val clickFamily: Color,
    val dismissFamily: Color,
    val remainingFamily: Color,
)

/** 판정 하나의 색 묶음. strong은 막대·점·아이콘, soft는 배지·아이콘 배경, text는 soft 위 글자. */
@Immutable
data class JudgmentTone(val strong: Color, val soft: Color, val text: Color)

/**
 * Material ColorScheme에 없는 토큰. 판정 색은 이 객체로만 쓴다.
 * 처리 방식 막대 색은 report에 따로 둔다. 판정 색(로즈·옐로)과 겹치지 않게 고른다(명세 1.1 3.4).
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
    val report: ReportPalette,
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
    report = ReportPalette(
        clickImmediate = Palette.ClickStrong,
        clickLater = Palette.ClickMid,
        clickTimeUnknown = Palette.ClickLight,
        dismissImmediate = Palette.DismissStrong,
        dismissLater = Palette.DismissMid,
        dismissTimeUnknown = Palette.DismissLight,
        pending = Palette.RemainingPending,
        longRemaining = Palette.RemainingLong,
        otherRemoved = Palette.OtherRemoved,
        unseen = Palette.Unseen,
        clickFamily = Palette.ClickStrong,
        dismissFamily = Palette.DismissStrong,
        remainingFamily = Palette.RemainingLong,
    ),
)
