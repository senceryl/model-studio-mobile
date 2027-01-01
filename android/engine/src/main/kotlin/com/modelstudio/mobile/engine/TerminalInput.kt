package com.modelstudio.mobile.terminal

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Decodes arbitrary PTY read boundaries. Ignore all OSC/DCS, including clipboard commands. */
internal class TerminalInput(
    private val character: (Int) -> Unit,
    private val escape: (Char) -> Unit,
    private val csi: (Char, List<Int>, Boolean) -> Unit,
) {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private val fragment = ByteBuffer.allocate(8192)
    private val chars = CharBuffer.allocate(8192)
    private enum class State { TEXT, ESC, CSI, SKIP, STRING, TERMINATOR }
    private var state = State.TEXT
    private val parameters = StringBuilder(64)

    fun feed(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val n = minOf(data.size - offset, fragment.remaining())
            fragment.put(data, offset, n)
            fragment.flip()
            decoder.decode(fragment, chars, false)
            fragment.compact()
            offset += n
            chars.flip()
            while (chars.hasRemaining()) {
                val code = Character.codePointAt(chars, 0)
                chars.position(chars.position() + Character.charCount(code))
                accept(code)
            }
            chars.clear()
        }
    }

    private fun accept(code: Int) {
        val ch = code.toChar()
        state = when (state) {
            State.TEXT -> if (code == 27) State.ESC else {
                if (code != 0 && code != 127) character(code)
                State.TEXT
            }
            State.ESC -> handleEscape(ch)
            State.CSI -> handleSequence(ch)
            State.SKIP -> State.TEXT
            State.STRING -> when (code) {
                7 -> State.TEXT
                27 -> State.TERMINATOR
                else -> State.STRING
            }
            State.TERMINATOR -> if (ch == '\\') State.TEXT else State.STRING
        }
    }

    private fun handleEscape(ch: Char) = when (ch) {
        '[' -> { parameters.clear(); State.CSI }
        ']', 'P', '^', '_', 'X' -> State.STRING
        '(', ')', '*', '+', '#', '%' -> State.SKIP
        else -> { escape(ch); State.TEXT }
    }

    private fun handleSequence(ch: Char): State {
        if (ch == '\u001b') return State.ESC
        if (ch in '@'..'~') {
            val raw = parameters.toString()
            val params = raw.removePrefix("?").split(';').map { (it.toIntOrNull() ?: 0).coerceIn(0, 10000) }
            csi(ch, params, raw.startsWith('?'))
            return State.TEXT
        }
        if (parameters.length < 128) parameters.append(ch)
        return State.CSI
    }
}
