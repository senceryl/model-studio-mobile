package com.modelstudio.mobile

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.QuotaAndModelsResponse
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.ui.chat.ReadAloud
import com.modelstudio.mobile.ui.models.ModelPicker
import com.modelstudio.mobile.ui.studio.UnifiedCliTerminalOverlay
import com.modelstudio.mobile.ui.theme.StudioTheme
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.StudioContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w420dp-h940dp")
class ModelPickerAndVoiceWorkflowTest {
    @get:Rule
    val ui = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun modelPickerOpensOrganizedProviderViewAndFiltersGroupedFamilies() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            val originalProvider = vm.uiState.value.activeProvider
            var closed = 0
            val state = IdeUiState(
                activeProvider = ActiveProvider.AGY,
                authenticated = true,
                quota = QuotaAndModelsResponse(
                    models = listOf(
                        ModelQuotaItem("gemini-3.1-pro-low", "Gemini 3.1 Pro (Low)", remainingFraction = 0.8),
                        ModelQuotaItem("gemini-3.1-pro-high", "Gemini 3.1 Pro (High)", remainingFraction = 0.8),
                    ),
                ),
                codexModels = LiveModelParsers.FALLBACK_CODEX_MODELS,
            )
            ui.setContent {
                StudioTheme("light") {
                    ModelPicker(viewModel = vm, state = state, onClose = { closed++ })
                }
            }

            ui.onNodeWithTag("model-picker-sheet").assertIsDisplayed()
            // Grouped card collapses Low & High into a single organized family card ("Gemini 3.1 Pro")
            ui.onNodeWithText("Gemini 3.1 Pro").assertExists()

            // Browsing another provider tab must not silently mutate the active provider
            ui.onNodeWithTag("model-picker-provider-codex").performClick()
            ui.onNodeWithText("OpenAI Codex").assertExists()
            ui.runOnIdle { assertEquals(originalProvider, vm.uiState.value.activeProvider) }

            // Search filters cleanly across grouped families
            ui.onNodeWithTag("model-picker-search").performTextInput("5.4")
            ui.onNodeWithText("GPT-5.4").assertExists()

            ui.onNodeWithTag("model-picker-search").performTextInput("ZZZ_NO_MATCH")
            ui.onNodeWithText(uiText("Sonuç bulunamadı")).assertExists()
            assertEquals(0, closed)
        } finally {
            graph.controlServer.stop()
        }
    }

    @Test
    fun cliTerminalOverlayShowsQuickLoginBannerAndCopiesOrOpensAuthUrl() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            val openedUrls = mutableListOf<String>()
            ui.runOnIdle {
                vm.studio.console = "Visit https://auth.openai.com/device and enter ABCD-1234"
                vm.studio.detectedAuthUrl = "https://auth.openai.com/device"
                vm.studio.detectedAuthCode = "ABCD-1234"
            }
            ui.setContent {
                StudioTheme("dark") {
                    UnifiedCliTerminalOverlay(vm.studio) { openedUrls += it }
                }
            }
            ui.onNodeWithText(uiText("Hızlı Giriş Yardımı")).assertIsDisplayed()
            ui.onNodeWithText(uiText("Cihaz Kodu: {0}", "ABCD-1234")).assertIsDisplayed()
            ui.onNodeWithText(uiText("Tarayıcıda Aç")).performClick()
            ui.runOnIdle { assertEquals(listOf("https://auth.openai.com/device"), openedUrls) }
            ui.onNodeWithText(uiText("Kodu Kopyala")).performClick()
            assertTrue(ui.onAllNodesWithText(uiText("{0} kopyalandı ✓", uiText("Cihaz kodu"))).fetchSemanticsNodes().isNotEmpty())
        } finally {
            graph.controlServer.stop()
        }
    }

    @Test
    fun readAloudButtonDisplaysControlLabel() {
        ui.setContent {
            StudioTheme("light") {
                ReadAloud("Merhaba Model Studio", key = "msg-test-1")
            }
        }
        ui.onNodeWithText(uiText("Sesli oku")).assertIsDisplayed()
    }
}
