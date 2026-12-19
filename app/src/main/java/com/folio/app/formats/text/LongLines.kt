package com.folio.app.formats.text

/**
 * Data files often have everything in one line. Laying out a line of millions of letters freezes a phone for half a
 * minute, so for reading such lines are broken up, at a comma or space where there is one.
 */
internal object LongLines {
    private const val TOO_LONG = 10_000
    private const val PIECE = 2_000
    /** Editing can't break lines, because that would change the file. */
    private const val EDIT_LIMIT = 100_000

    fun tooLongToEdit(text: String): Boolean = longest(text) > EDIT_LIMIT

    /** [text] itself when no line needs it. */
    fun broken(text: String): String {
        if (longest(text) <= TOO_LONG) return text
        val out = StringBuilder(text.length + text.length / PIECE)
        var at = 0
        while (at < text.length) {
            val end = text.indexOf('\n', at).let { if (it < 0) text.length else it + 1 }
            if (end - at > TOO_LONG) {
                while (end - at > PIECE) {
                    var cut = at + PIECE
                    val nice = (cut downTo cut - 200).firstOrNull { text[it - 1] in " ,;>}]" }
                    if (nice != null) cut = nice else if (text[cut - 1].isHighSurrogate()) cut--
                    out.append(text, at, cut).append('\n')
                    at = cut
                }
            }
            out.append(text, at, end)
            at = end
        }
        return out.toString()
    }

    private fun longest(text: String): Int {
        var longest = 0
        var start = 0
        while (start <= text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            longest = maxOf(longest, end - start)
            start = end + 1
        }
        return longest
    }
}
