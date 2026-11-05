package com.team8.notificationinsight.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColors = lightColorScheme(
    primary = Color(0xFF176B67),
    secondary = Color(0xFF526D82),
    background = Color(0xFFF4F7F7),
    surface = Color(0xFFFFFFFF),
)

@Composable
fun NotificationInsightTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, content = content)
}
