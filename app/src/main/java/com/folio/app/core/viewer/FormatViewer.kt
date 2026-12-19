package com.folio.app.core.viewer

import android.content.Context
import android.print.PrintDocumentAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.folio.app.core.designsystem.Paper
import com.folio.app.core.model.FileFamily
import com.folio.app.core.model.OpenedFile

/** State shared between the viewer shell (top bar, find bar, pills, sheets) and the format's content (plan §4.2). */
@Stable
class ViewerState(paper: Paper = Paper.Auto) {
    /** Set by the find bar; "" means not searching. */
    var query by mutableStateOf("")
    /** Set by the viewer. */
    var matchCount by mutableIntStateOf(0)
    /** The viewer is still looking, so [matchCount] isn't known yet. */
    var searching by mutableStateOf(false)
    /** 0-based; the find bar's arrows change it, the viewer scrolls to it. */
    var matchIndex by mutableIntStateOf(0)
    var paper by mutableStateOf(paper)
    /** "4 / 28" for paged formats, else null (no page pill). */
    var pageLabel by mutableStateOf<String?>(null)
    /** The page pill may hide: nothing is scrolling and it would only cover the page. */
    var pageLabelResting by mutableStateOf(false)
    /** Set by the page dialog (0-based); the viewer consumes it and sets it back to null. */
    var jumpToPage by mutableStateOf<Int?>(null)
    /** The page on screen (0-based) for paged formats. Content that is built again, as after a rename, starts here. */
    var page by mutableIntStateOf(0)
    /** Pages in the document, for paged formats; 0 until it has loaded. */
    var pageCount by mutableIntStateOf(0)
    /** The document opened at a page it was left at, not at the start. */
    var resumed = false
    /** The document's own chapters, in reading order. Set by the viewer. */
    var contents by mutableStateOf<List<ContentsEntry>>(emptyList())
    var immersive by mutableStateOf(false)
    /** Extra rows for the File info sheet, e.g. "Pages" to "28". */
    var infoExtras by mutableStateOf<Map<String, String>>(emptyMap())
    /** Set by the content when this file can't be edited after all (shown as a disabled row; hides the Edit pill). */
    var editBlockedReason by mutableStateOf<String?>(null)
    /** On/off options a format offers in the More sheet, keyed by label (e.g. "Pretty view"). */
    val toggles = mutableStateMapOf<String, Boolean>()
}

/** A line of a document's table of contents. [page] is 0-based, [level] 0 for a chapter, 1 for a section in it. */
data class ContentsEntry(val title: String, val page: Int, val level: Int)

/** One per format family. Each format's content handles its own loading and error UI (plan §4.2). */
interface FormatViewer {
    val families: Set<FileFamily>
    val supportsSearch: Boolean
    val supportsPaper: Boolean
    /** Offers the bookmark button; needs [ViewerState.page] and [ViewerState.jumpToPage]. */
    val supportsBookmarks: Boolean get() = false

    fun canEdit(file: OpenedFile): Boolean = false

    /** Labels of on/off options shown in the More sheet for this file; state lives in [ViewerState.toggles]. */
    fun toggles(file: OpenedFile): List<String> = emptyList()

    /** Null hides the Print row. */
    fun printJob(context: Context, file: OpenedFile): PrintDocumentAdapter? = null

    @Composable
    fun Content(file: OpenedFile, state: ViewerState, onTap: () -> Unit, modifier: Modifier)
}

class ViewerRegistry(private val viewers: List<FormatViewer>, val fallback: FormatViewer) {
    fun forFile(file: OpenedFile): FormatViewer = viewers.firstOrNull { file.family in it.families } ?: fallback

    fun hasViewerFor(family: FileFamily): Boolean = viewers.any { family in it.families }
}

/** Shell actions a format's content may offer (e.g. on its error screen). Provided by the viewer screen. */
class ViewerActions(
    val openWithAnotherApp: () -> Unit,
    val showInfo: () -> Unit,
    /** Null when there is no text viewer to switch to. */
    val openAsText: (() -> Unit)?,
    /** Opens another file (e.g. an archive entry) in a new viewer, not recorded in Recents. [source] labels where it came from. */
    val openFile: (uri: String, source: String?) -> Unit = { _, _ -> },
)

val LocalViewerActions = staticCompositionLocalOf { ViewerActions({}, {}, null) }
