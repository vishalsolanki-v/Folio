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

/** Saves finished pictures without any permission: new files only, existing ones are never replaced. */
object GallerySaver {
    const val FOLDER = "Pictures/Folio"

    /** From Android 10 an app may add its own pictures to the gallery; before that the user picks a folder. */
    val canSaveDirectly: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Adds [file] to the gallery in [FOLDER]. Android adds " (1)" to a name that is taken. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToGallery(context: Context, file: File, mime: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden until it is complete
        }
        val target = runCatching { resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) }.getOrNull() ?: return false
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
