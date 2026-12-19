package com.folio.app.core.scan

/** How a scanned page looks. */
enum class ScanLook(val label: String) {
    /** White paper and dark text, with colours kept. */
    Clean("Clean"),
    BlackWhite("Black and white"),
    /** As the camera saw it. */
    Photo("Photo"),
}

/**
 * Takes shadows, uneven light and the tint of the paper out of a straightened page. It works out how bright the bare
 * paper is all over the page from a [small] copy, and then shows every pixel as a share of that. No Android classes.
 */
class PageCleaner(small: IntArray, width: Int, height: Int) {
    private val columns = (width / CELL).coerceIn(1, 50)
    private val rows = (height / CELL).coerceIn(1, 50)
    /** The paper's brightness in each cell, for red, green and blue. */
    private val paper: Array<FloatArray>

    init {
        val cells = columns * rows
        val colour = Array(3) { FloatArray(cells) }
        val histogram = IntArray(256)
        for (row in 0 until rows) for (column in 0 until columns) {
            val x0 = column * width / columns; val x1 = ((column + 1) * width / columns).coerceAtLeast(x0 + 1)
            val y0 = row * height / rows; val y1 = ((row + 1) * height / rows).coerceAtLeast(y0 + 1)
            for (c in 0..2) {
                histogram.fill(0)
                for (y in y0 until y1) for (x in x0 until x1) histogram[small[y * width + x] shr SHIFTS[c] and 0xFF]++
                // Most of a cell is paper, even in text; the very brightest pixels may be glare.
                var left = (x1 - x0) * (y1 - y0) * 15 / 100
                var value = 255
                while (value > 0 && left >= histogram[value]) left -= histogram[value--]
                colour[c][row * columns + column] = value.toFloat()
            }
        }
        val bright = FloatArray(cells) { 0.30f * colour[0][it] + 0.59f * colour[1][it] + 0.11f * colour[2][it] }
        var light = bright
        val usual = light.copyOf().also { it.sort() }[cells * 3 / 4]
        // A heading or picture can fill cells with ink. Spreading the light and then drawing it back fills such gaps,
        // and leaves the edge of a shadow where it is.
        repeat(GAP) { light = around(light, ::maxOf) { most, _ -> most } }
        repeat(GAP) { light = around(light, ::minOf) { least, _ -> least } }
        light = around(light, Float::plus) { sum, n -> sum / n }
        // A large dark picture must stay dark: nothing on one page is in deeper shadow than this.
        for (i in 0 until cells) light[i] = maxOf(light[i], usual * DEEPEST_SHADOW, DARKEST_PAPER)
        // The tint is the same all over, so that a coloured picture isn't taken for tinted paper.
        val bare = (0 until cells).filter { bright[it] >= usual }
        paper = Array(3) { c ->
            val tint = (bare.sumOf { colour[c][it].toDouble() } / bare.sumOf { bright[it].toDouble() }.coerceAtLeast(1.0)).toFloat().coerceIn(0.5f, 1.6f)
            FloatArray(cells) { light[it] * tint }
        }
    }

    /** Goes over each cell and its neighbours. */
    private fun around(of: FloatArray, reduce: (Float, Float) -> Float, finish: (Float, Int) -> Float) = FloatArray(of.size) { i ->
        var result = of[i]
        var n = 1
        for (dy in -1..1) for (dx in -1..1) {
            val y = i / columns + dy; val x = i % columns + dx
            if ((dx != 0 || dy != 0) && y in 0 until rows && x in 0 until columns) { result = reduce(result, of[y * columns + x]); n++ }
        }
        finish(result, n)
    }

    /** Cleans row [y] of a page of [width] x [height], whose ARGB pixels start at [offset]. */
    fun clean(pixels: IntArray, offset: Int, width: Int, y: Int, height: Int, look: ScanLook) {
        if (look == ScanLook.Photo) return
        val down = ((y + 0.5f) * rows / height - 0.5f).coerceIn(0f, rows - 1f)
        val top = down.toInt().coerceAtMost(rows - 1)
        val below = minOf(top + 1, rows - 1)
        val part = down - top
        val line = Array(3) { c -> FloatArray(columns) { x -> paper[c][top * columns + x] * (1 - part) + paper[c][below * columns + x] * part } }
        for (x in 0 until width) {
            val across = ((x + 0.5f) * columns / width - 0.5f).coerceIn(0f, columns - 1f)
            val left = across.toInt().coerceAtMost(columns - 1)
            val right = minOf(left + 1, columns - 1)
            val share = across - left
            fun light(c: Int) = line[c][left] * (1 - share) + line[c][right] * share
            val p = pixels[offset + x]
            val r = (p shr 16 and 0xFF) / light(0)
            val g = (p shr 8 and 0xFF) / light(1)
            val b = (p and 0xFF) / light(2)
            pixels[offset + x] = if (look == ScanLook.BlackWhite) {
                // Not a hard switch between black and white, which leaves letters jagged.
                val t = ((0.30f * r + 0.59f * g + 0.11f * b - 0.58f) / 0.26f).coerceIn(0f, 1f)
                val v = (t * t * (3 - 2 * t) * 255).toInt()
                OPAQUE or (v shl 16) or (v shl 8) or v
            } else OPAQUE or (stretched(r) shl 16) or (stretched(g) shl 8) or stretched(b)
        }
    }

    /** Nearly paper becomes white, and nearly black becomes black. */
    private fun stretched(share: Float): Int = ((share - 0.10f) / 0.80f * 255).toInt().coerceIn(0, 255)

    companion object {
        /** The longest side the small copy should have. */
        const val SIDE = 500
        private const val CELL = 10
        private const val GAP = 2
        private const val DEEPEST_SHADOW = 0.45f
        /** Anything darker isn't white paper in poor light. */
        private const val DARKEST_PAPER = 45f
        private const val OPAQUE = 0xFF shl 24
        private val SHIFTS = intArrayOf(16, 8, 0)
    }
}
