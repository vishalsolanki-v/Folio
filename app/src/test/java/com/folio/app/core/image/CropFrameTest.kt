package com.folio.app.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropFrameTest {
    @Test fun startsWithTheLargestCentredArea() {
        assertEquals(CropArea(1000, 0, 2000, 2000), CropFrame().area(4000, 2000, 1f))
        assertEquals(CropArea(0, 1500, 1000, 1000), CropFrame().area(1000, 4000, 1f))
    }

    @Test fun neverLeavesThePictureAndKeepsTheShape() {
        for ((w, h) in listOf(4000 to 3000, 900 to 4000, 200 to 230)) for (aspect in listOf(200f / 230, 140f / 60, 1f))
            for (zoom in listOf(1f, 2.7f, 8f)) for (c in listOf(0f, 0.3f, 1f)) {
                val a = CropFrame(zoom, c, 1 - c).area(w, h, aspect)
                assertTrue("$a in $w x $h", a.left >= 0 && a.top >= 0 && a.left + a.width <= w && a.top + a.height <= h)
                assertTrue("$a", a.width >= 1 && a.height >= 1)
                assertEquals(aspect, a.width.toFloat() / a.height, aspect * 0.1f)
            }
    }

    @Test fun zoomStaysInRange() {
        assertEquals(8f, CropFrame().moved(0f, 0f, 100f, 1000, 1000, 1f).zoom, 0f)
        assertEquals(1f, CropFrame(2f).moved(0f, 0f, 0.01f, 1000, 1000, 1f).zoom, 0f)
    }

    @Test fun draggingRightShowsWhatIsToTheLeft() {
        val before = CropFrame(2f).area(1000, 1000, 1f)
        val after = CropFrame(2f).moved(0.5f, 0f, 1f, 1000, 1000, 1f).area(1000, 1000, 1f)
        assertEquals(before.left - 250, after.left) // half of the 500 px on show
        assertEquals(before.top, after.top)
    }

    @Test fun draggingPastTheEdgeDoesNotBuildUpHiddenTravel() {
        var f = CropFrame(2f)
        repeat(20) { f = f.moved(1f, 0f, 1f, 1000, 1000, 1f) }
        assertEquals(0, f.area(1000, 1000, 1f).left)
        assertEquals(100, f.moved(-0.2f, 0f, 1f, 1000, 1000, 1f).area(1000, 1000, 1f).left)
    }
}
