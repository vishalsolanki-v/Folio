package com.folio.app.feature.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.FileSaver
import com.folio.app.core.files.LocalCopies
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.ToolOutput
import com.folio.app.core.pdf.PageRanges
import com.folio.app.formats.pdf.PageSize
import com.folio.app.formats.pdf.PdfDocumentHandle
import com.folio.app.formats.pdf.PdfPasswords
import com.folio.app.navigation.PdfPages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class PagesJob(val label: String) {
    Extract("Extract"),
    Delete("Delete"),
    Split("Split"),
}

data class PdfPagesOptions(
    val job: PagesJob = PagesJob.Extract,
    /** The pages to extract or delete, as typed or tapped. */
    val pages: String = "",
    /** How many pages each file gets in a split, as typed. */
    val every: String = "1",
)

data class PdfPart(val file: File, val pages: Int, val bytes: Long, val saved: Boolean = false)

data class PdfPagesState(
    val uri: String? = null,
    val name: String = "",
    val loading: Boolean = false,
    /** The PDF asks for its password; [wrongPassword] after one that didn't fit. */
    val locked: Boolean = false,
    val wrongPassword: Boolean = false,
    /** Why the PDF can't be used. */
    val error: String? = null,
    /** The PDF has a password, and so will what is made from it. */
    val hasPassword: Boolean = false,
    val sizes: List<PageSize> = emptyList(),
    val options: PdfPagesOptions = PdfPagesOptions(),
    /** Goes up when a tap, not the keyboard, changed the pages, so the text field knows to show them. */
    val taps: Int = 0,
    val running: Boolean = false,
    /** The finished PDFs, in the cache until they are saved or shared. Cleared by any change. */
    val results: List<PdfPart> = emptyList(),
    /** Folio couldn't make sure that [results] hold no pictures from the other pages. */
    val unchecked: Boolean = false,
    val saving: Boolean = false,
    /** One-off text for the snackbar; [savedUri] adds an Open action to it. */
    val message: String? = null,
    val savedUri: String? = null,
) {
    val pageCount: Int get() = sizes.size

    /** The typed or tapped pages, from 0. Null while they make no sense, empty when there are none. */
    val chosen: Set<Int>? = if (options.pages.isBlank()) emptySet() else PageRanges.parse(options.pages, sizes.size)?.toSet()

    /** Typed as "3, 1", as if that would also put page 3 first. */
    val reordered: Boolean get() = chosen != null && chosen.toList() != chosen.sorted()
    private val each: Int? = options.every.trim().toIntOrNull()?.takeIf { it in 1..sizes.size }

    /** Why there is nothing to do yet, or null. Shown as an error only when [mistake]. */
    val problem: String? = when {
        sizes.isEmpty() -> null
        sizes.size == 1 -> "This PDF has only one page."
        options.job == PagesJob.Split -> when {
            each == null || each == sizes.size -> "Use a number from 1 to ${sizes.size - 1}."
            (sizes.size + each - 1) / each > PdfPagesViewModel.MAX_PARTS -> "That makes more than ${PdfPagesViewModel.MAX_PARTS} files. Use at least ${(sizes.size + PdfPagesViewModel.MAX_PARTS - 1) / PdfPagesViewModel.MAX_PARTS} pages each."
            else -> null
        }
        chosen == null -> "Use page numbers from 1 to ${sizes.size}, like 1-3, 7."
        chosen.isEmpty() -> if (options.job == PagesJob.Extract) "Tap the pages to keep, or type them." else "Tap the pages to remove, or type them."
        options.job == PagesJob.Delete && chosen.size == sizes.size -> "At least one page has to stay."
        else -> null
    }
    val mistake: Boolean get() = problem != null && !(options.job != PagesJob.Split && chosen?.isEmpty() == true)

    /** The pages of each new PDF. */
    val parts: List<Set<Int>> = when {
        sizes.isEmpty() || problem != null -> emptyList()
        options.job == PagesJob.Extract -> listOf(chosen!!)
        options.job == PagesJob.Delete -> listOf(sizes.indices.toSet() - chosen!!)
        else -> sizes.indices.chunked(each!!) { it.toSet() }
    }
    val busy: Boolean get() = running || saving
    val finished: Boolean get() = !running && parts.isNotEmpty() && results.size == parts.size
    val unsaved: List<PdfPart> get() = results.filter { !it.saved }
}

/** Makes new PDFs from some of a PDF's pages. The PDF itself is only read. */
class PdfPagesViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MAX_PARTS = 100
        const val MIME = "application/pdf"
        private const val THUMBNAIL_WIDTH = 240
        private const val THUMBNAIL_BYTES = 24 * 1024 * 1024
        private const val MAX_THUMBNAIL_HEIGHT = 480 // a receipt can be one very long page
        private const val KEEP_FREE_BYTES = 100L * 1024 * 1024 // a phone with a full disk misbehaves
        private const val URI = "pdf"
        private const val OPTIONS = "options"
        private const val NO_SPACE = "There isn't enough free space for the new PDF."
    }

    private val context: Context = container.context
    private val folder = ResultFolder(context, "split")
    private val _state = MutableStateFlow(PdfPagesState(options = restoredOptions()))
    val state: StateFlow<PdfPagesState> = _state
    private var pdf: PdfDocumentHandle? = null
    private var loading: Job? = null
    private var work: Job? = null
    private val thumbnails = object : LruCache<Int, Bitmap>(THUMBNAIL_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }

    init {
        (handle.get<String>(URI) ?: handle.toRoute<PdfPages>().uri)?.let { load(Uri.parse(it)) }
    }

    override fun onLeft() {
        pdf?.close()
        pdf = null
        thumbnails.evictAll()
        folder.clear()
    }

    fun choose(uri: Uri) {
        if (_state.value.busy) return
        handle[URI] = uri.toString()
        folder.clear()
        _state.update { PdfPagesState(options = it.options.copy(pages = "")) } // page numbers belong to the old PDF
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
            thumbnails.evictAll()
            _state.update { it.copy(uri = uri.toString(), loading = true, error = null) }
            val name = withContext(Dispatchers.IO) { nameAndSize(context, uri).first }
            _state.update { it.copy(name = name) }
            try {
                val password = PdfPasswords[uri.toString()]
                val opened = PdfDocumentHandle.open(context, uri, password)
                pdf = opened
                _state.update { it.copy(loading = false, locked = false, wrongPassword = false, hasPassword = password != null, sizes = opened.pages) }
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

    /** A small picture of [page], or null when it can't be drawn. */
    suspend fun thumbnail(page: Int): Bitmap? {
        thumbnails[page]?.let { return it }
        val source = pdf ?: return null
        return try {
            val width = minOf(THUMBNAIL_WIDTH.toFloat(), MAX_THUMBNAIL_HEIGHT * source.pages[page].aspect).toInt().coerceAtLeast(1)
            source.render(page, width).also { if (source === pdf) thumbnails.put(page, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    fun setOptions(options: PdfPagesOptions) {
        if (_state.value.busy) return
        val before = _state.value.parts
        _state.update { it.copy(options = options) }
        storeOptions()
        if (_state.value.parts == before) return // "1-3" and "1, 2, 3" are the same pages
        folder.clear()
        _state.update { it.copy(results = emptyList(), unchecked = false) }
    }

    /** Adds [page] to the chosen ones, or takes it out. */
    fun toggle(page: Int) {
        val s = _state.value
        if (s.busy || s.options.job == PagesJob.Split) return
        val chosen = s.chosen.orEmpty()
        setOptions(s.options.copy(pages = PageRanges.format(if (page in chosen) chosen - page else chosen + page)))
        _state.update { it.copy(taps = it.taps + 1) }
    }

    fun start() {
        val s = _state.value
        if (s.running || s.parts.isEmpty()) return
        _state.update { it.copy(running = true) }
        val previous = work
        work = scope.launch {
            previous?.join() // after a cancel, the file it was on may still be stopping
            val message = process()
            _state.update { it.copy(running = false, message = message ?: it.message, savedUri = if (message != null) null else it.savedUri) }
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { it.copy(running = false) }
    }

    /** Makes the PDFs that are still missing. Returns what to tell the user, if anything. */
    private suspend fun process(): String? {
        val s = _state.value
        val source = pdf ?: return null
        val uri = Uri.parse(s.uri ?: return null)
        val size = withContext(Dispatchers.IO) { nameAndSize(context, uri).second }.coerceAtLeast(0)
        for (index in s.results.size until s.parts.size) {
            val part = try {
                // Up to three copies of the pages while it works. A guess: running out on the way is noticed too.
                val needed = KEEP_FREE_BYTES + 3 * size * s.parts[index].size / s.pageCount.coerceAtLeast(1)
                if (context.cacheDir.usableSpace < needed) return NO_SPACE
                val file = File(folder.dir, outputName(s, index))
                withContext(Dispatchers.IO) { file.parentFile!!.mkdirs() }
                val checked = source.copyPages(s.parts[index], file)
                if (!checked) _state.update { it.copy(unchecked = true) }
                PdfPart(file, s.parts[index].size, file.length())
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                return "This PDF is too large for this phone."
            } catch (_: Throwable) {
                return if (context.cacheDir.usableSpace < KEEP_FREE_BYTES) NO_SPACE else "Folio couldn't make a new PDF from this one. It may be damaged."
            }
            _state.update { it.copy(results = it.results + part) }
        }
        return null
    }

    /** The name for the save dialog, when there is one new PDF. */
    fun outputName(): String = outputName(_state.value, 0)

    private fun outputName(s: PdfPagesState, index: Int): String {
        val pages = s.parts.getOrNull(index).orEmpty()
        fun named(pages: Set<Int>) = PageRanges.format(pages).let { if (',' in it) "pages" else if ('-' in it) "pages-$it" else "page-$it" }
        val suffix = when (s.options.job) {
            PagesJob.Extract -> named(pages)
            PagesJob.Delete -> "without-" + named(s.chosen.orEmpty())
            PagesJob.Split -> "part-" + "${index + 1}".padStart("${s.parts.size}".length, '0') // so file managers sort them right
        }
        return ToolOutput.name(LocalCopies.safeName(s.name.ifBlank { "PDF" }), suffix, "pdf")
    }

    /** Saves one new PDF where the user chose in the save dialog. */
    fun save(target: Uri) = launchSave {
        _state.update { it.copy(saving = true) }
        val result = saveResult(container, target) {
            remake()
            _state.value.results.singleOrNull()?.file?.let { pdf -> { file, workDir -> FileSaver.overwrite(file, pdf, workDir) } }
        }
        val message = result.message() // null after a cancel, or when start() has already said what is wrong
        val saved = result is SaveResult.Saved
        _state.update { s ->
            if (message == null) s.copy(saving = false)
            else s.copy(saving = false, message = message, savedUri = target.toString().takeIf { saved }, results = if (saved) s.results.map { it.copy(saved = true) } else s.results)
        }
        message ?: "Folio couldn't make the PDF."
    }

    /** Saves all PDFs of a split, to Downloads or to the folder [tree] on phones older than Android 10. */
    fun saveAll(tree: Uri? = null) = launchSave {
        _state.update { it.copy(saving = true) }
        remake()
        val s = _state.value
        val message = if (!s.finished || s.unsaved.isEmpty()) s.message else saveFiles(context, s.unsaved.map { it.file }, MIME, tree, "PDFs") { file ->
            _state.update { now -> now.copy(results = now.results.map { if (it.file == file) it.copy(saved = true) else it }) }
        }
        _state.update { it.copy(saving = false, message = message, savedUri = null) }
        message
    }

    /** Android may have closed Folio behind the save dialog: then the PDFs are made again first. */
    private suspend fun remake() {
        loading?.join()
        if (_state.value.locked) { // passwords aren't kept, so it has to be typed again
            _state.update { it.copy(message = "Type the password to finish saving.", savedUri = null) }
            awaitUser(_state) { !it.loading && !it.locked } ?: return
        }
        if (_state.value.finished) return
        start()
        work?.join()
    }

    fun share(activity: Context) {
        val files = _state.value.results.map { it.file }
        if (files.isEmpty()) return
        folder.keepShared()
        if (files.size == 1) Sharing.share(activity, Uri.fromFile(files[0]), MIME, files[0].name)
        else Sharing.shareMultiple(activity, files.map { Uri.fromFile(it) }, MIME)
    }

    fun messageShown() = _state.update { it.copy(message = null, savedUri = null) }

    private fun storeOptions() {
        val o = _state.value.options
        handle[OPTIONS] = arrayOf(o.job.name, o.pages, o.every)
    }

    private fun restoredOptions(): PdfPagesOptions = runCatching {
        handle.get<Array<String>>(OPTIONS)?.let { (job, pages, every) -> PdfPagesOptions(PagesJob.valueOf(job), pages, every) }
    }.getOrNull() ?: PdfPagesOptions()
}
