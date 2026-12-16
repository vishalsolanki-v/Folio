package com.folio.app.feature.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.Sharing
import com.folio.app.core.image.ImageJob
import com.folio.app.core.image.ImageWork
import com.folio.app.core.image.OutputFormat
import com.folio.app.core.image.PictureEdit
import com.folio.app.core.image.Pictures
import com.folio.app.core.image.Resize
import com.folio.app.navigation.ImageTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SizeChoice(val label: String, val resize: Resize) {
    Original("Original size", Resize.Original),
    P75("75%", Resize.Percent(75)),
    P50("50%", Resize.Percent(50)),
    P25("25%", Resize.Percent(25)),
    Px1920("1920 px", Resize.LongestSide(1920)),
    Px1280("1280 px", Resize.LongestSide(1280)),
    Px800("800 px", Resize.LongestSide(800)),
}

enum class QualityChoice(val label: String, val quality: Int) {
    Best("Best quality", 92),
    Good("Good", 80),
    Small("Smallest file", 60),
}

data class ImageOptions(
    val size: SizeChoice = SizeChoice.Original,
    val format: OutputFormat = OutputFormat.Jpg,
    val quality: QualityChoice = QualityChoice.Good,
    /** As typed; empty means no limit. */
    val maxKb: String = "",
    val keepDate: Boolean = true,
) {
    val limitProblem: String?
        get() = "Enter a limit between $MIN_KB and $MAX_KB KB, or leave it empty."
            .takeIf { format != OutputFormat.Png && maxKb.isNotEmpty() && maxKb.toIntOrNull() !in MIN_KB..MAX_KB }

    fun job() = ImageJob(size.resize, format, quality.quality, maxKb.toIntOrNull().takeIf { format != OutputFormat.Png }, keepDate)

    private companion object {
        const val MIN_KB = 5
        const val MAX_KB = 20_000
    }
}

data class PictureItem(
    val uri: String,
    val name: String,
    val bytes: Long,
    val edit: PictureEdit = PictureEdit(),
    val outcome: ImageWork.Outcome? = null,
    val saved: Boolean = false,
) {
    val done: ImageWork.Done? get() = outcome as? ImageWork.Done
}

/** The shapes a crop can be held to, as width : height. */
enum class CropShape(val label: String, val aspect: Float?) {
    Free("Free", null),
    Square("Square", 1f),
    W4H3("4:3", 4f / 3), W3H4("3:4", 3f / 4),
    W16H9("16:9", 16f / 9), W9H16("9:16", 9f / 16);

    /** The same shape after a quarter turn. */
    fun turned(): CropShape = entries.firstOrNull { it.aspect != null && aspect != null && it.aspect * aspect in 0.999f..1.001f } ?: this
}

/** The picture open in the crop screen, and what has been done to it there so far. */
data class CropDraft(
    val uri: String,
    /** Upright but not turned. Null while it loads. */
    val picture: Bitmap? = null,
    /** Its real size in pixels; [picture] may be a smaller copy. */
    val width: Int = 0,
    val height: Int = 0,
    val edit: PictureEdit = PictureEdit(),
    val shape: CropShape = CropShape.Free,
) {
    val turnedWidth: Int get() = if (edit.turns % 2 == 0) width else height
    val turnedHeight: Int get() = if (edit.turns % 2 == 0) height else width
    val ratio: Float? get() = ratioFor(shape)

    /** [shape] as [PictureEdit] counts: in fractions of the turned picture. */
    fun ratioFor(shape: CropShape): Float? = shape.aspect?.let { it * turnedHeight / turnedWidth }
}

data class ImageToolsState(
    val items: List<PictureItem> = emptyList(),
    /** Set while the crop screen is open. */
    val crop: CropDraft? = null,
    val options: ImageOptions = ImageOptions(),
    val running: Boolean = false,
    val saving: Boolean = false,
    val message: String? = null,
) {
    val finished: Boolean get() = !running && items.isNotEmpty() && items.all { it.outcome != null }
    val results: List<ImageWork.Done> get() = items.mapNotNull { it.done }
    val unsaved: List<PictureItem> get() = items.filter { it.done != null && !it.saved }
}

/** Resizes, converts or compresses pictures, one at a time and in the order they were chosen. */
class ImageToolsViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MAX_PICTURES = 50
        private const val URIS = "pictures"
        private const val OPTIONS = "options"
        private const val EDITS = "edits"
        private const val CROP = "crop"
        private const val CROP_SCREEN_PIXELS = 6_000_000 // 24 MB
    }

    private val context: Context = container.context
    private val folder = ResultFolder(context, "images")
    private val _state = MutableStateFlow(ImageToolsState(options = restoredOptions()))
    val state: StateFlow<ImageToolsState> = _state
    private var work: Job? = null
    private val loading: Job?

    init {
        val start = handle.get<Array<String>>(URIS)?.toList() ?: listOfNotNull(handle.toRoute<ImageTools>().uri)
        val edits = handle.get<Array<String>>(EDITS)
        loading = if (start.isNotEmpty()) add(start.map(Uri::parse), start.indices.associate { start[it] to PictureEdit.restore(edits?.getOrNull(it)) }) else null
        handle.get<Array<String>>(CROP)?.let { (uri, edit, shape) ->
            openCrop(CropDraft(uri, edit = PictureEdit.restore(edit), shape = CropShape.entries.firstOrNull { it.name == shape } ?: CropShape.Free))
        }
    }

    override fun onLeft() = folder.clear()

    fun add(uris: List<Uri>, edits: Map<String, PictureEdit> = emptyMap()) = scope.launch {
        val have = _state.value.items.mapTo(HashSet()) { it.uri }
        val fresh = uris.filter { have.add(it.toString()) }
        val room = MAX_PICTURES - _state.value.items.size
        val added = withContext(Dispatchers.IO) { fresh.take(room.coerceAtLeast(0)).map { describe(it).copy(edit = edits[it.toString()] ?: PictureEdit()) } }
        setItems(_state.value.items + added)
        if (fresh.size > room) _state.update { it.copy(message = "Folio works on up to $MAX_PICTURES pictures at a time.") }
    }

    fun remove(uri: String) = setItems(_state.value.items.filterNot { it.uri == uri })

    /** Opens the crop screen for a picture in the list. */
    fun crop(uri: String) {
        val s = _state.value
        val item = s.items.firstOrNull { it.uri == uri } ?: return
        if (s.running || s.saving || s.crop != null) return
        openCrop(CropDraft(uri, edit = item.edit))
    }

    private fun openCrop(draft: CropDraft) {
        setDraft(draft)
        scope.launch {
            val uri = Uri.parse(draft.uri)
            val picture = try { Pictures.loadWithin(context, uri, CROP_SCREEN_PIXELS) } catch (_: OutOfMemoryError) { null }
            val size = Pictures.size(context, uri)
            val now = _state.value.crop?.takeIf { it.uri == draft.uri && it.picture == null } ?: return@launch // closed meanwhile
            if (picture == null || size == null) {
                setDraft(null)
                _state.update { it.copy(message = "Folio couldn't read this picture.") }
            } else {
                val (width, height) = Pictures.upright(picture, size.first, size.second)
                setDraft(now.copy(picture = picture, width = width, height = height))
            }
        }
    }

    fun changeCrop(edit: PictureEdit) { _state.value.crop?.let { if (it.picture != null) setDraft(it.copy(edit = edit)) } }

    fun turnCrop() { _state.value.crop?.let { if (it.picture != null) setDraft(it.copy(edit = it.edit.turned(), shape = it.shape.turned())) } }

    fun shapeCrop(shape: CropShape) {
        val crop = _state.value.crop?.takeIf { it.picture != null } ?: return
        setDraft(crop.copy(shape = shape, edit = crop.ratioFor(shape)?.let(crop.edit::withRatio) ?: crop.edit))
    }

    fun resetCrop() { _state.value.crop?.let { if (it.picture != null) setDraft(it.copy(edit = PictureEdit(), shape = CropShape.Free)) } }

    /** Leaves the crop screen. [keep] puts the result in the list; a picture that changed has to be made again. */
    fun closeCrop(keep: Boolean) {
        val crop = _state.value.crop ?: return
        setDraft(null)
        if (!keep || crop.picture == null) return
        scope.launch {
            loading?.join() // after Android closed Folio, the crop screen can be back before the list is
            setItems(_state.value.items.map { if (it.uri == crop.uri && it.edit != crop.edit) it.copy(edit = crop.edit, outcome = null, saved = false) else it })
        }
    }

    private fun setDraft(draft: CropDraft?) {
        handle[CROP] = draft?.let { arrayOf(it.uri, it.edit.store(), it.shape.name) }
        _state.update { it.copy(crop = draft) }
    }

    fun setOptions(options: ImageOptions) {
        handle[OPTIONS] = arrayOf(options.size.name, options.format.name, options.quality.name, options.maxKb, options.keepDate.toString())
        // Results made with other choices would be misleading.
        folder.clear()
        _state.update { s -> s.copy(options = options, items = s.items.map { it.copy(outcome = null, saved = false) }) }
    }

    fun start() {
        if (_state.value.running) return
        _state.update { it.copy(running = true) }
        val previous = work
        work = scope.launch {
            previous?.join() // after a cancel, the picture it was on may still be stopping
            process()
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { it.copy(running = false) }
    }

    private suspend fun process() {
        val job = _state.value.options.job()
        for (item in _state.value.items) {
            if (item.outcome != null) continue // already done before a cancel
            val outcome = ImageWork.run(context, Uri.parse(item.uri), item.name, job, folder.dir, item.edit)
            _state.update { s -> s.copy(items = s.items.map { if (it.uri == item.uri) it.copy(outcome = outcome) else it }) }
        }
        _state.update { it.copy(running = false) }
    }

    /** To the gallery, or to the folder [tree] on phones older than Android 10. Saves what isn't saved yet. */
    fun save(tree: Uri? = null) = launchSave {
        _state.update { it.copy(saving = true) }
        loading?.join() // Android may have closed Folio behind the folder picker; then the results are made again first
        if (!_state.value.finished) {
            start()
            work?.join()
        }
        val s = _state.value
        val message = if (!s.finished || s.unsaved.isEmpty()) null
        else saveFiles(context, s.unsaved.map { it.done!!.file }, s.options.format.mime, tree) { file ->
            _state.update { now -> now.copy(items = now.items.map { if (it.done?.file == file) it.copy(saved = true) else it }) }
        }
        _state.update { it.copy(saving = false, message = message ?: it.message) }
        message
    }

    fun share(activity: Context) {
        val files = _state.value.results.map { Uri.fromFile(it.file) }
        if (files.isEmpty()) return
        folder.keepShared()
        Sharing.shareMultiple(activity, files, _state.value.options.format.mime)
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun setItems(items: List<PictureItem>) {
        handle[URIS] = items.map { it.uri }.toTypedArray()
        handle[EDITS] = items.map { it.edit.store() }.toTypedArray()
        _state.update { it.copy(items = items) }
    }

    private fun describe(uri: Uri): PictureItem = nameAndSize(context, uri).let { (name, size) -> PictureItem(uri.toString(), name, size) }

    private fun restoredOptions(): ImageOptions = runCatching {
        handle.get<Array<String>>(OPTIONS)?.let { (size, format, quality, maxKb, keepDate) ->
            ImageOptions(SizeChoice.valueOf(size), OutputFormat.valueOf(format), QualityChoice.valueOf(quality), maxKb, keepDate.toBoolean())
        }
    }.getOrNull() ?: ImageOptions()
}
