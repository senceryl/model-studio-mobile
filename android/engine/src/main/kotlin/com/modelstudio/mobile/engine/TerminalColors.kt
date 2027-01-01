package com.modelstudio.mobile.terminal

private val ansi = intArrayOf(
    0x15181e, 0xfa7779, 0x8ccb78, 0xffcf64, 0x77b9ff, 0xcf94fe, 0x65d6ce, 0xc9d3e1,
    0x75869d, 0xff9087, 0xa8ed91, 0xffdc84, 0x98cbff, 0xe5b1ff, 0x92eee8, 0xffffff,
)

internal fun indexedColor(index: Int): Int {
    if (index < 16) return ansi[index.coerceAtLeast(0)]
    val shade = (index - 232).coerceIn(0, 23) * 10 + 8
    if (index >= 232) return shade * 0x010101
    fun value(channel: Int) = if (channel == 0) 0 else 55 + channel * 40
    val pos = index - 16
    return (value(pos / 36) shl 16) or (value(pos / 6 % 6) shl 8) or value(pos % 6)
}

data class Ink(
    val foreground: Int = 0xe7ecf4,
    val background: Int = 0x0f141b,
    val bold: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
) {
    fun styled(attributes: List<Int>): Ink {
        var ink = this
        var index = 0
        while (index < attributes.size) {
            val attr = attributes[index++]
            if (attr != 38 && attr != 48) {
                ink = ink.single(attr)
                continue
            }
            val (rgb, used) = readColor(attributes, index) ?: break
            index += used
            ink = if (attr == 38) ink.copy(foreground = rgb) else ink.copy(background = rgb)
        }
        return ink
    }

    private fun readColor(values: List<Int>, offset: Int): Pair<Int, Int>? {
        return when (values.getOrNull(offset)) {
            5 -> indexedColor(values.getOrNull(offset + 1) ?: return null) to 2
            2 -> {
                if (offset + 3 >= values.size) return null
                fun byte(i: Int) = values[offset + i].coerceIn(0, 255)
                ((byte(1) shl 16) or (byte(2) shl 8) or byte(3)) to 4
            }
            else -> null
        }
    }

    private fun single(code: Int): Ink = when (code) {
        0 -> Ink()
        1, 22 -> copy(bold = code == 1)
        4, 24 -> copy(underline = code == 4)
        7, 27 -> copy(inverse = code == 7)
        in 30..37, in 90..97 -> copy(foreground = indexedColor(if (code < 90) code - 30 else code - 82))
        in 40..47, in 100..107 -> copy(background = indexedColor(if (code < 100) code - 40 else code - 92))
        39 -> copy(foreground = Ink().foreground)
        49 -> copy(background = Ink().background)
        else -> this
    }
}
