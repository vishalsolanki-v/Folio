package com.folio.app.core.image

import com.folio.app.core.files.LocalCopies
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How big a picture becomes. Never enlarges. */
sealed interface Resize {
    fun of(width: Int, height: Int): Pair<Int, Int>

    data object Original : Resize {
        override fun of(width: Int, height: Int) = width to height
    }

    data class Percent(val percent: Int) : Resize {
        override fun of(width: Int, height: Int) = scaled(width, height, percent / 100f)
    }

    data class LongestSide(val pixels: Int) : Resize {
        override fun of(width: Int, height: Int) = scaled(width, height, pixels.toFloat() / maxOf(width, height))
    }

    /** At most [max] pixels in all, so a long screenshot keeps readable text. */
    data class Pixels(val max: Int) : Resize {
        override fun of(width: Int, height: Int) = scaled(width, height, sqrt(max / (width.toFloat() * height)))
    }
}

private fun scaled(width: Int, height: Int, by: Float): Pair<Int, Int> {
    val factor = by.coerceAtMost(1f)
    return (width * factor).roundToInt().coerceAtLeast(1) to (height * factor).roundToInt().coerceAtLeast(1)
}

enum class OutputFormat(val label: String, val extension: String, val mime: String) {
    Jpg("JPG", "jpg", "image/jpeg"),
    Png("PNG", "png", "image/png"),
    WebP("WebP", "webp", "image/webp"),
}

/** One set of choices for a batch of pictures. */
data class ImageJob(
    val resize: Resize = Resize.Original,
    val format: OutputFormat = OutputFormat.Jpg,
    val quality: Int = 80,
    /** Largest file in KB, or null. Doesn't apply to PNG, which has no quality to lower. */
    val maxKb: Int? = null,
    val keepDate: Boolean = true,
)

class Encoded(val bytes: ByteArray, val width: Int, val height: Int)

/**
 * The best picture within [maxBytes]: quality goes down first, and when that isn't enough the picture gets smaller
 * step by step. [encoderFor] makes an encoder for one pixel size. Null when even a tiny picture is too big.
 */
internal fun fitUnder(maxBytes: Int, width: Int, height: Int, encoderFor: (Int, Int) -> (quality: Int) -> ByteArray): Encoded? {
    var scale = 1f
    while (true) {
        val (w, h) = scaled(width, height, scale)
        val encode = encoderFor(w, h)
        val smallest = encode(SizeFit.MIN_QUALITY).size
        if (smallest <= maxBytes) SizeFit.best(maxBytes, encode)?.let { return Encoded(it, w, h) }
        if (maxOf(w, h) < 64) return null
        // Bytes shrink no faster than pixels do, so this skips only sizes that can't fit.
        scale *= sqrt(maxBytes.toFloat() / smallest).coerceAtMost(0.8f)
    }
}

object ImageNames {
    /**
     * Keeps the original name with the new ending. A name that is only a number comes from a picker hiding the real
     * one, so the date taken ("2026:12:15 13:02:11") is used instead when known.
     */
    fun output(original: String, format: OutputFormat, dateTaken: String?): String {
        val base = original.substringBeforeLast('.').trim()
        val fromDate = dateTaken?.takeIf { base.isNotEmpty() && base.all(Char::isDigit) }
            ?.let { Regex("(\\d{4}):(\\d{2}):(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2})").matchEntire(it.trim()) }
            ?.destructured?.let { (y, mo, d, h, mi, s) -> "IMG_$y$mo${d}_$h$mi$s" }
        return LocalCopies.safeName((fromDate ?: base.ifEmpty { "picture" }) + "." + format.extension)
    }
}
