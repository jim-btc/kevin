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

/**
 * Emerald OLED × Warm Obsidian design tokens scoped exclusively to Chat
 * (`ChatScreen`, `ChatRichComponents`, and Chat-mode approval cards),
 * matching upstream `ChatVisualStyle.swift` while leaving Agents, Queue,
 * Swarms, Hosts, and Shell on `KevinColors`.
 */
object ChatVisualPalette {
    val Canvas = Color(0xFF0D0D0F)
    val SurfaceElevated = Color(0xFF161619)

    val UserBubbleFill = Color(0xFF18191D)
    val UserBubbleBorder = Color(0xFF2A2D34)

    val ToolSurface = Color(0xFF1A1A1E)
    val ToolBorder = Color(0xFF282A2E)
    val ToolInk = Color(0xFFC4C4CA)

    val CodeCardBackground = Color(0xFF161619)
    val CodeHeaderBackground = Color(0xFF121214)
    val CodeBorder = Color(0xFF29292C)

    val InlineCodeInk = Color(0xFFDCAE6C)
    val InlineCodeBackground = Color(0xFF1D1D21)

    val DiffCardBackground = Color(0xFF141416)
    val DiffHeaderBackground = Color(0xFF1B1B1E)
    val DiffBorder = Color(0xFF29292C)
    val DiffAddedInk = Color(0xFF46E873)
    val DiffAddedLineBg = Color(0xFF173122)
    val DiffRemovedInk = Color(0xFFE06C75)
    val DiffRemovedLineBg = Color(0xFF361F23)

    val DividerLine = Color(0xFF2B2B30)
    val TerminalBlockBackground = Color(0xFF121214)
    val TerminalBlockBorder = Color(0xFF2B2B30)

    val Emerald = Color(0xFF00E976)
    val EmeraldOnAccent = Color(0xFF04140B)
    val EmeraldPillFill = Color(0xFF1D402C)
    val EmeraldPillBorder = Color(0xFF29583B)
    val EmeraldPillInk = Color(0xFF43C176)

    val VioletBadgeFill = Color(0xFF6D46C4)
    val VioletBadgeInk = Color(0xFFD6C4F3)
    val VioletSoftFill = Color(0x386D46C4)

    val AmberInk = Color(0xFFE5B567)
    val AmberPillFill = Color(0xFF2C2314)
    val AmberPillBorder = Color(0xFF4E3D1E)

    val RosePillFill = Color(0xFF2C181C)
    val RosePillBorder = Color(0xFF522931)
    val CyanInk = Color(0xFF17D3E8)

    val TextPrimary = Color(0xFFF0F6FC)
    val MutedInk = Color(0xFF8C8C94)
    val DimInk = Color(0xFF707078)

    val ApprovalCardBackground = Color(0xFF1D1D21)
    val ApprovalCardBorder = Color(0xFF343439)
    val ApprovalSecondaryFill = Color(0xFF18181B)
    val ApprovalSecondaryBorder = Color(0xFF313136)
    val ApprovalOptionSurface = Color(0xFF161619)

    val ComposerPillFill = Color(0xFF1C1C1F)
    val ComposerPillBorder = Color(0xFF343438)
    val ComposerPlaceholder = Color(0xFF8A8A92)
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
