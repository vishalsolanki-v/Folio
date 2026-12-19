package com.folio.app.core.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Where a save goes. The app uses [ContentUriTarget]; tests use fakes that fail on purpose. */
interface SaveTarget {
    fun openRead(): InputStream
    /** Opens for writing and truncates (ContentResolver mode "wt"). */
    fun openWriteTruncate(): OutputStream
}

sealed interface SaveResult {
    data object Saved : SaveResult

    /**
     * @param originalIntact the file holds exactly what it held before the save
     * @param backup copy of the original, kept only when it could not be put back
     */
    data class Failed(val originalIntact: Boolean, val backup: File?, val cause: Throwable) : SaveResult
}

/**
 * Overwrites a file without ever leaving it half-written (plan §4.6):
 * back up the original, write with truncate, read back and compare, restore the backup on any failure.
 * Never falls back to mode "w", which doesn't truncate and can leave stale bytes at the end.
 */
object FileSaver {
    const val MAX_BACKUP_BYTES = 50L * 1024 * 1024
    private const val BUFFER = 64 * 1024

    fun overwrite(target: SaveTarget, content: ByteArray, workDir: File): SaveResult = overwrite(target, { content.inputStream() }, workDir)

    /** For results too big to hold in memory. */
    fun overwrite(target: SaveTarget, content: File, workDir: File): SaveResult = overwrite(target, { content.inputStream() }, workDir)

    private fun overwrite(target: SaveTarget, content: () -> InputStream, workDir: File): SaveResult {
        workDir.mkdirs()
        val backup = File(workDir, "${UUID.randomUUID()}.bak")
        try {
            target.openRead().use { input -> backup.outputStream().use { copyLimited(input, it, MAX_BACKUP_BYTES) } }
        } catch (e: Exception) {
            backup.delete()
            return SaveResult.Failed(originalIntact = true, backup = null, cause = e)
        }

        var truncated = false
        try {
            content().use { input -> // opened first: if it is gone, the target must not be emptied
                target.openWriteTruncate().use { out ->
                    truncated = true
                    input.copyTo(out, BUFFER)
                    out.flush()
                }
            }
            if (!sameContent(target, content)) throw IOException("File content differs after saving")
            backup.delete()
            return SaveResult.Saved
        } catch (e: Exception) {
            if (!truncated) {
                backup.delete()
                return SaveResult.Failed(originalIntact = true, backup = null, cause = e)
            }
            val restored = restore(target, backup)
            if (restored) backup.delete()
            return SaveResult.Failed(originalIntact = restored, backup = backup.takeUnless { restored }, cause = e)
        }
    }

    private fun restore(target: SaveTarget, backup: File): Boolean = try {
        target.openWriteTruncate().use { out -> backup.inputStream().use { it.copyTo(out, BUFFER) }; out.flush() }
        sameContent(target) { backup.inputStream() }
    } catch (_: Exception) {
        false
    }

    private fun copyLimited(input: InputStream, output: OutputStream, limit: Long) {
        val buffer = ByteArray(BUFFER)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            total += n
            if (total > limit) throw IOException("File is too large to back up safely before saving")
            output.write(buffer, 0, n)
        }
    }

    private fun sameContent(target: SaveTarget, expected: () -> InputStream): Boolean =
        target.openRead().use { saved ->
            expected().use { wanted ->
                val a = ByteArray(BUFFER)
                val b = ByteArray(BUFFER)
                var size: Int
                do {
                    size = fill(wanted, a)
                    if (fill(saved, b) != size) return false
                    for (i in 0 until size) if (a[i] != b[i]) return false
                } while (size == BUFFER)
                true
            }
        }

    /** Reads until [buffer] is full or the input ends; a single read may return less. */
    private fun fill(input: InputStream, buffer: ByteArray): Int {
        var size = 0
        while (size < buffer.size) {
            val n = input.read(buffer, size, buffer.size - size)
            if (n < 0) break
            size += n
        }
        return size
    }
}
