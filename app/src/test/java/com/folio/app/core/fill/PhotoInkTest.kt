package com.folio.app.core.fill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoInkTest {
    /** Grey-ish paper (as phone photos are) with a dark line from (20, 30) to (79, 33). */
    private fun photo(paper: Int = 190, ink: Int = 40): IntArray {
        val w = 100; val h = 60
        return IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x in 20..79 && y in 30..33) ink else paper + (x * 7 + y * 3) % 9 - 4 }
    }

    @Test fun findsTheLineAndCropsCloseToIt() {
        val found = PhotoInk.find(photo(), 100, 60)!!
        assertEquals(255, found.alpha[31 * 100 + 50])
        assertEquals(0, found.alpha[10 * 100 + 50])
        assertTrue(found.left in 15..19 && found.right in 80..84)
        assertTrue(found.top in 25..29 && found.bottom in 34..38)
    }

    @Test fun paperShadesStayClear() {
        val found = PhotoInk.find(photo(paper = 150, ink = 20), 100, 60)!! // a dim photo
        val paperAlpha = (0 until 100 * 60).filter { it / 100 !in 30..33 }.maxOf { found.alpha[it] }
        assertEquals(0, paperAlpha)
    }

    @Test fun blankOrFlatPhotosHaveNoSignature() {
        assertNull(PhotoInk.find(IntArray(100 * 60) { 200 }, 100, 60))
        assertNull(PhotoInk.find(photo(paper = 120, ink = 100), 100, 60))
        assertNull(PhotoInk.find(IntArray(10), 100, 60))
    }
}
