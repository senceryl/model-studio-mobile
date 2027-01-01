package com.modelstudio.mobile

import com.modelstudio.mobile.data.QueuedPromptItem
import com.modelstudio.mobile.engine.QueueJournal
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.viewmodel.QueueController
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineIntegrationTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun interruptedTurnSurvivesAndRequiresAnExplicitClaim() = runTest {
        val journal = QueueJournal(root.root.resolve("queue"))
        val io = StandardTestDispatcher(testScheduler)
        val visible = mutableMapOf<String, List<QueuedPromptItem>>()
        fun controller() = QueueController(backgroundScope, journal, { ws, items -> visible[ws] = items },
            { fail(it) }, io)
        val first = controller()
        testScheduler.runCurrent()
        repeat(3) {
            assertTrue(first.enqueue("a", QueuedPromptItem("$it","hello",providerId="codex",sessionId="s")))
        }
        assertTrue(first.checkpoint())
        assertNotNull(first.claim("a","codex","s",null))
        assertEquals(2, visible.getValue("a").size)
        assertEquals(3, journal.read().getValue("a").size)
        val restored = controller()
        testScheduler.runCurrent()
        assertNull(restored.claim("a","codex","s",null))
        assertNull(restored.claim("a","codex","different","0"))
        assertNotNull(restored.claim("a","codex","s","0"))
        restored.settle("a",true)
        assertTrue(restored.checkpoint())
        assertEquals(listOf("1","2"),journal.read().getValue("a").map { it.id })
        assertNull(restored.claim("a","codex","s",null))
    }

    @Test fun corruptedJournalIsPreserved() = runTest {
        val file = root.newFile().apply { writeText("{") }
        val warnings = mutableListOf<String>()
        val controller = QueueController(backgroundScope, QueueJournal(file), { _, _ -> fail() },
            { warnings.add(it) }, StandardTestDispatcher(testScheduler))
        testScheduler.runCurrent()
        assertFalse(controller.enqueue("a",QueuedPromptItem("1","test",providerId="agy")))
        assertFalse(controller.checkpoint())
        assertTrue(warnings.isNotEmpty())
        assertEquals("{",file.readText())
    }

    @Test fun teamRequestsPreferExplicitModelThenProfileThenCatalog() {
        val router = TeamModelRouter(emptyList(),"agy","A",
            listOf(ProviderModelItem("one","First"), ProviderModelItem("two","Second")),
            emptyList(), mapOf(Agent.CODEX to "high"))
        assertEquals("one" to "First",router.route(Agent.CODEX,Profile(),"",""))
        assertEquals("two" to "Second",router.route(Agent.CODEX,Profile(model="two"),"",""))
        assertEquals("custom" to "custom",router.route(Agent.CODEX,Profile(model="two"),"custom",""))
        assertEquals("high",router.effort(Agent.CODEX))
    }
}
