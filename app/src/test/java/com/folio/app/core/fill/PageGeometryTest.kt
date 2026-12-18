package com.folio.app.core.fill

import org.junit.Assert.assertEquals
import org.junit.Test

class PageGeometryTest {
    // A4 with a crop box that doesn't start at 0, 0, as many scanned and printed PDFs have.
    private fun page(rotation: Int) = PageGeometry(left = 10f, bottom = 20f, width = 595f, height = 842f, rotation = rotation)

    private fun near(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, 0.01f)
        assertEquals(expected.second, actual.second, 0.01f)
    }

    @Test fun shownSizeSwapsForSidewaysPages() {
        assertEquals(595f, page(0).shownWidth); assertEquals(842f, page(0).shownHeight)
        assertEquals(842f, page(90).shownWidth); assertEquals(595f, page(90).shownHeight)
        assertEquals(595f, page(180).shownWidth)
        assertEquals(842f, page(-90).shownWidth) // the same as 270
    }

    @Test fun oddRotationsAreIgnored() {
        assertEquals(0, page(45).turn)
        assertEquals(90, page(450).turn)
    }

    @Test fun shownTopLeftIsTheRightCornerOfThePdf() {
        near(10f to 862f, page(0).toPdf(0f, 0f)) // top-left of the crop box
        near(10f to 20f, page(90).toPdf(0f, 0f)) // turned clockwise: the old bottom-left is now top-left
        near(605f to 20f, page(180).toPdf(0f, 0f))
        near(605f to 862f, page(270).toPdf(0f, 0f))
    }

    @Test fun toShownUndoesToPdf() {
        for (r in listOf(0, 90, 180, 270)) {
            val g = page(r)
            for ((x, y) in listOf(0f to 0f, 100f to 30f, g.shownWidth to g.shownHeight, 12.5f to 400f)) {
                val (px, py) = g.toPdf(x, y)
                near(x to y, g.toShown(px, py))
            }
        }
    }

    @Test fun overlayMatrixPutsTheDrawingWhereItWasShown() {
        // A drawing page a little taller than the shown page, as Android's PdfDocument rounds up to whole points.
        for (r in listOf(0, 90, 180, 270)) {
            val g = page(r)
            val overlayHeight = kotlin.math.ceil(g.shownHeight) + 0.6f
            val (a, b, c, d, e) = g.overlayMatrix(overlayHeight).toList()
            val f = g.overlayMatrix(overlayHeight)[5]
            for ((x, y) in listOf(0f to 0f, 50f to 70f, 300f to 500f)) {
                // In the drawing, a shown point (x, y down) is at (x, overlayHeight - y) with y up.
                val fx = x; val fy = overlayHeight - y
                near(g.toPdf(x, y), (a * fx + c * fy + e) to (b * fx + d * fy + f))
            }
        }
    }

    @Test fun formBoxComesOutAsShown() {
        // A box near the PDF's bottom-left corner shows near the top-left on a page turned clockwise.
        val box = page(90).toShown(20f, 30f, 120f, 50f)
        assertEquals(Box(10f, 10f, 20f, 100f), box)
    }

    @Test fun clampKeepsItemsOnThePage() {
        val g = page(0)
        assertEquals(0f to 0f, g.clamp(-20f, -5f, 50f, 10f))
        assertEquals(545f to 832f, g.clamp(900f, 900f, 50f, 10f))
        assertEquals(0f to 0f, g.clamp(10f, 10f, 2000f, 2000f)) // bigger than the page: from the corner
    }
}
