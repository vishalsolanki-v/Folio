package com.folio.app.feature.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.folio.app.core.image.CropHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CropHandleAtTest {
    private val frame = Rect(100f, 100f, 500f, 300f)
    private fun at(x: Int, y: Int, edges: Boolean = true) = handleAt(Offset(x.toFloat(), y.toFloat()), frame, 40f, edges)

    @Test fun cornersWinOverEdgesAndEdgesOverTheInside() {
        assertEquals(CropHandle.TopLeft, at(110, 120))
        assertEquals(CropHandle.BottomRight, at(520, 320)) // a little outside still counts
        assertEquals(CropHandle.Top, at(300, 80))
        assertEquals(CropHandle.Left, at(120, 200))
        assertEquals(CropHandle.Inside, at(300, 200))
        assertNull(at(20, 20))
    }

    private val room = Size(1000f, 2000f)
    private val margins = Size(100f, 50f)

    @Test fun zoomingKeepsThePlaceUnderTheFingers() {
        val fitted = Rect(100f, 500f, 900f, 1500f)
        val at = Offset(300f, 800f)
        val look = Look().moved(at, Offset.Zero, 4f, fitted, room, margins)
        assertEquals(4f, look.zoom)
        val centre = fitted.center + look.shift // the place that was at [at] is still there
        assertEquals(at.x, centre.x + (at.x - fitted.center.x) * 4, 0.01f)
        assertEquals(at.y, centre.y + (at.y - fitted.center.y) * 4, 0.01f)
        assertEquals(Look(), look.moved(at, Offset(50f, 50f), 0.01f, fitted, room, margins)) // all the way out is centred again
    }

    @Test fun aPictureStaysInSightAndALongOneCanFillTheScreen() {
        val strip = Rect(480f, 50f, 520f, 1950f)
        val look = Look().moved(strip.center, Offset(1e6f, -1e6f), 1e6f, strip, room, margins)
        assertEquals(30f, look.zoom, 0.01f)
        assertEquals((40 * 30 - 800) / 2f, look.shift.x, 0.5f)
        assertEquals(-(1900 * 30 - 1900) / 2f, look.shift.y, 5f)
    }

    @Test fun withAShapeEdgesMoveTheFrame() {
        assertEquals(CropHandle.Inside, at(300, 110, edges = false))
        assertNull(at(300, 80, edges = false))
    }
}
