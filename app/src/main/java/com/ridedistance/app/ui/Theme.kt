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

// RankHive brand palette: bold honey yellow on near-black.
// RideDistance is a free project by RankHive (rankhive.website).
// Text/icons placed on the yellow must be black for contrast.
val RankHiveYellow = Color(0xFFFFC400)
val WarningAmber = Color(0xFFFF8A00)

val DangerRed = Color(0xFFFF6B6B)
val AppBackground = Color(0xFF0A0A0A)
val CardBackground = Color(0xFF161616)
val MutedText = Color(0xFFB8B8B8)

private val DarkColors = darkColorScheme(
    primary = RankHiveYellow,
    onPrimary = Color.Black,
    secondary = Color(0xFFE8D48B),
    onSecondary = Color.Black,
    error = DangerRed,
    onError = Color.White,
    background = AppBackground,
    onBackground = Color(0xFFFFFFFF),
    surface = CardBackground,
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF1F1F1F),
    onSurfaceVariant = MutedText,
    outline = Color(0xFF3A3A3A)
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
