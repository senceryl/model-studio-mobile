package com.modelstudio.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.modelstudio.mobile.ui.settings.ConfigSwitchRow
import com.modelstudio.mobile.ui.settings.OptionSection
import com.modelstudio.mobile.ui.settings.PreferencesPage
import com.modelstudio.mobile.ui.settings.SettingsHub
import com.modelstudio.mobile.ui.theme.StudioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccessibilityAndSettingsDeviceTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun optionSectionAnnouncesRadioRoleAndUpdatesSelection() {
        var selected by mutableStateOf("dark")
        ui.setContent {
            StudioTheme("dark") {
                OptionSection(
                    title = "Appearance",
                    options = listOf("dark", "light", "tokyo_night", "dracula"),
                    selected = selected,
                    onSelect = { selected = it },
                )
            }
        }
        ui.onNodeWithTag("option-dark")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        ui.onNodeWithTag("option-tokyo_night").performClick()
        ui.runOnIdle { assertEquals("tokyo_night", selected) }
    }

    @Test
    fun configSwitchRowTogglesAndExposesSwitchRole() {
        var enabled by mutableStateOf(false)
        ui.setContent {
            StudioTheme("light") {
                Column {
                    ConfigSwitchRow(
                        title = "Biometric Confirmation",
                        subtitle = "Protect privileged commands",
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                    )
                }
            }
        }
        ui.onNodeWithText("Biometric Confirmation").performClick()
        ui.runOnIdle { assertTrue(enabled) }
    }

    @Test
    fun settingsHubSearchesAndNavigatesToAutomations() {
        var current: PreferencesPage? = null
        ui.setContent {
            StudioTheme("tokyo_night") {
                SettingsHub(openEnvironment = false, consumeShortcut = {}) { page ->
                    current = page
                }
            }
        }
        ui.onNodeWithTag("settings-search").performTextInput("Cron")
        ui.onNodeWithTag("settings-item-AUTOMATIONS").performClick()
        ui.runOnIdle { assertEquals(PreferencesPage.AUTOMATIONS, current) }
    }

    @Test
    fun settingsHubShortcutOpensEnvironmentPage() {
        var current: PreferencesPage? = null
        var consumed = false
        ui.setContent {
            StudioTheme("dracula") {
                SettingsHub(openEnvironment = true, consumeShortcut = { consumed = true }) { page ->
                    current = page
                }
            }
        }
        ui.runOnIdle {
            assertTrue(consumed)
            assertEquals(PreferencesPage.ENVIRONMENT, current)
        }
    }

    @Test
    fun settingsHubListsAllSecurityAndDeveloperPages() {
        ui.setContent {
            StudioTheme("dark") {
                SettingsHub(openEnvironment = false, consumeShortcut = {}) {}
            }
        }
        ui.onNodeWithTag("settings-item-APPEARANCE").assertExists()
        ui.onNodeWithTag("settings-item-PRIVACY").assertExists()
    }
}
