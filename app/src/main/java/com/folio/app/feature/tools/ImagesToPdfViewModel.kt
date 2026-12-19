package com.folio.app.feature.tools

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.FileSaver
import com.folio.app.core.files.LocalCopies
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.Sharing
import com.folio.app.core.pdf.ImagesToPdf
import com.folio.app.core.pdf.PageMargin
import com.folio.app.core.pdf.PaperSize
import com.folio.app.core.pdf.PdfOptions
import com.folio.app.core.pdf.PdfQuality
import com.folio.app.navigation.MakePdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

data class PagePicture(val uri: String, val name: String, val bytes: Long, val problem: String? = null)

data class ImagesToPdfState(
    val pages: List<PagePicture> = emptyList(),
    /** Reading the first pictures' names, after Android closed Folio or when opened from a picture. */
    val loading: Boolean = false,
    val options: PdfOptions = PdfOptions(),
    val running: Boolean = false,
    /** Pages made so far while [running]. */
    val ready: Int = 0,
    /** The finished PDF, in the cache until it is saved or shared. Cleared by any change. */
    val result: File? = null,
    val saving: Boolean = false,
    /** One-off text for the snackbar; [savedUri] adds an Open action to it. */
    val message: String? = null,
    val savedUri: String? = null,
) {
    val busy: Boolean get() = running || saving
}

/** Puts pictures into one PDF, in the order the user arranges them. */
class ImagesToPdfViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MAX_PICTURES = 100
        private const val URIS = "pictures"
        private const val OPTIONS = "options"
    }

    private val context: Context = container.context
    private val dir = File(context.cacheDir, "tools/pdf-${System.nanoTime()}")
    private val _state = MutableStateFlow(ImagesToPdfState(options = restoredOptions()))
    val state: StateFlow<ImagesToPdfState> = _state
    private var work: Job? = null
    private val loading: Job?
    /** Given to another app, which may read it long after this screen is gone. CacheCleaner removes it after a day. */
    private val shared = HashSet<File>()

    init {
        val start = handle.get<Array<String>>(URIS)?.toList() ?: listOfNotNull(handle.toRoute<MakePdf>().uri)
        if (start.isNotEmpty()) _state.update { it.copy(loading = true) }
        loading = if (start.isNotEmpty()) add(start.map(Uri::parse)) else null
    }

    override fun onLeft() = dropResult()

    fun add(uris: List<Uri>): Job = scope.launch {
        val have = _state.value.pages.mapTo(HashSet()) { it.uri }
        val room = (MAX_PICTURES - have.size).coerceAtLeast(0)
        val fresh = uris.filter { have.add(it.toString()) }
        val added = withContext(Dispatchers.IO) {
            fresh.take(room).map { uri -> nameAndSize(context, uri).let { (name, size) -> PagePicture(uri.toString(), name, size) } }
        }
        setPages(_state.value.pages + added)
        _state.update { it.copy(loading = false) }
        if (fresh.isEmpty()) _state.update { it.copy(message = if (uris.size == 1) "That picture is already here." else "Those pictures are already here.", savedUri = null) }
        if (fresh.size > room) _state.update { it.copy(message = "A PDF can have up to $MAX_PICTURES pictures.", savedUri = null) }
    }

    fun remove(uri: String) = setPages(_state.value.pages.filterNot { it.uri == uri })

    /** Puts the picture at [from] where [to] is; the ones between shift by one. */
    fun move(from: Int, to: Int) {
        val pages = _state.value.pages
        if (_state.value.busy || from == to || from !in pages.indices || to !in pages.indices) return
        setPages(pages.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun setOptions(options: PdfOptions) {
        handle[OPTIONS] = arrayOf(options.paper.name, options.margin.name, options.quality.name)
        dropResult()
        _state.update { it.copy(options = options) }
    }

    fun start() {
        if (_state.value.running || _state.value.pages.isEmpty()) return
        dropResult()
        _state.update { it.copy(running = true, ready = 0) }
        val previous = work
        work = scope.launch {
            previous?.join() // after a cancel, the page it was on may still be stopping
            val s = _state.value
            val file = File(dir, "${System.nanoTime()}/${outputName()}")
            val outcome = ImagesToPdf.run(context, s.pages.map { it.uri }, s.options, file) { done -> if (isActive) _state.update { it.copy(ready = done) } }
            _state.update {
                when (outcome) {
                    is ImagesToPdf.Done -> it.copy(running = false, result = outcome.file, pages = it.pages.map { page -> page.copy(problem = null) })
                    is ImagesToPdf.Failed -> it.copy(running = false, message = outcome.message, savedUri = null)
                    is ImagesToPdf.BadPictures -> it.copy(
                        running = false,
                        pages = it.pages.map { page -> page.copy(problem = outcome.problems[page.uri]) },
                        message = if (outcome.problems.size == 1) "Remove the picture marked in red, then try again."
                        else "Remove the ${outcome.problems.size} pictures marked in red, then try again.",
                        savedUri = null,
                    )
                }
            }
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { it.copy(running = false) }
    }

    fun outputName(): String {
        val only = _state.value.pages.singleOrNull()?.name?.substringBeforeLast('.')?.ifBlank { null }
        return LocalCopies.safeName((only ?: "Pictures ${LocalDate.now()}") + ".pdf")
    }

    fun save(target: Uri) = launchSave {
        _state.update { it.copy(saving = true) }
        val result = saveResult(container, target) {
            // Android may have closed Folio behind the save dialog: then the PDF is made again first.
            loading?.join()
            // Or cleared the cache on a full phone.
            if (_state.value.result?.exists() != true) {
                start()
                work?.join()
            }
            _state.value.result?.let { pdf -> { file, workDir -> FileSaver.overwrite(file, pdf, workDir) } }
        }
        val message = result.message() // null after a cancel, or when start() has already said what is wrong
        _state.update {
            if (message == null) it.copy(saving = false)
            else it.copy(saving = false, message = message, savedUri = target.toString().takeIf { result is SaveResult.Saved })
        }
        message ?: "Folio couldn't make the PDF."
    }

    /** Forgets the finished PDF once it no longer matches, and frees its space. */
    private fun dropResult() {
        val file = _state.value.result ?: return
        _state.update { it.copy(result = null) }
        if (file !in shared) file.parentFile?.deleteRecursively()
    }

    fun share(activity: Context) {
        _state.value.result?.let { shared += it; Sharing.share(activity, Uri.fromFile(it), "application/pdf", it.name) }
    }

    fun messageShown() = _state.update { it.copy(message = null, savedUri = null) }

    private fun setPages(pages: List<PagePicture>) {
        handle[URIS] = pages.map { it.uri }.toTypedArray()
        dropResult()
        _state.update { it.copy(pages = pages) }
    }

    private fun restoredOptions(): PdfOptions = runCatching {
        handle.get<Array<String>>(OPTIONS)?.let { (paper, margin, quality) ->
            PdfOptions(PaperSize.valueOf(paper), PageMargin.valueOf(margin), PdfQuality.valueOf(quality))
        }
    }.getOrNull() ?: PdfOptions()
}
