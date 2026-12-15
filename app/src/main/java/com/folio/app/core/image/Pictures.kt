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
    suspend fun load(context: Context, uri: Uri, maxSide: Int = 4096): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val stored = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@runCatching null
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            transformed(stored, uprightMatrix(orientation)).also { if (it !== stored) stored.recycle() }
        }.getOrNull()
    }

    /** A quarter turn clockwise. [source] stays usable: it may still be on screen. */
    fun rotated(source: Bitmap): Bitmap = transformed(source, Matrix().apply { postRotate(90f) })

    /** [area] of [source] at exactly [width] x [height], on white so see-through pictures don't turn black as JPG. */
    fun render(source: Bitmap, area: CropArea, width: Int, height: Int): Bitmap {
        var from = source
        var rect = Rect(area.left, area.top, area.left + area.width, area.top + area.height)
        // One big reduction skips pixels and leaves jagged edges, so halve until the last step is under 2x.
        while (rect.width() >= width * 2 && rect.height() >= height * 2) {
            val half = onWhite(from, rect, rect.width() / 2, rect.height() / 2)
            if (from !== source) from.recycle()
            from = half
            rect = Rect(0, 0, half.width, half.height)
        }
        return onWhite(from, rect, width, height).also { if (from !== source) from.recycle() }
    }

    fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun onWhite(source: Bitmap, area: Rect, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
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
