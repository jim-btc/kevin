package dev.kevin.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object KevinColors {
    val Background = Color(0xFF0D1117)
    val Surface = Color(0xFF161B22)
    val SurfaceElevated = Color(0xFF1C2128)
    val SurfaceHighlight = Color(0xFF262C36)
    val Border = Color(0xFF30363D)
    val TextPrimary = Color(0xFFF0F6FC)
    val TextSecondary = Color(0xFF8B949E)
    val TextMuted = Color(0xFF6E7681)

    // Brand & semantic status colors
    val Accent = Color(0xFFE05A47)
    val AccentSoft = Color(0x33E05A47)
    val StatusWorking = Color(0xFF3FB950)
    val StatusNeedsYou = Color(0xFFF0883E)
    val StatusReview = Color(0xFF58A6FF)
    val StatusError = Color(0xFFF85149)
    val StatusIdle = Color(0xFF8B949E)
    val DiffAdd = Color(0xFF3FB950)
    val DiffRemove = Color(0xFFF85149)
    val CodeBackground = Color(0xFF0A0E14)
}

private val KevinDarkColorScheme = darkColorScheme(
    primary = KevinColors.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3D1A16),
    onPrimaryContainer = Color(0xFFFFDAD5),
    secondary = KevinColors.StatusReview,
    onSecondary = Color(0xFF061626),
    secondaryContainer = Color(0xFF152940),
    onSecondaryContainer = Color(0xFFD1E4FF),
    tertiary = KevinColors.StatusWorking,
    onTertiary = Color(0xFF04210C),
    background = KevinColors.Background,
    onBackground = KevinColors.TextPrimary,
    surface = KevinColors.Surface,
    onSurface = KevinColors.TextPrimary,
    surfaceVariant = KevinColors.SurfaceElevated,
    onSurfaceVariant = KevinColors.TextSecondary,
    outline = KevinColors.Border,
    outlineVariant = Color(0xFF21262D),
    error = KevinColors.StatusError,
    onError = Color.White,
)

private val KevinTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFamily = FontFamily.SansSerif,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFamily = FontFamily.Monospace,
    ),
)

@Composable
fun KevinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KevinDarkColorScheme,
        typography = KevinTypography,
        content = content,
    )
}
