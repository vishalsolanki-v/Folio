package com.folio.app.formats.pdf

/** The part of a page to show, as fractions (0..1) of the whole page. */
data class PageCrop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /** The smallest area holding both, so trimming never hides anything either of them shows. */
    fun union(other: PageCrop) = PageCrop(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    /**
     * This page's area inside the document-wide [document] trim: the same width as every other page, so the text scale
     * never changes, but only as tall as its own content. A half-empty last page doesn't show its blank half.
     */
    fun within(document: PageCrop) = PageCrop(minOf(left, document.left), top, maxOf(right, document.right), bottom)

    companion object {
        val Full = PageCrop(0f, 0f, 1f, 1f)

        /** A page with nothing on it: a strip in the middle, as wide as any content area. */
        val Blank = PageCrop(0.5f, 0.44f, 0.5f, 0.56f)

        /** Paper left around the content so text never touches the edge. */
        private const val BREATHING_ROOM = 0.025f
        /** A nearly empty page (one word, a page number) isn't blown up beyond this. */
        private const val MIN_WIDTH = 0.6f
        private const val MIN_HEIGHT = 0.12f
        /** Only (almost) pure white counts as empty: thin or pale grey print fades close to white in a small render. */
        private const val WHITE = 254

        /** Where the ink is on a page rendered on white ([pixels], ARGB, row by row); null for a blank page. */
        fun ofContent(pixels: IntArray, width: Int, height: Int): PageCrop? {
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            for (y in 0 until height) for (x in 0 until width) {
                val p = pixels[y * width + x]
                if ((p shr 16 and 0xFF) >= WHITE && (p shr 8 and 0xFF) >= WHITE && (p and 0xFF) >= WHITE) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            if (maxX < 0) return null
            val (left, right) = widen(minX.toFloat() / width, (maxX + 1f) / width, MIN_WIDTH)
            val (top, bottom) = widen(minY.toFloat() / height, (maxY + 1f) / height, MIN_HEIGHT)
            return PageCrop(left, top, right, bottom)
        }

        /** Adds the breathing room, then grows to at least [min] around the same centre, staying on the page. */
        private fun widen(from: Float, to: Float, min: Float): Pair<Float, Float> {
            val start = (from - BREATHING_ROOM).coerceAtLeast(0f)
            val end = (to + BREATHING_ROOM).coerceAtMost(1f)
            if (end - start >= min) return start to end
            val shifted = ((start + end - min) / 2).coerceIn(0f, 1f - min)
            return shifted to shifted + min
        }
    }
}
