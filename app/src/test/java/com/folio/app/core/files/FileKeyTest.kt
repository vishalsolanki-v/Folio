package com.folio.app.core.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream

class FileKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 251).toByte() }
    private fun ofFile(content: ByteArray) = tmp.newFile().apply { writeBytes(content) }.inputStream().use { FileKey.of(it.channel) }

    /** WhatsApp may hand the same book over as a stream that the Files app gives as a real file. */
    @Test fun aStreamAndAFileGiveTheSameKey() {
        for (size in listOf(1, 1000, FileKey.PART - 1, FileKey.PART, FileKey.PART + 1, 2 * FileKey.PART, 5 * FileKey.PART + 77)) {
            val content = bytes(size)
            val slow = object : InputStream() { // hands out odd little pieces
                val from = ByteArrayInputStream(content)
                override fun read() = from.read()
                override fun read(b: ByteArray, off: Int, len: Int) = from.read(b, off, minOf(len, 7001))
            }
            assertEquals("$size", ofFile(content), FileKey.of(slow))
        }
    }

    @Test fun otherContentOrSizeGivesAnotherKey() {
        val book = bytes(300_000)
        assertNotEquals(ofFile(book), ofFile(book.copyOf().also { it[10]++ }))
        assertNotEquals(ofFile(book), ofFile(book.copyOf().also { it[299_990]++ }))
        assertNotEquals(ofFile(book), ofFile(book + 0))
    }

    @Test fun emptyHasNone() = assertNull(ofFile(ByteArray(0)))
}
