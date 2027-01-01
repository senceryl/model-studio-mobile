package com.modelstudio.mobile.ui.workspace

internal data class PatchRow(val left: String?, val right: String?, val shared: Boolean = false)

internal fun splitPatch(lines: List<String>): List<PatchRow> = buildList {
    var hunk = false
    val removed = mutableListOf<String>()
    val added = mutableListOf<String>()
    fun flush() {
        repeat(maxOf(removed.size, added.size)) { add(PatchRow(removed.getOrNull(it), added.getOrNull(it))) }
        removed.clear()
        added.clear()
    }
    for (line in lines) {
        if (line.startsWith("diff --")) hunk = false
        if (line.startsWith("@@")) hunk = true
        when {
            hunk && line.startsWith("-") -> {
                if (added.isNotEmpty()) flush()
                removed.add(line)
            }
            hunk && line.startsWith("+") -> added.add(line)
            else -> {
                flush()
                if (hunk && line.startsWith(" ")) add(PatchRow(line, line))
                else add(PatchRow(line, null, shared = true))
            }
        }
    }
    flush()
}
