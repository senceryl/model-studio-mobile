package com.modelstudio.mobile.ui.workspace

import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.SimpleAnalyzeManager
import io.github.rosemoe.sora.lang.styling.MappedSpans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme.*

private val words = (
    "abstract as async await break case catch class const continue data def default do elif else enum export " +
    "extends false final finally for from fun function if import in init inline interface internal is lambda let " +
    "match new null object of open override package pass private protected public raise return sealed static " +
    "struct suspend switch this throw true try type typeof val var void when while with yield True False None " +
    "fn mut impl pub use mod trait where func go defer range select then fi done esac local echo"
).split(' ').toSet()

internal val sourceExtensions = setOf("kt","kts","js","jsx","ts","tsx","json","py","rb","sh","bash",
    "go","rs","c","cpp","h","hpp","cs","swift","dart","yaml","yml","toml","gradle")

/** Lightweight lexical colours for common project files. No external grammar downloads. */
internal class SourceLanguage(extension: String) : EmptyLanguage() {
    private val hash = extension in setOf("py","rb","sh","bash","yaml","yml","toml")
    private val analyzer = object : SimpleAnalyzeManager<Unit>() {
        override fun analyze(text: StringBuilder, delegate: Delegate<Unit>): Styles {
            val spans = MappedSpans.Builder()
            var row = 0
            var block = false
            for (line in text.lineSequence()) {
                if (delegate.isCancelled) break
                var i = 0
                var previous = -1
                while (i < line.length) {
                    val start = i
                    val ch = line[i++]
                    val style = when {
                        block || (!hash && line.startsWith("/*", start)) -> {
                            val end = line.indexOf("*/", if (block) start else i + 1)
                            block = end < 0
                            i = if (block) line.length else end + 2
                            COMMENT
                        }
                        (hash && ch == '#') || (!hash && line.startsWith("//", start)) -> {
                            i = line.length
                            COMMENT
                        }
                        ch == '"' || ch == '\'' || ch.code == 96 -> {
                            while (i < line.length) {
                                val next = line[i++]
                                if (next == ch) break
                                if (next == '\\' && i < line.length) i++
                            }
                            LITERAL
                        }
                        ch.isLetterOrDigit() || ch == '_' -> {
                            while (i < line.length && (line[i].isLetterOrDigit() || line[i] == '_')) i++
                            when {
                                ch.isDigit() -> LITERAL
                                line.substring(start, i) in words -> KEYWORD
                                line.getOrNull(i) == '(' -> FUNCTION_NAME
                                else -> TEXT_NORMAL
                            }
                        }
                        else -> TEXT_NORMAL
                    }
                    if (previous != style) spans.addIfNeeded(row, start, style.toLong())
                    previous = style
                }
                if (line.isEmpty()) spans.addIfNeeded(row, 0, TEXT_NORMAL.toLong())
                row++
            }
            spans.determine((row - 1).coerceAtLeast(0))
            return Styles(spans.build())
        }
    }
    override fun getAnalyzeManager() = analyzer
    override fun destroy() = analyzer.destroy()
}
