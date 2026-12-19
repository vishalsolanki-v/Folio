package com.folio.app.feature.viewer

import com.folio.app.formats.pdf.PdfPasswords
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.data.Bookmark
import com.folio.app.core.data.RecentFile
import com.folio.app.core.files.FileKey
import com.folio.app.core.files.LocalCopies
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.UriAccess
import com.folio.app.core.files.resolveOrCopy
import com.folio.app.core.model.FileFamily
import com.folio.app.core.model.OpenedFile
import com.folio.app.core.viewer.FormatViewer
import com.folio.app.core.viewer.ViewerState
import com.folio.app.navigation.Viewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerUiState {
    data object Loading : ViewerUiState
    data class Ready(val file: OpenedFile, val viewer: FormatViewer) : ViewerUiState
    /** Nothing readable: the original is gone and there's no private copy, or the sender's URI can't be read. */
    data class Unavailable(val message: String) : ViewerUiState
}

/**
 * Resolves the file, picks its viewer and records it in Recents (plan §4.7). When the original can't be read any
 * more, shows the private copy instead, still recorded under the original URI so Recents keeps one row.
 */
class ViewerViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : ViewModel() {
    companion object {
        const val RELOAD_KEY = "reload"
        private const val RENAMED_KEY = "renamedUri"
        /** The Recents row this screen shows, when that isn't the URI it was opened with. */
        const val RECENT_KEY = "recentUri"
    }

    val route = handle.toRoute<Viewer>()
    /** The route's URI, or the new one after a rename here (saved, so a restored screen doesn't look for the old name). */
    private val activeUri = MutableStateFlow(handle[RENAMED_KEY] ?: route.uri)
    val currentUri: StateFlow<String> = activeUri
    /** The Recents row for this file; another URI when Recents already had it with lasting access (Library.recordOpen). */
    private val recentUri = MutableStateFlow(activeUri.value)
    val viewerState = ViewerState()

    /** Bumped by the editor after a save (via this entry's saved state) so the content reloads. */
    val reloadToken: StateFlow<Long> = handle.getStateFlow(RELOAD_KEY, 0L)

    private val _state = MutableStateFlow<ViewerUiState>(ViewerUiState.Loading)
    val state: StateFlow<ViewerUiState> = _state
    private val _canRename = MutableStateFlow(false)
    val canRename: StateFlow<Boolean> = _canRename
    private val _renameError = MutableStateFlow<String?>(null)
    val renameError: StateFlow<String?> = _renameError
    /** Bumped after each successful rename, so the screen closes its dialog. */
    private val _renameCompleted = MutableStateFlow(0)
    val renameCompleted: StateFlow<Int> = _renameCompleted

    val pinned: StateFlow<Boolean> = combine(container.library.observeRecents(), recentUri) { rows, uri ->
        rows.any { it.uri == uri && it.pinned }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Stands for this file's content (FileKey); null until known, or when the file can't have bookmarks. */
    private val fileKey = MutableStateFlow<String?>(null)
    val canBookmark: StateFlow<Boolean> = fileKey.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** The place in the database as far as this screen knows; only a change from it is written. */
    private var savedPage = 0
    /** The page and page count on the Recents row as far as this screen knows; null until the file is in Recents. */
    private var recentPlace: Pair<Int, Int>? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    val bookmarks: StateFlow<List<Bookmark>> = fileKey.flatMapLatest { key -> if (key == null) flowOf(emptyList()) else container.reading.bookmarks(key) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether "Open as text" can be offered (only once a text viewer exists). */
    val canOpenAsText: Boolean get() = !route.asText && container.viewerRegistry.hasViewerFor(FileFamily.TEXT)

    init {
        viewModelScope.launch { open() }
        viewModelScope.launch {
            val key = fileKey.filterNotNull().first()
            if (route.record) snapshotFlow { viewerState.page }.collectLatest { page ->
                delay(1_000) // not every page of a quick scroll
                if (page == savedPage) return@collectLatest
                savedPage = page
                container.reading.setLastPage(key, page)
            }
        }
    }

    override fun onCleared() {
        val key = fileKey.value
        // Only a change: an older screen of the same file, closed later, must not put its own place back.
        if (key != null && route.record && viewerState.page != savedPage) container.reading.keepLastPage(key, viewerState.page)
        val place = viewerState.page to viewerState.pageCount
        if (recentPlace != null && place.second > 0 && place != recentPlace) {
            val uri = recentUri.value
            container.scope.launch { container.library.setPlace(uri, place.first, place.second) }
        }
    }

    /** Returns the removed bookmark, or null after adding one. */
    suspend fun toggleBookmark(page: Int): Bookmark? = fileKey.value?.let { container.reading.toggleBookmark(it, page) }
    fun nameBookmark(bookmark: Bookmark, name: String) = withKey { container.reading.nameBookmark(it, bookmark.page, name) }
    fun removeBookmark(bookmark: Bookmark) = withKey { container.reading.removeBookmark(it, bookmark.page) }
    fun restoreBookmark(bookmark: Bookmark) = withKey { container.reading.restoreBookmark(bookmark) }

    private fun withKey(action: suspend (String) -> Unit) {
        val key = fileKey.value ?: return
        viewModelScope.launch { action(key) }
    }

    /** Files with pages open where they were left. Read before the content shows, so it doesn't jump. */
    private suspend fun findPlace(file: OpenedFile) {
        if (file.family != FileFamily.PDF && file.family != FileFamily.SLIDES) return
        val key = withContext(Dispatchers.IO) { FileKey.of(container.context, file.uri) } ?: return
        val page = if (route.record) container.reading.lastPage(key) ?: 0 else 0
        viewerState.resumed = page > 0
        viewerState.page = page
        savedPage = page
        fileKey.value = key
    }

    private suspend fun open() {
        viewerState.paper = container.settings.settings.first().paper
        val uri = Uri.parse(activeUri.value)
        val found = container.fileResolver.resolveOrCopy(activeUri.value, container.localCopies, route.mimeHint, route.source)
        if (found == null) {
            _state.value = ViewerUiState.Unavailable(
                if (uri.scheme == ContentResolver.SCHEME_FILE && route.source != null) {
                    "The other app shared this file in an old way Folio can't read. Try Share instead."
                } else {
                    "This file is no longer available."
                },
            )
            return
        }
        val (resolved, fromCopy) = found
        val file = if (route.asText) resolved.copy(family = FileFamily.TEXT) else resolved
        _canRename.value = withContext(Dispatchers.IO) { UriAccess.canRename(container.context, file.uri) }
        findPlace(file)
        _state.value = ViewerUiState.Ready(file, container.viewerRegistry.forFile(file))
        if (route.record) {
            record(file, fromCopy)
            followPlace()
        }
    }

    /** Keeps the page on the Recents row, which the Continue reading widget shows. Runs while the screen is open. */
    private suspend fun followPlace() {
        recentPlace = 0 to 0
        snapshotFlow { viewerState.page to viewerState.pageCount }.collectLatest { place ->
            if (place.second == 0 || place == recentPlace) return@collectLatest
            delay(1_000) // not every page of a quick scroll
            container.library.setPlace(recentUri.value, place.first, place.second)
            recentPlace = place
        }
    }

    fun togglePin() = viewModelScope.launch { container.library.setPinned(recentUri.value, !pinned.value) }

    fun removeFromRecents(done: () -> Unit) = viewModelScope.launch {
        container.library.remove(recentUri.value)
        done()
    }

    fun rename(newName: String) = viewModelScope.launch {
        val s = (_state.value as? ViewerUiState.Ready) ?: return@launch
        _renameError.value = null
        val safeName = LocalCopies.safeName(newName)
        val oldFileUri = s.file.uri
        val newUri = withContext(Dispatchers.IO) { Sharing.renameFile(container.context, oldFileUri, safeName) }
        if (newUri == null) {
            _renameError.value = "This file provider couldn't rename the file."
            return@launch
        }
        val actualName = withContext(Dispatchers.IO) { Sharing.displayName(container.context, newUri) }
            ?.takeIf { it.isNotBlank() } ?: safeName
        val persisted = withContext(Dispatchers.IO) { UriAccess.isPersisted(container.context, newUri) }
        container.library.rename(recentUri.value, actualName, newUri.toString(), persisted)
        PdfPasswords.move(activeUri.value, newUri.toString())
        handle[RENAMED_KEY] = newUri.toString()
        activeUri.value = newUri.toString()
        recentUri.value = newUri.toString()
        handle[RECENT_KEY] = newUri.toString()
        val updatedFile = s.file.copy(name = actualName, uri = newUri)
        _state.value = s.copy(file = updatedFile)
        _canRename.value = withContext(Dispatchers.IO) { UriAccess.canRename(container.context, newUri) }
        _renameCompleted.value += 1
    }

    /** Last-modified time if the provider reports one (document URIs do), else null. */
    suspend fun lastModified(file: OpenedFile): Long? = withContext(Dispatchers.IO) {
        if (file.uri.scheme == ContentResolver.SCHEME_FILE) return@withContext file.uri.path?.let { java.io.File(it).lastModified() }
        runCatching {
            container.context.contentResolver.query(file.uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
                ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        }.getOrNull()?.takeIf { it > 0 }
    }

    /** Finishes even if the user goes back at once, so a kept copy always has its Recents row. */
    private suspend fun record(file: OpenedFile, fromCopy: Boolean) = withContext(Dispatchers.IO + NonCancellable) {
        val context = container.context
        val key = activeUri.value
        val uri = Uri.parse(key)
        val persisted = !fromCopy && UriAccess.isPersisted(context, uri)
        val settings = container.settings.settings.first()
        val maxBytes = container.localCopies.allowance(LocalCopies.fileBytes(settings.copiesLimitMb))
        val copyPath = when {
            fromCopy -> container.localCopies.find(key)?.path
            persisted || UriAccess.isInsideTree(uri) || uri.scheme != ContentResolver.SCHEME_CONTENT -> null
            !settings.keepCopies -> null
            file.sizeBytes > maxBytes -> null
            else -> runCatching {
                context.contentResolver.openInputStream(uri)?.use { container.localCopies.store(key, file.name, it, maxBytes) }?.path
            }.getOrNull()
        }
        recentUri.value = container.library.recordOpen(
            RecentFile(
                uri = key,
                name = file.name,
                mime = file.mime,
                family = file.family.name,
                sizeBytes = file.sizeBytes,
                lastOpenedAt = 0, // set by Library
                sourceApp = file.sourceApp,
                localCopyPath = copyPath,
                persisted = persisted,
            ),
        )
        handle[RECENT_KEY] = recentUri.value
    }
}
