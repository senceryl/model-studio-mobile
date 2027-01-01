package com.modelstudio.mobile

import androidx.compose.material3.ColorScheme
import com.modelstudio.mobile.ui.theme.IdeDarkScheme
import com.modelstudio.mobile.ui.theme.IdeDraculaScheme
import com.modelstudio.mobile.ui.theme.IdeLightScheme
import com.modelstudio.mobile.ui.theme.IdeTokyoNightScheme
import com.modelstudio.mobile.ui.theme.WcagContrast
import com.modelstudio.mobile.ui.theme.resolveThemePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastAndI18nTest {
    private fun assertWcagAa(themeName: String, scheme: ColorScheme) {
        val pairs = listOf(
            "onBackground/background" to (scheme.onBackground to scheme.background),
            "onSurface/surface" to (scheme.onSurface to scheme.surface),
            "onSurfaceVariant/surface" to (scheme.onSurfaceVariant to scheme.surface),
            "onPrimary/primary" to (scheme.onPrimary to scheme.primary),
            "onPrimaryContainer/primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "onSecondary/secondary" to (scheme.onSecondary to scheme.secondary),
            "onSecondaryContainer/secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "onTertiary/tertiary" to (scheme.onTertiary to scheme.tertiary),
            "onErrorContainer/errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
        )
        for ((label, colors) in pairs) {
            val ratio = WcagContrast.ratio(colors.first, colors.second)
            assertTrue(
                "$themeName $label contrast ratio ${"%.2f".format(ratio)} < 4.5 (WCAG AA)",
                ratio >= 4.5,
            )
        }
    }

    @Test
    fun allFourThemesMeetWcagAaTextContrast() {
        assertWcagAa("Dark", IdeDarkScheme)
        assertWcagAa("Light", IdeLightScheme)
        assertWcagAa("TokyoNight", IdeTokyoNightScheme)
        assertWcagAa("Dracula", IdeDraculaScheme)
    }

    @Test
    fun resolveThemePairSelectsExpectedScheme() {
        assertEquals(IdeLightScheme, resolveThemePair("light", systemDark = true).first)
        assertEquals(IdeDarkScheme, resolveThemePair("dark", systemDark = false).first)
        assertEquals(IdeTokyoNightScheme, resolveThemePair("tokyo_night", systemDark = false).first)
        assertEquals(IdeDraculaScheme, resolveThemePair("dracula", systemDark = false).first)
        assertEquals(IdeDarkScheme, resolveThemePair("system", systemDark = true).first)
        assertEquals(IdeLightScheme, resolveThemePair("system", systemDark = false).first)
    }

    @Test
    fun i18nLanguageResolutionAndSlotFormattingWork() {
        assertEquals("en", UiLanguage.resolve(null, "fr"))
        assertEquals("tr", UiLanguage.resolve(null, "tr"))
        assertEquals("zh", UiLanguage.resolve("zh", "en"))
        assertEquals("Hello 3 files", renderUi("Hello {0} {1}", arrayOf<Any>(3, "files")))
        assertEquals("Keep {9}", renderUi("Keep {9}", arrayOf<Any>("only-zero")))
        val parsed = parseCatalog("""{"Merhaba":"Hello","ignored":123}""")
        assertEquals(mapOf("Merhaba" to "Hello"), parsed)
    }
}
