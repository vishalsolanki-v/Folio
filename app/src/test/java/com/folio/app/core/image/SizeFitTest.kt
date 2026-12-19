package com.folio.app.core.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeFitTest {
    /** A stand-in JPEG: start marker, an APP0 block, then filler up to [size] bytes ending with the end marker. */
    private fun jpeg(size: Int): ByteArray {
        val head = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 4, 1, 2)
        return ByteArray(size) { if (it < head.size) head[it] else 7 }.also { it[size - 2] = 0xFF.toByte(); it[size - 1] = 0xD9.toByte() }
    }

    @Test fun rangeHoldsForBothMeaningsOfKb() {
        val range = KbRange(10, 20)
        assertEquals(10_440, range.minBytes) // just over 10 x 1024
        assertEquals(0, KbRange(0, 20).minBytes)
        assertEquals(20_000, range.maxBytes)
    }

    @Test fun picksTheBestQualityThatFits() {
        val tried = mutableListOf<Int>()
        val out = SizeFit.fit(KbRange(20, 50)) { q -> tried += q; jpeg(q * 1000) }
        assertEquals(50_000, out!!.size) // quality 50 exactly
        assertTrue("took ${tried.size} tries", tried.size <= 8)
    }

    @Test fun usesFullQualityWhenItAlreadyFits() =
        assertEquals(30_000, SizeFit.fit(KbRange(20, 50)) { q -> jpeg(q * 300) }!!.size)

    @Test fun nullWhenEvenTheLowestQualityIsTooBig() = assertNull(SizeFit.fit(KbRange(1, 5)) { jpeg(9_000) })

    @Test fun padsAPlainPictureUpToTheMinimum() {
        val out = SizeFit.fit(KbRange(10, 20)) { jpeg(3_000) }!!
        assertTrue("${out.size}", out.size in 10_240..20_000)
    }

    @Test fun paddingIsAJpegCommentAfterTheHeaderBlocks() {
        val original = jpeg(100)
        val out = SizeFit.padJpeg(original, 200)
        assertEquals(200, out.size)
        assertArrayEquals(original.copyOf(8), out.copyOf(8)) // start marker and APP0 stay first
        assertEquals(0xFF.toByte(), out[8])
        assertEquals(0xFE.toByte(), out[9])
        val length = (out[10].toInt() and 0xFF shl 8) or (out[11].toInt() and 0xFF)
        assertArrayEquals(original.copyOfRange(8, 100), out.copyOfRange(8 + 2 + length, out.size)) // picture data untouched
    }

    @Test fun paddingLongerThanOneSegmentIsSplit() {
        val out = SizeFit.padJpeg(jpeg(100), 150_000)
        assertTrue("${out.size}", out.size in 150_000..150_004)
        var pos = 8
        var comments = 0
        while (out[pos] == 0xFF.toByte() && out[pos + 1] == 0xFE.toByte()) {
            pos += 2 + ((out[pos + 2].toInt() and 0xFF shl 8) or (out[pos + 3].toInt() and 0xFF))
            comments++
        }
        assertEquals(3, comments)
        assertEquals(92, out.size - pos)
    }

    @Test fun bigEnoughPictureIsNotPadded() {
        val original = jpeg(500)
        assertArrayEquals(original, SizeFit.padJpeg(original, 400))
    }
}
