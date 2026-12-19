package com.folio.app.core.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.folio.app.core.image.CropArea
import com.folio.app.core.image.Pictures
import com.folio.app.core.image.Resize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class PageMargin(val label: String, val points: Float) {
    None("No margin", 0f),
    Small("Small margin", 18f),
    Wide("Wide margin", 36f),
}

/** [pixels] is per page; 8.7 million is an A4 page at 300 dots per inch. */
enum class PdfQuality(val label: String, val pixels: Int, val jpeg: Int) {
    Best("Best quality", 8_700_000, 90),
    Good("Good", 4_000_000, 80),
    Small("Smallest file", 1_500_000, 65),
}

data class PdfOptions(
    val paper: PaperSize = PaperSize.A4,
    val margin: PageMargin = PageMargin.None,
    val quality: PdfQuality = PdfQuality.Good,
)

/** Puts pictures into one PDF, a page each. The pictures are only read, and their location and camera tags stay out. */
object ImagesToPdf {
    sealed interface Outcome
    class Done(val file: File) : Outcome
    /** What is wrong with which picture. No PDF is made, so a page can't go missing unnoticed. */
    class BadPictures(val problems: Map<String, String>) : Outcome
    class Failed(val message: String) : Outcome

    /** [draw] makes the page for one of [pictures], in at most that many pixels, or null when it can't be read. */
    suspend fun run(
        context: Context,
        pictures: List<String>,
        options: PdfOptions,
        file: File,
        draw: suspend (picture: String, pixels: Int) -> Bitmap? = { picture, pixels -> wholePicture(context, Uri.parse(picture), pixels) },
        onPage: (Int) -> Unit = {},
    ): Outcome =
        withContext(Dispatchers.Default) {
            var finished = false
            try {
                file.parentFile?.mkdirs()
                val problems = mutableMapOf<String, String>()
                file.outputStream().buffered().use { out ->
                    val pdf = JpegPdfWriter(out)
                    pictures.forEachIndexed { index, uri ->
                        ensureActive()
                        try {
                            val added = try {
                                addPage(draw(uri, options.quality.pixels), options, pdf)
                            } catch (_: OutOfMemoryError) {
                                addPage(draw(uri, options.quality.pixels / 4), options, pdf) // softer, but there
                            }
                            if (!added) problems[uri] = "Folio couldn't read this picture."
                        } catch (_: OutOfMemoryError) {
                            problems[uri] = "This picture is too large for this phone."
                        }
                        onPage(index + 1)
                    }
                    if (problems.isNotEmpty()) return@withContext BadPictures(problems)
                    pdf.finish()
                }
                ensureActive()
                finished = true
                Done(file)
            } catch (_: IOException) {
                Failed("There isn't enough free space.")
            } finally {
                if (!finished) file.delete()
            }
        }

    private suspend fun wholePicture(context: Context, uri: Uri, pixels: Int): Bitmap? {
        val source = Pictures.loadFor(context, uri, Resize.Pixels(pixels)) ?: return null
        return Pictures.render(source.bitmap, CropArea(0, 0, source.bitmap.width, source.bitmap.height), source.width, source.height).also { source.bitmap.recycle() }
    }

    private fun addPage(page: Bitmap?, options: PdfOptions, pdf: JpegPdfWriter): Boolean {
        if (page == null) return false
        val jpeg = Pictures.jpeg(page, options.quality.jpeg)
        val (width, height) = page.width to page.height
        page.recycle()
        pdf.addPage(jpeg, width, height, PageLayout.place(width, height, options.paper, options.margin.points))
        return true
    }
}
