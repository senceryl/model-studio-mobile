package com.antigravity.mobile.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val IdeDarkScheme = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF0A192F),
    primaryContainer = Color(0xFF1A3354),
    onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = Color(0xFFC4B5FD),
    onSecondary = Color(0xFF1E1038),
    secondaryContainer = Color(0xFF282240),
    onSecondaryContainer = Color(0xFFEDE9FE),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF052E16),
    background = Color(0xFF0D0F14),
    onBackground = Color(0xFFE8ECF4),
    surface = Color(0xFF141720),
    onSurface = Color(0xFFE8ECF4),
    surfaceVariant = Color(0xFF1D2230),
    onSurfaceVariant = Color(0xFF9AA4B8),
    surfaceContainerLowest = Color(0xFF0A0C10),
    surfaceContainerLow = Color(0xFF12151D),
    surfaceContainer = Color(0xFF181C26),
    surfaceContainerHigh = Color(0xFF1F2432),
    surfaceContainerHighest = Color(0xFF272D3E),
    outline = Color(0xFF323A4E),
    outlineVariant = Color(0xFF242A3A),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF451A1A),
    onErrorContainer = Color(0xFFFEE2E2),
)

val TokyoNightScheme = darkColorScheme(
    primary = Color(0xFF7AA2F7),
    onPrimary = Color(0xFF0F1424),
    primaryContainer = Color(0xFF223055),
    onPrimaryContainer = Color(0xFFDCE8FF),
    secondary = Color(0xFFBB9AF7),
    onSecondary = Color(0xFF1D1330),
    secondaryContainer = Color(0xFF2D2448),
    onSecondaryContainer = Color(0xFFEDE2FF),
    tertiary = Color(0xFF9ECE6A),
    onTertiary = Color(0xFF122108),
    background = Color(0xFF1A1B26),
    onBackground = Color(0xFFC0CAF5),
    surface = Color(0xFF1F2335),
    onSurface = Color(0xFFC0CAF5),
    surfaceVariant = Color(0xFF24283B),
    onSurfaceVariant = Color(0xFF9AA5CE),
    surfaceContainerLowest = Color(0xFF15161E),
    surfaceContainerLow = Color(0xFF1D202F),
    surfaceContainer = Color(0xFF23273A),
    surfaceContainerHigh = Color(0xFF292E42),
    surfaceContainerHighest = Color(0xFF323850),
    outline = Color(0xFF414868),
    outlineVariant = Color(0xFF2F354F),
    error = Color(0xFFF7768E),
    errorContainer = Color(0xFF471B26),
    onErrorContainer = Color(0xFFFFD9E0),
)

val DraculaScheme = darkColorScheme(
    primary = Color(0xFFBD93F9),
    onPrimary = Color(0xFF1F1433),
    primaryContainer = Color(0xFF382757),
    onPrimaryContainer = Color(0xFFF0E4FF),
    secondary = Color(0xFFFF79C6),
    onSecondary = Color(0xFF330F24),
    secondaryContainer = Color(0xFF47203A),
    onSecondaryContainer = Color(0xFFFFD8EE),
    tertiary = Color(0xFF50FA7B),
    onTertiary = Color(0xFF0A2B14),
    background = Color(0xFF1E1F29),
    onBackground = Color(0xFFF8F8F2),
    surface = Color(0xFF242634),
    onSurface = Color(0xFFF8F8F2),
    surfaceVariant = Color(0xFF2D3042),
    onSurfaceVariant = Color(0xFFB4BBD6),
    surfaceContainerLowest = Color(0xFF191A23),
    surfaceContainerLow = Color(0xFF21222E),
    surfaceContainer = Color(0xFF282A36),
    surfaceContainerHigh = Color(0xFF313445),
    surfaceContainerHighest = Color(0xFF3C4056),
    outline = Color(0xFF4E5470),
    outlineVariant = Color(0xFF383C52),
    error = Color(0xFFFF5555),
    errorContainer = Color(0xFF4A1919),
    onErrorContainer = Color(0xFFFFDADA),
)

val IdeLightScheme = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF6D28D9),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF2E1065),
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF2F7),
    onSurfaceVariant = Color(0xFF4B5563),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE7EDF5),
    surfaceContainerHighest = Color(0xFFDCE4EF),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

@Immutable
data class SemanticPalette(
    val diffAddBg: Color,
    val diffAddText: Color,
    val diffDelBg: Color,
    val diffDelText: Color,
    val codeSurface: Color,
    val codeHeader: Color,
    val inlineCodeBg: Color,
    val thinkingBg: Color,
    val thinkingBorder: Color,
    val userBubbleBg: Color,
    val composerBg: Color,
    val quotaHigh: Color,
    val quotaMid: Color,
    val quotaLow: Color,
)

private val DarkSemanticPalette = SemanticPalette(
    diffAddBg = Color(0x2622C55E),
    diffAddText = Color(0xFF4ADE80),
    diffDelBg = Color(0x26EF4444),
    diffDelText = Color(0xFFF87171),
    codeSurface = Color(0xFF0A0D14),
    codeHeader = Color(0xFF171B26),
    inlineCodeBg = Color(0xFF23293A),
    thinkingBg = Color(0xFF151925),
    thinkingBorder = Color(0xFF2A3248),
    userBubbleBg = Color(0xFF1E293B),
    composerBg = Color(0xFF1A1E2B),
    quotaHigh = Color(0xFF34D399),
    quotaMid = Color(0xFFFBBF24),
    quotaLow = Color(0xFFF87171),
)

private val LightSemanticPalette = SemanticPalette(
    diffAddBg = Color(0x1F16A34A),
    diffAddText = Color(0xFF15803D),
    diffDelBg = Color(0x1FDC2626),
    diffDelText = Color(0xFFB91C1C),
    codeSurface = Color(0xFF111827),
    codeHeader = Color(0xFF1F2937),
    inlineCodeBg = Color(0xFFE2E8F0),
    thinkingBg = Color(0xFFF1F5F9),
    thinkingBorder = Color(0xFFCBD5E1),
    userBubbleBg = Color(0xFFDBEAFE),
    composerBg = Color(0xFFFFFFFF),
    quotaHigh = Color(0xFF059669),
    quotaMid = Color(0xFFD97706),
    quotaLow = Color(0xFFDC2626),
)

val LocalSemanticPalette = staticCompositionLocalOf { DarkSemanticPalette }

object IdeSemanticColors {
    val DiffAddBg: Color @Composable get() = LocalSemanticPalette.current.diffAddBg
    val DiffAddText: Color @Composable get() = LocalSemanticPalette.current.diffAddText
    val DiffDelBg: Color @Composable get() = LocalSemanticPalette.current.diffDelBg
    val DiffDelText: Color @Composable get() = LocalSemanticPalette.current.diffDelText
    val CodeSurface: Color @Composable get() = LocalSemanticPalette.current.codeSurface
    val CodeHeader: Color @Composable get() = LocalSemanticPalette.current.codeHeader
    val InlineCodeBg: Color @Composable get() = LocalSemanticPalette.current.inlineCodeBg
    val ThinkingBg: Color @Composable get() = LocalSemanticPalette.current.thinkingBg
    val ThinkingBorder: Color @Composable get() = LocalSemanticPalette.current.thinkingBorder
    val UserBubbleBg: Color @Composable get() = LocalSemanticPalette.current.userBubbleBg
    val ComposerBg: Color @Composable get() = LocalSemanticPalette.current.composerBg
    val QuotaHigh: Color @Composable get() = LocalSemanticPalette.current.quotaHigh
    val QuotaMid: Color @Composable get() = LocalSemanticPalette.current.quotaMid
    val QuotaLow: Color @Composable get() = LocalSemanticPalette.current.quotaLow
}

@Composable
fun AntigravityTheme(
    colorSchemeName: String = "dark",
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val normalized = colorSchemeName.trim().lowercase()
    val useDark = when (normalized) {
        "light" -> false
        "dark", "tokyo night", "dracula" -> true
        else -> systemDark
    }
    val scheme = when {
        normalized == "tokyo night" -> TokyoNightScheme
        normalized == "dracula" -> DraculaScheme
        normalized == "light" -> IdeLightScheme
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (useDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        useDark -> IdeDarkScheme
        else -> IdeLightScheme
    }
    val semantic = if (useDark) DarkSemanticPalette else LightSemanticPalette
    CompositionLocalProvider(LocalSemanticPalette provides semantic) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
