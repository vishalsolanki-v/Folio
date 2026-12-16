package com.folio.app.core.scan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds the sheet of paper in a photo: straight edges first (a Hough transform), then the four of them that make the
 * best page. Works on a small copy, about [SIDE] px on its longest side. No Android classes, so it can be tested and
 * measured anywhere.
 */
object PageFinder {
    const val SIDE = 400

    private const val ANGLES = 180
    private const val LINES = 14
    private const val ENOUGH = 0.55f
    private const val SIZE_FLOOR = 0.2f

    private class Outline(val seen: Float, val area: Float)
    private val nothing = Outline(0f, 0f)

    /** [pixels] are ARGB. Corners in fractions of the picture, or null when no page stands out. */
    fun find(pixels: IntArray, width: Int, height: Int): Corners? {
        if (width < 40 || height < 40 || pixels.size < width * height) return null
        val edges = Edges.of(pixels, width, height)
        val lines = strongLines(edges)
        // Two opposite sides are roughly parallel, and the two pairs roughly at right angles.
        var best: Array<Line>? = null
        var bestRank = 0f
        for (i in lines.indices) for (j in i + 1 until lines.size) {
            val a = lines[i]; val b = lines[j]
            if (apart(a, b) > 40) continue
            for (k in lines.indices) for (l in k + 1 until lines.size) {
                if (k == i || k == j || l == i || l == j || k < i) continue // k < i: the same four were tried the other way round
                val c = lines[k]; val d = lines[l]
                if (apart(c, d) > 40 || apart(a, c) < 45 || apart(b, d) < 45 || apart(a, d) < 45 || apart(b, c) < 45) continue
                val outline = outline(a, b, c, d, width, height)
                if (outline.seen < ENOUGH) continue
                // A frame or table printed on the page has a perfect outline too, so size decides between the ones that are there.
                val rank = outline.seen * (SIZE_FLOOR + (1 - SIZE_FLOOR) * sqrt(outline.area))
                if (rank > bestRank) { bestRank = rank; best = arrayOf(a, b, c, d) }
            }
        }
        val (a, b, c, d) = best ?: return null
        val points = quad(a, b, c, d) ?: return null
        return corners(refined(edges, points), width, height)
    }

    /** How far two lines are from parallel, in degrees. */
    private fun apart(a: Line, b: Line): Int = abs(a.angle - b.angle).let { minOf(it, ANGLES - it) }

    private class Edges(val width: Int, val height: Int, val strength: FloatArray, val angle: FloatArray, val on: BooleanArray, val limit: Float) {
        companion object {
            fun of(pixels: IntArray, width: Int, height: Int): Edges {
                val strength = FloatArray(width * height)
                val angle = FloatArray(width * height)
                // The colour that changes most counts: white paper on a pale blue desk hardly differs in brightness.
                for (shift in intArrayOf(16, 8, 0)) {
                    var plane = FloatArray(width * height) { (pixels[it] shr shift and 0xFF).toFloat() }
                    repeat(2) { plane = blurred(plane, width, height) }
                    for (y in 1 until height - 1) for (x in 1 until width - 1) {
                        val i = y * width + x
                        val gx = (plane[i + 1 - width] + 2 * plane[i + 1] + plane[i + 1 + width] - plane[i - 1 - width] - 2 * plane[i - 1] - plane[i - 1 + width]) / 4
                        val gy = (plane[i + width - 1] + 2 * plane[i + width] + plane[i + width + 1] - plane[i - width - 1] - 2 * plane[i - width] - plane[i - width + 1]) / 4
                        val g = hypot(gx, gy)
                        // By a margin: where red rises as blue falls, the two must not take turns along one edge.
                        if (g > strength[i] * 1.3f) { strength[i] = g; angle[i] = kotlin.math.atan2(gy, gx) }
                    }
                }
                val sorted = strength.copyOf().also { it.sort() }
                val limit = (sorted[(sorted.size * 0.80f).toInt()]).coerceIn(3.5f, 12f)
                val on = BooleanArray(width * height)
                for (y in 2 until height - 2) for (x in 2 until width - 2) {
                    val i = y * width + x
                    val g = strength[i]
                    if (g < limit) continue
                    // Only the crest of an edge, not its slopes.
                    val dx = cos(angle[i]).roundToInt()
                    val dy = sin(angle[i]).roundToInt()
                    on[i] = g >= strength[i + dy * width + dx] && g >= strength[i - dy * width - dx]
                }
                return Edges(width, height, strength, angle, on, limit)
            }

            private fun blurred(from: FloatArray, width: Int, height: Int): FloatArray {
                val across = FloatArray(from.size)
                for (y in 0 until height) for (x in 0 until width) {
                    val i = y * width + x
                    across[i] = (from[if (x > 0) i - 1 else i] + 2 * from[i] + from[if (x < width - 1) i + 1 else i]) / 4
                }
                val out = FloatArray(from.size)
                for (y in 0 until height) for (x in 0 until width) {
                    val i = y * width + x
                    out[i] = (across[if (y > 0) i - width else i] + 2 * across[i] + across[if (y < height - 1) i + width else i]) / 4
                }
                return out
            }
        }
    }

    /** x cos(angle) + y sin(angle) = distance. [up] and [down] count, along the line, edge points brighter on one side and on the other. */
    private class Line(val angle: Int, val distance: Float, val up: IntArray, val down: IntArray, val start: Int) {
        val nx = cosines[angle]
        val ny = sines[angle]
        fun along(x: Float, y: Float) = -x * ny + y * nx
    }

    private val cosines = FloatArray(ANGLES) { cos(Math.PI * it / ANGLES).toFloat() }
    private val sines = FloatArray(ANGLES) { sin(Math.PI * it / ANGLES).toFloat() }

    private fun strongLines(e: Edges): List<Line> {
        val reach = hypot(e.width.toFloat(), e.height.toFloat()).roundToInt() + 2
        val votes = Array(ANGLES) { FloatArray(2 * reach + 1) }
        for (y in 0 until e.height) for (x in 0 until e.width) {
            val i = y * e.width + x
            if (!e.on[i]) continue
            val at = Math.toDegrees(e.angle[i].toDouble()).roundToInt()
            // A strong edge counts for more than a weak one, but printed text must not drown out a pale page edge.
            val weight = minOf(e.strength[i] / e.limit, 2.5f)
            for (turn in -4..4) {
                val angle = Math.floorMod(at + turn, ANGLES)
                votes[angle][(x * cosines[angle] + y * sines[angle]).roundToInt() + reach] += weight
            }
        }
        // Crests of the votes, over a small neighbourhood.
        class Peak(val angle: Int, val distance: Int, val votes: Float)
        val peaks = ArrayList<Peak>()
        val least = minOf(e.width, e.height) * 0.16f
        for (angle in 0 until ANGLES) for (d in 1 until 2 * reach) {
            val v = votes[angle][d] + 0.5f * (votes[angle][d - 1] + votes[angle][d + 1])
            if (v >= least) peaks += Peak(angle, d - reach, v)
        }
        peaks.sortByDescending { it.votes }
        // Rows of text make many parallel lines, so each direction gets its own places.
        val kept = ArrayList<Peak>()
        val perDirection = IntArray(4)
        for (p in peaks) {
            val direction = (p.angle + 22) % ANGLES / 45
            if (perDirection[direction] >= LINES) continue
            val known = kept.any { k ->
                val turn = abs(k.angle - p.angle)
                // Past half a turn the same line has the opposite distance.
                if (turn > ANGLES / 2) ANGLES - turn <= 5 && abs(k.distance + p.distance) <= 7 else turn <= 5 && abs(k.distance - p.distance) <= 7
            }
            if (known) continue
            kept += p
            perDirection[direction]++
            if (perDirection.all { it >= LINES }) break
        }
        return kept.map { line(e, it.angle, it.distance.toFloat(), reach) }
    }

    private fun line(e: Edges, angle: Int, distance: Float, reach: Int): Line {
        val nx = cosines[angle]
        val ny = sines[angle]
        val up = IntArray(2 * reach + 2)
        val down = IntArray(2 * reach + 2)
        for (t in -reach..reach) {
            var side = 0
            for (off in OFFSETS) {
                val x = (nx * (distance + off) - ny * t).roundToInt()
                val y = (ny * (distance + off) + nx * t).roundToInt()
                if (x !in 0 until e.width || y !in 0 until e.height) continue
                val i = y * e.width + x
                if (!e.on[i]) continue
                val along = cos(e.angle[i]) * nx + sin(e.angle[i]) * ny
                if (abs(along) < 0.94f) continue // an edge, but it runs another way
                side = if (along > 0) 1 else -1
                break
            }
            up[t + reach + 1] = up[t + reach] + if (side > 0) 1 else 0
            down[t + reach + 1] = down[t + reach] + if (side < 0) 1 else 0
        }
        return Line(angle, distance, up, down, reach)
    }

    private val OFFSETS = floatArrayOf(0f, 1f, -1f, 2f, -2f)

    private fun crossing(a: Line, b: Line): FloatArray? {
        val det = a.nx * b.ny - a.ny * b.nx
        if (abs(det) < 0.3f) return null
        return floatArrayOf((a.distance * b.ny - b.distance * a.ny) / det, (a.nx * b.distance - b.nx * a.distance) / det)
    }

    /** The corners in order around the page: a-c, a-d, b-d, b-c. */
    private fun quad(a: Line, b: Line, c: Line, d: Line): Array<FloatArray>? =
        arrayOf(crossing(a, c) ?: return null, crossing(a, d) ?: return null, crossing(b, d) ?: return null, crossing(b, c) ?: return null)

    /** How much of the outline is really there, 0 to 1, and how much of the picture it takes. */
    private fun outline(a: Line, b: Line, c: Line, d: Line, width: Int, height: Int): Outline {
        val p = quad(a, b, c, d) ?: return nothing
        val slack = 0.03f * maxOf(width, height)
        if (p.any { it[0] < -slack || it[1] < -slack || it[0] > width + slack || it[1] > height + slack }) return nothing
        val area = area(p) / (width * height)
        if (area < 0.08f || !convex(p)) return nothing
        val sides = arrayOf(a, d, b, c)
        var sum = 0f
        var least = 1f
        var inwards = 0
        val middleX = p.sumOf { it[0].toDouble() }.toFloat() / 4
        val middleY = p.sumOf { it[1].toDouble() }.toFloat() / 4
        for (i in 0..3) {
            val line = sides[i]
            val from = p[i]
            val to = p[(i + 1) % 4]
            val t0 = line.along(from[0], from[1])
            val t1 = line.along(to[0], to[1])
            val lo = (minOf(t0, t1).roundToInt() + line.start).coerceIn(0, line.up.size - 1)
            val hi = (maxOf(t0, t1).roundToInt() + line.start).coerceIn(0, line.up.size - 1)
            if (hi - lo < 0.12f * minOf(width, height)) return nothing
            val up = (line.up[hi] - line.up[lo]).toFloat() / (hi - lo)
            val down = (line.down[hi] - line.down[lo]).toFloat() / (hi - lo)
            val support = maxOf(up, down)
            val centreIsUp = middleX * line.nx + middleY * line.ny > line.distance
            if ((up > down) == centreIsUp) inwards++
            sum += support
            least = minOf(least, support)
        }
        if (least < 0.25f) return nothing
        // Paper is nearly always brighter than what it lies on.
        val bright = when (inwards) { 4 -> 1f; 3 -> 0.95f; else -> 0.88f }
        return Outline((0.6f * sum / 4 + 0.4f * least) * bright, area)
    }

    internal fun area(p: Array<FloatArray>): Float {
        var twice = 0f
        for (i in 0..3) { val q = p[(i + 1) % 4]; twice += p[i][0] * q[1] - q[0] * p[i][1] }
        return abs(twice) / 2
    }

    private fun convex(p: Array<FloatArray>): Boolean {
        var sign = 0
        for (i in 0..3) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0])
            if (abs(cross) < 1f) return false
            val s = if (cross > 0) 1 else -1
            if (sign != 0 && s != sign) return false
            sign = s
        }
        return true
    }

    /** Fits each side again through the edge points next to it, which is finer than the whole degrees and pixels above. */
    private fun refined(e: Edges, p: Array<FloatArray>): Array<FloatArray> {
        val fitted = Array(4) { side ->
            val a = p[side]; val b = p[(side + 1) % 4]
            val length = hypot(b[0] - a[0], b[1] - a[1])
            val dx = (b[0] - a[0]) / length
            val dy = (b[1] - a[1]) / length
            var n = 0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
            var t = length * 0.04f
            while (t < length * 0.96f) {
                var found: Float? = null
                var strongest = e.limit
                for (off in -3..3) {
                    val x = (a[0] + dx * t - dy * off).roundToInt()
                    val y = (a[1] + dy * t + dx * off).roundToInt()
                    if (x !in 1 until e.width - 1 || y !in 1 until e.height - 1) continue
                    val i = y * e.width + x
                    if (abs(-cos(e.angle[i]) * dy + sin(e.angle[i]) * dx) < 0.9f || e.strength[i] < strongest) continue
                    strongest = e.strength[i]
                    found = -(x - a[0]) * dy + (y - a[1]) * dx
                }
                found?.let { n++; sx += t; sy += it; sxx += t.toDouble() * t; sxy += t.toDouble() * it }
                t += 1f
            }
            val spread = n * sxx - sx * sx
            val (slope, start) = if (n >= 12 && spread > 1) ((n * sxy - sx * sy) / spread).let { it to (sy - it * sx) / n } else 0.0 to 0.0
            // Two points on the fitted side.
            floatArrayOf(
                a[0] - dy * start.toFloat(), a[1] + dx * start.toFloat(),
                b[0] - dy * (start + slope * length).toFloat(), b[1] + dx * (start + slope * length).toFloat(),
            )
        }
        return Array(4) { i -> meeting(fitted[(i + 3) % 4], fitted[i]) ?: p[i] }
    }

    private fun meeting(a: FloatArray, b: FloatArray): FloatArray? {
        val ax = a[2] - a[0]; val ay = a[3] - a[1]
        val bx = b[2] - b[0]; val by = b[3] - b[1]
        val det = ax * by - ay * bx
        if (abs(det) < 1e-3f) return null
        val t = ((b[0] - a[0]) * by - (b[1] - a[1]) * bx) / det
        return floatArrayOf(a[0] + ax * t, a[1] + ay * t)
    }

    /** In reading order: the corner nearest the top left first, then clockwise. */
    private fun corners(p: Array<FloatArray>, width: Int, height: Int): Corners {
        val points = p.map { Spot(((it[0] + 0.5f) / width).coerceIn(0f, 1f), ((it[1] + 0.5f) / height).coerceIn(0f, 1f)) }
        val q = p.map { it }
        var twice = 0f
        for (i in 0..3) { val n = q[(i + 1) % 4]; twice += q[i][0] * n[1] - n[0] * q[i][1] }
        val clockwise = if (twice > 0) points else points.reversed()
        val first = clockwise.indices.minBy { clockwise[it].x * width + clockwise[it].y * height }
        return Corners(clockwise[first], clockwise[(first + 1) % 4], clockwise[(first + 2) % 4], clockwise[(first + 3) % 4])
    }
}
