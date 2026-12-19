package com.folio.app.core.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import com.folio.app.core.files.CacheCleaner
import com.folio.app.core.image.CropArea
import com.folio.app.core.image.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** From a photo of a page to the page. */
object ScanPage {
    /** Photos are kept at this size at most: 300 dpi for an A4 page that fills two thirds of the photo, with room to spare. */
    private const val KEPT_PIXELS = 17_000_000

    /** Copies a photo into [file], upright and without its camera and location tags. False when it can't be read. */
    suspend fun keep(context: Context, photo: Uri, file: File): Boolean {
        val bitmap = try {
            Pictures.loadWithin(context, photo, KEPT_PIXELS)
        } catch (_: OutOfMemoryError) {
            Pictures.loadWithin(context, photo, KEPT_PIXELS / 4)
        } ?: return false
        return withContext(Dispatchers.IO) {
            val opaque = if (bitmap.hasAlpha()) Pictures.render(bitmap, CropArea(0, 0, bitmap.width, bitmap.height), bitmap.width, bitmap.height).also { bitmap.recycle() } else bitmap
            val unfinished = File(file.path + CacheCleaner.UNFINISHED)
            try {
                file.parentFile?.mkdirs()
                unfinished.outputStream().use { opaque.compress(Bitmap.CompressFormat.JPEG, 90, it) } && unfinished.renameTo(file)
            } finally {
                unfinished.delete()
                opaque.recycle()
            }
        }
    }

    /** Where the page is in [photo], or null when it doesn't stand out. */
    suspend fun find(context: Context, photo: Uri): Corners? {
        val bitmap = Pictures.loadAtLeast(context, photo, PageFinder.SIDE) ?: return null
        return withContext(Dispatchers.Default) {
            val (pixels, width, height) = small(bitmap, PageFinder.SIDE)
            bitmap.recycle()
            PageFinder.find(pixels, width, height)
        }
    }

    /** The page inside [corners], flat, with [turns] quarter turns and [look], in at most [pixels]. Null if unreadable. */
    suspend fun render(context: Context, photo: Uri, corners: Corners, turns: Int, look: ScanLook, pixels: Int): Bitmap? {
        val source = Pictures.loadAtLeastPixels(context, photo, (pixels / corners.area.coerceAtLeast(0.05f)).toInt()) ?: return null
        return withContext(Dispatchers.Default) {
            val (wide, high) = corners.size(source.width, source.height)
            val scale = minOf(1f, sqrt(pixels / (wide * high)))
            val w = (wide * scale).roundToInt().coerceAtLeast(1)
            val h = (high * scale).roundToInt().coerceAtLeast(1)
            val page = flat(source, corners, turns, if (turns % 2 == 0) w else h, if (turns % 2 == 0) h else w)
            source.recycle()
            ensureActive()
            if (look != ScanLook.Photo) clean(page, look) { ensureActive() }
            page
        }
    }

    /** [width] and [height] are those of the result, after turning. */
    private fun flat(source: Bitmap, corners: Corners, turns: Int, width: Int, height: Int): Bitmap {
        val from = corners.all.flatMap { listOf(it.x * source.width, it.y * source.height) }.toFloatArray()
        val places = listOf(0f to 0f, width.toFloat() to 0f, width.toFloat() to height.toFloat(), 0f to height.toFloat())
        val to = (0..3).flatMap { places[(it + turns) % 4].toList() }.toFloatArray()
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(page).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, Matrix().apply { setPolyToPoly(from, 0, to, 0, 4) }, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        }
        return page
    }

    /** In strips, so a page at full size isn't in memory twice. */
    private fun clean(page: Bitmap, look: ScanLook, checkActive: () -> Unit) {
        val (pixels, width, height) = small(page, PageCleaner.SIDE)
        val cleaner = PageCleaner(pixels, width, height)
        val strip = IntArray(page.width * 64)
        for (top in 0 until page.height step 64) {
            checkActive()
            val rows = minOf(64, page.height - top)
            page.getPixels(strip, 0, page.width, 0, top, page.width, rows)
            for (row in 0 until rows) cleaner.clean(strip, row * page.width, page.width, top + row, page.height, look)
            page.setPixels(strip, 0, page.width, 0, top, page.width, rows)
        }
    }

    private fun small(bitmap: Bitmap, side: Int): Triple<IntArray, Int, Int> {
        val scale = minOf(1f, side.toFloat() / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val copy = Pictures.render(bitmap, CropArea(0, 0, bitmap.width, bitmap.height), width, height)
        return Triple(IntArray(width * height).also { copy.getPixels(it, 0, width, 0, 0, width, height) }, width, height).also { copy.recycle() }
    }
}
