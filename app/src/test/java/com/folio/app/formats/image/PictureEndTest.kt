package com.folio.app.formats.image

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class PictureEndTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun whole(content: ByteArray): Boolean {
        val file = File.createTempFile("picture", null).apply { writeBytes(content) }
        return RandomAccessFile(file, "r").use { PictureEnd.isThere(it.channel) }.also { file.delete() }
    }

    /** With a thumbnail, which has an end mark of its own, before the picture data. */
    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 8, 0xFF, 0xD8, 1, 2, 0xFF, 0xD9, 0xFF, 0xDA, 0, 4, 1, 2) +
        ByteArray(90_000) { 7 } + bytes(0xFF, 0, 0xFF, 0xD3) + ByteArray(40_000) { 9 }

    @Test fun jpeg() {
        assertEquals(false, whole(jpeg))
        assertEquals(false, whole(jpeg.copyOf(15)))
        assertEquals(true, whole(jpeg + bytes(0xFF, 0xD9)))
        assertEquals("a motion photo", true, whole(jpeg + bytes(0xFF, 0xD9) + ByteArray(500_000)))
    }

    @Test fun jpegThatArrivesInSeveralScans() {
        val second = bytes(0xFF, 0xC4, 0, 4, 1, 1, 0xFF, 0xDA, 0, 2) + ByteArray(3000) { 5 }
        assertEquals(false, whole(jpeg + second))
        assertEquals(true, whole(jpeg + second + bytes(0xFF, 0xD9)))
    }

    @Test fun png() {
        fun chunk(type: String, size: Int) = bytes(0, 0, size shr 8, size and 255) + type.toByteArray() + ByteArray(size + 4)
        val start = bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 13, 10, 26, 10) + chunk("IHDR", 13) + chunk("IDAT", 900)
        assertEquals(false, whole(start))
        assertEquals(false, whole(start.copyOf(400)))
        assertEquals(true, whole(start + chunk("IEND", 0)))
    }

    @Test fun webp() {
        val head = "RIFF".toByteArray() + bytes(100, 0, 0, 0) + "WEBP".toByteArray()
        assertEquals(true, whole(head + ByteArray(96)))
        assertEquals(false, whole(head + ByteArray(40)))
    }

    @Test fun othersAreNotJudged() {
        assertEquals(true, whole("GIF89a".toByteArray()))
        assertEquals(true, whole(ByteArray(0)))
    }
}
