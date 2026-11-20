package com.team8.notificationinsight.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/*
 * 공통 테마(T-20). 다이내믹 컬러(Material You)는 쓰지 않는다. 켜면 기기 배경화면 색이 섞인다.
 * 어두운 모드 시안은 없어서 밝은 모드만 둔다.
 */
private val AppColorScheme = lightColorScheme(
    primary = Palette.BrandPrimary,
    onPrimary = Palette.White,
    primaryContainer = Palette.BrandPrimarySoft,
    onPrimaryContainer = Palette.TextPrimary,
    secondary = Palette.Graphite,
    onSecondary = Palette.White,
    secondaryContainer = Palette.BrandPrimarySoft,
    onSecondaryContainer = Palette.TextPrimary,
    tertiary = Palette.Ink,
    onTertiary = Palette.White,
    background = Palette.BgBase,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
    surfaceVariant = Palette.GraphiteSoft,
    onSurfaceVariant = Palette.TextSecondary,
    surfaceContainerLowest = Palette.Surface,
    surfaceContainerLow = Palette.Surface,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.BgBase,
    surfaceContainerHighest = Palette.BrandPrimarySoft,
    outline = Palette.TextTertiary,
    outlineVariant = Palette.BorderSubtle,
    error = Palette.ImportantText,
    onError = Palette.White,
)

/** 카드 20dp, 목록 행·작은 칸 12dp. 피그마 시안의 모서리 값. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val LocalAppColors = staticCompositionLocalOf { LightAppColors }

@Composable
fun NotificationInsightTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppColors provides LightAppColors) {
        MaterialTheme(colorScheme = AppColorScheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

/** 판정 색 등 Material에 없는 토큰. `AppTheme.colors.important.strong`처럼 쓴다. */
object AppTheme {
    val colors: AppColors
        @Composable @ReadOnlyComposable get() = LocalAppColors.current
}
