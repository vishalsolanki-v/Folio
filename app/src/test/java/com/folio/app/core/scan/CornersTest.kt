package com.folio.app.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class CornersTest {
    /** A sheet of [w] x [h] in front of a camera, leaned back by [tilt] and turned sideways by [pan] degrees. */
    private fun seen(w: Double, h: Double, tilt: Double, pan: Double, width: Int = 3000, height: Int = 4000): Corners {
        val a = Math.toRadians(tilt); val b = Math.toRadians(pan)
        fun spot(x: Double, y: Double): Spot {
            val y1 = y * cos(a); val z1 = y * sin(a)
            val x2 = x * cos(b) + z1 * sin(b); val z2 = -x * sin(b) + z1 * cos(b) + 2.2
            val focal = 1.1 * height
            return Spot((x2 / z2 * focal / width + 0.5).toFloat(), (y1 / z2 * focal / height + 0.5).toFloat())
        }
        return Corners(spot(-w / 2, -h / 2), spot(w / 2, -h / 2), spot(w / 2, h / 2), spot(-w / 2, h / 2))
    }

    private fun shape(c: Corners) = c.size(3000, 4000).let { (w, h) -> w / h }

    @Test fun aTiltedPageGetsItsTrueShapeBack() {
        val a4 = 1 / 1.4142f
        for ((tilt, pan) in listOf(0.0 to 0.0, 30.0 to 0.0, 0.0 to 25.0, 25.0 to 15.0, -20.0 to 20.0)) {
            assertEquals("$tilt $pan", a4, shape(seen(1.0, 1.4142, tilt, pan)), a4 * 0.04f)
        }
    }

    @Test fun oddCornersStillGiveASize() {
        val (w, h) = Corners(Spot(0f, 0f), Spot(1f, 0.4f), Spot(0.9f, 1f), Spot(0.1f, 0.6f)).size(1000, 1000)
        assertTrue("$w $h", w in 1f..5000f && h in 1f..5000f)
    }

    @Test fun theWholePhotoKeepsItsSize() = assertEquals(1000f to 2000f, Corners.whole.size(1000, 2000))

    @Test fun aCornerStaysInThePhotoAndCantFoldThePage() {
        assertEquals(Spot(0f, 0.2f), Corners.whole.moved(0, Spot(-0.3f, 0.2f)).topLeft)
        assertEquals(Corners.whole, Corners.whole.moved(0, Spot(0.9f, 0.9f))) // past the line between its neighbours
        assertTrue(Corners.whole.moved(2, Spot(0.6f, 0.6f)).usable)
    }

    @Test fun sidesCanBeMovedInWithoutDragging() {
        val c = Corners.whole.narrowed(left = 0.05f).narrowed(bottom = 0.05f)
        assertEquals(listOf(Spot(0.05f, 0f), Spot(1f, 0f), Spot(1f, 0.95f), Spot(0.05f, 0.95f)), c.all)
        assertTrue((1..40).fold(Corners.whole) { page, _ -> page.narrowed(left = 0.05f) }.usable)
    }

    @Test fun storesAndRestores() {
        val c = Corners.whole.moved(1, Spot(0.8f, 0.1f))
        assertEquals(c, Corners.restore(c.store()))
        assertNull(Corners.restore(null))
        assertNull(Corners.restore("1 2 3"))
        assertNull(Corners.restore("0 0 1 0 0 1 1 1")) // crossed over
        assertFalse(Corners(Spot(0f, 0f), Spot(0.5f, 0f), Spot(1f, 0f), Spot(0.5f, 1f)).usable)
    }
}
