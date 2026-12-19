package com.folio.app.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** Drawn photos. The finder was also measured on 600 generated ones, see docs/decisions.md. */
class PageFinderTest {
    private val width = 300
    private val height = 400

    /** A desk with a sheet on it; [inked] says which places of the sheet (in fractions of the photo) have ink. */
    private fun photo(sheet: List<Pair<Int, Int>>?, desk: Int = 0x8A6040, paper: Int = 0xF4F2EC, inked: (Int, Int) -> Boolean = { _, _ -> false }): IntArray {
        val random = Random(1)
        return IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val inside = sheet != null && sheet.indices.all { k ->
                val (ax, ay) = sheet[k]; val (bx, by) = sheet[(k + 1) % 4]
                (bx - ax) * (y - ay) - (by - ay) * (x - ax) >= 0
            }
            val colour = if (!inside) desk else if (inked(x, y)) 0x303030 else paper
            val noise = random.nextInt(-5, 6)
            fun c(shift: Int) = ((colour shr shift and 0xFF) + noise).coerceIn(0, 255) shl shift
            c(16) or c(8) or c(0)
        }
    }

    private fun assertFound(sheet: List<Pair<Int, Int>>, found: Corners?) {
        assertNotNull(found)
        sheet.zip(found!!.all).forEach { (wanted, got) ->
            assertEquals("$wanted in $found", wanted.first.toFloat(), got.x * width, 4f)
            assertEquals("$wanted in $found", wanted.second.toFloat(), got.y * height, 4f)
        }
    }

    @Test fun findsATiltedSheet() {
        val sheet = listOf(70 to 60, 245 to 45, 270 to 340, 40 to 350)
        assertFound(sheet, PageFinder.find(photo(sheet), width, height))
    }

    @Test fun findsTheSheetAndNotTheFramePrintedOnIt() {
        val sheet = listOf(40 to 40, 260 to 40, 260 to 360, 40 to 360)
        val inked = { x: Int, y: Int -> (x in 55..245 && y in 55..345) && (x < 58 || x > 242 || y < 58 || y > 342 || (y % 12 < 4 && x in 70..230)) }
        assertFound(sheet, PageFinder.find(photo(sheet, inked = inked), width, height))
    }

    @Test fun findsPaperThatDiffersOnlyInColour() {
        val sheet = listOf(60 to 70, 250 to 70, 250 to 330, 60 to 330)
        assertFound(sheet, PageFinder.find(photo(sheet, desk = 0xC8F0FF, paper = 0xFFF0C8), width, height))
    }

    @Test fun anEmptyDeskHasNoPage() = assertNull(PageFinder.find(photo(null), width, height))

    @Test fun aPageThatFillsThePhotoIsLeftToTheUser() {
        assertNull(PageFinder.find(photo(listOf(-9 to -9, 400 to -9, 400 to 500, -9 to 500)) { x, y -> y % 14 < 4 && x in 30..270 }, width, height))
    }

    @Test fun tinyOrBrokenInputIsNoPage() {
        assertNull(PageFinder.find(IntArray(100), 10, 10))
        assertNull(PageFinder.find(IntArray(10), 300, 400))
    }
}
