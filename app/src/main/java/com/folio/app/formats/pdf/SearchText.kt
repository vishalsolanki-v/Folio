package com.folio.app.formats.pdf

/**
 * A page's text for searching, where any run of spaces and line breaks counts as one space: a phrase that goes on in
 * the next line is still found. Knows where each letter was in the page's own text.
 */
internal class SearchText(raw: String) {
    private val text: String
    private val places: IntArray

    init {
        val out = StringBuilder(raw.length)
        val at = IntArray(raw.length + 1)
        for (i in raw.indices) {
            val c = raw[i]
            if (c.isWhitespace()) {
                if (out.isNotEmpty() && out.last() == ' ') continue
                at[out.length] = i
                out.append(' ')
            } else {
                at[out.length] = i
                out.append(c)
            }
        }
        at[out.length] = raw.length
        text = out.toString()
        places = at
    }

    private fun tidy(query: String) = query.trim().replace(SPACES, " ")

    /** Where [query] is found next, from [from] on, or -1. A number only for [start] and [length]. */
    fun find(query: String, from: Int): Int = tidy(query).let { if (it.isEmpty()) -1 else text.indexOf(it, from, ignoreCase = true) }

    fun start(found: Int): Int = places[found]
    fun length(found: Int, query: String): Int = places[found + tidy(query).length - 1] + 1 - places[found]

    private companion object { val SPACES = Regex("\\s+") }
}
