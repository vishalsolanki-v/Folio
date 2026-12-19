package com.folio.app.formats.image

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Tells a picture that was cut off, as by a download that stopped, from a whole one, by following the file's own
 * structure to its end mark. What comes after that, such as the video of a motion photo, doesn't matter.
 */
internal object PictureEnd {
    fun isThere(file: FileChannel): Boolean {
        val head = file.bytes(0, 16)
        fun at(offset: Int, text: String) = text.indices.all { head.getOrNull(offset + it) == text[it].code.toByte() }
        return when {
            head.size > 3 && head.byte(0) == 0xFF && head.byte(1) == 0xD8 -> jpeg(file)
            at(1, "PNG") -> png(file)
            at(0, "RIFF") && at(8, "WEBP") -> (3 downTo 0).fold(0L) { n, i -> n shl 8 or head.byte(4 + i).toLong() } + 8 <= file.size() + 1
            else -> true
        }
    }

    /** Segments with their lengths, then picture data, in which 0xFF is always followed by 0 or a marker. */
    private fun jpeg(file: FileChannel): Boolean {
        var at = 2L
        while (true) {
            val h = file.bytes(at, 4)
            if (h.size < 2) return false
            if (h.byte(0) != 0xFF) return true // not as expected: leave it to the decoder
            when (val marker = h.byte(1)) {
                0xFF -> at++ // filler
                0xD9 -> return true
                0x01, in 0xD0..0xD8 -> at += 2
                else -> {
                    if (h.size < 4) return false
                    at += 2 + (h.byte(2) shl 8 or h.byte(3))
                    if (marker == 0xDA) at = nextMarker(file, at) ?: return false
                }
            }
        }
    }

    /** Where the picture data that starts at [from] ends, or null when the file ends first. */
    private fun nextMarker(file: FileChannel, from: Long): Long? {
        var at = from
        while (true) {
            val part = file.bytes(at, 64 * 1024)
            if (part.size < 2) return null
            for (i in 0 until part.size - 1) {
                if (part[i] != 0xFF.toByte()) continue
                val next = part.byte(i + 1)
                if (next != 0 && next != 0xFF && next !in 0xD0..0xD7) return at + i
            }
            at += part.size - 1
        }
    }

    private fun png(file: FileChannel): Boolean {
        var at = 8L
        while (true) {
            val h = file.bytes(at, 8)
            if (h.size < 8) return false
            val length = (0..3).fold(0L) { n, i -> n shl 8 or h.byte(i).toLong() }
            at += 12 + length
            if (at > file.size()) return false
            if (String(h, 4, 4, Charsets.ISO_8859_1) == "IEND") return true
        }
    }

    private fun ByteArray.byte(i: Int) = this[i].toInt() and 0xFF

    private fun FileChannel.bytes(from: Long, count: Int): ByteArray {
        val buffer = ByteBuffer.allocate(count)
        while (buffer.hasRemaining() && read(buffer, from + buffer.position()) > 0) Unit
        return buffer.array().copyOf(buffer.position())
    }
}
