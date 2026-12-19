package com.folio.app.feature.tools

import kotlinx.coroutines.CancellationException
import com.folio.app.core.designsystem.components.ConfirmDialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.lifecycle.ViewModel
import com.folio.app.AppContainer
import com.folio.app.core.data.RecentFile
import com.folio.app.core.files.ContentUriTarget
import com.folio.app.core.files.GallerySaver
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.SaveTarget
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.UriAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A chosen file's name, and its size in bytes or -1. Blocking. */
internal fun nameAndSize(context: Context, uri: Uri): Pair<String, Long> {
    if (uri.scheme == "file") return File(uri.path.orEmpty()).let { it.name to it.length() }
    val size = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()
    return (Sharing.displayName(context, uri) ?: "picture") to (size ?: -1)
}

/**
 * Saves a tool's result into the file the user chose in the save dialog, and lists it in Recents. [prepare] gives the
 * writing step, or null when there is nothing to save.
 *
 * The dialog has already made a new, empty file, so Folio asks for that to be removed if nothing gets saved. Not every
 * phone's Downloads does so, which is why a save goes on when the user leaves ([SavingViewModel]) instead of stopping.
 * A file that was there before is never removed. Null when nothing was saved and nothing went wrong here.
 */
internal suspend fun saveResult(
    container: AppContainer,
    target: Uri,
    prepare: suspend () -> ((SaveTarget, workDir: File) -> SaveResult)?,
): SaveResult? {
    val context = container.context
    val isNew = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openFileDescriptor(target, "r")?.use { it.statSize == 0L } }.getOrNull() == true
    }
    val write = prepare()
    val result = withContext(Dispatchers.IO) { write?.invoke(ContentUriTarget(context.contentResolver, target), File(context.cacheDir, "save")) }
    // The file is there, whatever becomes of its line in Recents, for example on a full phone.
    if (result is SaveResult.Saved) try { addToRecents(container, target) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    else if (isNew) withContext(Dispatchers.IO) {
        runCatching {
            if (target.scheme == "file") File(target.path!!).delete()
            else DocumentsContract.deleteDocument(context.contentResolver, target)
        }
    }
    return result
}

/** Where a tool keeps finished files until they are saved or shared. */
internal class ResultFolder(context: Context, private val kind: String) {
    private val parent = File(context.cacheDir, "tools")
    private var shared = false
    var dir = fresh()
        private set

    private fun fresh() = File(parent, "$kind-${System.nanoTime()}")

    /** Another app may read the files long after this screen is gone. They stay, and CacheCleaner removes them after a day. */
    fun keepShared() { shared = true }

    /** Forgets the files; new ones go to a new folder, so nothing that was shared is ever overwritten. */
    fun clear() {
        val old = dir
        if (!shared) CoroutineScope(Dispatchers.IO).launch { old.deleteRecursively() }
        dir = fresh()
        shared = false
    }
}

/**
 * Back for a tool that has made something: it asks first while work runs or a result is [unsaved]. The originals are
 * safe either way, but fifty pictures can take minutes.
 */
@Composable
internal fun askBeforeLeaving(running: Boolean, unsaved: Boolean, onBack: () -> Unit): () -> Unit {
    var asking by rememberSaveable { mutableStateOf(false) }
    val ask = running || unsaved
    BackHandler(enabled = ask) { asking = true }
    if (asking) ConfirmDialog(
        title = if (running) "Stop and leave?" else "Leave without saving?",
        text = if (running) "Folio is still working. What it has made so far will be lost. Your original files stay as they are."
        else "What Folio made hasn't been saved. Your original files stay as they are.",
        confirmLabel = "Leave",
        onConfirm = { asking = false; onBack() },
        dismissLabel = "Stay",
        onDismiss = { asking = false },
    )
    return { if (ask) asking = true else onBack() }
}

/** For tools that save through the system dialog. A save that has begun goes on if the user leaves the screen. */
abstract class SavingViewModel(private val appContext: Context) : ViewModel() {
    /** Like viewModelScope, but it stays open until a running save is done. */
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var saving = false
    private val left = MutableStateFlow(false)

    /** Waits inside a save for something only the user can do. Null when they leave the screen instead. */
    protected suspend fun <T : Any> awaitUser(values: Flow<T>, what: (T) -> Boolean): T? =
        combine(values, left) { value, gone -> if (gone) null else value }.first { it == null || what(it) }

    /** Runs [save], which returns what to tell the user. The screen shows that itself, unless it is gone by then. */
    protected fun launchSave(save: suspend () -> String?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val message = save()
                if (left.value && message != null) Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
            } finally {
                saving = false
                if (left.value) close()
            }
        }
    }

    final override fun onCleared() {
        left.value = true
        if (!saving) close()
    }

    private fun close() {
        scope.cancel()
        onLeft()
    }

    /** The screen is gone and nothing is running any more. */
    protected open fun onLeft() {}
}

/**
 * Saves finished files to the phone's own folder for them, or to the folder [tree] on phones older than Android 10.
 * [onSaved] gets each one as it lands, so trying again after a full disk adds no second copies. [noun] is what several
 * are called. Returns what to tell the user.
 */
internal suspend fun saveFiles(context: Context, files: List<File>, mime: String, tree: Uri?, noun: String = "pictures", onSaved: (File) -> Unit): String {
    val saved = withContext(Dispatchers.IO) {
        files.count { file ->
            val done = when {
                tree != null -> GallerySaver.saveToFolder(context, tree, file, mime)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> GallerySaver.saveToGallery(context, file, mime)
                else -> false
            }
            if (done) onSaved(file)
            done
        }
    }
    val success = if (tree == null) "Saved to ${GallerySaver.folder(mime)}" else "Saved"
    return when (saved) {
        0 -> "Folio couldn't save there. Check the free space on your phone."
        files.size -> if (saved == 1) success else "$success: $saved $noun"
        else -> "Saved $saved of ${files.size} $noun. Check the free space on your phone."
    }
}

/** The save button's text when [unsaved] of [results] pictures aren't saved yet. */
internal fun saveLabel(results: Int, unsaved: Int): String = when {
    results > 0 && unsaved == 0 -> "Saved"
    results <= 1 -> "Save"
    unsaved < results -> "Save $unsaved more"
    else -> "Save all"
}

/** What to tell the user about a [saveResult], or null when there is nothing to say. */
internal fun SaveResult?.message(): String? = when {
    this == null -> null
    this is SaveResult.Failed && !originalIntact -> "Saving stopped partway, so the file there may be damaged. Save again."
    this is SaveResult.Failed -> "Folio couldn't save there. Try another folder."
    else -> "Saved"
}

/** Lists a file a tool just saved in Recents. */
private suspend fun addToRecents(container: AppContainer, uri: Uri) {
    val context = container.context
    withContext(Dispatchers.IO) { UriAccess.persist(context, uri) }
    val file = container.fileResolver.resolve(uri).getOrNull() ?: return
    container.library.recordOpen(
        RecentFile(uri.toString(), file.name, file.mime, file.family.name, file.sizeBytes, 0, persisted = UriAccess.isPersisted(context, uri)),
    )
}
