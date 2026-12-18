package com.folio.app.feature.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import com.folio.app.AppContainer
import com.folio.app.core.files.FileSaver
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.Sharing
import com.folio.app.core.image.Pictures
import com.folio.app.core.pdf.ImagesToPdf
import com.folio.app.core.pdf.PaperSize
import com.folio.app.core.pdf.PdfOptions
import com.folio.app.core.pdf.PdfQuality
import com.folio.app.core.scan.Corners
import com.folio.app.core.scan.ScanLook
import com.folio.app.core.scan.ScanPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** One photographed page. [id] is its photo's file name. */
data class ScannedPage(
    val id: String,
    val corners: Corners = Corners.whole,
    /** Folio found the corners, or the user set them. */
    val sure: Boolean = false,
    val turns: Int = 0,
    val preview: Bitmap? = null,
    val problem: String? = null,
)

/** The page whose corners are being set. */
data class CornersDraft(val id: String, val corners: Corners, val photo: Bitmap? = null)

data class ScanState(
    val pages: List<ScannedPage> = emptyList(),
    /** Photos being read. */
    val adding: Int = 0,
    val look: ScanLook = ScanLook.Clean,
    val paper: PaperSize = PaperSize.A4,
    val quality: PdfQuality = PdfQuality.Good,
    val editing: CornersDraft? = null,
    val running: Boolean = false,
    val ready: Int = 0,
    /** The finished PDF, in the cache until it is saved or shared. Cleared by any change. */
    val result: File? = null,
    val saving: Boolean = false,
    /** Saved since the last change, so leaving loses nothing. Sharing doesn't count: it may have been called off. */
    val kept: Boolean = false,
    val message: String? = null,
    val savedUri: String? = null,
) {
    val busy: Boolean get() = running || saving
    val full: Boolean get() = pages.size + adding >= ScanViewModel.MAX_PAGES
    /** There are photos that exist only here. */
    val unsaved: Boolean get() = (pages.isNotEmpty() || adding > 0) && !kept
}

/**
 * Photos of paper into one PDF. The photos come from the phone's own camera app and are kept in Folio's private cache
 * until the user leaves. Android often closes Folio while the camera is open, so everything is in [handle].
 */
class ScanViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MAX_PAGES = 100
        private const val PREVIEW_PIXELS = 120_000
        private const val EDIT_SIDE = 1600
        private const val FOLDER = "folder"
        private const val PAGES = "pages"
        private const val SHOT = "shot"
        private const val WAITING = "waiting"
        private const val OPTIONS = "options"
        private const val EDITING = "editing"
    }

    private val context: Context = container.context
    private val folder = File(context.cacheDir, "tools/" + (handle.get<String>(FOLDER) ?: "scan-${System.nanoTime()}".also { handle[FOLDER] = it }))
    private val results = ResultFolder(context, "scan-pdf")
    private val _state = MutableStateFlow(restored())
    val state: StateFlow<ScanState> = _state
    /** One photo at a time: each can take 70 MB while it is read. */
    private val reading = Mutex()
    private val previews = HashMap<String, Job>()
    private var work: Job? = null
    private var lastShot = 0L

    init {
        handle.remove<Array<String>>(WAITING)?.takeIf { it.isNotEmpty() }?.let { add(it.map(Uri::parse)) }
        _state.value.pages.forEach { drawPreview(it.id) }
        handle.get<String>(EDITING)?.let { text ->
            val (id, corners) = text.split('|')
            if (_state.value.pages.any { it.id == id }) edit(id, Corners.restore(corners))
        }
    }

    override fun onLeft() {
        results.clear()
        // After a photo that is still being written, or it would bring the folder back.
        CoroutineScope(Dispatchers.IO).launch { reading.withLock { folder.deleteRecursively() } }
    }

    private fun file(id: String) = File(folder, id)
    private fun uri(id: String): Uri = Uri.fromFile(file(id))

    /** Where the camera app should put the next photo. Null for the second tap of a double tap, which would open two cameras. */
    fun newShot(): File? {
        val now = SystemClock.elapsedRealtime()
        if (now - lastShot < 1_500) return null
        lastShot = now
        val file = File(folder, "$SHOT-${System.nanoTime()}.jpg")
        handle[SHOT] = file.name
        folder.mkdirs()
        return file
    }

    fun shotTaken(taken: Boolean) {
        lastShot = 0
        val shot = file(handle.remove<String>(SHOT) ?: return)
        if (taken && shot.length() > 0) add(listOf(Uri.fromFile(shot)))
        else scope.launch(Dispatchers.IO) { shot.delete() }
    }

    fun add(photos: List<Uri>) {
        val s = _state.value
        val fresh = photos.take((MAX_PAGES - s.pages.size - s.adding).coerceAtLeast(0))
        if (fresh.size < photos.size) say("A scan can have up to $MAX_PAGES pages.")
        waiting(added = fresh)
        _state.update { it.copy(adding = it.adding + fresh.size, kept = false) }
        scope.launch {
            var unreadable = 0
            var full = false
            for (photo in fresh) reading.withLock {
                val id = "page-${System.nanoTime()}.jpg"
                val kept = try {
                    ScanPage.keep(context, photo, file(id))
                } catch (_: OutOfMemoryError) { false } catch (_: IOException) { full = true; false }
                val corners = if (!kept) null else try { ScanPage.find(context, uri(id)) } catch (_: OutOfMemoryError) { null }
                _state.update { it.copy(adding = it.adding - 1) }
                if (kept) {
                    setPages(_state.value.pages + ScannedPage(id, corners ?: Corners.whole, sure = corners != null))
                    drawPreview(id)
                    // One photo and no page in it: better to show that at once than to leave it to be noticed.
                    if (corners == null && photos.size == 1 && _state.value.editing == null) edit(id)
                } else unreadable++
                waiting(done = photo)
                // A photo the camera made for Folio; there is a smaller copy of it now, or it can't be read.
                if (photo.scheme == "file" && !(full && !kept)) withContext(Dispatchers.IO) { photo.path?.let(::File)?.takeIf { it.parentFile == folder }?.delete() }
            }
            if (full) say("There isn't enough free space.")
            else if (unreadable > 0) say(if (unreadable == 1) "Folio couldn't read that photo." else "Folio couldn't read $unreadable of the photos.")
        }
    }

    /** Photos that aren't pages yet, so that none is lost when Android closes Folio while it reads them. */
    private fun waiting(added: List<Uri> = emptyList(), done: Uri? = null) {
        val now = handle.get<Array<String>>(WAITING).orEmpty().toList() + added.map { it.toString() }
        handle[WAITING] = (if (done == null) now else now - done.toString()).toTypedArray()
    }

    fun remove(id: String) {
        previews.remove(id)?.cancel()
        setPages(_state.value.pages.filterNot { it.id == id })
        scope.launch(Dispatchers.IO) { file(id).delete() }
    }

    fun move(from: Int, to: Int) {
        val pages = _state.value.pages
        if (_state.value.busy || from == to || from !in pages.indices || to !in pages.indices) return
        setPages(pages.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun turn(id: String) = change(id) { it.copy(turns = (it.turns + 1) % 4) }

    fun setLook(look: ScanLook) {
        if (look == _state.value.look) return
        options { it.copy(look = look) }
        _state.value.pages.forEach { drawPreview(it.id) }
    }

    fun setPaper(paper: PaperSize) = options { it.copy(paper = paper) }
    fun setQuality(quality: PdfQuality) = options { it.copy(quality = quality) }

    private fun options(change: (ScanState) -> ScanState) {
        if (_state.value.busy) return
        dropResult()
        _state.update(change)
        _state.value.let { handle[OPTIONS] = arrayOf(it.look.name, it.paper.name, it.quality.name) }
    }

    fun edit(id: String, corners: Corners? = null) {
        val page = _state.value.pages.firstOrNull { it.id == id } ?: return
        if (_state.value.busy) return
        setDraft(CornersDraft(id, corners ?: page.corners))
        scope.launch {
            val photo = try { reading.withLock { Pictures.load(context, uri(id), EDIT_SIDE) } } catch (_: OutOfMemoryError) { null }
            if (photo == null) { setDraft(null); say("Folio couldn't open this photo.") }
            else _state.update { s -> if (s.editing?.id == id) s.copy(editing = s.editing.copy(photo = photo)) else s }
        }
    }

    fun setCorners(corners: Corners) = _state.value.editing?.let { setDraft(it.copy(corners = corners)) }
    fun cancelEdit() = setDraft(null)

    fun doneEdit() {
        val draft = _state.value.editing ?: return
        setDraft(null)
        change(draft.id) { it.copy(corners = draft.corners, sure = true) }
    }

    private fun setDraft(draft: CornersDraft?) {
        handle[EDITING] = draft?.let { "${it.id}|${it.corners.store()}" }
        _state.update { it.copy(editing = draft) }
    }

    private fun change(id: String, change: (ScannedPage) -> ScannedPage) {
        if (_state.value.busy) return
        setPages(_state.value.pages.map { if (it.id == id) change(it) else it })
        drawPreview(id)
    }

    private fun drawPreview(id: String) {
        previews.remove(id)?.cancel()
        previews[id] = scope.launch {
            val picture = reading.withLock {
                val s = _state.value
                val page = s.pages.firstOrNull { it.id == id } ?: return@launch
                try { ScanPage.render(context, uri(id), page.corners, page.turns, s.look, PREVIEW_PIXELS) } catch (_: OutOfMemoryError) { null }
            }
            _state.update { s -> s.copy(pages = s.pages.map { if (it.id != id) it else if (picture != null) it.copy(preview = picture) else it.copy(problem = "Folio couldn't show this page.") }) }
        }
    }

    fun start() {
        val s = _state.value
        if (s.running || s.pages.isEmpty()) return
        dropResult()
        _state.update { it.copy(running = true, ready = 0) }
        val previous = work
        work = scope.launch {
            previous?.join()
            val pages = s.pages.associateBy { it.id }
            val file = File(results.dir, outputName())
            val outcome = ImagesToPdf.run(
                context, s.pages.map { it.id }, PdfOptions(s.paper, quality = s.quality), file,
                draw = { id, pixels -> pages.getValue(id).let { reading.withLock { ScanPage.render(context, uri(id), it.corners, it.turns, s.look, pixels) } } },
            ) { done -> if (isActive) _state.update { it.copy(ready = done) } }
            _state.update {
                when (outcome) {
                    is ImagesToPdf.Done -> it.copy(running = false, result = outcome.file, pages = it.pages.map { page -> page.copy(problem = null) })
                    is ImagesToPdf.Failed -> it.copy(running = false, message = outcome.message, savedUri = null)
                    is ImagesToPdf.BadPictures -> it.copy(
                        running = false, savedUri = null,
                        pages = it.pages.map { page -> page.copy(problem = outcome.problems[page.id]) },
                        message = "Remove the pages marked in red, then try again.",
                    )
                }
            }
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { it.copy(running = false) }
    }

    fun outputName(): String = "Scan ${LocalDate.now()}.pdf"

    fun save(target: Uri) = launchSave {
        _state.update { it.copy(saving = true) }
        val result = saveResult(container, target) {
            // Android may have closed Folio behind the save dialog: then the PDF is made again first.
            // Or cleared the cache on a full phone.
            if (_state.value.result?.exists() != true) {
                start()
                work?.join()
            }
            _state.value.result?.let { pdf -> { file, workDir -> FileSaver.overwrite(file, pdf, workDir) } }
        }
        val message = result.message()
        val saved = result is SaveResult.Saved
        _state.update {
            if (message == null) it.copy(saving = false)
            else it.copy(saving = false, message = message, savedUri = target.toString().takeIf { saved }, kept = it.kept || saved)
        }
        message ?: "Folio couldn't make the PDF."
    }

    fun share(activity: Context) {
        val pdf = _state.value.result ?: return
        results.keepShared()
        Sharing.share(activity, Uri.fromFile(pdf), "application/pdf", pdf.name)
    }

    fun noCamera() = say("Folio couldn't open a camera app. You can choose photos instead.")
    fun messageShown() = _state.update { it.copy(message = null, savedUri = null) }
    private fun say(message: String) = _state.update { it.copy(message = message, savedUri = null) }

    private fun dropResult() {
        _state.update { it.copy(kept = false) }
        if (_state.value.result == null) return
        _state.update { it.copy(result = null) }
        results.clear()
    }

    private fun setPages(pages: List<ScannedPage>) {
        handle[PAGES] = pages.map { "${it.id}|${it.corners.store()}|${it.turns}|${it.sure}" }.toTypedArray()
        dropResult()
        _state.update { it.copy(pages = pages) }
    }

    private fun restored(): ScanState {
        val pages = handle.get<Array<String>>(PAGES).orEmpty().mapNotNull { row ->
            runCatching {
                val (id, corners, turns, sure) = row.split('|')
                ScannedPage(id, Corners.restore(corners) ?: Corners.whole, sure.toBoolean(), turns.toInt())
            }.getOrNull()
        }
        val options = runCatching {
            val (look, paper, quality) = handle.get<Array<String>>(OPTIONS)!!
            ScanState(look = ScanLook.valueOf(look), paper = PaperSize.valueOf(paper), quality = PdfQuality.valueOf(quality))
        }.getOrDefault(ScanState())
        return options.copy(pages = pages)
    }
}
