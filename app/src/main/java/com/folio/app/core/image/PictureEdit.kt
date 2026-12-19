package com.folio.app.core.image

import kotlin.math.abs
import kotlin.math.roundToInt

/** The part of the crop frame a finger holds: a corner, the middle of an edge, or the inside, which moves it. */
enum class CropHandle(val x: Int, val y: Int) {
    TopLeft(-1, -1), TopRight(1, -1), BottomLeft(-1, 1), BottomRight(1, 1),
    Top(0, -1), Left(-1, 0), Right(1, 0), Bottom(0, 1),
    Inside(0, 0);

    val corner: Boolean get() = x != 0 && y != 0
}

/**
 * Quarter [turns] clockwise, and then the part to keep, in fractions of the turned picture. It fits the picture at any
 * resolution. Shapes ("ratio") are in the same fractions: the frame's width divided by its height, where 1 has the
 * picture's own shape.
 */
data class PictureEdit(val turns: Int = 0, val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val cropped: Boolean get() = left > 0f || top > 0f || right < 1f || bottom < 1f

    /** Another quarter turn. The frame stays on the same part of the picture. */
    fun turned() = PictureEdit((turns + 1) % 4, left = 1 - bottom, top = left, right = 1 - top, bottom = right)

    /** The same part in the picture as it was before turning. */
    fun beforeTurning(): PictureEdit = generateSequence(this) { it.turned() }.first { it.turns == 0 }

    /** The part to keep of a picture of [pictureWidth] x [pictureHeight], which is turned already. Never empty. */
    fun area(pictureWidth: Int, pictureHeight: Int): CropArea {
        val x = (left * pictureWidth).roundToInt().coerceIn(0, pictureWidth - 1)
        val y = (top * pictureHeight).roundToInt().coerceIn(0, pictureHeight - 1)
        return CropArea(x, y, ((right * pictureWidth).roundToInt() - x).coerceIn(1, pictureWidth - x), ((bottom * pictureHeight).roundToInt() - y).coerceIn(1, pictureHeight - y))
    }

    /** What is left, in pixels, of a picture that measures [pictureWidth] x [pictureHeight] before turning. */
    fun size(pictureWidth: Int, pictureHeight: Int): Pair<Int, Int> =
        beforeTurning().area(pictureWidth, pictureHeight).let { if (turns % 2 == 0) it.width to it.height else it.height to it.width }

    /**
     * After pulling [handle] by [dx], [dy] from where it is here. Stops at the picture's edges and at [minWidth],
     * [minHeight]. With a [ratio] the corners keep that shape, and edges can't be pulled.
     */
    fun dragged(handle: CropHandle, dx: Float, dy: Float, ratio: Float?, minWidth: Float, minHeight: Float): PictureEdit =
        pulled(handle, dx, dy, ratio, minOf(minWidth, width), minOf(minHeight, height)) // one that is smaller already may stay so

    private fun pulled(handle: CropHandle, dx: Float, dy: Float, ratio: Float?, minWidth: Float, minHeight: Float): PictureEdit = when {
        handle == CropHandle.Inside -> {
            val x = (left + dx).coerceIn(0f, 1 - width)
            val y = (top + dy).coerceIn(0f, 1 - height)
            copy(left = x, top = y, right = x + width, bottom = y + height)
        }
        ratio == null -> copy(
            left = if (handle.x < 0) (left + dx).coerceIn(0f, (right - minWidth).coerceAtLeast(0f)) else left,
            right = if (handle.x > 0) (right + dx).coerceIn((left + minWidth).coerceAtMost(1f), 1f) else right,
            top = if (handle.y < 0) (top + dy).coerceIn(0f, (bottom - minHeight).coerceAtLeast(0f)) else top,
            bottom = if (handle.y > 0) (bottom + dy).coerceIn((top + minHeight).coerceAtMost(1f), 1f) else bottom,
        )
        !handle.corner -> this
        else -> {
            // The opposite corner stays where it is.
            val fromX = if (handle.x < 0) right else left
            val fromY = if (handle.y < 0) bottom else top
            val room = minOf(if (handle.x < 0) fromX else 1 - fromX, (if (handle.y < 0) fromY else 1 - fromY) * ratio)
            val byWidth = width + dx * handle.x
            val byHeight = (height + dy * handle.y) * ratio
            // Follows the finger in the direction it moves most.
            val wanted = if (abs(byWidth - width) >= abs(byHeight - width)) byWidth else byHeight
            val w = wanted.coerceIn(maxOf(minWidth, minHeight * ratio).coerceAtMost(room), room)
            val h = w / ratio
            copy(
                left = if (handle.x < 0) fromX - w else fromX, right = if (handle.x < 0) fromX else fromX + w,
                top = if (handle.y < 0) fromY - h else fromY, bottom = if (handle.y < 0) fromY else fromY + h,
            ).inside()
        }
    }

    /** The largest frame of [ratio], as near as possible to where the frame is now. */
    fun withRatio(ratio: Float): PictureEdit {
        val w = minOf(1f, ratio)
        val h = w / ratio
        val x = ((left + right) / 2 - w / 2).coerceIn(0f, 1 - w)
        val y = ((top + bottom) / 2 - h / 2).coerceIn(0f, (1 - h).coerceAtLeast(0f))
        return copy(left = x, top = y, right = x + w, bottom = y + h).inside()
    }

    /** Rounding must not leave a frame a hair outside the picture. */
    private fun inside() = copy(left = left.coerceIn(0f, 1f), top = top.coerceIn(0f, 1f), right = right.coerceIn(0f, 1f), bottom = bottom.coerceIn(0f, 1f))

    fun store(): String = "$turns $left $top $right $bottom"

    companion object {
        /** Reads what [store] wrote; anything else is no edit. */
        fun restore(text: String?): PictureEdit = runCatching {
            val (turns, l, t, r, b) = text!!.split(' ')
            PictureEdit(turns.toInt(), l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()).also { require(it.turns in 0..3 && it.left < it.right && it.top < it.bottom) }
        }.getOrDefault(PictureEdit())
    }
}
