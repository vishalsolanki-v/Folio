package com.folio.app.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLayoutTest {
    @Test fun fillsThePageWithoutCroppingOrStretching() {
        val p = PageLayout.place(3000, 4000, PaperSize.A4, 0f)
        assertEquals(595.28f, p.width, 0.1f) // as wide as the page
        assertEquals(3f / 4, p.width / p.height, 0.001f)
        assertEquals(p.pageHeight, p.y * 2 + p.height, 0.01f) // centred
    }

    @Test fun widePicturesTurnThePage() {
        val p = PageLayout.place(4000, 3000, PaperSize.Letter, 18f)
        assertEquals(792f to 612f, p.pageWidth to p.pageHeight)
        assertEquals(792f - 36f, p.width, 0.01f) // a 4:3 photo reaches the sides first
        assertTrue(p.y >= 18f)
    }

    @Test fun fitGivesThePageThePicturesShape() {
        val p = PageLayout.place(4000, 3000, PaperSize.Fit, 0f)
        assertEquals(4f / 3, p.pageWidth / p.pageHeight, 0.001f)
        assertEquals(0f, p.x + p.y, 0f)
        val framed = PageLayout.place(1000, 1000, PaperSize.Fit, 36f)
        assertEquals(framed.width + 72f, framed.pageWidth, 0.01f)
    }

    /** PDF allows pages up to 14,400 points; a long screenshot must not go past that. */
    @Test fun veryLongPicturesStayInsideThePdfLimit() {
        for (margin in listOf(0f, 36f)) {
            val p = PageLayout.place(1080, 60_000, PaperSize.Fit, margin)
            assertTrue("${p.pageHeight}", p.pageHeight <= 14_400.01f)
            assertEquals(1080f / 60_000, p.width / p.height, 0.0001f)
        }
    }
}
