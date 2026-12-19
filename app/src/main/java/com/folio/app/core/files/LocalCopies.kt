package com.folio.app.core.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Private copies of files whose access is temporary (opened from WhatsApp, Gmail...), so Recents can reopen them
 * (plan §4.7). Layout: `<root>/<sha1(key)>/<name>`. A copy's folder mtime is its last use, for LRU eviction.
 */
class LocalCopies(private val root: File) {
    companion object {
        private const val MB = 1024L * 1024
        const val MAX_FILE_BYTES = 25 * MB
        const val MAX_TOTAL_BYTES = 300 * MB
        /** Folio never fills the phone: copies stop when this little space would be left. */
        private const val KEEP_FREE_BYTES = 500 * MB

        fun totalBytes(limitMb: Int): Long = limitMb * MB

        /** Biggest single file worth keeping: a quarter of the space, so one file can't push out all the others. */
        fun fileBytes(limitMb: Int): Long = maxOf(MAX_FILE_BYTES, totalBytes(limitMb) / 4)

        fun keyHash(key: String): String =
            MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Linux allows 255 bytes per file name; this leaves room for a suffix such as ".txt". */
        const val MAX_NAME_BYTES = 200

        /** A display name that is safe as a single file name. */
        fun safeName(name: String): String =
            fitBytes(
                name.substringAfterLast('/').substringAfterLast('\\')
                    .filterNot { it.isISOControl() || it in "<>:\"|?*" }
                    .trim().trimStart('.')
                    .ifEmpty { "file" },
            )

        /** Cuts [name] to [MAX_NAME_BYTES] of UTF-8 on whole code points, keeping a short extension. */
        private fun fitBytes(name: String): String {
            if (name.toByteArray().size <= MAX_NAME_BYTES) return name
            val ext = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 10 }?.let { ".$it" }.orEmpty()
            val budget = MAX_NAME_BYTES - ext.toByteArray().size
            val base = StringBuilder()
            var bytes = 0
            for (cp in name.removeSuffix(ext).codePoints()) {
                val size = String(Character.toChars(cp)).toByteArray().size
                if (bytes + size > budget) break
                base.appendCodePoint(cp)
                bytes += size
            }
            return base.toString().trimEnd().ifEmpty { "file" } + ext
        }
    }

    /**
     * Copies [input] as the copy for [key]. Returns null (and keeps nothing) if it is bigger than [maxBytes].
     * Writes to a temp file first so a half-copied file never looks valid.
     */
    fun store(key: String, name: String, input: InputStream, maxBytes: Long = MAX_FILE_BYTES): File? {
        val dir = File(root, keyHash(key)).apply { mkdirs() }
        val temp = File(dir, ".partial")
        try {
            temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("too large to keep")
                    out.write(buffer, 0, n)
                }
            }
            dir.listFiles()?.filter { it != temp }?.forEach { it.delete() }
            val file = File(dir, safeName(name))
            if (!temp.renameTo(file)) throw IOException("rename failed")
            dir.setLastModified(System.currentTimeMillis())
            return file
        } catch (_: IOException) {
            temp.delete()
            dir.delete() // only when empty: an earlier good copy stays
            return null
        }
    }

    fun find(key: String): File? =
        File(root, keyHash(key)).listFiles()?.firstOrNull { it.isFile && it.name != ".partial" }

    /** Hands the copy kept for [fromKey] over to [toKey] as [name], replacing any copy there. Null if there is none. */
    fun move(fromKey: String, toKey: String, name: String): File? {
        val from = find(fromKey) ?: return null
        val dir = File(root, keyHash(toKey)).apply { deleteRecursively() }
        if (!from.parentFile!!.renameTo(dir)) return null
        val moved = File(dir, from.name)
        val renamed = File(dir, safeName(name))
        return if (moved.renameTo(renamed)) renamed else moved
    }

    /** How big one more copy may be: [wanted], or less when the phone is nearly full. */
    fun allowance(wanted: Long): Long {
        val volume = generateSequence(root) { it.parentFile }.firstOrNull { it.exists() } ?: return wanted
        return minOf(wanted, volume.usableSpace - KEEP_FREE_BYTES).coerceAtLeast(0)
    }

    fun usedBytes(): Long = sizeOf(root)

    /** Marks a copy as just used so eviction keeps it longer. */
    fun touch(key: String) {
        File(root, keyHash(key)).setLastModified(System.currentTimeMillis())
    }

    fun delete(key: String) {
        File(root, keyHash(key)).deleteRecursively()
    }

    /** Deletes least-recently-used copies until the total is at most [maxTotalBytes]. Keys in [keep] (pinned) stay. */
    fun evict(keep: Set<String> = emptySet(), maxTotalBytes: Long = MAX_TOTAL_BYTES) {
        val kept = keep.map(::keyHash).toSet()
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return
        var total = dirs.sumOf(::sizeOf)
        for (dir in dirs.sortedBy { it.lastModified() }) {
            if (total <= maxTotalBytes) break
            if (dir.name in kept) continue
            total -= sizeOf(dir)
            dir.deleteRecursively()
        }
    }

    fun clear() {
        root.deleteRecursively()
    }

    private fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
