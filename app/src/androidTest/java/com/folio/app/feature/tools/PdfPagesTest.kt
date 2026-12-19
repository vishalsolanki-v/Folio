package com.folio.app.feature.tools

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import com.folio.app.core.pdf.PdfDict
import com.folio.app.core.pdf.PdfObjects
import com.folio.app.formats.pdf.PdfDocumentHandle
import com.folio.app.formats.pdf.PdfPasswords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real PDFs through PDFium. assets/secret-page.pdf has 4 pages. Page 2 comes with a filled form field and a note, every
 * page has a chapter, text for screen readers and a picture, and all pages share one list of pictures. Each of those
 * texts starts with SECRET and has the page's number in it.
 */
@RunWith(AndroidJUnit4::class)
class PdfPagesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "pdf-pages-test")
    private val name = "folio-test-${System.nanoTime()}"
    private val store = ViewModelStore()

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }
    @After fun remove() { store.clear(); dir.deleteRecursively() }

    private fun asset(asset: String) = File(dir, "$name.pdf").also { f -> instrumentation.context.assets.open(asset).use { i -> f.outputStream().use { i.copyTo(it) } } }

    private fun model(file: File) = PdfPagesViewModel(app.container, SavedStateHandle(mapOf("pdf" to Uri.fromFile(file).toString()))).also { store.put("tool", it) }

    private suspend fun PdfPagesViewModel.until(what: (PdfPagesState) -> Boolean) = withTimeout(30_000) { state.first(what) }

    private fun test(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    /** Every SECRET text anywhere in [pdf], also inside packed streams and in objects nothing refers to. */
    private fun secrets(pdf: File): Set<String> = PdfObjects(pdf).use { objects ->
        val text = StringBuilder(String(pdf.readBytes(), Charsets.ISO_8859_1))
        for (number in 1..200) objects.content(number)?.let { text.append(it) }
        Regex("SECRET[A-Z]+\\dX").findAll(text).map { it.value }.toSet()
    }

    private suspend fun textOn(pdf: File, page: Int, password: String? = null): Boolean {
        val opened = PdfDocumentHandle.open(app, Uri.fromFile(pdf), password)
        return try { opened.search("SECRETBODY").any { it.page == page } } finally { opened.close() }
    }

    @Test fun aDeletedPageLeavesNothingBehind() = test {
        val source = asset("secret-page.pdf")
        val before = source.readBytes()
        val vm = model(source)
        vm.until { it.pageCount == 4 }
        vm.setOptions(PdfPagesOptions(PagesJob.Delete))
        vm.toggle(1)
        assertEquals("2", vm.state.value.options.pages)
        vm.start()
        val result = vm.until { it.finished }
        assertFalse(result.unchecked)
        assertEquals("$name-without-page-2.pdf", result.results[0].file.name)
        assertEquals(setOf(1, 3, 4).flatMap { listOf("SECRETBODY${it}X", "SECRETPICTURE${it}X") }.toSet(), secrets(result.results[0].file))
        assertTrue(textOn(result.results[0].file, 2))
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun anExtractedPageKeepsItsFieldAndNote() = test {
        val vm = model(asset("secret-page.pdf"))
        vm.until { it.pageCount == 4 }
        vm.setOptions(PdfPagesOptions(PagesJob.Extract, "2"))
        vm.start()
        val file = vm.until { it.finished }.results.single().file
        assertEquals(setOf("SECRETBODY2X", "SECRETPICTURE2X", "SECRETFIELD2X", "SECRETNOTE2X"), secrets(file))
        vm.setOptions(PdfPagesOptions(PagesJob.Extract, "2, 3"))
        assertTrue(vm.state.value.results.isEmpty())
        withTimeout(5_000) { while (file.exists()) delay(20) }
    }

    @Test fun aPasswordStays() = test {
        val source = asset("secret-page-locked.pdf")
        val vm = model(source)
        vm.until { it.locked }
        vm.unlock("folio-test")
        vm.until { it.pageCount == 4 }
        assertTrue(vm.state.value.hasPassword)
        vm.setOptions(PdfPagesOptions(PagesJob.Delete, "2"))
        vm.start()
        val file = vm.until { it.finished }.results.single().file
        val refused = runCatching { PdfDocumentHandle.open(app, Uri.fromFile(file), null) }.exceptionOrNull()
        assertTrue("$refused", refused is PdfDocumentHandle.NeedsPassword)
        assertTrue(textOn(file, 2, "folio-test"))
        assertEquals(listOf(file.name), file.parentFile!!.list()!!.toList()) // no unencrypted copy stays behind
        // The texts can't be read here, but the catalog can: chapters and tags must be gone from it.
        PdfObjects(file).use { objects ->
            val catalog = objects.resolve(objects.trailer["Root"])!!.value as PdfDict
            assertEquals(setOf("Type", "Pages", "AcroForm"), catalog.entries.keys - "Extensions")
        }
        PdfPasswords.forget(Uri.fromFile(source).toString())
    }

    /** Android closed Folio behind the save dialog, and with it went the password. */
    @Test fun aSaveWaitsForThePasswordAndGoesOn() = test {
        val source = asset("secret-page-locked.pdf")
        val target = File(dir, "saved.pdf").apply { createNewFile() }
        val handle = SavedStateHandle(mapOf("pdf" to Uri.fromFile(source).toString(), "options" to arrayOf("Delete", "2", "1")))
        val vm = PdfPagesViewModel(app.container, handle).also { store.put("tool", it) }
        vm.save(Uri.fromFile(target))
        vm.until { it.locked && it.message != null }
        assertEquals(0, target.length())
        vm.unlock("nope")
        vm.until { it.wrongPassword }
        vm.unlock("folio-test")
        vm.until { !it.saving && it.results.any { part -> part.saved } }
        assertTrue(textOn(target, 2, "folio-test"))
        PdfPasswords.forget(Uri.fromFile(source).toString())
        app.container.library.remove(Uri.fromFile(target).toString())
    }

    @Test fun leavingWithoutThePasswordEndsTheSave() = test {
        val target = File(dir, "saved.pdf").apply { createNewFile() }
        val vm = model(asset("secret-page-locked.pdf"))
        vm.save(Uri.fromFile(target))
        vm.until { it.locked && it.message != null }
        store.clear()
        vm.until { !it.saving }
        assertFalse(target.exists())
    }

    @Test fun cancelThenContinueMakesEachPartOnce() = test {
        val vm = model(asset("book.pdf"))
        val count = vm.until { it.pageCount > 1 }.pageCount
        vm.setOptions(PdfPagesOptions(PagesJob.Split, every = "1"))
        vm.start()
        vm.until { it.results.size >= 2 }
        vm.cancel()
        vm.start()
        val results = vm.until { it.finished }.results
        assertEquals(count, results.size)
        assertEquals(count, results.map { it.file.name }.toSet().size)
        assertEquals("$name-part-01.pdf", results[0].file.name)
        assertTrue(results.all { it.file.length() > 0 })
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun leavingDuringASaveStillSavesEveryPartOnce() = test {
        val vm = model(asset("secret-page.pdf"))
        vm.until { it.pageCount == 4 }
        vm.setOptions(PdfPagesOptions(PagesJob.Split, every = "3"))
        vm.start()
        val results = vm.until { it.finished }.results
        assertEquals(listOf(3, 1), results.map { it.pages })
        vm.saveAll()
        store.clear()
        vm.until { !it.saving }
        val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val saved = buildList {
            app.contentResolver.query(
                downloads, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$name%"), null,
            )?.use { while (it.moveToNext()) add(Triple(it.getLong(0), it.getString(1), it.getString(2))) }
        }
        saved.forEach { (id) -> app.contentResolver.delete(ContentUris.withAppendedId(downloads, id), null, null) }
        assertEquals(listOf("$name-part-1.pdf", "$name-part-2.pdf"), saved.map { it.second }.sorted())
        assertEquals(setOf("Download/Folio/"), saved.map { it.third }.toSet())
    }
}
