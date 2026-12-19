package com.folio.app.feature.viewer

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.ExternalOpenActivity
import com.folio.app.FolioApp
import com.folio.app.core.files.FileKey
import com.folio.app.core.viewer.ContentsEntry
import com.folio.app.formats.pdf.PdfDocumentHandle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** assets/book.pdf: 30 pages, three chapters. */
@RunWith(AndroidJUnit4::class)
class BookmarksTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FolioApp
    private val reading = app.container.reading
    private val dir = File(app.cacheDir, "bookmarks-test")
    private val key by lazy { FileKey.of(app, Uri.fromFile(book("key.pdf")))!! }

    private fun book(name: String, asset: String = "book.pdf") = File(dir, name).also { f ->
        f.parentFile!!.mkdirs()
        instrumentation.context.assets.open(asset).use { input -> f.outputStream().use { input.copyTo(it) } }
    }

    private fun uri(file: File): Uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)

    @Before @After fun clean() = runBlocking {
        reading.bookmarks(key).first().forEach { reading.removeBookmark(key, it.page) }
        reading.setLastPage(key, 0)
        listOf("book.pdf", "Renamed copy.pdf").forEach { app.container.library.remove(uri(File(dir, it)).toString()) }
    }

    private fun open(name: String) = ActivityScenario.launch<ExternalOpenActivity>(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri(book(name)), "application/pdf")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClass(app, ExternalOpenActivity::class.java),
    )

    private fun waitForButton(description: String) =
        compose.waitUntil(15_000) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForText(text: String) =
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun marks() = runBlocking { reading.bookmarks(key).first().map { it.page to it.label } }

    @Test fun readsTheBooksOwnChapters() = runBlocking {
        val handle = PdfDocumentHandle.open(app, Uri.fromFile(book("book.pdf")), null)
        try {
            assertEquals(
                listOf(
                    ContentsEntry("Chapter 1", 0, 0), ContentsEntry("Section 1.1", 2, 1), ContentsEntry("Section 1.2", 5, 1),
                    ContentsEntry("Chapter 2", 10, 0), ContentsEntry("Section 2.1", 12, 1), ContentsEntry("Section 2.2", 15, 1),
                    ContentsEntry("Chapter 3", 20, 0),
                ),
                handle.contents(),
            )
        } finally {
            handle.close()
        }
    }

    /** assets/looped-contents.pdf: its two chapters point at each other for ever. */
    @Test fun chaptersThatLoopAreReadOnce() = runBlocking {
        val handle = PdfDocumentHandle.open(app, Uri.fromFile(book("looped.pdf", "looped-contents.pdf")), null)
        try {
            assertEquals(listOf(ContentsEntry("One", 0, 0), ContentsEntry("Two", 1, 0)), withTimeout(10_000) { handle.contents() })
        } finally {
            handle.close()
        }
    }

    @Test fun markNameRemoveAndUndo() {
        open("book.pdf").use {
            waitForButton("Bookmark page 1")
            compose.onNodeWithContentDescription("Bookmark page 1").performClick()
            waitForText("Show all")
            compose.onNodeWithText("Show all").performClick()
            waitForButton("Name Page 1")
            compose.onNodeWithContentDescription("Name Page 1").performClick()
            compose.onNodeWithText("Name").performTextInput("Title page")
            compose.onNodeWithText("Save").performClick()
            waitForText("Title page")
            assertEquals(listOf(0 to "Title page"), marks())
            compose.onNodeWithContentDescription("Remove Title page").performClick()
            waitForText("Undo")
            compose.waitUntil(5_000) { marks().isEmpty() }
            compose.onNodeWithText("Undo").performClick()
            compose.waitUntil(5_000) { marks() == listOf(0 to "Title page") }
        }
    }

    /** The same book under another name and address, as when it is renamed or sent again. */
    @Test fun chaptersJumpAndTheBookReopensWhereItWasLeft() {
        open("book.pdf").use {
            waitForButton("Bookmark page 1")
            compose.onNodeWithContentDescription("More options").performClick()
            waitForText("Bookmarks and contents")
            compose.onNodeWithText("Bookmarks and contents").performClick()
            waitForText("Chapter 2") // contents show first while there are no bookmarks
            compose.onNodeWithText("Chapter 2").performClick()
            waitForButton("Bookmark page 11")
            compose.onNodeWithContentDescription("Bookmark page 11").performClick()
            compose.waitUntil(10_000) { marks() == listOf(10 to "") && runBlocking { reading.lastPage(key) } == 10 }
        }
        open("Renamed copy.pdf").use {
            waitForButton("Remove bookmark from page 11")
            waitForText("Back to page 1")
            compose.onNodeWithText("Back to page 1").performClick()
            waitForButton("Bookmark page 1")
            assertTrue(compose.onAllNodesWithText("Back to page 1").fetchSemanticsNodes().isEmpty())
        }
    }
}
