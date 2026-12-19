package com.folio.app.core.files

import android.content.Context
import android.net.Uri
import java.io.File

/** Where the tools put what they make. Originals are never written to. */
object ToolOutput {
    private const val DIR = "tools"

    /** "IMG_2041.HEIC" with suffix "200x230" becomes "IMG_2041-200x230.jpg". */
    fun name(original: String, suffix: String, extension: String): String {
        val end = "-$suffix.$extension"
        var base = original.substringBeforeLast('.').ifBlank { "photo" }
        while ((base + end).toByteArray().size > LocalCopies.MAX_NAME_BYTES) base = base.substring(0, base.offsetByCodePoints(base.length, -1))
        return LocalCopies.safeName(base + end)
    }

    /** A temporary file to hand to the share sheet; CacheCleaner removes it after a day. */
    fun shareCopy(context: Context, name: String, bytes: ByteArray): Uri {
        val dir = File(context.cacheDir, "$DIR/${LocalCopies.keyHash(name + System.nanoTime())}").apply { mkdirs() }
        return Uri.fromFile(File(dir, name).apply { writeBytes(bytes) })
    }
}
