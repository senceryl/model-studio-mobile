package com.modelstudio.mobile.engine

/** Match only supplied catalog entries. Version digits must retain their original order. */
object CatalogMatch {
    private val parts = Regex("""\p{L}+|\d+""")
    fun tokens(value: String) = parts.findAll(value.lowercase()).map { it.value }.toList()

    fun score(name: String, id: String, label: String, scoped: Boolean): Int {
        if (id.equals(name,true)) return 6
        val query = tokens(name)
        if (query.isEmpty()) return 0
        val digits = query.filter { it.first().isDigit() }
        return listOf(id, id.substringAfterLast('/'), label).maxOf { value ->
            val words = tokens(value)
            val version = words.filter { it.first().isDigit() }
            when {
                value.equals(name,true) -> 5
                words == query -> 4
                words.sorted() == query.sorted() && version == digits -> 3
                words.size > query.size && words.take(query.size) == query -> 2
                words.size > query.size && words.first().first().isLetter() &&
                    (scoped || digits.isNotEmpty()) && query.first().first().isLetter() &&
                    words.drop(1).take(query.size) == query -> 2
                words.size == query.size + 1 && digits.isNotEmpty() && version == digits &&
                    words.drop(1).sorted() == query.sorted() && query.first().first().isLetter() -> 2
                else -> 0
            }
        }
    }
}
