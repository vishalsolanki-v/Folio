package com.folio.app.feature.tools

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.data.RecentFile
import com.folio.app.core.files.ContentUriTarget
import com.folio.app.core.files.FileSaver
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.ToolOutput
import com.folio.app.core.files.UriAccess
import com.folio.app.core.image.CropFrame
import com.folio.app.core.image.Pictures
import com.folio.app.core.image.SizeFit
import com.folio.app.navigation.ExamPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ExamPhotoResult {
    data object Working : ExamPhotoResult
    /** [soft]: the chosen part has fewer pixels than the form wants, so it was enlarged. */
    class Ready(val jpeg: ByteArray, val soft: Boolean) : ExamPhotoResult
    data class Impossible(val message: String) : ExamPhotoResult
}

data class ExamPhotoState(
    val picture: Bitmap? = null,
    val loading: Boolean = false,
    val fields: FormFields = FormFields.of(CommonSize.Photo.size),
    val frame: CropFrame = CropFrame(),
    val result: ExamPhotoResult = ExamPhotoResult.Working,
    val saving: Boolean = false,
    /** One-off text for the snackbar; [savedUri] adds an Open action to it. */
    val message: String? = null,
    val savedUri: String? = null,
)

/** Crops a photo or signature to a form's exact pixels and file size. The original is only ever read. */
class ExamPhotoViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : ViewModel() {
    private companion object {
        const val URI = "pictureUri"
        const val TURNS = "turns"
        const val FIELDS = "fields"
        const val FRAME = "frame"
    }

    private val _state = MutableStateFlow(
        ExamPhotoState(
            fields = handle.get<Array<String>>(FIELDS)?.let { (w, h, min, max) -> FormFields(w, h, min, max) } ?: FormFields.of(CommonSize.Photo.size),
            frame = handle.get<FloatArray>(FRAME)?.let { (zoom, x, y) -> CropFrame(zoom, x, y) } ?: CropFrame(),
        ),
    )
    val state: StateFlow<ExamPhotoState> = _state
    private var originalName = ""
    private var loadJob: Job? = null
    private var rotateJob: Job? = null

    init {
        (handle.get<String>(URI) ?: handle.toRoute<ExamPhoto>().uri)?.let { load(Uri.parse(it), handle[TURNS] ?: 0) }
        viewModelScope.launch {
            _state.map { Triple(it.picture, it.fields, it.frame) }.distinctUntilChanged().collectLatest { (picture, fields, frame) ->
                _state.update { it.copy(result = ExamPhotoResult.Working) }
                val size = fields.size()
                if (picture == null || size == null) return@collectLatest
                delay(200) // still dragging or typing
                val result = make(picture, size, frame)
                _state.update { it.copy(result = result) }
            }
        }
    }

    fun choose(uri: Uri) {
        handle[URI] = uri.toString()
        handle[TURNS] = 0
        setFrame(CropFrame())
        load(uri, turns = 0)
    }

    fun choose(common: CommonSize) = setFields(FormFields.of(common.size))

    fun setFields(fields: FormFields) {
        handle[FIELDS] = arrayOf(fields.width, fields.height, fields.minKb, fields.maxKb)
        _state.update { it.copy(fields = fields) }
    }

    /** A drag (in fractions of the frame) and pinch on the preview. */
    fun move(panX: Float, panY: Float, zoomBy: Float) {
        val s = _state.value
        val picture = s.picture ?: return
        val aspect = s.fields.size()?.aspect ?: return
        setFrame(s.frame.moved(panX, panY, zoomBy, picture.width, picture.height, aspect))
    }

    fun rotate() {
        val picture = _state.value.picture ?: return
        if (rotateJob?.isActive == true) return // a second tap would turn the same picture, not the turned one
        rotateJob = viewModelScope.launch {
            val turned = withContext(Dispatchers.Default) {
                try { Pictures.rotated(picture) } catch (_: OutOfMemoryError) { null }
            } ?: return@launch
            if (_state.value.picture !== picture) return@launch // another picture was chosen meanwhile
            handle[TURNS] = ((handle.get<Int>(TURNS) ?: 0) + 1) % 4
            setFrame(CropFrame())
            _state.update { it.copy(picture = turned) }
        }
    }

    fun outputName(): String = ToolOutput.name(originalName, _state.value.fields.let { "${it.width}x${it.height}" }, "jpg")

    fun save(target: Uri) = viewModelScope.launch {
        _state.update { it.copy(saving = true) }
        // Android may have closed Folio behind the save dialog: then the picture is loading again, so wait for it.
        val settled = _state.first { !it.loading && (it.picture == null || it.result != ExamPhotoResult.Working) }
        val jpeg = (settled.result as? ExamPhotoResult.Ready)?.jpeg
        val context = container.context
        val saved = jpeg != null && withContext(Dispatchers.IO) {
            FileSaver.overwrite(ContentUriTarget(context.contentResolver, target), jpeg, File(context.cacheDir, "save")) is SaveResult.Saved
        }
        if (saved) addToRecents(target)
        _state.update {
            it.copy(
                saving = false,
                message = if (saved) "Saved" else "Folio couldn't save there. Try another folder.",
                savedUri = target.toString().takeIf { saved },
            )
        }
    }

    fun share(context: android.content.Context) = viewModelScope.launch {
        val jpeg = (_state.value.result as? ExamPhotoResult.Ready)?.jpeg ?: return@launch
        val name = outputName()
        val uri = withContext(Dispatchers.IO) { runCatching { ToolOutput.shareCopy(container.context, name, jpeg) }.getOrNull() }
        if (uri == null) _state.update { it.copy(message = "There isn't enough free space to share this.", savedUri = null) }
        else Sharing.share(context, uri, "image/jpeg", name)
    }

    fun messageShown() = _state.update { it.copy(message = null, savedUri = null) }

    private fun setFrame(frame: CropFrame) {
        handle[FRAME] = floatArrayOf(frame.zoom, frame.centerX, frame.centerY)
        _state.update { it.copy(frame = frame) }
    }

    private fun load(uri: Uri, turns: Int) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(picture = null, loading = true) }
            val context = container.context
            val picture = try {
                var loaded = Pictures.load(context, uri)
                repeat(turns) { loaded = loaded?.let { p -> withContext(Dispatchers.Default) { Pictures.rotated(p) } } }
                loaded
            } catch (_: OutOfMemoryError) {
                null
            }
            originalName = withContext(Dispatchers.IO) { Sharing.displayName(context, uri) } ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
            _state.update {
                it.copy(picture = picture, loading = false, message = if (picture == null) "Folio couldn't read that picture." else it.message)
            }
        }
    }

    private suspend fun make(picture: Bitmap, size: FormSize, frame: CropFrame): ExamPhotoResult = withContext(Dispatchers.Default) {
        try {
            val area = frame.area(picture.width, picture.height, size.aspect)
            val sized = Pictures.render(picture, area, size.width, size.height)
            val jpeg = SizeFit.fit(size.range) { quality -> Pictures.jpeg(sized, quality) }
            sized.recycle()
            if (jpeg == null) ExamPhotoResult.Impossible("${size.width} × ${size.height} px can't fit in ${size.maxKb} KB. Allow more KB, or use fewer pixels.")
            else ExamPhotoResult.Ready(jpeg, soft = area.width < size.width)
        } catch (_: OutOfMemoryError) {
            ExamPhotoResult.Impossible("This picture is too large for this phone.")
        }
    }

    private suspend fun addToRecents(uri: Uri) {
        val context = container.context
        withContext(Dispatchers.IO) { UriAccess.persist(context, uri) }
        val file = container.fileResolver.resolve(uri).getOrNull() ?: return
        container.library.recordOpen(
            RecentFile(uri.toString(), file.name, file.mime, file.family.name, file.sizeBytes, 0, persisted = UriAccess.isPersisted(context, uri)),
        )
    }
}
