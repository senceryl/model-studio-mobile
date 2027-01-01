package com.modelstudio.mobile.terminal

data class TerminalCell(val text: String = " ", val ink: Ink = Ink())
data class TerminalFrame(
    val lines: List<List<TerminalCell>>,
    val caretRow: Int,
    val caretColumn: Int,
    val history: Int,
) {
    fun text(): String = lines.joinToString("\n") { line -> line.joinToString("") { it.text }.trimEnd() }.trimEnd()
}

private class TerminalHistory(private val limit: Int) {
    private val history = ArrayDeque<Array<TerminalCell>>()
    val size get() = history.size
    fun clear() = history.clear()
    fun removeLast() = history.removeLast()

    fun remember(row: Array<TerminalCell>) {
        if (limit == 0) return
        if (history.size >= limit) history.removeFirst()
        history.addLast(row)
    }

    fun viewport(visible: List<Array<TerminalCell>>, x: Int, y: Int, columns: Int, offset: Int, showCursor: Boolean): TerminalFrame {
        val scroll = offset.coerceIn(0, history.size)
        val lines = List(visible.size) { row ->
            if (row < scroll) history[history.size - scroll + row].take(columns) else visible[row - scroll].toList()
        }
        return TerminalFrame(lines, if (showCursor && scroll == 0) y else -1, x, history.size)
    }
}

internal class TerminalGrid(var rows: Int, var columns: Int, limit: Int) {
    private val history = TerminalHistory(limit)
    private val blank = TerminalCell()
    private fun line() = Array(columns) { blank }
    private val visible = MutableList(rows) { line() }
    var x = 0
    var y = 0
    var wrap = false
    var ink = blank.ink
    var saved = Triple(0, 0, ink)
    private var top = 0
    private var bottom = rows - 1

    fun resize(height: Int, width: Int) {
        if (rows == height && columns == width) return
        columns = width
        while (visible.size > height && y >= height) {
            history.remember(visible.removeAt(0))
            y--
        }
        while (visible.size > height) visible.removeAt(visible.lastIndex)
        while (visible.size < height && history.size > 0) {
            visible.add(0, history.removeLast())
            y++
        }
        while (visible.size < height) visible.add(line())
        visible.indices.forEach { i ->
            val row = visible[i]
            if (row.size != columns) visible[i] = Array(columns) { row.getOrNull(it) ?: blank }
        }
        rows = height
        top = 0
        bottom = rows - 1
        move(y, x)
    }

    fun viewport(offset: Int, showCursor: Boolean) = history.viewport(visible, x, y, columns, offset, showCursor)

    fun move(row: Int = y, col: Int = x) {
        x = col.coerceIn(0, columns - 1)
        y = row.coerceIn(0, rows - 1)
        wrap = false
    }

    fun margins(start: Int, end: Int) {
        if (start in 0 until end && end < rows) {
            top = start
            bottom = end
            move(0, 0)
        }
    }

    fun scroll(up: Boolean, count: Int = 1, insertAtCursor: Boolean = false) {
        val from = if (insertAtCursor) y else top
        if (from !in top..bottom) return
        repeat(count.coerceAtMost(bottom - from + 1)) {
            val row = visible.removeAt(if (up) from else bottom)
            if (up && from == 0 && bottom == rows - 1 && !insertAtCursor) history.remember(row)
            visible.add(if (up) bottom else from, line())
        }
    }

    fun nextLine(reverse: Boolean = false) {
        wrap = false
        if (y == (if (reverse) top else bottom)) scroll(!reverse)
        else move(y + if (reverse) -1 else 1)
    }

    fun clear(mode: Int, screen: Boolean) {
        if (mode == 3 && screen) history.clear()
        if (mode !in 0..2) return
        val start = if (screen && mode != 0) 0 else y
        val end = if (screen && mode != 1) rows - 1 else y
        val fill = TerminalCell(ink = ink)
        for (row in start..end) {
            val left = if (row == y && mode == 0) x else 0
            val right = if (row == y && mode == 1) x + 1 else columns
            visible[row].fill(fill, left, right)
        }
        wrap = false
    }

    fun edit(op: Char, count: Int) {
        val length = count.coerceAtMost(columns - x)
        val row = visible[y]
        if (op == '@') row.copyInto(row, x + length, x, columns - length)
        if (op == 'P') row.copyInto(row, x, x + length, columns)
        val start = if (op == 'P') columns - length else x
        row.fill(TerminalCell(ink = ink), start, start + length)
    }

    fun put(code: Int, autoWrap: Boolean) {
        val width = cellWidth(code)
        val glyph = String(Character.toChars(code))
        if (width == 0) {
            var at = (if (wrap) x else x - 1).coerceAtLeast(0)
            if (at > 0 && visible[y][at].text.isEmpty()) at--
            val old = visible[y][at]
            if (old.text.length < 32) visible[y][at] = old.copy(text = old.text + glyph)
            return
        }
        if (autoWrap && (wrap || x + width > columns)) {
            x = 0
            nextLine()
        }
        if (visible[y][x].text.isEmpty() && x > 0) visible[y][x - 1] = blank
        visible[y][x] = TerminalCell(glyph, ink)
        if (width == 2 && x + 1 < columns) visible[y][x + 1] = TerminalCell("", ink)
        wrap = x + width >= columns
        x = (x + width).coerceAtMost(columns - 1)
    }
}

private fun cellWidth(code: Int): Int {
    val type = Character.getType(code)
    if (type == Character.NON_SPACING_MARK.toInt() || type == Character.FORMAT.toInt()) return 0
    return when (code) {
        in 0x1100..0x115f, in 0x2e80..0xa4cf, in 0xac00..0xd7a3, in 0xf900..0xfaff,
        in 0xfe10..0xfe6f, in 0xff01..0xff60, in 0xffe0..0xffe6, in 0x1f300..0x1faff,
        in 0x20000..0x3fffd -> 2
        else -> 1
    }
}

internal fun TerminalGrid.save() { saved = Triple(y, x, ink) }
internal fun TerminalGrid.restore() { move(saved.first, saved.second); ink = saved.third }
