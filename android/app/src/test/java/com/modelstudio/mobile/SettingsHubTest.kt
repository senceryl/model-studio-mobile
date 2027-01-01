package com.modelstudio.mobile

import com.modelstudio.mobile.ui.settings.PreferencesPage
import org.junit.Assert.*
import org.junit.Test

class SettingsHubTest {
    @Test fun searchFindsToolsUsingTheirNames() {
        for ((word, target) in mapOf(
            "ubuntu" to PreferencesPage.ENVIRONMENT,
            "MCP" to PreferencesPage.EXTENSIONS,
            "token" to PreferencesPage.APPEARANCE,
            "Shizuku" to PreferencesPage.PERMISSIONS,
            "WakeLock" to PreferencesPage.POWER,
            "sandbox" to PreferencesPage.PRIVACY,
            "cron" to PreferencesPage.AUTOMATIONS,
        )) assertTrue(word, target.matches(word))
    }

    @Test fun categoriesHaveDistinctTitlesAndContent() {
        val pages = PreferencesPage.entries
        assertEquals(13, pages.size)
        assertEquals(pages.size, pages.map { it.title }.distinct().size)
        assertEquals(5, pages.count { it.device })
        assertTrue(pages.all { it.matches(" ") && it.hint.isNotBlank() })
    }
}
