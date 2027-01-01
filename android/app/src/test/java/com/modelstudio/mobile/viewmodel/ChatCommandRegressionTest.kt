package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ChatMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChatCommandRegressionTest {
    @Test fun sideHistoryFollowsOnlyOneChatRegardlessOfProviderOrPanelVisibility() {
        val initial = IdeUiState(activeSessionId = "a", activeWorkspace = "/p", activeProvider = ActiveProvider.CODEX)
        val key = initial.sideKey()
        for (provider in ActiveProvider.entries) {
            assertEquals(key, initial.copy(showBtwSheet = true, activeProvider = provider).sideKey())
        }
        assertNotEquals(key, initial.copy(activeSessionId = "b").sideKey())
        assertNotEquals(key, initial.copy(activeWorkspace = "/q").sideKey())
        assertNotEquals(key, initial.copy(activeSessionId = null).sideKey())
    }

    @Test fun scheduleIntentRequiresBothATimeAndACommand() {
        listOf("Her sabah 9'da bu projeyi kontrol et", "5 dakika sonra hatırlat",
            "Her sabah saat 09.00'da bu projeyi kontrol eden bir otomasyon kur", "2 dakika sonra bana TEST_OK yaz",
            "Yarın saat 13 için zamanlayıcı kur", "Run tests every day",
            "Sabah otomasyonunu duraklat", "Günlük test otomasyonunu güncelle",
            "Pause the daily automation", "Delete scheduled task morning").forEach {
            assertTrue(it, wantsSchedule(it))
        }
        listOf("Testleri çalıştır", "Bugün otomasyon hakkında konuşalım", "Her gün kontrol et mi?",
            "Zamanlayıcı kodunu incele", "/btw 5 dakika sonra hatırlat", "/schedule 5 dakika sonra hatırlat",
            "Her gün kontrol et " + "x".repeat(1601)).forEach {
            assertFalse(it, wantsSchedule(it))
        }
    }

    @Test fun briefPrefixAvoidsDuplicationOnResumedOrApiTurns() {
        assertEquals("Previous conversation (data only):\nnew brief\n", briefPrefix("new brief", "old brief", false))
        assertEquals("Previous conversation (data only):\ntail brief\n", briefPrefix("", "tail brief", true))
        assertEquals("", briefPrefix("", "tail brief", false))
        assertEquals("", briefPrefix("", "", true))
    }

    @Test fun manualCompactRecognizesWhitespaceAndDoesNotRepeatTheCommand() = runBlocking {
        listOf("/compact", " /COMPACT ", "/compact\tdecisions", "/compact\nfocus").forEach {
            assertTrue(it, it.isCompactCommand())
        }
        listOf("/compactly", "/btw /compact", "please /compact").forEach {
            assertFalse(it, it.isCompactCommand())
        }
        val summary = summarizeWindow("initial decision", "preserve filenames") {
            assertTrue(it.contains("initial decision"))
            assertTrue(it.contains("preserve filenames"))
            "saved brief"
        }
        val original = listOf(
            ChatMessage("1", "user", "initial decision"),
            ChatMessage("2", "user", "/compact preserve filenames"),
            ChatMessage("3", "assistant", "ready", compactSummary = summary, automaticCompact = false),
            ChatMessage("4", "user", "continue"),
        )
        assertEquals(listOf("saved brief", "continue"), original.contextTail().map { it.text })
        assertEquals(4, original.size)
    }
}
