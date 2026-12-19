package com.folio.app.core.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CacheCleanerTest {
    @Test fun removesOnlyOldCopies() {
        val cache = Files.createTempDirectory("folio-cache").toFile()
        val now = System.currentTimeMillis()
        val old = File(cache, "archive/abc/docs/old.pdf").apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(now - 25 * 3_600_000L) }
        val fresh = File(cache, "open/def.xlsx").apply { parentFile!!.mkdirs(); writeText("y") }
        val other = File(cache, "save/keep.bak").apply { parentFile!!.mkdirs(); writeText("z"); setLastModified(now - 48 * 3_600_000L) }
        val stopped = File(cache, "tools/split/a.pdf.unfinished").apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(now - 5_000) }
        val working = File(cache, "tools/split/b.pdf.unfinished").apply { writeText("x"); setLastModified(now + 5_000) }
        val result = File(cache, "tools/split/c.pdf").apply { writeText("x"); setLastModified(now - 5_000) }
        CacheCleaner.clean(cache, now)
        assertFalse(stopped.exists())
        assertTrue(working.exists())
        assertTrue(result.exists())
        assertFalse(old.exists())
        assertFalse(File(cache, "archive/abc").exists()) // emptied folders go too
        assertTrue(File(cache, "archive").exists())
        assertTrue(fresh.exists())
        assertTrue(other.exists())
    }
}
