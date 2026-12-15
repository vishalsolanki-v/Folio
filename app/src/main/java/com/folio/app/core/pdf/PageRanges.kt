package com.folio.app.core.pdf

/** Reads page choices the way people type them in a print dialog: "1-3, 7". */
object PageRanges {
    private val PART = Regex("(\\d+)(?:-(\\d*))?")

    /**
     * Page indexes from 0, in the order typed and without repeats. "5-" goes on to the last page, and an empty [text]
     * means every page. Null when it can't be read or names a page the document doesn't have.
     */
    fun parse(text: String, pageCount: Int): List<Int>? {
        if (text.isBlank()) return (0 until pageCount).toList()
        val pages = LinkedHashSet<Int>()
        val tidy = text.replace('–', '-').replace('—', '-').replace(Regex("\\s*-\\s*"), "-")
        for (part in tidy.split(',', ';', ' ', '\n').filter { it.isNotEmpty() }) {
            val (from, to) = PART.matchEntire(part)?.destructured ?: return null
            val first = from.toIntOrNull() ?: return null
            val last = when {
                '-' !in part -> first
                to.isEmpty() -> pageCount
                else -> to.toIntOrNull() ?: return null
            }
            if (first < 1 || last > pageCount || first > last) return null
            for (page in first..last) pages += page - 1
        }
        return pages.toList().ifEmpty { null }
    }
}
