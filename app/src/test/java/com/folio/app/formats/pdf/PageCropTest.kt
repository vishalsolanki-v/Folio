package com.folio.app.formats.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCropTest {
    private val white = 0xFFFFFFFF.toInt()
    private val ink = 0xFF202020.toInt()

    /** A 100 x 100 page with ink in the given box (inclusive). */
    private fun page(left: Int, top: Int, right: Int, bottom: Int) =
        IntArray(100 * 100) { i -> if (i % 100 in left..right && i / 100 in top..bottom) ink else white }

    private fun assertCrop(left: Float, top: Float, right: Float, bottom: Float, actual: PageCrop?) {
        assertEquals(left, actual!!.left, 0.001f)
        assertEquals(top, actual.top, 0.001f)
        assertEquals(right, actual.right, 0.001f)
        assertEquals(bottom, actual.bottom, 0.001f)
    }

    @Test fun trimsToTheContentPlusALittleRoom() =
        assertCrop(0.075f, 0.125f, 0.925f, 0.875f, PageCrop.ofContent(page(10, 15, 89, 84), 100, 100))

    @Test fun blankPageHasNoContent() = assertNull(PageCrop.ofContent(IntArray(100 * 100) { white }, 100, 100))

    @Test fun contentAtTheEdgesKeepsTheWholePage() = assertEquals(PageCrop.Full, PageCrop.ofContent(page(0, 0, 99, 99), 100, 100))

    @Test fun tinyContentIsNotBlownUpAndStaysVisible() {
        val corner = PageCrop.ofContent(page(98, 98, 99, 99), 100, 100)!! // a page number in the corner
        assertCrop(0.4f, 0.88f, 1f, 1f, corner)
    }

    @Test fun unionNeverHidesEitherPage() {
        val a = PageCrop(0.1f, 0.1f, 0.8f, 0.9f)
        val b = PageCrop(0.2f, 0.05f, 0.95f, 0.5f)
        assertCrop(0.1f, 0.05f, 0.95f, 0.9f, a.union(b))
    }

    @Test fun shortPageKeepsTheDocumentWidthButOnlyItsOwnHeight() {
        val document = PageCrop(0.1f, 0.05f, 0.9f, 0.95f)
        assertCrop(0.1f, 0.08f, 0.9f, 0.4f, PageCrop(0.2f, 0.08f, 0.8f, 0.4f).within(document))
        assertCrop(0.1f, 0.02f, 0.97f, 0.99f, PageCrop(0.3f, 0.02f, 0.97f, 0.99f).within(document)) // reaches past it: shown
        assertCrop(0.1f, 0.44f, 0.9f, 0.56f, PageCrop.Blank.within(document))
    }

    @Test fun veryFaintPrintCountsAsContent() {
        val pixels = IntArray(100 * 100) { i -> if (i % 100 in 5..94 && i / 100 in 5..94) 0xFFFCFCFC.toInt() else white }
        assertTrue(PageCrop.ofContent(pixels, 100, 100)!!.width > 0.9f)
    }
}
