package com.folio.app.core.files

import java.io.File

/**
 * Deletes extracted archive entries, random-access copies and shared tool results older than a day (plan M13), and
 * whatever was [UNFINISHED] when Folio was last closed.
 */
object CacheCleaner {
    /** Ends the name of a file that only exists while a tool is working. It may hold more than the finished file does. */
    const val UNFINISHED = ".unfinished"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** For "Clear recents and copies". Results that were shared from a tool may still be on their way to another app. */
    fun forget(cacheDir: File) = listOf("archive", "open", "shared_text", "fill").forEach { File(cacheDir, it).deleteRecursively() }

    /** [now] is when the app started: an unfinished file from before that belongs to nobody any more. */
    fun clean(cacheDir: File, now: Long = System.currentTimeMillis()) {
        for (dir in listOf("archive", "open", "tools", "shared_text", "fill")) {
            File(cacheDir, dir).walkBottomUp().forEach { f ->
                when {
                    f.isFile && now - f.lastModified() > (if (f.name.endsWith(UNFINISHED)) 0 else MAX_AGE_MS) -> f.delete()
                    f.isDirectory && f.name != dir && f.list().isNullOrEmpty() -> f.delete()
                }
            }
        }
    }
}
