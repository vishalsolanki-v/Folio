package com.folio.app.core.image

import java.io.ByteArrayOutputStream

/**
 * A file size a form asks for. Some sites count a KB as 1000 bytes and some as 1024, so a file aims for the stricter
 * reading at both ends and passes either way.
 */
data class KbRange(val minKb: Int, val maxKb: Int) {
    /** A little above the minimum: some forms want more than it, not exactly it. */
    val minBytes: Int get() = if (minKb == 0) 0 else minKb * 1024 + 200
    val maxBytes: Int get() = maxKb * 1000
}

/** Finds the best-looking JPEG inside a size range. */
object SizeFit {
    const val MIN_QUALITY = 10
    private const val MAX_QUALITY = 100
    private const val MAX_COMMENT = 65_533 // a JPEG segment's length field also counts its own two bytes

    /** The highest quality that fits, topped up to the minimum if needed. Null when even the lowest is too big. */
    fun fit(range: KbRange, encode: (quality: Int) -> ByteArray): ByteArray? =
        best(range.maxBytes, encode)?.let { padJpeg(it, range.minBytes) }

    /** The highest quality whose file is at most [maxBytes], or null. */
    fun best(maxBytes: Int, encode: (quality: Int) -> ByteArray): ByteArray? {
        encode(MAX_QUALITY).let { if (it.size <= maxBytes) return it }
        var best: ByteArray? = null
        var low = MIN_QUALITY
        var high = MAX_QUALITY - 1
        while (low <= high) {
            val middle = (low + high) / 2
            val bytes = encode(middle)
            if (bytes.size <= maxBytes) {
                best = bytes
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return best
    }

    /**
     * Brings [jpeg] up to [minBytes] with JPEG comment blocks, which every reader skips: the picture doesn't change.
     * They go after the header (APPn) blocks, which must stay first.
     */
    fun padJpeg(jpeg: ByteArray, minBytes: Int): ByteArray {
        if (jpeg.size >= minBytes) return jpeg
        var at = 2
        while (at + 4 <= jpeg.size && jpeg[at] == 0xFF.toByte() && (jpeg[at + 1].toInt() and 0xF0) == 0xE0) {
            at += 2 + ((jpeg[at + 2].toInt() and 0xFF shl 8) or (jpeg[at + 3].toInt() and 0xFF))
        }
        val out = ByteArrayOutputStream(minBytes + 4)
        out.write(jpeg, 0, at)
        var missing = minBytes - jpeg.size
        while (missing > 0) {
            val text = (missing - 4).coerceIn(0, MAX_COMMENT)
            out.write(0xFF)
            out.write(0xFE)
            out.write(text + 2 shr 8)
            out.write(text + 2 and 0xFF)
            repeat(text) { out.write(' '.code) }
            missing -= text + 4
        }
        out.write(jpeg, at, jpeg.size - at)
        return out.toByteArray()
    }
}
