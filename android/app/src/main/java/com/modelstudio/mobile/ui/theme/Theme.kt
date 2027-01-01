package com.modelstudio.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.pow

val IdeDarkScheme = darkColorScheme(
    primary = Color(0xFFFF864A),
    onPrimary = Color(0xFF281204),
    primaryContainer = Color(0xFF542C1B),
    onPrimaryContainer = Color(0xFFFFE3D1),
    secondary = Color(0xFFEBC1A5),
    onSecondary = Color(0xFF321F13),
    secondaryContainer = Color(0xFF3D322B),
    onSecondaryContainer = Color(0xFFFFE9D9),
    tertiary = Color(0xFF91D8B0),
    onTertiary = Color(0xFF092F20),
    background = Color(0xFF121211),
    onBackground = Color(0xFFF6F4ED),
    surface = Color(0xFF171715),
    onSurface = Color(0xFFF6F4ED),
    surfaceVariant = Color(0xFF2C2B28),
    onSurfaceVariant = Color(0xFFC2BEB5),
    surfaceContainerLowest = Color(0xFF0D0D0C),
    surfaceContainerLow = Color(0xFF1C1C1A),
    surfaceContainer = Color(0xFF222220),
    surfaceContainerHigh = Color(0xFF2A2926),
    surfaceContainerHighest = Color(0xFF363532),
    outline = Color(0xFF8F8A82),
    outlineVariant = Color(0xFF393834),
    error = Color(0xFFFF9691),
    errorContainer = Color(0xFF551E20),
    onErrorContainer = Color(0xFFFFE2DF),
)

val IdeLightScheme = lightColorScheme(
    primary = Color(0xFFA63800),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCA),
    onPrimaryContainer = Color(0xFF3C1300),
    secondary = Color(0xFF74533F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF0E4D9),
    onSecondaryContainer = Color(0xFF302319),
    tertiary = Color(0xFF206846),
    onTertiary = Color.White,
    background = Color(0xFFFAF9F5),
    onBackground = Color(0xFF201F1C),
    surface = Color(0xFFFFFEF9),
    onSurface = Color(0xFF201F1C),
    surfaceVariant = Color(0xFFEEEBE5),
    onSurfaceVariant = Color(0xFF56534D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F4EF),
    surfaceContainer = Color(0xFFF1EFE8),
    surfaceContainerHigh = Color(0xFFEAE7DF),
    surfaceContainerHighest = Color(0xFFE1DED6),
    outline = Color(0xFF79756D),
    outlineVariant = Color(0xFFDAD6CD),
    error = Color(0xFFB1262B),
    errorContainer = Color(0xFFFFDAD9),
    onErrorContainer = Color(0xFF670007),
)

val IdeTokyoNightScheme = darkColorScheme(
    primary = Color(0xFF7AA2F7),
    onPrimary = Color(0xFF0F1830),
    primaryContainer = Color(0xFF283457),
    onPrimaryContainer = Color(0xFFDDE7FF),
    secondary = Color(0xFFBB9AF7),
    onSecondary = Color(0xFF211338),
    secondaryContainer = Color(0xFF33294B),
    onSecondaryContainer = Color(0xFFEDE4FF),
    tertiary = Color(0xFF9ECE6A),
    onTertiary = Color(0xFF19280B),
    background = Color(0xFF16161E),
    onBackground = Color(0xFFDCE4FF),
    surface = Color(0xFF1A1B26),
    onSurface = Color(0xFFDCE4FF),
    surfaceVariant = Color(0xFF292E42),
    onSurfaceVariant = Color(0xFFA9B1D6),
    surfaceContainerLowest = Color(0xFF11121A),
    surfaceContainerLow = Color(0xFF1F2335),
    surfaceContainer = Color(0xFF24283B),
    surfaceContainerHigh = Color(0xFF2B3048),
    surfaceContainerHighest = Color(0xFF363C5A),
    outline = Color(0xFF7882A8),
    outlineVariant = Color(0xFF3B4261),
    error = Color(0xFFFF8A9B),
    errorContainer = Color(0xFF561D2A),
    onErrorContainer = Color(0xFFFFDFE4),
)

val IdeDraculaScheme = darkColorScheme(
    primary = Color(0xFFBD93F9),
    onPrimary = Color(0xFF1E1038),
    primaryContainer = Color(0xFF3F2B63),
    onPrimaryContainer = Color(0xFFF0E5FF),
    secondary = Color(0xFFFF79C6),
    onSecondary = Color(0xFF380C25),
    secondaryContainer = Color(0xFF522540),
    onSecondaryContainer = Color(0xFFFFE1F2),
    tertiary = Color(0xFF50FA7B),
    onTertiary = Color(0xFF072E13),
    background = Color(0xFF21222C),
    onBackground = Color(0xFFF8F8F2),
    surface = Color(0xFF282A36),
    onSurface = Color(0xFFF8F8F2),
    surfaceVariant = Color(0xFF3A3D4E),
    onSurfaceVariant = Color(0xFFC5CCE6),
    surfaceContainerLowest = Color(0xFF191A21),
    surfaceContainerLow = Color(0xFF2C2F3E),
    surfaceContainer = Color(0xFF343746),
    surfaceContainerHigh = Color(0xFF3E4256),
    surfaceContainerHighest = Color(0xFF494D64),
    outline = Color(0xFF8C96BA),
    outlineVariant = Color(0xFF44475A),
    error = Color(0xFFFF8080),
    errorContainer = Color(0xFF5B1F24),
    onErrorContainer = Color(0xFFFFE1E1),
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

internal val DarkSemanticPalette = SemanticPalette(
    diffAddBg = Color(0x2622C55E),
    diffAddText = Color(0xFF89D4AB),
    diffDelBg = Color(0x26EF4444),
    diffDelText = Color(0xFFFF9691),
    codeSurface = Color(0xFF10100F),
    codeHeader = Color(0xFF242421),
    inlineCodeBg = Color(0xFF37352F),
    thinkingBg = Color(0xFF201F1C),
    thinkingBorder = Color(0xFF45423A),
    userBubbleBg = Color(0xFF302F2C),
    composerBg = Color(0xFF242421),
    quotaHigh = Color(0xFF89D4AB),
    quotaMid = Color(0xFFFBBF24),
    quotaLow = Color(0xFFFF9691),
)

internal val LightSemanticPalette = SemanticPalette(
    diffAddBg = Color(0x1F16A34A),
    diffAddText = Color(0xFF125A2C),
    diffDelBg = Color(0x1FDC2626),
    diffDelText = Color(0xFF9E1D1D),
    codeSurface = Color(0xFF191918),
    codeHeader = Color(0xFF302F2C),
    inlineCodeBg = Color(0xFFECE7DE),
    thinkingBg = Color(0xFFF4F2ED),
    thinkingBorder = Color(0xFFDAD6CD),
    userBubbleBg = Color(0xFFEFEAE1),
    composerBg = Color(0xFFFFFFFF),
    quotaHigh = Color(0xFF206846),
    quotaMid = Color(0xFF905300),
    quotaLow = Color(0xFFB1262B),
)

internal val TokyoNightSemanticPalette = DarkSemanticPalette.copy(
    codeSurface = Color(0xFF11121A),
    codeHeader = Color(0xFF1F2335),
    inlineCodeBg = Color(0xFF2B3048),
    thinkingBg = Color(0xFF1F2335),
    thinkingBorder = Color(0xFF3B4261),
    userBubbleBg = Color(0xFF283457),
    composerBg = Color(0xFF1F2335),
    quotaHigh = Color(0xFF9ECE6A),
    quotaMid = Color(0xFFE0AF68),
    quotaLow = Color(0xFFFF8A9B),
)

internal val DraculaSemanticPalette = DarkSemanticPalette.copy(
    codeSurface = Color(0xFF191A21),
    codeHeader = Color(0xFF2C2F3E),
    inlineCodeBg = Color(0xFF3E4256),
    thinkingBg = Color(0xFF2C2F3E),
    thinkingBorder = Color(0xFF44475A),
    userBubbleBg = Color(0xFF3F2B63),
    composerBg = Color(0xFF2C2F3E),
    quotaHigh = Color(0xFF50FA7B),
    quotaMid = Color(0xFFF1FA8C),
    quotaLow = Color(0xFFFF8080),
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

private val studioType = androidx.compose.material3.Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp, lineHeight = 24.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp, lineHeight = 21.sp),
    )
}

/**
 * Pure WCAG 2.1 relative luminance and contrast ratio calculator for automated theme contrast audits.
 */
internal object WcagContrast {
    private fun linearize(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminance(color: Color): Double =
        0.2126 * linearize(color.red) + 0.7152 * linearize(color.green) + 0.0722 * linearize(color.blue)

    fun ratio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}

internal fun resolveThemePair(colorSchemeName: String, systemDark: Boolean): Pair<ColorScheme, SemanticPalette> =
    when (colorSchemeName.trim().lowercase()) {
        "light" -> IdeLightScheme to LightSemanticPalette
        "tokyo_night", "tokyo night", "tokyonight" -> IdeTokyoNightScheme to TokyoNightSemanticPalette
        "dracula" -> IdeDraculaScheme to DraculaSemanticPalette
        "system" -> if (systemDark) IdeDarkScheme to DarkSemanticPalette else IdeLightScheme to LightSemanticPalette
        else -> IdeDarkScheme to DarkSemanticPalette
    }

@Composable
fun studioDarkMode(name: String) = when (name.trim().lowercase()) {
    "light" -> false
    "system" -> isSystemInDarkTheme()
    else -> true
}

@Composable
fun StudioTheme(colorSchemeName: String = "dark", content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val (scheme, palette) = resolveThemePair(colorSchemeName, systemDark)
    CompositionLocalProvider(LocalSemanticPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = studioType,
            content = content,
        )
    }
}
