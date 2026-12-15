package com.folio.app.feature.tools

import android.content.ContentUris
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import com.folio.app.core.image.OutputFormat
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real PDFs through PDFium into real picture files. */
@RunWith(AndroidJUnit4::class)
class PdfToImagesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "pdf-to-images-test")
    private val name = "folio-test-${System.nanoTime()}"
    private val store = ViewModelStore()

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }
    @After fun remove() { store.clear(); dir.deleteRecursively() }

    /** A4 pages, each filled with its own colour. */
    private fun pdf(vararg colours: Int): File {
        val doc = PdfDocument()
        colours.forEachIndexed { i, colour ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawColor(colour)
            doc.finishPage(page)
        }
        return File(dir, "$name.pdf").also { f -> f.outputStream().use { doc.writeTo(it) }; doc.close() }
    }

    private fun model(file: File) =
        PdfToImagesViewModel(app.container, SavedStateHandle(mapOf("pdf" to Uri.fromFile(file).toString()))).also { store.put("tool", it) }

    private suspend fun PdfToImagesViewModel.until(what: (PdfToImagesState) -> Boolean) = withTimeout(30_000) { state.first(what) }

    private fun test(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun assertFilledWith(colour: Int, image: PageImage) {
        val bitmap = BitmapFactory.decodeFile(image.file.path)
        assertEquals(image.width to image.height, bitmap.width to bitmap.height)
        val middle = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        for (channel in listOf(Color::red, Color::green, Color::blue)) assertEquals(channel(colour).toFloat(), channel(middle).toFloat(), 8f)
    }

    @Test fun makesOnlyTheChosenPagesAtTheRightSize() = test {
        val source = pdf(Color.RED, Color.GREEN, Color.BLUE)
        val before = source.readBytes()
        val vm = model(source)
        vm.until { it.pageCount == 3 }
        vm.setOptions(PdfToImagesOptions("3, 1", OutputFormat.Png, Sharpness.Print))
        vm.start()
        val results = vm.until { it.finished }.results
        assertEquals(listOf(2, 0), results.map { it.page })
        assertEquals(listOf("$name-page-3.png", "$name-page-1.png"), results.map { it.file.name })
        assertEquals(2479f, results[0].width.toFloat(), 2f) // 595 pt at 300 dpi
        assertFilledWith(Color.BLUE, results[0])
        assertFilledWith(Color.RED, results[1])
        assertArrayEquals(before, source.readBytes())
        vm.setOptions(vm.state.value.options.copy(format = OutputFormat.Jpg))
        assertTrue(vm.state.value.results.isEmpty())
        withTimeout(5_000) { while (results[0].file.exists()) delay(20) }
    }

    @Test fun wrongPageNumbersMakeNothing() = test {
        val vm = model(pdf(Color.RED, Color.GREEN))
        vm.until { it.pageCount == 2 }
        vm.setOptions(PdfToImagesOptions("2-5"))
        assertNotNull(vm.state.value.problem)
        vm.start()
        assertFalse(vm.state.value.running)
    }

    @Test fun startAfterCancelMakesEachPageOnce() = test {
        val vm = model(pdf(*IntArray(8) { Color.rgb(it * 30, 90, 90) }))
        vm.until { it.pageCount == 8 }
        vm.start()
        vm.until { it.results.size >= 2 }
        vm.cancel()
        val stopped = vm.state.value.results
        vm.setOptions(vm.state.value.options.copy(pages = "1-8")) // the same pages, so the pictures stay
        assertEquals(stopped, vm.state.value.results)
        vm.start()
        assertEquals((0..7).toList(), vm.until { it.finished }.results.map { it.page })
    }

    /** assets/locked.pdf has one page and opens with "folio-test". */
    @Test fun asksForThePasswordAndAgainAfterAWrongOne() = test {
        val locked = File(dir, "locked.pdf").also { f -> instrumentation.context.assets.open("locked.pdf").use { i -> f.outputStream().use { i.copyTo(it) } } }
        val vm = model(locked)
        assertFalse(vm.until { it.locked }.wrongPassword)
        vm.unlock("nope")
        vm.until { it.wrongPassword }
        vm.unlock("folio-test")
        vm.until { it.pageCount == 1 && !it.locked }
        vm.start()
        assertEquals(1, vm.until { it.finished }.results.size)
        PdfPasswords.forget(Uri.fromFile(locked).toString())
    }

    @Test fun damagedPdfSaysSo() = test {
        val vm = model(File(dir, "bad.pdf").apply { writeText("%PDF-1.4 nope") })
        assertNotNull(vm.until { it.error != null }.error)
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun leavingDuringASaveStillSavesEveryPageOnce() = test {
        val vm = model(pdf(Color.RED, Color.GREEN, Color.BLUE))
        vm.until { it.pageCount == 3 }
        vm.start()
        val results = vm.until { it.finished }.results
        vm.save()
        store.clear()
        vm.until { !it.saving }
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val saved = buildList {
            app.contentResolver.query(
                images, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$name%"), null,
            )?.use { while (it.moveToNext()) add(it.getLong(0) to it.getString(1)) }
        }
        saved.forEach { (id, _) -> app.contentResolver.delete(ContentUris.withAppendedId(images, id), null, null) }
        assertEquals((1..3).map { "$name-page-$it.jpg" }, saved.map { it.second }.sorted())
        withTimeout(5_000) { while (results.any { it.file.exists() }) delay(20) }
    }
}
