package com.folio.app.core.files

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class NoSpaceException : IOException("No free space")

/** Zip-based formats need random access (`ZipFile`); content URIs are copied into cacheDir/open first. */
object RandomAccess {
    fun file(context: Context, uri: Uri, extension: String): File {
        if (uri.scheme == "file") return File(uri.path!!)
        val name = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        val copy = File(context.cacheDir, "open/$name.$extension").apply { parentFile!!.mkdirs() }
        // Under another name until it is whole, so a half copy can't be taken for the file.
        val unfinished = File(copy.path + CacheCleaner.UNFINISHED)
        try {
            context.contentResolver.openInputStream(uri)!!.use { input -> unfinished.outputStream().use { input.copyTo(it) } }
            if (!unfinished.renameTo(copy)) throw IOException("Couldn't keep the copy")
        } catch (e: IOException) {
            if (unfinished.parentFile!!.usableSpace < 20L * 1024 * 1024) throw NoSpaceException()
            throw e
        } finally {
            unfinished.delete()
        }
        return copy
    }
}
