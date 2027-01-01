package com.modelstudio.mobile.engine

import com.modelstudio.mobile.data.QueuedPromptItem
import org.junit.Assert.*
import org.junit.Test

class TurnEngineTest {
    @Test fun staleAttemptsCannotPublishOrClose() {
        val engine = TurnEngine<String,Attempt<String>>(::Attempt)
        val a = engine.begin("p","any","first")!!
        val b = engine.begin("q","any","other")!!
        assertTrue(engine.cancel("p"))
        assertEquals(Phase.CANCELLED,a.outcome(true))
        assertTrue(engine.end("p",a))
        val next = engine.begin("p","any","first")!!
        assertFalse(engine.accepts("p","any","first",a.key))
        assertFalse(engine.end("p",a))
        assertTrue(engine.accepts("q","any","other",b.key))
        next.session = "second"
        assertTrue(engine.accepts("p","any","second",next.key))
        next.delegating = true
        assertFalse(engine.accepts("p","any","second",next.key))
    }
    @Test fun bindOnlyMatchingQueuedTurns() {
        val q = PromptQueue()
        val a = QueuedPromptItem("a","text",providerId="p",sessionId="draft")
        assertTrue(q.add("w",a))
        assertTrue(q.add("w",a.copy(id="b",providerId="q")))
        q.rebind("w","p","draft","live")
        assertEquals(listOf("live","draft"), q.visible("w").map { it.sessionId })
        assertNull(PromptQueue(q.snapshot()).claim("w","p","live"))
    }
    @Test fun preserveNumericOrder() {
        assertEquals(0, CatalogMatch.score("Orbit 3.2","vendor/orbit-2-3","Orbit 2.3",false))
        assertTrue(CatalogMatch.score("Orbit 2.3","vendor/orbit-2-3","Orbit 2.3",false)>0)
    }
}
