package com.modelstudio.mobile.terminal

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class TerminalBufferTest {
    private val terminal = TerminalBuffer(3, 12, 2)
    private fun write(s: String) = terminal.feed(s.replace("§", "\u001b").toByteArray())
    private fun text() = terminal.snapshot().text()

    @Test fun turkishAndWideGlyphsSurviveByteBoundaries() {
        "Çığüşİ中😊e\u0301".toByteArray().forEach { terminal.feed(byteArrayOf(it)) }
        assertEquals("Çığüşİ中😊e\u0301", text())
        assertEquals(11, terminal.snapshot().caretColumn)
    }

    @Test fun splitEscapeAndRgbAttributes() {
        write("§[38;2;12;34;")
        write("56;48;5;196;1;4mX§[0mY")
        val cells = terminal.snapshot().lines.first()
        assertEquals(Ink(0x0c2238, 0xff0000, true, true), cells[0].ink)
        assertEquals(Ink(), cells[1].ink)
    }

    @Test fun noOscDcsOrClipboardCommandsBecomeInput() {
        write("1§]52;c;test\u00072§Ppayload§")
        write("\\3§]0;title§\\4")
        assertEquals("1234", text())
    }

    @Test fun savingCursorAndOverwritingProgress() {
        write("First row\r\n0%§7§[3;4Hgo§8\r100%")
        assertEquals("First row\n100%\n   go", text())
        write("\r§[J")
        assertEquals("First row", text())
    }

    @Test fun resizingAndScrollingKeepMostRecentScreenAndBoundHistory() {
        write("1\r\n2\r\n3\r\n4\r\n5\r\n6")
        assertEquals(2, terminal.snapshot().history)
        assertEquals("2\n3\n4", terminal.snapshot(20).text())
        terminal.resize(2, 8)
        assertEquals("5\n6", text())
        terminal.resize(4, 12)
        assertEquals("3\n4\n5\n6", text())
        write("§[3J")
        assertEquals(0, terminal.snapshot().history)
    }

    @Test fun alternateScreenPreservesPrimaryAndCursorModes() {
        write("keep§[?1049h§[?25l§[?1h§[?2004halt")
        assertEquals("alt", text())
        assertTrue(terminal.bracketedPaste && terminal.applicationCursor)
        assertEquals(-1, terminal.snapshot().caretRow)
        terminal.resize(4, 15)
        write("§[?1049l§[?25h!")
        assertEquals("keep!", text())
        assertEquals(0, terminal.snapshot().caretRow)
    }

    @Test fun insertDeleteAndEraseRespectColumns() {
        write("abcd§[2D§[2@XY")
        assertEquals("abXYcd", text())
        write("§[2D§[2P§[1X")
        assertEquals("ab d", text())
        write("\r§[K")
        assertEquals("", text())
    }

    @Test fun marginsPreserveHeaderAndNeverPolluteHistory() {
        write("hdr\r\na\r\nb§[2;3r§[3;1H\nc")
        assertEquals("hdr\nb\nc", text())
        assertEquals(0, terminal.snapshot().history)
        write("§[2;1H§Mnew")
        assertEquals("hdr\nnew\nb", text())
    }

    @Test fun backspaceTabsWrapAndNoWrap() {
        write("A\tB\bC")
        assertEquals("A       C", text())
        write("defgz")
        assertEquals("A       Cdef\ngz", text())
        write("§[?7l§[2;12Habc")
        assertEquals("A       Cdef\ngz         c", text())
    }

    @Test fun fragmentedMalformedOutputAndRandomResizesStayBounded() {
        val rng = Random(132)
        repeat(150) {
            terminal.resize(rng.nextInt(-4, 10), rng.nextInt(-5, 100))
            terminal.feed(rng.nextBytes(1024))
            write("§[9999999999999;0H§[9999M§[38;2m")
            val frame = terminal.snapshot()
            assertTrue(frame.history <= 2)
            assertTrue(frame.caretColumn in frame.lines.first().indices)
            assertTrue(frame.caretRow in -1 until frame.lines.size)
        }
        write("§\\§cok")
        assertEquals("ok", text())
    }
}
