package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.HistoryWindow
import com.modelstudio.mobile.runtime.MessageCodec
import com.modelstudio.mobile.runtime.TranscriptRange
import org.junit.Assert.*
import org.junit.Test

class HistoryWindowTest {
    @Test fun consecutiveWindowsMeetAtExclusivePositions() {
        var end = 119
        val all = mutableListOf<Int>()
        while (end > 0) {
            val window = HistoryWindow(end)
            for (position in end - 1 downTo 0) {
                if (!window.include(position, 128)) break
            }
            assertEquals(maxOf(0, end - HistoryWindow.MAX_MESSAGES), window.start)
            all.addAll(0, (window.start until end).toList())
            end = window.start
        }
        assertEquals((0 until 119).toList(), all)
    }

    @Test fun pageBudgetKeepsTheLastPairAndRejectsGaps() {
        val window = HistoryWindow(4)
        assertTrue(window.include(3, 1))
        assertTrue(window.include(2, 8 * HistoryWindow.SOFT_BYTES))
        assertFalse(window.include(1, 1))
        assertEquals(2, window.start)
        assertThrows(IllegalArgumentException::class.java) { window.include(0, 1) }
    }

    @Test fun appendAndRetryNeverTargetTheInvisiblePrefix() {
        val visible = TranscriptRange(104, 50)
        assertEquals(48, visible.appendFrom(152))
        assertEquals(152, visible.position(48))
        assertEquals(153, visible.position(visible.updateFrom(154, 49)))
        val retried = TranscriptRange(104, 52)
        assertEquals(50, retried.appendFrom(154))
        assertEquals(154, retried.position(50))
    }

    @Test fun missingHistoryAndStaleTailFailBeforeWriting() {
        val visible = TranscriptRange(104, 50)
        assertThrows(IllegalStateException::class.java) { visible.appendFrom(0) }
        assertThrows(IllegalStateException::class.java) { visible.appendFrom(104) }
        assertThrows(IllegalStateException::class.java) { visible.appendFrom(155) }
        assertThrows(IllegalStateException::class.java) { visible.updateFrom(130, 49) }
        assertThrows(IllegalArgumentException::class.java) { TranscriptRange(Int.MAX_VALUE, 1) }
    }

    @Test fun oldMessagesHaveStableIdentityWithoutPreviewDecoding() {
        val bytes = """{"role":"assistant","extra":{"id":"other"},"images":[{"base64Data":"!"}],"id":"m1"}""".encodeToByteArray()
        assertEquals("m1", MessageCodec.identity(bytes))
    }
}
