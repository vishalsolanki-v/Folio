package com.folio.app.widget

import com.folio.app.core.data.RecentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ContinueReadingTest {
    private val book = RecentFile("content://a", "Book.pdf", "application/pdf", "PDF", 10, 0, page = 41, pages = 310)

    @Test fun showsTheNameAndThePageCountedFromOne() {
        assertEquals(ContinueReading("Book.pdf", "Page 42 of 310", 42, 310), ContinueReading.of(book, hideName = false))
    }

    @Test fun hiddenNameAppearsNowhere() {
        val shown = ContinueReading.of(book, hideName = true)
        assertEquals("Page 42 of 310", shown.place)
        assertFalse("Book" in shown.toString())
    }

    @Test fun presentationsHaveSlides() {
        assertEquals("Slide 1 of 20", ContinueReading.of(book.copy(family = "SLIDES", page = 0, pages = 20), hideName = false).place)
    }

    @Test fun nothingToContinueHasNoProgress() {
        assertEquals(0, ContinueReading.of(null, hideName = false).pages)
        assertEquals(0, ContinueReading.of(book.copy(page = 0, pages = 0), hideName = false).pages)
    }

    @Test fun pageNeverPassesTheEnd() {
        assertEquals("Page 10 of 10", ContinueReading.of(book.copy(pages = 10), hideName = false).place)
    }
}
