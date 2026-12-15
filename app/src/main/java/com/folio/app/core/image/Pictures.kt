package com.folio.app.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Bitmap work shared by the image tools. Never touches the original file. */
object Pictures {
    /** Reads [uri] upright (phones store most portrait photos sideways), at most about [maxSide] px. Null if unreadable. */
    suspend fun load(context: Context, uri: Uri, maxSide: Int = 4096): Bitmap? = load(context, uri) { longest ->
        generateSequence(1) { it * 2 }.first { longest / it <= maxSide }
    }

    /** Like [load], but at least [side] px on the longest side when the picture has that many, for a sharp reduction. */
    suspend fun loadAtLeast(context: Context, uri: Uri, side: Int): Bitmap? = load(context, uri) { longest ->
        generateSequence(1) { it * 2 }.first { longest / (it * 2) < side }
    }

    /** An upright picture with at least the pixels it needs, and the exact size it should become. */
    class Source(val bitmap: Bitmap, val width: Int, val height: Int)

    /** Reads [uri] upright for [resize], decoding no more than needed. Null if unreadable. */
    suspend fun loadFor(context: Context, uri: Uri, resize: Resize): Source? {
        val (storedWidth, storedHeight) = size(context, uri) ?: return null
        val (width, height) = resize.of(storedWidth, storedHeight)
        val bitmap = loadAtLeast(context, uri, maxOf(width, height)) ?: return null
        // From the stored size, not the decoded one, which may already be a reduced copy. Turned pictures swap sides.
        val turned = (bitmap.width > bitmap.height) != (storedWidth > storedHeight)
        return if (turned) Source(bitmap, height, width) else Source(bitmap, width, height)
    }

    /** Width and height as stored (before any EXIF turn), or null if unreadable. */
    suspend fun size(context: Context, uri: Uri): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        runCatching { storedSize(context, uri) }.getOrNull()?.takeIf { it.first > 0 && it.second > 0 }
    }

    suspend fun tag(context: Context, uri: Uri, name: String): String? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(name) } }.getOrNull()
    }

    private fun storedSize(context: Context, uri: Uri): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        return bounds.outWidth to bounds.outHeight
    }

    private suspend fun load(context: Context, uri: Uri, sampleFor: (longest: Int) -> Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val (width, height) = storedSize(context, uri)
            val options = BitmapFactory.Options().apply { inSampleSize = sampleFor(maxOf(width, height)) }
            val stored = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@runCatching null
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            transformed(stored, uprightMatrix(orientation)).also { if (it !== stored) stored.recycle() }
        }.onFailure { if (it is OutOfMemoryError) throw it }.getOrNull()
    }

    /** A quarter turn clockwise. [source] stays usable: it may still be on screen. */
    fun rotated(source: Bitmap): Bitmap = transformed(source, Matrix().apply { postRotate(90f) })

    /**
     * [area] of [source] at exactly [width] x [height], on white so see-through pictures don't turn black as JPG.
     * A null [background] keeps them see-through.
     */
    fun render(source: Bitmap, area: CropArea, width: Int, height: Int, background: Int? = Color.WHITE): Bitmap {
        var from = source
        var rect = Rect(area.left, area.top, area.left + area.width, area.top + area.height)
        // One big reduction skips pixels and leaves jagged edges, so halve until the last step is under 2x.
        while (rect.width() >= width * 2 && rect.height() >= height * 2) {
            val half = drawn(from, rect, rect.width() / 2, rect.height() / 2, background)
            if (from !== source) from.recycle()
            from = half
            rect = Rect(0, 0, half.width, half.height)
        }
        return drawn(from, rect, width, height, background).also { if (from !== source) from.recycle() }
    }

    fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun drawn(source: Bitmap, area: Rect, width: Int, height: Int, background: Int?): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            background?.let { drawColor(it) }
            drawBitmap(source, area, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        }
        return out
    }

    private fun transformed(source: Bitmap, matrix: Matrix): Bitmap {
        if (matrix.isIdentity) return source
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun uprightMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(-90f)
        }
    }
}
