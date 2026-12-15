package com.folio.app.core.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalCopiesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun storesAndFindsCopy() {
        val copies = LocalCopies(tmp.root)
        val file = copies.store("content://whatsapp/1", "Invoice.pdf", "pdf bytes".byteInputStream())!!
        assertEquals("Invoice.pdf", file.name)
        assertEquals(file, copies.find("content://whatsapp/1"))
        assertArrayEquals("pdf bytes".toByteArray(), file.readBytes())
    }

    @Test fun replacesOldCopyForSameKey() {
        val copies = LocalCopies(tmp.root)
        copies.store("k", "a.txt", "one".byteInputStream())
        copies.store("k", "b.txt", "two".byteInputStream())
        assertEquals("b.txt", copies.find("k")!!.name)
        assertEquals(1, tmp.root.resolve(LocalCopies.keyHash("k")).listFiles()!!.size)
    }

    @Test fun moveFollowsARenamedFile() {
        val copies = LocalCopies(tmp.root)
        copies.store("from", "a.txt", "new".byteInputStream())
        copies.store("to", "stale.txt", "old".byteInputStream())
        val moved = copies.move("from", "to", "b.txt")!!
        assertEquals(moved, copies.find("to"))
        assertEquals("b.txt", moved.name)
        assertEquals("new", moved.readText())
        assertNull(copies.find("from"))
        assertNull(copies.move("missing", "to", "c.txt"))
        assertEquals("new", copies.find("to")!!.readText()) // nothing to move: the existing copy stays
    }

    @Test fun biggerLimitKeepsBiggerFiles() {
        val mb = 1024L * 1024
        assertEquals(25 * mb, LocalCopies.fileBytes(100))
        assertEquals(75 * mb, LocalCopies.fileBytes(300))
        assertEquals(500 * mb, LocalCopies.fileBytes(2000))
    }

    @Test fun measuresWhatCopiesTake() {
        val copies = LocalCopies(tmp.root.resolve("not-made-yet"))
        assertEquals(0, copies.usedBytes())
        copies.store("a", "a.bin", ByteArray(100).inputStream())
        copies.store("b", "b.bin", ByteArray(50).inputStream())
        assertEquals(150, copies.usedBytes())
    }

    @Test fun neverAllowsMoreThanAskedOrLessThanZero() {
        val copies = LocalCopies(tmp.root.resolve("not-made-yet"))
        assertTrue(copies.allowance(1_000) in 0..1_000)
        assertTrue(copies.allowance(Long.MAX_VALUE) < tmp.root.usableSpace)
    }

    @Test fun tooLargeIsNotKept() {
        val copies = LocalCopies(tmp.root)
        assertNull(copies.store("big", "big.bin", ByteArray(100).inputStream(), maxBytes = 50))
        assertNull(copies.find("big"))
    }

    @Test fun failedCopyKeepsTheEarlierOne() {
        val copies = LocalCopies(tmp.root)
        copies.store("k", "good.txt", "good".byteInputStream())
        assertNull(copies.store("k", "big.bin", ByteArray(100).inputStream(), maxBytes = 50))
        assertEquals("good", copies.find("k")!!.readText())
        copies.store("new", "big.bin", ByteArray(100).inputStream(), maxBytes = 50)
        assertEquals(1, tmp.root.listFiles()!!.size) // and nothing is left behind for a file that never had one
    }

    @Test fun hostileNamesAreSanitised() {
        assertEquals("passwd", LocalCopies.safeName("../../etc/passwd"))
        assertEquals("evil.txt", LocalCopies.safeName("..\\evil.txt"))
        assertEquals("file", LocalCopies.safeName(".."))
        assertEquals("ab.pdf", LocalCopies.safeName("a\u0000b.pdf"))
    }

    @Test fun longNonLatinNamesFitTheFileSystemAndKeepTheExtension() {
        for (name in listOf("字".repeat(200) + ".pdf", "नमस्ते".repeat(60) + ".docx", "😀".repeat(100), "a".repeat(300) + ".txt")) {
            val safe = LocalCopies.safeName(name)
            assertTrue("${safe.toByteArray().size} bytes: $safe", safe.toByteArray().size <= LocalCopies.MAX_NAME_BYTES)
            assertEquals(name.substringAfterLast('.', ""), safe.substringAfterLast('.', ""))
            assertEquals(safe, String(safe.toByteArray())) // never splits a surrogate pair
        }
        assertEquals("Invoice.pdf", LocalCopies.safeName("Invoice.pdf"))
    }

    @Test fun storesCopyWithLongNonLatinName() {
        val copies = LocalCopies(tmp.root)
        assertNotNull(copies.store("content://whatsapp/2", "字".repeat(200) + ".pdf", "x".byteInputStream()))
    }

    @Test fun evictsLeastRecentlyUsedButKeepsPinned() {
        val copies = LocalCopies(tmp.root)
        val now = System.currentTimeMillis()
        listOf("old-pinned", "old", "mid", "new").forEachIndexed { i, key ->
            copies.store(key, "$key.bin", ByteArray(100).inputStream())
            tmp.root.resolve(LocalCopies.keyHash(key)).setLastModified(now - (10 - i) * 60_000L)
        }
        copies.evict(keep = setOf("old-pinned"), maxTotalBytes = 250)
        assertNotNull(copies.find("old-pinned"))
        assertNull(copies.find("old"))
        assertNull(copies.find("mid"))
        assertNotNull(copies.find("new"))
    }
}
