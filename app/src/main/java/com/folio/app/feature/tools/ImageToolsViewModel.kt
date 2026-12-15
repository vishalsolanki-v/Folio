package com.folio.app.feature.tools

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.Sharing
import com.folio.app.core.image.ImageJob
import com.folio.app.core.image.ImageWork
import com.folio.app.core.image.OutputFormat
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

data class PictureItem(val uri: String, val name: String, val bytes: Long, val outcome: ImageWork.Outcome? = null, val saved: Boolean = false) {
    val done: ImageWork.Done? get() = outcome as? ImageWork.Done
}

data class ImageToolsState(
    val items: List<PictureItem> = emptyList(),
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
    }

    private val context: Context = container.context
    private val folder = ResultFolder(context, "images")
    private val _state = MutableStateFlow(ImageToolsState(options = restoredOptions()))
    val state: StateFlow<ImageToolsState> = _state
    private var work: Job? = null
    private val loading: Job?

    init {
        val start = handle.get<Array<String>>(URIS)?.toList() ?: listOfNotNull(handle.toRoute<ImageTools>().uri)
        loading = if (start.isNotEmpty()) add(start.map(Uri::parse)) else null
    }

    override fun onLeft() = folder.clear()

    fun add(uris: List<Uri>) = scope.launch {
        val have = _state.value.items.mapTo(HashSet()) { it.uri }
        val fresh = uris.filter { have.add(it.toString()) }
        val room = MAX_PICTURES - _state.value.items.size
        val added = withContext(Dispatchers.IO) { fresh.take(room.coerceAtLeast(0)).map(::describe) }
        setItems(_state.value.items + added)
        if (fresh.size > room) _state.update { it.copy(message = "Folio works on up to $MAX_PICTURES pictures at a time.") }
    }

    fun remove(uri: String) = setItems(_state.value.items.filterNot { it.uri == uri })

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
            val outcome = ImageWork.run(context, Uri.parse(item.uri), item.name, job, folder.dir)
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
        else savePictures(context, s.unsaved.map { it.done!!.file }, s.options.format.mime, tree) { file ->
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
        _state.update { it.copy(items = items) }
    }

    private fun describe(uri: Uri): PictureItem = nameAndSize(context, uri).let { (name, size) -> PictureItem(uri.toString(), name, size) }

    private fun restoredOptions(): ImageOptions = runCatching {
        handle.get<Array<String>>(OPTIONS)?.let { (size, format, quality, maxKb, keepDate) ->
            ImageOptions(SizeChoice.valueOf(size), OutputFormat.valueOf(format), QualityChoice.valueOf(quality), maxKb, keepDate.toBoolean())
        }
    }.getOrNull() ?: ImageOptions()
}
