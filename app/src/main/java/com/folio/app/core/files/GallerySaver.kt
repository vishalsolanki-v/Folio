package com.folio.app.core.files

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException

/** Saves finished files without any permission: new files only, existing ones are never replaced. */
object GallerySaver {
    private const val PICTURES = "Pictures/Folio"
    private const val DOWNLOADS = "Download/Folio"

    /** Where files of type [mime] go: pictures to the gallery, anything else to Downloads. */
    fun folder(mime: String): String = if (mime.startsWith("image/")) PICTURES else DOWNLOADS

    /** From Android 10 an app may add its own files there; before that the user picks a folder. */
    val canSaveDirectly: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Adds [file] to its [folder]. Android adds " (1)" to a name that is taken. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToGallery(context: Context, file: File, mime: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder(mime))
            put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden until it is complete
        }
        val collection = if (folder(mime) == PICTURES) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val target = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return false
        return runCatching {
            copy(context, file, target)
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }.onFailure { runCatching { resolver.delete(target, null, null) } }.isSuccess // our own half-written file
    }

    /** Adds [file] to a folder the user just picked. The provider renames it if the name is taken. */
    fun saveToFolder(context: Context, tree: Uri, file: File, mime: String): Boolean = runCatching {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val target = DocumentsContract.createDocument(context.contentResolver, folder, mime, file.name) ?: throw IOException("not created")
        runCatching { copy(context, file, target) }
            .onFailure { runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) } } // our own half-written file
            .getOrThrow()
    }.isSuccess

    private fun copy(context: Context, file: File, target: Uri) {
        val written = context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        if (written != file.length()) throw IOException("incomplete")
    }
}
