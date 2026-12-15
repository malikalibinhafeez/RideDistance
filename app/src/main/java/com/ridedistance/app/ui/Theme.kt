package com.ridedistance.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val AccentGreen = Color(0xFF34D399)
val WarningAmber = Color(0xFFFBBF24)

val DangerRed = Color(0xFFFF6B6B)
val AppBackground = Color(0xFF0E1114)
val CardBackground = Color(0xFF181D22)
val MutedText = Color(0xFFAAB4B4)

private val DarkColors = darkColorScheme(
    primary = AccentGreen,
    onPrimary = AppBackground,
    secondary = Color(0xFF60A5FA),
    onSecondary = AppBackground,
    error = DangerRed,
    onError = Color.White,
    background = AppBackground,
    onBackground = Color(0xFFF2F5F4),
    surface = CardBackground,
    onSurface = Color(0xFFF2F5F4),
    surfaceVariant = Color(0xFF20272D),
    onSurfaceVariant = MutedText,
    outline = Color(0xFF35404A)
)

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
)

@Composable
fun RideDistanceTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE")
    val useDark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = DarkColors,
        typography = AppTypography,
        content = content
    )
}
