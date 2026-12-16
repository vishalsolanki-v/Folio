package com.folio.app.core.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.core.files.LocalCopies
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: FolioDatabase
    private lateinit var copiesDir: File
    private lateinit var copies: LocalCopies
    private val released = mutableListOf<String>()
    private var now = 1_000L

    private fun library(budget: Int = 100, maxRows: Int = 500) =
        Library(db.recentDao(), db.folderDao(), copies, { released += it }, budget, maxRows, clock = { now++ })

    private fun recent(uri: String, persisted: Boolean = false, copy: String? = null) =
        RecentFile(uri, "$uri.pdf", "application/pdf", "PDF", 10, 0, persisted = persisted, localCopyPath = copy)

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        copiesDir = File(context.cacheDir, "copies-test").apply { deleteRecursively() }
        copies = LocalCopies(copiesDir)
    }

    @After fun tearDown() {
        db.close()
        copiesDir.deleteRecursively()
    }

    @Test fun newestFirstAndPinnedSurvivesReopen() = runTest {
        val lib = library()
        lib.recordOpen(recent("a"))
        lib.recordOpen(recent("b"))
        lib.setPinned("a", true)
        lib.recordOpen(recent("a"))
        val rows = lib.observeRecents().first()
        assertEquals(listOf("a", "b"), rows.map { it.uri })
        assertTrue(rows.first().pinned)
    }

    @Test fun sameFileUnderAnotherUriReplacesOldRowAndKeepsPin() = runTest {
        val lib = library()
        lib.recordOpen(recent("content://downloads/msf:24").copy(name = "Invoice.pdf"))
        lib.setPinned("content://downloads/msf:24", true)
        val kept = lib.recordOpen(recent("content://downloads/raw:Invoice", persisted = true).copy(name = "Invoice.pdf"))
        val rows = lib.observeRecents().first()
        assertEquals("content://downloads/raw:Invoice", kept)
        assertEquals(listOf(kept), rows.map { it.uri })
        assertTrue(rows.single().pinned)
    }

    /** CORE-2: a file picked in Folio (lasting access) arrives again from WhatsApp (temporary access). */
    @Test fun temporaryDuplicateKeepsTheRowWithLastingAccess() = runTest {
        val lib = library()
        val picked = "content://docs/document/7"
        val shared = "content://whatsapp/item/1"
        lib.recordOpen(recent(picked, persisted = true).copy(name = "Invoice.pdf"))
        lib.setPinned(picked, true)
        lib.recordOpen(recent("other"))
        val copyPath = copies.store(shared, "Invoice.pdf", "x".byteInputStream())!!.path

        val kept = lib.recordOpen(recent(shared, copy = copyPath).copy(name = "Invoice.pdf", sourceApp = "WhatsApp"))

        val rows = lib.observeRecents().first()
        assertEquals(picked, kept)
        assertEquals(listOf(picked, "other"), rows.map { it.uri }) // and it moved to the top
        assertTrue(rows.first().pinned)
        assertTrue(rows.first().persisted)
        assertTrue(released.isEmpty())
        // The new private copy stands in if the picked original is ever deleted.
        assertNull(copies.find(shared))
        assertEquals(copies.find(picked)!!.path, rows.first().localCopyPath)
    }

    @Test fun renameMovesTheRowItsCopyAndItsAccess() = runTest {
        val lib = library()
        val copyPath = copies.store("old", "old.pdf", "x".byteInputStream())!!.path
        lib.recordOpen(recent("old", persisted = true, copy = copyPath))
        lib.setPinned("old", true)
        lib.rename("old", "new.pdf", "new", persisted = true)
        val row = lib.observeRecents().first().single()
        assertEquals("new", row.uri)
        assertEquals("new.pdf", row.name)
        assertTrue(row.pinned)
        assertTrue(row.persisted)
        assertEquals(listOf("old"), released)
        assertNull(copies.find("old"))
        assertEquals("new.pdf", copies.find("new")!!.name)
        assertEquals(copies.find("new")!!.path, row.localCopyPath)
    }

    @Test fun renameNeverClaimsAccessFolioDoesNotHold() = runTest {
        val lib = library()
        lib.recordOpen(recent("old", persisted = true))
        lib.rename("old", "new.pdf", "new", persisted = false)
        assertFalse(lib.observeRecents().first().single().persisted)
    }

    @Test fun renameUnderTheSameUriKeepsAccess() = runTest {
        val lib = library()
        lib.recordOpen(recent("same", persisted = true))
        lib.rename("same", "new.pdf", "same", persisted = true)
        val row = lib.observeRecents().first().single()
        assertEquals("new.pdf", row.name)
        assertTrue(row.persisted)
        assertTrue(released.isEmpty())
    }

    /** What the Continue reading widget shows. */
    @Test fun lastReadFollowsOpeningRenamingAndRemoving() = runTest {
        val lib = library()
        suspend fun last() = lib.observeLastRead().first()?.let { Triple(it.uri, it.page, it.pages) }
        assertNull(last())
        lib.recordOpen(recent("book").copy(name = "Book.pdf"))
        lib.setPlace("book", 41, 310)
        lib.recordOpen(recent("novel").copy(name = "Novel.pdf"))
        lib.setPlace("novel", 2, 90)
        lib.recordOpen(recent("photo").copy(name = "Photo.jpg"))
        lib.recordOpen(recent("receipt").copy(name = "Receipt.pdf"))
        lib.setPlace("receipt", 0, 1) // nothing to continue in one page
        assertEquals(Triple("novel", 2, 90), last())

        lib.recordOpen(recent("book").copy(name = "Book.pdf")) // opened again: its place is known before it has loaded
        assertEquals(Triple("book", 41, 310), last())
        lib.rename("book", "Renamed.pdf", "book2", persisted = false)
        assertEquals(Triple("book2", 41, 310), last())
        lib.remove("book2")
        assertEquals(Triple("novel", 2, 90), last())
        lib.clearRecents()
        assertNull(last())
    }

    @Test fun lowerCopiesLimitDropsOldestCopiesButNotPinnedOnes() = runTest {
        var limit = 1_000L
        val lib = Library(db.recentDao(), db.folderDao(), copies, { released += it }, clock = { now++ }, copiesLimitBytes = { limit })
        listOf("pinned", "old", "new").forEachIndexed { i, uri ->
            copies.store(uri, "$uri.pdf", ByteArray(100).inputStream())
            lib.recordOpen(recent(uri))
            File(copiesDir, LocalCopies.keyHash(uri)).setLastModified(1_000_000L * (i + 1))
        }
        lib.setPinned("pinned", true)
        limit = 200
        lib.enforceLimits()
        assertNotNull(copies.find("pinned"))
        assertNull(copies.find("old"))
        assertNotNull(copies.find("new"))
    }

    @Test fun trimsOldestUnpinnedAndCleansUp() = runTest {
        val lib = library(maxRows = 3)
        val copyPath = copies.store("old", "old.pdf", "x".byteInputStream())!!.path
        lib.recordOpen(recent("old", persisted = true, copy = copyPath))
        lib.recordOpen(recent("pinned")); lib.setPinned("pinned", true)
        lib.recordOpen(recent("b"))
        lib.recordOpen(recent("c"))
        val uris = lib.observeRecents().first().map { it.uri }.toSet()
        assertEquals(setOf("pinned", "b", "c"), uris)
        assertEquals(listOf("old"), released)
        assertNull(copies.find("old"))
    }

    @Test fun pinnedRowsAreNeverTrimmed() = runTest {
        val lib = library(maxRows = 2)
        lib.recordOpen(recent("p1")); lib.setPinned("p1", true)
        lib.recordOpen(recent("p2")); lib.setPinned("p2", true)
        lib.recordOpen(recent("x"))
        assertEquals(setOf("p1", "p2"), lib.observeRecents().first().map { it.uri }.toSet())
    }

    @Test fun persistedBudgetReleasesOldestAndKeepsRowsWithCopies() = runTest {
        val lib = library(budget = 2)
        val copyPath = copies.store("withCopy", "f.pdf", "x".byteInputStream())!!.path
        lib.recordOpen(recent("withCopy", persisted = true, copy = copyPath))
        lib.recordOpen(recent("noCopy", persisted = true))
        lib.recordOpen(recent("newest", persisted = true)) // 3 grants > budget 2
        lib.recordOpen(recent("newest2", persisted = true)) // 4 grants > budget 2
        val rows = lib.observeRecents().first().associateBy { it.uri }
        assertEquals(listOf("withCopy", "noCopy"), released)
        assertFalse(rows.getValue("withCopy").persisted) // kept, now relies on its copy
        assertNull(rows["noCopy"]) // nothing left to open it with
        assertTrue(rows.getValue("newest2").persisted)
    }

    @Test fun foldersCountTowardBudgetAndReleaseOnRemove() = runTest {
        val lib = library(budget = 1)
        lib.addFolder(PinnedFolder("content://tree/docs", "Docs", 1))
        lib.recordOpen(recent("file", persisted = true))
        assertEquals(listOf("file"), released)
        lib.removeFolder("content://tree/docs")
        assertEquals(listOf("file", "content://tree/docs"), released)
        assertTrue(lib.observeFolders().first().isEmpty())
    }

    @Test fun clearRecentsReleasesGrantsAndCopiesButKeepsFolders() = runTest {
        val lib = library()
        lib.addFolder(PinnedFolder("content://tree/docs", "Docs", 1))
        lib.recordOpen(recent("p", persisted = true))
        copies.store("t", "t.pdf", "x".byteInputStream())
        lib.recordOpen(recent("t"))
        lib.clearRecents()
        assertTrue(lib.observeRecents().first().isEmpty())
        assertEquals(listOf("p"), released)
        assertNull(copies.find("t"))
        assertNotNull(lib.observeFolders().first().singleOrNull())
    }
}
