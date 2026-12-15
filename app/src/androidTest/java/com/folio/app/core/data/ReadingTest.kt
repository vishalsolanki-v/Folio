package com.folio.app.core.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingTest {
    private lateinit var db: FolioDatabase
    private var now = 1_000L
    private val reading by lazy { Reading(db.readingDao(), maxPlaces = 3, clock = { now++ }) }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, FolioDatabase::class.java).build()
    }

    @After fun tearDown() = db.close()

    @Test fun bookmarksAreInPageOrderAndBelongToOneFile() = runTest {
        reading.addBookmark("book", 40)
        reading.addBookmark("book", 7)
        reading.addBookmark("other", 1)
        assertEquals(listOf(7, 40), reading.bookmarks("book").first().map { it.page })
    }

    @Test fun nameSurvivesAddingAgainAndUndoBringsItBack() = runTest {
        reading.addBookmark("book", 7)
        reading.nameBookmark("book", 7, "  Chapter 2 ")
        reading.addBookmark("book", 7)
        val named = reading.bookmarks("book").first().single()
        assertEquals("Chapter 2", named.label)
        reading.removeBookmark("book", 7)
        assertTrue(reading.bookmarks("book").first().isEmpty())
        reading.restoreBookmark(named)
        assertEquals(listOf(named), reading.bookmarks("book").first())
    }

    @Test fun tappingTwiceEndsWhereItBegan() = runTest {
        assertNull(reading.toggleBookmark("book", 7))
        reading.nameBookmark("book", 7, "Here")
        assertEquals("Here", reading.toggleBookmark("book", 7)?.label)
        assertTrue(reading.bookmarks("book").first().isEmpty())
    }

    @Test fun lastPageIsKeptPerFileAndTheFirstPageNeedsNoRow() = runTest {
        reading.setLastPage("book", 12)
        assertEquals(12, reading.lastPage("book"))
        assertNull(reading.lastPage("other"))
        reading.setLastPage("book", 0)
        assertNull(reading.lastPage("book"))
    }

    @Test fun onlyTheNewestPlacesAreKept() = runTest {
        listOf("a", "b", "c", "d").forEach { reading.setLastPage(it, 5) }
        assertNull(reading.lastPage("a"))
        assertEquals(5, reading.lastPage("b"))
        assertEquals(5, reading.lastPage("d"))
    }

    /** "Clear recents and copies": where you were is history, but bookmarks were made on purpose. */
    @Test fun forgettingPlacesKeepsBookmarks() = runTest {
        reading.addBookmark("book", 7)
        reading.setLastPage("book", 12)
        reading.forgetPlaces()
        assertNull(reading.lastPage("book"))
        assertEquals(1, reading.bookmarks("book").first().size)
    }
}
