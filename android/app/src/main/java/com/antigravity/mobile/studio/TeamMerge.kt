package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText

/** Half-open range of original lines. Keep the terminator so CRLF and EOF survive merging. */
private data class Hunk(val start: Int, val end: Int, val replacement: List<String>)

private fun linesOf(text: String): List<String> = buildList {
    var start = 0
    for (i in text.indices) if (text[i] == '\n') {
        add(text.substring(start, i + 1))
        start = i + 1
    }
    if (start < text.length) add(text.substring(start))
}

private fun hunks(base: List<String>, changed: List<String>): List<Hunk> {
    var left = 0
    while (left < minOf(base.size, changed.size) && base[left] == changed[left]) left++
    var right = base.size
    var otherRight = changed.size
    while (right > left && otherRight > left && base[right - 1] == changed[otherRight - 1]) {
        right--
        otherRight--
    }
    val n = right - left
    val m = otherRight - left
    if (n == 0 && m == 0) return emptyList()
    // Bound the LCS table to 4 MiB on mobile. In a very large changed region
    // treat all lines as a single replacement, conservatively reporting overlap.
    val cells = (n + 1L) * (m + 1L)
    if (n == 0 || m == 0 || cells > 1_048_576) {
        return listOf(Hunk(left, right, changed.subList(left, otherRight)))
    }
    val table = IntArray(cells.toInt())
    val width = m + 1
    for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
        val k = i * width + j
        table[k] = if (base[left + i] == changed[left + j]) 1 + table[k + width + 1]
            else maxOf(table[k + width], table[k + 1])
    }
    return buildList {
        var i = 0
        var j = 0
        while (i < n || j < m) {
            val start = i
            val otherStart = j
            while (i < n || j < m) {
                if (i < n && j < m && base[left + i] == changed[left + j]) break
                val k = i * width + j
                if (j == m || (i < n && table[k + width] >= table[k + 1])) i++ else j++
            }
            if (start != i || otherStart != j) {
                add(Hunk(left + start, left + i, changed.subList(left + otherStart, left + j)))
            }
            if (i < n && j < m) { i++; j++ }
        }
    }
}

internal fun teamDiff(before: String?, after: String): String {
    val base = linesOf(before.orEmpty())
    return buildString {
        fun line(prefix: Char, text: String) {
            append(prefix).append(text.removeSuffix("\n").removeSuffix("\r"))
            if (!text.endsWith('\n')) append(uiText(" ⟨satır sonu yok⟩"))
            else if (text.endsWith("\r\n")) append(uiText(" ⟨CRLF⟩"))
            appendLine()
        }
        var offset = 0
        for (h in hunks(base, linesOf(after))) {
            val removed = h.end - h.start
            val added = h.replacement.size
            appendLine("@@ -${h.start + (if (removed > 0) 1 else 0)},$removed +${h.start + offset + (if (added > 0) 1 else 0)},$added @@")
            for (i in h.start until h.end) line('-', base[i])
            h.replacement.forEach { line('+', it) }
            offset += added - removed
        }
        if (isEmpty()) append(if (before == null) uiText("Yeni boş dosya") else uiText("Değişiklik yok"))
    }
}

internal fun mergeTeamEdits(edits: List<Edit>): List<Edit> {
    val grouped = edits.groupBy { it.path }
    check(grouped.keys.distinctBy { it.lowercase() }.size == grouped.size) {
        uiText("Büyük ve küçük harf dışında aynı olan dosya adlarını ayrı ayrı inceleyin.")
    }
    return grouped.map { (path, versions) ->
        val origin = versions.first()
        val before = origin.before
        check(versions.all { it.before == before }) { uiText("Çakışma • {0} için farklı başlangıç sürümleri var.", path) }
        val candidates = versions.map { it.after }.distinct()
        val conflict = uiText("Çakışma • {0} için aynı satırlara gelen önerilerden birini seçin.", path)
        val combined = if (candidates.size == 1) candidates.single() else {
            check(before != null) { uiText("Çakışma • {0} için farklı yeni dosya önerileri var.", path) }
            val base = linesOf(before)
            val changes = candidates.flatMap { hunks(base, linesOf(it)) }.distinct()
                .sortedWith(compareBy(Hunk::start, Hunk::end))
            buildString {
                var cursor = 0
                var lastInsertion = -1
                for (change in changes) {
                    check(change.start >= cursor) { conflict }
                    if (change.start == change.end) {
                        check(lastInsertion != change.start) { conflict }
                        lastInsertion = change.start
                    }
                    for (i in cursor until change.start) append(base[i])
                    change.replacement.forEach { append(it) }
                    cursor = change.end
                }
                for (i in cursor until base.size) append(base[i])
            }
        }
        check(combined.toByteArray().size <= 64000 && '\u0000' !in combined) {
            uiText("{0} için geçersiz içerik veya 64 KB sınırı aşıldı.", path)
        }
        origin.copy(after = combined, by = versions.map { it.by }.distinct().joinToString())
    }
}
