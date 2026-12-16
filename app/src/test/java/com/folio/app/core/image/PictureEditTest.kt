package com.folio.app.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureEditTest {
    private val corner = PictureEdit(0, 0f, 0f, 0.25f, 0.5f) // the top left

    private fun same(a: PictureEdit, b: PictureEdit) {
        assertEquals(a.turns, b.turns)
        for ((x, y) in listOf(a.left to b.left, a.top to b.top, a.right to b.right, a.bottom to b.bottom)) assertEquals(x, y, 1e-5f)
    }

    @Test fun turningTakesTheFrameAlong() {
        same(PictureEdit(1, 0.5f, 0f, 1f, 0.25f), corner.turned()) // clockwise, the top left goes to the top right
        same(corner, corner.turned().turned().turned().turned())
        same(corner, corner.turned().turned().turned().beforeTurning())
    }

    @Test fun areaCoversWholePicturesAndIsNeverEmpty() {
        assertEquals(CropArea(0, 0, 4000, 3000), PictureEdit().area(4000, 3000))
        assertEquals(CropArea(0, 0, 1000, 1500), corner.area(4000, 3000))
        assertEquals(CropArea(1, 0, 1, 1), PictureEdit(0, 0.99f, 0f, 1f, 0.01f).area(2, 2))
    }

    @Test fun freeHandlesMoveOnlyTheirSides() {
        same(PictureEdit(0, 0.2f, 0.1f, 1f, 1f), PictureEdit().dragged(CropHandle.TopLeft, 0.2f, 0.1f, null, 0.1f, 0.1f))
        same(PictureEdit(0, 0f, 0f, 0.7f, 1f), PictureEdit().dragged(CropHandle.Right, -0.3f, 0.5f, null, 0.1f, 0.1f))
    }

    @Test fun dragsStopAtTheEdgesAndAtTheSmallestSize() {
        same(PictureEdit(0, 0.9f, 0.8f, 1f, 1f), PictureEdit().dragged(CropHandle.TopLeft, 5f, 5f, null, 0.1f, 0.2f))
        same(PictureEdit(), PictureEdit().dragged(CropHandle.BottomRight, 3f, 3f, null, 0.1f, 0.1f))
        same(PictureEdit(0, 0.75f, 0.5f, 1f, 1f), corner.dragged(CropHandle.Inside, 9f, 9f, null, 0.1f, 0.1f))
    }

    @Test fun aFrameBelowTheSmallestSizeNeverJumpsWider() {
        val thin = PictureEdit(0, 0.1f, 0.1f, 0.15f, 0.9f)
        same(thin, thin.dragged(CropHandle.Left, 0f, 0f, null, 0.2f, 0.2f))
        same(thin, thin.dragged(CropHandle.Right, -0.1f, 0f, null, 0.2f, 0.2f))
        same(thin.copy(left = 0.05f), thin.dragged(CropHandle.Left, -0.05f, 0f, null, 0.2f, 0.2f))
    }

    /** Odd sizes cut in half: the size shown and the size saved must round the same way. */
    @Test fun sizeIsTheAreaBeforeTurning() {
        assertEquals(501 to 800, PictureEdit(1, 0.5f, 0f, 1f, 1f).size(800, 1001))
        assertEquals(1001 to 800, PictureEdit(1).size(800, 1001))
        assertEquals(1000 to 1500, corner.size(4000, 3000))
    }

    @Test fun aRatioHoldsWhereverACornerIsPulled() {
        val start = PictureEdit(0, 0.3f, 0.3f, 0.7f, 0.5f) // ratio 2
        for (handle in CropHandle.entries.filter { it.corner }) for (dx in listOf(-2f, -0.1f, 0f, 0.07f, 2f)) for (dy in listOf(-2f, -0.03f, 0.2f, 2f)) {
            val after = start.dragged(handle, dx, dy, 2f, 0.1f, 0.1f)
            assertEquals("$handle $dx $dy", 2f, after.width / after.height, 1e-3f)
            assertTrue("$handle $dx $dy $after", after.left >= 0 && after.top >= 0 && after.right <= 1 && after.bottom <= 1 && after.width >= 0.2f - 1e-5f)
            if (handle.x < 0) assertEquals(start.right, after.right, 1e-5f) else assertEquals(start.left, after.left, 1e-5f)
        }
        same(start, start.dragged(CropHandle.Top, 0.1f, 0.1f, 2f, 0.1f, 0.1f))
    }

    @Test fun aNewRatioUsesAsMuchOfThePictureAsItCan() {
        same(PictureEdit(0, 0f, 0.25f, 1f, 0.75f), PictureEdit().withRatio(2f))
        same(PictureEdit(0, 0f, 0f, 0.5f, 1f), corner.withRatio(0.5f)) // stays at the side the frame was on
    }

    @Test fun storedEditsComeBackAndDamagedOnesAreIgnored() {
        assertEquals(corner.turned(), PictureEdit.restore(corner.turned().store()))
        for (text in listOf(null, "", "1 2", "9 0 0 1 1", "0 1 0 0 1", "a b c d e", "0 NaN 0 1 1")) assertEquals(PictureEdit(), PictureEdit.restore(text))
        assertFalse(PictureEdit().cropped)
        assertFalse(PictureEdit().turned().cropped)
        assertTrue(corner.cropped)
    }
}
