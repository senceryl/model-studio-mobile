package com.modelstudio.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.modelstudio.mobile.data.ConfigOptionsMeta
import com.modelstudio.mobile.ui.theme.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioThemeTest {
    private fun readable(foreground: Color, background: Color) {
        val a = foreground.luminance()
        val b = background.luminance()
        val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue("Contrast of $foreground on $background was $contrast", contrast >= 4.5f)
    }

    @Test fun appearanceOnlyOffersNewPaletteModes() {
        assertEquals(listOf("system", "dark", "light", "tokyo_night", "dracula"), ConfigOptionsMeta().colorScheme)
    }

    @Test fun navigationAndTextContrast() {
        for (scheme in listOf(IdeLightScheme, IdeDarkScheme, IdeTokyoNightScheme, IdeDraculaScheme)) with(scheme) {
            readable(onPrimary, primary)
            readable(primary, background)
            readable(onSurfaceVariant, surfaceContainerHigh)
            readable(onPrimaryContainer, primaryContainer)
            readable(onSecondaryContainer, secondaryContainer)
            readable(onSurface, surface)
            readable(error, surface)
        }
    }

    @Test fun diffAndChatContrast() {
        for ((scheme, palette) in listOf(
            IdeLightScheme to LightSemanticPalette,
            IdeDarkScheme to DarkSemanticPalette,
            IdeTokyoNightScheme to TokyoNightSemanticPalette,
            IdeDraculaScheme to DraculaSemanticPalette,
        )) {
            readable(palette.diffAddText, palette.diffAddBg.compositeOver(scheme.surfaceContainerLow))
            readable(palette.diffDelText, palette.diffDelBg.compositeOver(scheme.surfaceContainerLow))
            readable(scheme.onSurface, palette.composerBg)
            readable(scheme.onSurface, palette.userBubbleBg)
            readable(scheme.onSurfaceVariant, palette.composerBg)
        }
    }
}
