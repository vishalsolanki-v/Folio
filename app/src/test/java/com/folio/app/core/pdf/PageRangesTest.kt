package com.folio.app.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageRangesTest {
    @Test fun readsPagesAndRanges() {
        assertEquals(listOf(0, 1, 2, 6), PageRanges.parse("1-3, 7", 10))
        assertEquals(listOf(0, 1, 2, 6), PageRanges.parse(" 1 – 3 ,7,", 10)) // phone keyboards like long dashes
        assertEquals(listOf(7, 8, 9), PageRanges.parse("8-", 10))
        assertEquals(listOf(4, 0), PageRanges.parse("5 1", 10))
    }

    @Test fun repeatsCountOnce() = assertEquals(listOf(1, 2, 3), PageRanges.parse("2-4,3,2", 10))

    @Test fun emptyMeansEveryPage() = assertEquals(listOf(0, 1, 2), PageRanges.parse("  ", 3))

    @Test fun anythingElseIsRefused() {
        for (text in listOf("0", "11", "3-11", "4-2", "a", "1-2-3", "-3", ",", "99999999999", "1.5")) assertNull(text, PageRanges.parse(text, 10))
    }

    @Test fun writesWhatItReads() {
        assertEquals("1-3, 7", PageRanges.format(listOf(6, 2, 0, 1, 2)))
        assertEquals("1-2, 4, 6-7", PageRanges.format(setOf(0, 1, 3, 5, 6)))
        assertEquals("", PageRanges.format(emptyList()))
        assertEquals(listOf(0, 2, 3, 9), PageRanges.parse(PageRanges.format(listOf(9, 3, 2, 0)), 10))
    }

    @Test fun readsDigitsOfOtherScripts() = assertEquals(listOf(0, 1, 2, 6), PageRanges.parse("१-३، ٧", 10))
}
