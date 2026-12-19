package com.folio.app.core.fill

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Turns finger strokes, in screen pixels, into an [InkSignature]. */
object InkShape {
    /** Points closer than this to the last kept one add nothing but size. */
    private const val MIN_STEP_PX = 1.5f

    /** Null when nothing was drawn. [strokes] are x, y pairs; [widthPx] is the line width used on screen. */
    fun signature(strokes: List<List<Float>>, widthPx: Float): InkSignature? {
        val kept = strokes.map(::thinned).filter { it.size >= 2 }
        if (kept.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (s in kept) for (i in s.indices step 2) {
            minX = min(minX, s[i]); maxX = max(maxX, s[i]); minY = min(minY, s[i + 1]); maxY = max(maxY, s[i + 1])
        }
        // Room for the line's own width around the outermost points.
        val pad = widthPx / 2
        minX -= pad; minY -= pad; maxX += pad; maxY += pad
        val w = max(maxX - minX, 1f)
        val h = max(maxY - minY, 1f)
        val normalised = kept.map { s -> s.mapIndexed { i, v -> if (i % 2 == 0) (v - minX) / w else (v - minY) / w } }
        return InkSignature(normalised, aspect = h / w, stroke = widthPx / w)
    }

    private fun thinned(points: List<Float>): List<Float> {
        if (points.size < 4) return if (points.size == 2) points + points else emptyList() // a dot stays a dot
        val out = ArrayList<Float>(points.size)
        out += points[0]; out += points[1]
        for (i in 2 until points.size - 1 step 2) {
            if (hypot(points[i] - out[out.size - 2], points[i + 1] - out[out.size - 1]) >= MIN_STEP_PX) { out += points[i]; out += points[i + 1] }
        }
        val lx = points[points.size - 2]; val ly = points[points.size - 1]
        if (out[out.size - 2] != lx || out[out.size - 1] != ly) { out += lx; out += ly }
        return out
    }
}
