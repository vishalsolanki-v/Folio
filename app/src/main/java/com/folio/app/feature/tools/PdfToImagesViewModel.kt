package com.folio.app.feature.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.ToolOutput
import com.folio.app.core.image.OutputFormat
import com.folio.app.core.pdf.PageRanges
import com.folio.app.formats.pdf.PageSize
import com.folio.app.formats.pdf.PdfDocumentHandle
import com.folio.app.formats.pdf.PdfPasswords
import com.folio.app.navigation.PdfToImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class Sharpness(val label: String, val dpi: Int) {
    Screen("150 dpi", 150),
    Print("300 dpi", 300),
}

data class PdfToImagesOptions(
    /** As typed; empty means every page. */
    val pages: String = "",
    val format: OutputFormat = OutputFormat.Jpg,
    val sharpness: Sharpness = Sharpness.Screen,
)

data class PageImage(val page: Int, val file: File, val width: Int, val height: Int, val bytes: Long, val saved: Boolean = false)

data class PdfToImagesState(
    val uri: String? = null,
    val name: String = "",
    val loading: Boolean = false,
    /** The PDF asks for its password; [wrongPassword] after one that didn't fit. */
    val locked: Boolean = false,
    val wrongPassword: Boolean = false,
    /** Why the PDF can't be used. */
    val error: String? = null,
    val pageCount: Int = 0,
    val options: PdfToImagesOptions = PdfToImagesOptions(),
    val running: Boolean = false,
    val results: List<PageImage> = emptyList(),
    /** Pages (from 0) that couldn't be drawn. */
    val failed: Set<Int> = emptySet(),
    val saving: Boolean = false,
    val message: String? = null,
) {
    /** The chosen pages, or null while [PdfToImagesOptions.pages] makes no sense. */
    val chosen: List<Int>? = if (pageCount > 0) PageRanges.parse(options.pages, pageCount) else null
    val problem: String?
        get() = when {
            pageCount == 0 -> null
            chosen == null -> if (pageCount == 1) "This PDF has only page 1." else "Use page numbers from 1 to $pageCount, like 1-3, 7."
            chosen.size > PdfToImagesViewModel.MAX_PAGES -> "Choose up to ${PdfToImagesViewModel.MAX_PAGES} pages at a time, like 1-${PdfToImagesViewModel.MAX_PAGES}."
            else -> null
        }
    val busy: Boolean get() = running || saving
    val finished: Boolean get() = !running && chosen != null && results.size + failed.size == chosen.size
    val unsaved: List<PageImage> get() = results.filter { !it.saved }
}

/** Turns the pages of a PDF into pictures, one page in memory at a time. The PDF is only read. */
class PdfToImagesViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MAX_PAGES = 200
        private const val JPEG_QUALITY = 90
        private const val MAX_PIXELS = 9_000_000 // a little more than A4 at 300 dpi
        private const val KEEP_FREE_BYTES = 100L * 1024 * 1024 // a phone with a full disk misbehaves
        private const val URI = "pdf"
        private const val OPTIONS = "options"
        private const val NO_SPACE = "There isn't enough free space for more pictures."

        /** How wide to draw a page for [dpi]; very large pages get fewer dots, so they fit in memory. */
        internal fun widthFor(size: PageSize, dpi: Int): Int {
            val width = size.width * dpi / 72f
            val pixels = width * (width / size.aspect)
            return (width * minOf(1f, sqrt(MAX_PIXELS / pixels))).roundToInt().coerceAtLeast(1)
        }
    }

    private val context: Context = container.context
    private val folder = ResultFolder(context, "pages")
    private val _state = MutableStateFlow(PdfToImagesState(options = restoredOptions()))
    val state: StateFlow<PdfToImagesState> = _state
    private var pdf: PdfDocumentHandle? = null
    private var loading: Job? = null
    private var work: Job? = null

    init {
        (handle.get<String>(URI) ?: handle.toRoute<PdfToImages>().uri)?.let { load(Uri.parse(it)) }
    }

    override fun onLeft() {
        pdf?.close()
        pdf = null
        folder.clear()
    }

    fun choose(uri: Uri) {
        if (_state.value.busy) return
        handle[URI] = uri.toString()
        folder.clear()
        _state.update { PdfToImagesState(options = it.options.copy(pages = "")) } // page numbers belong to the old PDF
        storeOptions()
        load(uri)
    }

    fun unlock(password: String) {
        val uri = _state.value.uri ?: return
        PdfPasswords[uri] = password
        load(Uri.parse(uri))
    }

    private fun load(uri: Uri) {
        loading?.cancel()
        loading = scope.launch {
            pdf?.close()
            pdf = null
            _state.update { it.copy(uri = uri.toString(), loading = true, error = null) }
            val name = withContext(Dispatchers.IO) { nameAndSize(context, uri).first }
            _state.update { it.copy(name = name) }
            try {
                val opened = PdfDocumentHandle.open(context, uri, PdfPasswords[uri.toString()])
                pdf = opened
                _state.update { it.copy(loading = false, locked = false, wrongPassword = false, pageCount = opened.pages.size) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfDocumentHandle.NeedsPassword) {
                if (e.wrongPassword) PdfPasswords.forget(uri.toString())
                _state.update { it.copy(loading = false, locked = true, wrongPassword = e.wrongPassword) }
            } catch (_: OutOfMemoryError) {
                _state.update { it.copy(loading = false, error = "This PDF is too large for this phone.") }
            } catch (_: Throwable) {
                _state.update { it.copy(loading = false, error = "Folio couldn't read this PDF. It may be damaged, moved or deleted.") }
            }
        }
    }

    fun setOptions(options: PdfToImagesOptions) {
        val before = _state.value
        _state.update { it.copy(options = options) }
        storeOptions()
        // "1-3" and "1, 2, 3" are the same pages; anything else needs new pictures.
        val same = options.copy(pages = "") == before.options.copy(pages = "") && _state.value.chosen == before.chosen
        if (same) return
        folder.clear()
        _state.update { it.copy(results = emptyList(), failed = emptySet()) }
    }

    fun start() {
        val s = _state.value
        if (s.running || s.chosen == null || s.problem != null) return
        _state.update { it.copy(running = true) }
        val previous = work
        work = scope.launch {
            previous?.join() // after a cancel, the page it was on may still be stopping
            val message = process()
            _state.update { it.copy(running = false, message = message ?: it.message) }
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { it.copy(running = false) }
    }

    /** Makes the pictures that are still missing. Returns what went wrong, if anything. */
    private suspend fun process(): String? {
        val source = pdf ?: return null
        val s = _state.value
        for (page in s.chosen.orEmpty()) {
            if (page in _state.value.failed || _state.value.results.any { it.page == page }) continue // done before a cancel
            val image = try {
                if (context.cacheDir.usableSpace < KEEP_FREE_BYTES) return NO_SPACE
                draw(source, page, s)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                return NO_SPACE
            } catch (_: Throwable) { // a damaged page, or too little memory for it; the others can still be fine
                null
            }
            _state.update { if (image == null) it.copy(failed = it.failed + page) else it.copy(results = it.results + image) }
        }
        val failed = _state.value.failed.map { it + 1 }.sorted()
        return when (failed.size) {
            0 -> null
            1 -> "Page ${failed.first()} couldn't be made into a picture."
            else -> "${failed.size} pages couldn't be made into pictures: ${failed.take(5).joinToString()}${if (failed.size > 5) " and more" else ""}."
        }
    }

    private suspend fun draw(source: PdfDocumentHandle, page: Int, s: PdfToImagesState): PageImage {
        val bitmap = source.render(page, widthFor(source.pages[page], s.options.sharpness.dpi))
        return withContext(Dispatchers.IO) {
            ensureActive()
            val number = "${page + 1}".padStart("${s.pageCount}".length, '0') // so file managers sort them right
            val file = File(folder.dir.apply { mkdirs() }, ToolOutput.name(s.name, "page-$number", s.options.format.extension))
            val format = if (s.options.format == OutputFormat.Png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val whole = runCatching { file.outputStream().use { bitmap.compress(format, JPEG_QUALITY, it) } }.getOrDefault(false)
            if (!whole) {
                file.delete()
                throw IOException("not written")
            }
            PageImage(page, file, bitmap.width, bitmap.height, file.length()).also { bitmap.recycle() }
        }
    }

    /** Saves the pictures there are, to the gallery or to the folder [tree] on phones older than Android 10. */
    fun save(tree: Uri? = null) = launchSave {
        _state.update { it.copy(saving = true) }
        loading?.join() // Android may have closed Folio behind the folder picker; then the pictures are made again first
        val remade = _state.value.results.isEmpty()
        if (remade) {
            start()
            work?.join()
        }
        val s = _state.value
        val message = when {
            s.locked -> "Type the PDF's password, then save again."
            s.unsaved.isEmpty() || (remade && !s.finished) -> s.message // cancelled, or the message says what went wrong
            else -> {
                val saved = savePictures(context, s.unsaved.map { it.file }, s.options.format.mime, tree) { file ->
                    _state.update { now -> now.copy(results = now.results.map { if (it.file == file) it.copy(saved = true) else it }) }
                }
                listOfNotNull(s.message.takeIf { remade }, saved).joinToString(" ")
            }
        }
        _state.update { it.copy(saving = false, message = message) }
        message
    }

    fun share(activity: Context) {
        val files = _state.value.results.map { Uri.fromFile(it.file) }
        if (files.isEmpty()) return
        folder.keepShared()
        Sharing.shareMultiple(activity, files, _state.value.options.format.mime)
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun storeOptions() {
        val o = _state.value.options
        handle[OPTIONS] = arrayOf(o.pages, o.format.name, o.sharpness.name)
    }

    private fun restoredOptions(): PdfToImagesOptions = runCatching {
        handle.get<Array<String>>(OPTIONS)?.let { (pages, format, sharpness) ->
            PdfToImagesOptions(pages, OutputFormat.valueOf(format), Sharpness.valueOf(sharpness))
        }
    }.getOrNull() ?: PdfToImagesOptions()
}
