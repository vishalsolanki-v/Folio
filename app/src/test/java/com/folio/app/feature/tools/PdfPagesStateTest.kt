package com.folio.app.feature.tools

import com.folio.app.formats.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPagesStateTest {
    private fun state(job: PagesJob, pages: String = "", every: String = "1", count: Int = 10) =
        PdfPagesState(sizes = List(count) { PageSize(595, 842) }, options = PdfPagesOptions(job, pages, every))

    @Test fun extractKeepsAndDeleteRemoves() {
        assertEquals(listOf(setOf(0, 1, 6)), state(PagesJob.Extract, "1-2, 7").parts)
        assertEquals(listOf(setOf(2, 3, 4, 5, 7, 8, 9)), state(PagesJob.Delete, "1-2, 7").parts)
    }

    @Test fun splitGivesTheLastFileWhatIsLeft() {
        val s = state(PagesJob.Split, every = "4")
        assertNull(s.problem)
        assertEquals(listOf(setOf(0, 1, 2, 3), setOf(4, 5, 6, 7), setOf(8, 9)), s.parts)
    }

    @Test fun nothingChosenYetIsNoMistake() {
        for (job in listOf(PagesJob.Extract, PagesJob.Delete)) {
            val s = state(job)
            assertNotNull(s.problem)
            assertFalse(s.mistake)
            assertTrue(s.parts.isEmpty())
        }
    }

    @Test fun mistakesMakeNothing() {
        for (s in listOf(
            state(PagesJob.Extract, "11"), state(PagesJob.Delete, "x"), state(PagesJob.Delete, "1-10"),
            state(PagesJob.Split, every = "0"), state(PagesJob.Split, every = ""), state(PagesJob.Split, every = "10"), state(PagesJob.Split, every = "99"),
        )) {
            assertTrue(s.options.toString(), s.mistake)
            assertTrue(s.parts.isEmpty())
        }
    }

    @Test fun tooManyFilesSaysWhatWorks() {
        val s = state(PagesJob.Split, every = "2", count = 201)
        assertEquals("That makes more than 100 files. Use at least 3 pages each.", s.problem)
        assertEquals(67, state(PagesJob.Split, every = "3", count = 201).parts.size)
        assertEquals(100, state(PagesJob.Split, every = "2", count = 200).parts.size)
    }
}
