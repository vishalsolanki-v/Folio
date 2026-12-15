package com.folio.app.core.pdf

import android.content.Context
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

    suspend fun run(context: Context, pictures: List<String>, options: PdfOptions, file: File, onPage: (Int) -> Unit = {}): Outcome =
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
                                addPage(context, Uri.parse(uri), options, options.quality.pixels, pdf)
                            } catch (_: OutOfMemoryError) {
                                addPage(context, Uri.parse(uri), options, options.quality.pixels / 4, pdf) // softer, but there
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

    private suspend fun addPage(context: Context, uri: Uri, options: PdfOptions, pixels: Int, pdf: JpegPdfWriter): Boolean {
        val source = Pictures.loadFor(context, uri, Resize.Pixels(pixels)) ?: return false
        val page = Pictures.render(source.bitmap, CropArea(0, 0, source.bitmap.width, source.bitmap.height), source.width, source.height)
        source.bitmap.recycle()
        val jpeg = Pictures.jpeg(page, options.quality.jpeg)
        page.recycle()
        pdf.addPage(jpeg, source.width, source.height, PageLayout.place(source.width, source.height, options.paper, options.margin.points))
        return true
    }
}
