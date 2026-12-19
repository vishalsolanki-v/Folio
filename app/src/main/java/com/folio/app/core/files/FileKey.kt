package com.folio.app.core.files

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * Names a file by its content: its size and a hash of its first and last 64 KB. Quick even for a large book, and the
 * same wherever the file is and whatever it is called.
 */
object FileKey {
    internal const val PART = 64 * 1024

    /** Blocking. Null when the file can't be read or is empty. */
    fun of(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        val quick = runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { file -> if (file.statSize > 0) of(FileInputStream(file.fileDescriptor).channel) else null }
        }.getOrNull()
        // Some apps only hand out a stream, which has to be read to its end.
        return quick ?: runCatching { resolver.openInputStream(uri)?.use(::of) }.getOrNull()
    }

    internal fun of(channel: FileChannel): String? {
        val size = channel.size()
        val part = minOf(size, PART.toLong()).toInt()
        fun read(from: Long): ByteArray {
            val buffer = ByteBuffer.allocate(part)
            while (buffer.hasRemaining() && channel.read(buffer, from + buffer.position()) >= 0) Unit
            return buffer.array()
        }
        return key(size, read(0), read(size - part))
    }

    internal fun of(input: InputStream): String? {
        var size = 0L
        var head: ByteArray? = null
        var before = ByteArray(PART) // the last full part, and the one being filled
        var now = ByteArray(PART)
        while (true) {
            var filled = 0
            while (filled < PART) {
                val n = input.read(now, filled, PART - filled)
                if (n < 0) break
                filled += n
            }
            if (head == null) head = now.copyOf(filled)
            size += filled
            if (filled < PART) {
                val tail = if (size < PART) now.copyOf(filled) else before.copyOfRange(filled, PART) + now.copyOf(filled)
                return key(size, head, tail)
            }
            before = now.also { now = before }
        }
    }

    private fun key(size: Long, head: ByteArray, tail: ByteArray): String? {
        if (size <= 0) return null
        val hash = MessageDigest.getInstance("SHA-256").apply { update(head); update(tail) }.digest()
        return "$size-" + hash.joinToString("") { "%02x".format(it) }
    }
}
