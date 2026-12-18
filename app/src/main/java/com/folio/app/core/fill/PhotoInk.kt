package com.folio.app.core.fill

/**
 * Finds the ink in a photo of a signature on paper: how dark each pixel is against the paper, and where the signature
 * sits. Works on brightness values (0 to 255), so it can be tested without Android.
 */
object PhotoInk {
    class Found(val alpha: IntArray, val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** Null when there is no ink to speak of: a blank page, or a photo of something else that is all one shade. */
    fun find(brightness: IntArray, width: Int, height: Int): Found? {
        if (width <= 0 || height <= 0 || brightness.size < width * height) return null
        val counts = IntArray(256)
        for (v in brightness) counts[v.coerceIn(0, 255)]++
        val paper = level(counts, brightness.size, 0.75) // most of a signature photo is paper
        val ink = level(counts, brightness.size, 0.01)
        if (paper - ink < MIN_CONTRAST) return null
        // Darker than the paper by a margin is ink; full ink from about a third of the way down to the darkest.
        val start = paper - (paper - ink) * 0.25
        val full = paper - (paper - ink) * 0.7
        val alpha = IntArray(brightness.size)
        var left = width; var top = height; var right = -1; var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val v = brightness[i]
            val a = when {
                v >= start -> 0
                v <= full -> 255
                else -> ((start - v) / (start - full) * 255).toInt()
            }
            alpha[i] = a
            if (a >= SOLID) { if (x < left) left = x; if (x > right) right = x; if (y < top) top = y; if (y > bottom) bottom = y }
        }
        if (right < 0 || (right - left + 1) * (bottom - top + 1) < MIN_AREA) return null
        // Ink in a corner a few pixels wide is usually the photo's edge or shadow, not a signature: still kept, the user sees it.
        val pad = maxOf(2, (right - left) / 40)
        return Found(alpha, (left - pad).coerceAtLeast(0), (top - pad).coerceAtLeast(0), (right + pad).coerceAtMost(width - 1), (bottom + pad).coerceAtMost(height - 1))
    }

    private fun level(counts: IntArray, total: Int, part: Double): Int {
        var seen = 0
        val wanted = (total * part).toLong()
        for (v in 0..255) { seen += counts[v]; if (seen >= wanted) return v }
        return 255
    }

    private const val MIN_CONTRAST = 40
    private const val SOLID = 160
    private const val MIN_AREA = 30
}
