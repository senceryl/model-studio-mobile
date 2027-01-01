package com.modelstudio.mobile.terminal

/** State belongs to the session, so hiding the panel never loses a partial UTF-8 sequence. */
class TerminalBuffer(rows: Int = 24, columns: Int = 80, scrollback: Int = 800) {
    private val primary = TerminalGrid(rows.coerceIn(1, 160), columns.coerceIn(2, 320), scrollback.coerceIn(0, 2000))
    private var grid = primary
    private var cursor = true
    private var autoWrap = true
    private val input = TerminalInput(::character, ::escape, ::sequence)

    @Volatile var applicationCursor = false
        private set
    @Volatile var bracketedPaste = false
        private set

    @Synchronized fun feed(bytes: ByteArray) = input.feed(bytes)
    @Synchronized fun snapshot(offset: Int = 0) = grid.viewport(offset, cursor)

    @Synchronized fun resize(rows: Int, columns: Int) {
        val height = rows.coerceIn(1, 160)
        val width = columns.coerceIn(2, 320)
        primary.resize(height, width)
        if (grid !== primary) grid.resize(height, width)
    }

    private fun character(code: Int) = with(grid) {
        when (code) {
            8 -> move(col = x - 1)
            9 -> move(col = (x / 8 + 1) * 8)
            10, 11, 12 -> nextLine()
            13 -> move(col = 0)
            in 0..31 -> Unit
            else -> put(code, autoWrap)
        }
    }

    private fun escape(ch: Char) = with(grid) {
        when (ch) {
            '7' -> save()
            '8' -> restore()
            'D' -> nextLine()
            'E' -> { move(col = 0); nextLine() }
            'M' -> nextLine(true)
            'c' -> {
                grid = primary
                primary.ink = Ink()
                primary.margins(0, primary.rows - 1)
                primary.clear(2, true)
                primary.clear(3, true)
                primary.move(0, 0)
                cursor = true
                autoWrap = true
                bracketedPaste = false
                applicationCursor = false
            }
            else -> Unit
        }
    }

    private fun sequence(ch: Char, args: List<Int>, decPrivate: Boolean) {
        if (ch == 'h' || ch == 'l') {
            if (decPrivate) args.forEach { mode(it, ch == 'h') }
            return
        }
        editScreen(ch, args)
    }

    private fun editScreen(ch: Char, args: List<Int>) = with(grid) {
        val first = args.first().coerceAtLeast(1)
        val second = args.getOrNull(1) ?: 0
        when (ch) {
            'm' -> ink = ink.styled(args)
            'J', 'K' -> clear(args.first(), ch == 'J')
            'X', '@', 'P' -> edit(ch, first)
            'M', 'L' -> scroll(ch == 'M', first, true)
            'S', 'T' -> scroll(ch == 'S', first)
            'r' -> margins(first - 1, (if (second == 0) rows else second) - 1)
            's' -> save()
            'u' -> restore()
            else -> position(ch, first, second)
        }
    }

    private fun position(ch: Char, n: Int, m: Int) = with(grid) {
        when (ch) {
            'A' -> move(y - n)
            'B', 'e' -> move(y + n)
            'C', 'a' -> move(col = x + n)
            'D' -> move(col = x - n)
            'E' -> move(y + n, 0)
            'F' -> move(y - n, 0)
            'G', '\u0060' -> move(col = n - 1)
            'd' -> move(n - 1)
            'H', 'f' -> move(n - 1, m - 1)
            else -> Unit
        }
    }

    private fun mode(number: Int, on: Boolean) {
        when (number) {
            1 -> applicationCursor = on
            7 -> autoWrap = on
            25 -> cursor = on
            47, 1047, 1049 -> {
                if (on && grid === primary) grid = TerminalGrid(primary.rows, primary.columns, 0)
                if (!on) grid = primary
            }
            2004 -> bracketedPaste = on
        }
    }
}
