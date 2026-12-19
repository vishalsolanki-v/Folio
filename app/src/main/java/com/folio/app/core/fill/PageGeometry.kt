package com.folio.app.core.fill

import kotlin.math.max
import kotlin.math.min

/** A rectangle in points on the page as it is shown, from its top-left corner. */
data class Box(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    operator fun contains(point: Pair<Float, Float>): Boolean = point.first in x..right && point.second in y..bottom
}

/**
 * Where a page's visible area (its crop box, from [left], [bottom], [width] by [height] in PDF user space) lies, and
 * how much it is turned clockwise when shown ([rotation]). Converts between the page as the user sees it (y down) and
 * the PDF's own coordinates (y up).
 */
data class PageGeometry(val left: Float, val bottom: Float, val width: Float, val height: Float, val rotation: Int = 0) {
    /** 0, 90, 180 or 270; anything else is ignored, as PDF viewers do. */
    val turn: Int = if (rotation % 90 != 0) 0 else ((rotation % 360) + 360) % 360
    val shownWidth: Float get() = if (turn == 90 || turn == 270) height else width
    val shownHeight: Float get() = if (turn == 90 || turn == 270) width else height

    /** A shown point in PDF user space. */
    fun toPdf(x: Float, y: Float): Pair<Float, Float> = when (turn) {
        90 -> (left + y) to (bottom + x)
        180 -> (left + width - x) to (bottom + y)
        270 -> (left + width - y) to (bottom + height - x)
        else -> (left + x) to (bottom + height - y)
    }

    /** A point in PDF user space as shown. */
    fun toShown(x: Float, y: Float): Pair<Float, Float> = when (turn) {
        90 -> (y - bottom) to (x - left)
        180 -> (left + width - x) to (y - bottom)
        270 -> (bottom + height - y) to (left + width - x)
        else -> (x - left) to (bottom + height - y)
    }

    /** A rectangle in PDF user space (two opposite corners) as shown. */
    fun toShown(x1: Float, y1: Float, x2: Float, y2: Float): Box {
        val (ax, ay) = toShown(x1, y1)
        val (bx, by) = toShown(x2, y2)
        return Box(min(ax, bx), min(ay, by), max(ax, bx) - min(ax, bx), max(ay, by) - min(ay, by))
    }

    /**
     * The matrix (a, b, c, d, e, f, as in the PDF `cm` operator) that puts a drawing made for the shown page onto the
     * page itself. The drawing is a page [overlayHeight] points high whose top-left corner is the shown page's, with
     * PDF's y-up coordinates.
     */
    fun overlayMatrix(overlayHeight: Float): FloatArray = when (turn) {
        90 -> floatArrayOf(0f, 1f, -1f, 0f, left + overlayHeight, bottom)
        180 -> floatArrayOf(-1f, 0f, 0f, -1f, left + width, bottom + overlayHeight)
        270 -> floatArrayOf(0f, -1f, 1f, 0f, left + width - overlayHeight, bottom + height)
        else -> floatArrayOf(1f, 0f, 0f, 1f, left, bottom + height - overlayHeight)
    }

    /** Keeps an item of [w] by [h] points at [x], [y] on the page, or as close to it as it fits. */
    fun clamp(x: Float, y: Float, w: Float, h: Float): Pair<Float, Float> =
        x.coerceIn(0f, max(0f, shownWidth - w)) to y.coerceIn(0f, max(0f, shownHeight - h))
}
