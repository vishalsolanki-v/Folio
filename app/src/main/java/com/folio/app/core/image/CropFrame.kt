package com.folio.app.core.image

import kotlin.math.roundToInt

/** A part of a picture, in its own pixels. */
data class CropArea(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * What a fixed-shape frame shows of a picture. [zoom] 1 is the largest area of that shape that fits; the centre is in
 * fractions of the picture, so the same frame works at any resolution.
 */
data class CropFrame(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {

    /** The visible area for a frame of [aspect] (width / height). Always inside the picture. */
    fun area(imageWidth: Int, imageHeight: Int, aspect: Float): CropArea {
        val (w, h) = visible(imageWidth, imageHeight, aspect)
        val width = w.roundToInt().coerceIn(1, imageWidth)
        val height = h.roundToInt().coerceIn(1, imageHeight)
        return CropArea(
            left = (centerX * imageWidth - width / 2f).roundToInt().coerceIn(0, imageWidth - width),
            top = (centerY * imageHeight - height / 2f).roundToInt().coerceIn(0, imageHeight - height),
            width = width,
            height = height,
        )
    }

    /** After a drag of [panX], [panY] (fractions of the frame) and a pinch of [zoomBy]. Stops at the picture's edges. */
    fun moved(panX: Float, panY: Float, zoomBy: Float, imageWidth: Int, imageHeight: Int, aspect: Float): CropFrame {
        val next = copy(zoom = (zoom * zoomBy).coerceIn(1f, MAX_ZOOM))
        val (w, h) = next.visible(imageWidth, imageHeight, aspect)
        val halfX = (w / imageWidth / 2).coerceAtMost(0.5f)
        val halfY = (h / imageHeight / 2).coerceAtMost(0.5f)
        return next.copy(
            centerX = (centerX - panX * w / imageWidth).coerceIn(halfX, 1 - halfX),
            centerY = (centerY - panY * h / imageHeight).coerceIn(halfY, 1 - halfY),
        )
    }

    private fun visible(imageWidth: Int, imageHeight: Int, aspect: Float): Pair<Float, Float> {
        val width = minOf(imageWidth.toFloat(), imageHeight * aspect)
        return width / zoom to width / aspect / zoom
    }

    companion object {
        const val MAX_ZOOM = 8f
    }
}
