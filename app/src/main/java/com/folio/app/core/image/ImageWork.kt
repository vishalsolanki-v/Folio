package com.folio.app.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Does an [ImageJob] for one picture, into a new file. The original is only read. */
object ImageWork {
    sealed interface Outcome
    class Done(val file: File, val width: Int, val height: Int) : Outcome
    class Failed(val message: String) : Outcome

    /** Room for the date tags, so a file with them still fits the limit. */
    private const val TAG_BYTES = 1_500
    private val DATE_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
    )

    /** Writes the result to its own folder inside [dir], under the name it should be saved with. */
    suspend fun run(context: Context, uri: Uri, name: String, job: ImageJob, dir: File): Outcome = withContext(Dispatchers.Default) {
        try {
            val (storedWidth, storedHeight) = Pictures.size(context, uri) ?: return@withContext Failed("Folio couldn't read this picture.")
            val needed = job.resize.of(storedWidth, storedHeight).let { maxOf(it.first, it.second) }
            val source = Pictures.loadAtLeast(context, uri, needed) ?: return@withContext Failed("Folio couldn't read this picture.")
            ensureActive()
            // From the stored size, not the decoded one, which may already be a reduced copy. Turned pictures swap sides.
            val turned = (source.width > source.height) != (storedWidth > storedHeight)
            val (width, height) = if (turned) job.resize.of(storedHeight, storedWidth) else job.resize.of(storedWidth, storedHeight)
            val dates = DATE_TAGS.mapNotNull { tag -> Pictures.tag(context, uri, tag)?.let { tag to it } }
            val encoded = encode(source, width, height, job) { ensureActive() } ?: return@withContext Failed("This picture can't fit in ${job.maxKb} KB.")
            source.recycle()
            ensureActive()
            val folder = File(dir, "${System.nanoTime()}").apply { mkdirs() }
            val file = File(folder, ImageNames.output(name, job.format, dates.toMap()[ExifInterface.TAG_DATETIME_ORIGINAL].takeIf { job.keepDate }))
            file.writeBytes(encoded.bytes)
            // A picture without its date is still a good result, so a format that refuses tags doesn't fail the job.
            if (job.keepDate && dates.isNotEmpty()) runCatching {
                ExifInterface(file).apply {
                    dates.forEach { (tag, value) -> setAttribute(tag, value) }
                    setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_NORMAL}") // already turned upright
                }.saveAttributes()
            }.onFailure { file.writeBytes(encoded.bytes) } // it may have stopped halfway
            Done(file, encoded.width, encoded.height)
        } catch (_: OutOfMemoryError) {
            Failed("This picture is too large for this phone. Choose a smaller size.")
        } catch (_: java.io.IOException) {
            Failed("There isn't enough free space.")
        }
    }

    /** [checkActive] throws once the job is cancelled; one picture can take dozens of tries. */
    private fun encode(source: Bitmap, width: Int, height: Int, job: ImageJob, checkActive: () -> Unit): Encoded? {
        val background = Color.WHITE.takeIf { job.format == OutputFormat.Jpg } // the only one that can't be see-through
        // A second copy of a large photo costs up to 200 MB, so it is only made when something changes.
        val usable = (background == null || !source.hasAlpha()) && source.colorSpace?.isSrgb == true
        fun sized(w: Int, h: Int) =
            if (usable && w == source.width && h == source.height) source
            else Pictures.render(source, CropArea(0, 0, source.width, source.height), w, h, background)
        fun release(bitmap: Bitmap?) { if (bitmap !== source) bitmap?.recycle() }
        val maxKb = job.maxKb
        if (maxKb == null || job.format == OutputFormat.Png) {
            val bitmap = sized(width, height)
            return Encoded(compress(bitmap, job.format, job.quality), width, height).also { release(bitmap) }
        }
        var current: Bitmap? = null
        return fitUnder((maxKb * 1000 - TAG_BYTES).coerceAtLeast(1), width, height) { w, h ->
            release(current)
            val bitmap = sized(w, h)
            current = bitmap
            return@fitUnder { quality: Int -> checkActive(); compress(bitmap, job.format, quality) }
        }.also { release(current) }
    }

    private fun compress(bitmap: Bitmap, format: OutputFormat, quality: Int): ByteArray {
        val to = when (format) {
            OutputFormat.Jpg -> Bitmap.CompressFormat.JPEG
            OutputFormat.Png -> Bitmap.CompressFormat.PNG
            OutputFormat.WebP ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }
        return ByteArrayOutputStream().also { bitmap.compress(to, quality, it) }.toByteArray()
    }
}
