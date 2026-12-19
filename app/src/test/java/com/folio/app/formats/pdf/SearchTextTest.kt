package com.folio.app.formats.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {
    private fun found(raw: String, query: String): List<String> {
        val text = SearchText(raw)
        return generateSequence(text.find(query, 0)) { text.find(query, it + 1) }.takeWhile { it >= 0 }
            .map { raw.substring(text.start(it), text.start(it) + text.length(it, query)) }.toList()
    }

    @Test fun aPhraseGoesOnInTheNextLine() = assertEquals(listOf("date of\r\nbirth"), found("Your date of\r\nbirth here", "date of birth"))
    @Test fun findsEveryPlaceWhateverTheCase() = assertEquals(listOf("Page", "page", "PAGE"), found("Page one, page two\nPAGE", "page"))
    @Test fun hindiAndTheLastLetter() = assertEquals(listOf("हिंदी"), found("यह  हिंदी", "हिंदी"))
    @Test fun spacesAloneFindNothing() = assertEquals(emptyList<String>(), found("a b c", "  "))
    @Test fun spacesAroundTheQueryDontMatter() = assertEquals(listOf("b  c"), found("a b  c d", " b c "))
}
