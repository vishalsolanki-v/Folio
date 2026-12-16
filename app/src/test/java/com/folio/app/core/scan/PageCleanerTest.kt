package com.folio.app.core.scan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCleanerTest {
    private val width = 300
    private val height = 400

    private fun grey(p: Int) = ((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3

    /** Cream paper; the right half lies in a shadow; a line of ink every 20 rows. */
    private val page = IntArray(width * height) { i ->
        val x = i % width; val y = i / width
        val ink = y % 20 < 3 && x % 7 < 3
        val light = if (x > width / 2) 0.6f else 1f
        val (r, g, b) = if (ink) Triple(50, 50, 55) else Triple(240, 228, 200)
        ((r * light).toInt() shl 16) or ((g * light).toInt() shl 8) or (b * light).toInt()
    }

    private fun cleaned(look: ScanLook, pixels: IntArray = page): IntArray {
        val cleaner = PageCleaner(pixels, width, height)
        return pixels.copyOf().also { for (y in 0 until height) cleaner.clean(it, y * width, width, y, height, look) }
    }

    @Test fun paperTurnsWhiteAndInkStaysDarkInAndOutOfTheShadow() {
        for (look in listOf(ScanLook.Clean, ScanLook.BlackWhite)) {
            val out = cleaned(look)
            for (x in listOf(40, 255)) { // left in the light, right in the shadow; both x % 7 >= 3 or ink as needed
                val paper = out[(50) * width + x / 7 * 7 + 5]
                val ink = out[(41) * width + x / 7 * 7 + 1]
                assertTrue("$look paper at $x: ${grey(paper)}", grey(paper) >= 250)
                assertTrue("$look ink at $x: ${grey(ink)}", grey(ink) <= 60)
            }
        }
    }

    @Test fun aColouredHeadingKeepsItsColour() {
        val heading = page.copyOf()
        for (y in 100 until 130) for (x in 20 until 140) heading[y * width + x] = 0xB02020
        val p = cleaned(ScanLook.Clean, heading)[115 * width + 80]
        assertTrue(Integer.toHexString(p), (p shr 16 and 0xFF) > 120 && (p shr 8 and 0xFF) < 60 && (p and 0xFF) < 60)
    }

    @Test fun aBlackPageDoesNotTurnWhite() {
        val black = IntArray(width * height) { 0x101010 }
        assertTrue(grey(cleaned(ScanLook.Clean, black)[5000]) < 200)
    }

    @Test fun photoIsLeftAlone() = assertArrayEquals(page, cleaned(ScanLook.Photo))
}
