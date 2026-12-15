package com.folio.app.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageJobTest {
    @Test fun percentAndLongestSideKeepTheShape() {
        assertEquals(4000 to 3000, Resize.Original.of(4000, 3000))
        assertEquals(2000 to 1500, Resize.Percent(50).of(4000, 3000))
        assertEquals(1280 to 960, Resize.LongestSide(1280).of(4000, 3000))
        assertEquals(960 to 1280, Resize.LongestSide(1280).of(3000, 4000))
    }

    @Test fun neverEnlargesAndNeverReachesZero() {
        assertEquals(640 to 480, Resize.LongestSide(1280).of(640, 480))
        assertEquals(100 to 1, Resize.LongestSide(100).of(5000, 3))
    }

    @Test fun namesStayAndOnlyTheEndingChanges() {
        assertEquals("IMG_2041.jpg", ImageNames.output("IMG_2041.HEIC", OutputFormat.Jpg, null))
        assertEquals("my.trip.webp", ImageNames.output("my.trip.png", OutputFormat.WebP, null))
    }

    /** Some pickers hide the real name behind a number; the date taken is more use than that. */
    @Test fun numberOnlyNamesUseTheDateTaken() {
        assertEquals("IMG_20261215_130211.jpg", ImageNames.output("1000012345.jpg", OutputFormat.Jpg, "2026:12:15 13:02:11"))
        assertEquals("1000012345.jpg", ImageNames.output("1000012345.jpg", OutputFormat.Jpg, null))
        assertEquals("picture.jpg", ImageNames.output("", OutputFormat.Jpg, null))
    }

    @Test fun limitShrinksThePictureWhenQualityAloneIsNotEnough() {
        // A pretend encoder: bytes grow with pixels and quality.
        val sizes = mutableListOf<Pair<Int, Int>>()
        val out = fitUnder(100_000, 4000, 3000) { w, h -> sizes += w to h; { q -> ByteArray((w.toLong() * h * q / 1000).toInt()) } }!!
        assertTrue("${out.bytes.size}", out.bytes.size <= 100_000)
        assertEquals(4000 to 3000, sizes.first()) // full size is tried first
        assertTrue(out.width < 4000)
        assertEquals(4f / 3, out.width.toFloat() / out.height, 0.02f)
    }

    @Test fun impossibleLimitIsNull() = assertNull(fitUnder(10, 4000, 3000) { _, _ -> { ByteArray(5_000) } })

    /** A 12 MP photo and a 5 KB limit must not mean a full quality search at every step down. */
    @Test fun hardLimitsAreReachedInFewTries() {
        var tries = 0
        val out = fitUnder(5_000, 4000, 3000) { w, h -> { q -> tries++; ByteArray(300 + (w.toLong() * h * q / 1000).toInt()) } }!!
        assertTrue("${out.bytes.size}", out.bytes.size in 3_000..5_000)
        assertTrue("$tries tries", tries <= 14)
    }
}
