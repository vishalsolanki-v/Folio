package com.folio.app.feature.tools

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import com.folio.app.core.pdf.PaperSize
import com.folio.app.formats.pdf.PdfDocumentHandle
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Makes real PDFs and reads them back with PDFium. */
@RunWith(AndroidJUnit4::class)
class ImagesToPdfTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "images-to-pdf-test")

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }
    @After fun remove() { dir.deleteRecursively() }

    private fun picture(name: String, color: Int, width: Int = 400, height: Int = 300, turned: Boolean = false): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return File(dir, name).also { f ->
            f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            ExifInterface(f).apply {
                setAttribute(ExifInterface.TAG_MAKE, "SecretCam")
                setLatLong(12.97, 77.59)
                if (turned) setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
                saveAttributes()
            }
        }
    }

    private fun model(vararg files: File) =
        ImagesToPdfViewModel(app.container, SavedStateHandle(mapOf("pictures" to files.map { Uri.fromFile(it).toString() }.toTypedArray())))

    private suspend fun ImagesToPdfViewModel.until(what: (ImagesToPdfState) -> Boolean) = withTimeout(30_000) { state.first(what) }

    private fun test(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    private suspend fun colours(pdf: File): List<Int> {
        val doc = PdfDocumentHandle.open(app, Uri.fromFile(pdf), null)
        return doc.pages.indices.map { doc.render(it, 100).run { getPixel(width / 2, height / 2) } }.also { doc.close() }
    }

    private fun assertNear(expected: Int, actual: Int) {
        for (channel in listOf(Color::red, Color::green, Color::blue)) assertEquals(channel(expected).toFloat(), channel(actual).toFloat(), 8f)
    }

    @Test fun pagesComeInTheArrangedOrder() = test {
        val vm = model(picture("a.jpg", Color.RED), picture("b.jpg", Color.GREEN), picture("c.jpg", Color.BLUE))
        vm.until { it.pages.size == 3 }
        vm.move(2, 0) // c, a, b
        vm.move(1, 2) // c, b, a
        vm.start()
        val pdf = vm.until { it.result != null }.result!!
        val found = colours(pdf)
        assertEquals(3, found.size)
        listOf(Color.BLUE, Color.GREEN, Color.RED).zip(found).forEach { (e, a) -> assertNear(e, a) }
        vm.move(0, 1)
        assertNull(vm.state.value.result) // the old PDF no longer matches
        assertFalse(pdf.exists()) // and doesn't take up space
    }

    @Test fun sidewaysPhotosAreUprightAndPrivateTagsStayOut() = test {
        val source = picture("photo.jpg", Color.RED, turned = true)
        val before = source.readBytes()
        val vm = model(source)
        vm.until { it.pages.size == 1 }
        vm.setOptions(vm.state.value.options.copy(paper = PaperSize.Fit))
        vm.start()
        val pdf = vm.until { it.result != null }.result!!
        assertEquals("photo.pdf", pdf.name)
        val doc = PdfDocumentHandle.open(app, Uri.fromFile(pdf), null)
        assertEquals(3f / 4, doc.pages.single().aspect, 0.01f) // stored 4:3 on its side
        doc.close()
        val bytes = pdf.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("SecretCam") || bytes.contains("Exif"))
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun anUnreadablePictureIsNamedInsteadOfLeftOut() = test {
        val bad = File(dir, "bad.jpg").apply { writeText("nope") }
        val vm = model(picture("a.jpg", Color.RED), bad)
        vm.until { it.pages.size == 2 }
        vm.start()
        val s = vm.until { it.message != null }
        assertNull(s.result)
        assertEquals(listOf(false, true), s.pages.map { it.problem != null })
        vm.remove(Uri.fromFile(bad).toString())
        vm.start()
        assertNotNull(vm.until { it.result != null }.result)
    }

    /** Android may close Folio behind the save dialog. Then nothing is ready when the answer arrives. */
    @Test fun savingWithoutAFinishedPdfMakesItFirst() = test {
        val target = File(dir, "saved.pdf").apply { createNewFile() }
        val vm = model(picture("a.jpg", Color.RED), picture("b.jpg", Color.GREEN))
        vm.save(Uri.fromFile(target))
        assertEquals("Saved", vm.until { it.message != null }.message)
        assertEquals(2, colours(target).size)
        app.container.library.remove(Uri.fromFile(target).toString())
        assertTrue(File(app.cacheDir, "save").listFiles().isNullOrEmpty())
    }

    /** At any moment: the first milliseconds, while a page is made, or while the file is written. */
    @Test fun leavingDuringASaveStillSavesThePdf() = test {
        for (wait in listOf(0L, 5, 20, 60, 150, 400)) {
            val target = File(dir, "left-$wait.pdf").apply { createNewFile() }
            val store = ViewModelStore()
            val vm = model(picture("a.jpg", Color.RED, 3000, 2000), picture("b.jpg", Color.GREEN, 3000, 2000))
            store.put("tool", vm)
            vm.save(Uri.fromFile(target))
            delay(wait)
            store.clear()
            vm.until { !it.saving }
            assertEquals("after $wait ms", 2, colours(target).size)
            withTimeout(5_000) { while (vm.state.value.result != null) delay(10) } // and its cached copy is gone
            app.container.library.remove(Uri.fromFile(target).toString())
        }
    }

    @Test fun aFailedSaveNeverDeletesAnEarlierFile() = test {
        val target = File(dir, "mine.pdf").apply { writeText("earlier contents") }
        val vm = model(File(dir, "bad.jpg").apply { writeText("nope") })
        vm.save(Uri.fromFile(target))
        vm.until { !it.saving }
        assertEquals("earlier contents", target.readText())
    }
}
