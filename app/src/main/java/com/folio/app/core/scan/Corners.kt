package com.folio.app.core.scan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** A place in a picture, in fractions of its width and height. */
data class Spot(val x: Float, val y: Float)

/** Where the page is in an upright photo. Clockwise from the top left, in fractions, so it fits any resolution. */
data class Corners(val topLeft: Spot, val topRight: Spot, val bottomRight: Spot, val bottomLeft: Spot) {
    val all: List<Spot> get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Moves corner [index] (as in [all]) to [to], unless the page would fold over or get too thin to grab again. */
    fun moved(index: Int, to: Spot): Corners {
        val spot = Spot(to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))
        val next = of(all.toMutableList().apply { set(index, spot) })
        return if (next.usable) next else this
    }

    /** Moves whole sides inwards, for those who can't drag. */
    fun narrowed(left: Float = 0f, top: Float = 0f, right: Float = 0f, bottom: Float = 0f): Corners {
        fun Spot.by(x: Float, y: Float) = Spot((this.x + x).coerceIn(0f, 1f), (this.y + y).coerceIn(0f, 1f))
        val next = Corners(topLeft.by(left, top), topRight.by(-right, top), bottomRight.by(-right, -bottom), bottomLeft.by(left, -bottom))
        return if (next.usable) next else this
    }

    /** Each corner turns the same way, by enough to still be a page. */
    val usable: Boolean get() {
        val p = all
        return p.indices.all { i ->
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0.004f
        }
    }

    /** The part of the photo it covers, 0 to 1. */
    val area: Float get() {
        val p = all
        return abs(p.indices.sumOf { i -> val q = p[(i + 1) % 4]; (p[i].x * q.y - q.x * p[i].y).toDouble() }).toFloat() / 2
    }

    /**
     * The flat page's width and height in pixels, for a photo of [width] x [height]. A page seen at an angle looks
     * shorter than it is. Its true shape follows from how its sides run together, for a camera looking at the middle
     * of the photo (Zhang and He, "Whiteboard scanning and image enhancement").
     */
    fun size(width: Int, height: Int): Pair<Float, Float> {
        fun side(a: Spot, b: Spot) = hypot((a.x - b.x) * width, (a.y - b.y) * height)
        val wide = maxOf(side(topLeft, topRight), side(bottomLeft, bottomRight)).coerceAtLeast(1f)
        val high = maxOf(side(topLeft, bottomLeft), side(topRight, bottomRight)).coerceAtLeast(1f)
        val seen = wide / high
        val shape = trueShape(width, height)?.takeIf { it / seen in 0.6f..1.67f } ?: seen
        // The side that needs stretching grows, so no detail is lost.
        return if (shape > seen) high * shape to high else wide to wide / shape
    }

    private fun trueShape(width: Int, height: Int): Float? {
        fun point(s: Spot) = doubleArrayOf((s.x - 0.5) * width, (s.y - 0.5) * height, 1.0)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val m1 = point(topLeft); val m2 = point(topRight); val m3 = point(bottomLeft); val m4 = point(bottomRight)
        val k2 = dot(cross(m1, m4), m3) / dot(cross(m2, m4), m3)
        val k3 = dot(cross(m1, m4), m2) / dot(cross(m3, m4), m2)
        val n2 = DoubleArray(3) { k2 * m2[it] - m1[it] }
        val n3 = DoubleArray(3) { k3 * m3[it] - m1[it] }
        // Seen straight on, the sides don't run together and nothing needs correcting.
        if (abs(n2[2]) < 0.02 || abs(n3[2]) < 0.02) {
            if (abs(n2[2]) < 0.02 && abs(n3[2]) < 0.02) return null
            // Tilted about one axis only: the focal length can't be worked out, so a usual phone camera's is taken.
            return shapeFor(n2, n3, square(1.1 * maxOf(width, height)))
        }
        val focal = -(n2[0] * n3[0] + n2[1] * n3[1]) / (n2[2] * n3[2])
        val longest = maxOf(width, height).toDouble()
        if (focal.isNaN() || focal !in square(0.5 * longest)..square(4 * longest)) return shapeFor(n2, n3, square(1.1 * longest))
        return shapeFor(n2, n3, focal)
    }

    private fun shapeFor(n2: DoubleArray, n3: DoubleArray, focalSquared: Double): Float? {
        fun length(n: DoubleArray) = (n[0] * n[0] + n[1] * n[1]) / focalSquared + n[2] * n[2]
        return sqrt(length(n2) / length(n3)).toFloat().takeIf { it.isFinite() && it > 0 }
    }

    private fun square(x: Double) = x * x

    fun store(): String = all.joinToString(" ") { "${it.x} ${it.y}" }

    companion object {
        val whole = Corners(Spot(0f, 0f), Spot(1f, 0f), Spot(1f, 1f), Spot(0f, 1f))

        private fun of(p: List<Spot>) = Corners(p[0], p[1], p[2], p[3])

        /** Reads what [store] wrote; null for anything else. */
        fun restore(text: String?): Corners? = runCatching {
            val n = text!!.split(' ').map { it.toFloat() }
            require(n.size == 8 && n.all { it in 0f..1f })
            of(n.chunked(2) { (x, y) -> Spot(x, y) }).also { require(it.usable) }
        }.getOrNull()
    }
}
