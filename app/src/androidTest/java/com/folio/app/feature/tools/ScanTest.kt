package com.folio.app.feature.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import com.folio.app.core.scan.Corners
import com.folio.app.core.scan.ScanLook
import com.folio.app.core.scan.ScanPage
import com.folio.app.core.scan.Spot
import com.folio.app.formats.pdf.PdfDocumentHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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

/** From photo to PDF, with a drawn photo of a sheet on a desk. */
@RunWith(AndroidJUnit4::class)
class ScanTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "scan-test")
    private val sheet = floatArrayOf(300f, 250f, 1250f, 200f, 1350f, 1700f, 200f, 1750f) // in 1500 x 2000

    @Before @After fun clean() { dir.deleteRecursively() }

    private fun photo(name: String, withSheet: Boolean = true): Uri {
        val bitmap = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(120, 80, 50))
            if (withSheet) {
                drawPath(Path().apply { moveTo(sheet[0], sheet[1]); for (i in 1..3) lineTo(sheet[2 * i], sheet[2 * i + 1]); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(225, 220, 205) })
                // A mark near the sheet's top left corner, to see which way up the page comes out.
                drawRect(360f, 320f, 560f, 420f, Paint().apply { color = Color.rgb(40, 40, 45) })
            }
        }
        dir.mkdirs()
        val file = File(dir, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
        return Uri.fromFile(file)
    }

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): ScanViewModel {
        lateinit var vm: ScanViewModel
        InstrumentationRegistry.getInstrumentation().runOnMainSync { vm = ScanViewModel(app.container, handle) }
        return vm
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private suspend fun ScanViewModel.waitFor(what: (ScanState) -> Boolean) = withTimeout(30_000) { state.first(what) }
    /** As when the screen is left for good. */
    private fun ScanViewModel.leave() = onMain { ViewModelStore().apply { put("vm", this@leave) }.clear() }

    @Test fun findsStraightensAndCleansThePage() = runBlocking {
        val photo = photo("a.jpg")
        val corners = ScanPage.find(app, photo)
        assertNotNull(corners)
        corners!!.all.forEachIndexed { i, spot ->
            assertEquals(sheet[2 * i], spot.x * 1500, 15f)
            assertEquals(sheet[2 * i + 1], spot.y * 2000, 15f)
        }
        val page = ScanPage.render(app, photo, corners, 0, ScanLook.Clean, 500_000)!!
        assertTrue("${page.width} x ${page.height}", page.height > page.width && page.width * page.height <= 505_000)
        for ((x, y) in listOf(0.5f to 0.5f, 0.9f to 0.05f, 0.05f to 0.95f, 0.95f to 0.95f)) {
            val p = page.getPixel((x * page.width).toInt(), (y * page.height).toInt())
            assertTrue("$x $y ${Integer.toHexString(p)}", Color.green(p) > 245)
        }
        assertTrue(Color.green(page.getPixel(page.width * 15 / 100, page.height * 7 / 100)) < 70)
        // A quarter turn clockwise takes the mark to the top right.
        val turned = ScanPage.render(app, photo, corners, 1, ScanLook.BlackWhite, 500_000)!!
        assertTrue(turned.width > turned.height)
        assertTrue(Color.green(turned.getPixel(turned.width * 93 / 100, turned.height * 15 / 100)) < 70)
    }

    @Test fun twoPhotosBecomeATwoPagePdf() = runBlocking {
        val vm = vm()
        onMain { vm.add(listOf(photo("a.jpg"), photo("b.jpg"))) }
        val ready = vm.waitFor { it.pages.size == 2 && it.pages.all { page -> page.preview != null } }
        assertTrue(ready.pages.all { it.sure })
        onMain { vm.start() }
        val pdf = vm.waitFor { it.result != null }.result!!
        PdfDocumentHandle.open(app, Uri.fromFile(pdf), null).use { assertEquals(2, it.pages.size) }
        onMain { vm.turn(ready.pages[0].id) }
        assertNull("a change needs a new PDF", vm.state.value.result)
        vm.leave()
    }

    /** Camera apps are large, so this happens all the time. */
    @Test fun survivesAndroidClosingFolioBehindTheCamera() = runBlocking {
        val handle = SavedStateHandle()
        val before = vm(handle)
        onMain { before.add(listOf(photo("a.jpg"))) }
        before.waitFor { it.pages.size == 1 && it.adding == 0 }
        onMain { before.setLook(ScanLook.BlackWhite); before.turn(before.state.value.pages[0].id) }
        lateinit var shot: File
        onMain { shot = before.newShot()!!; assertNull("the second tap of a double tap", before.newShot()) }
        File(photo("b.jpg").path!!).copyTo(shot, overwrite = true) // what the camera app does
        // The old process is gone without a goodbye; only the saved state is left.
        val after = vm(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }))
        assertEquals(1, after.state.value.pages[0].turns)
        assertEquals(ScanLook.BlackWhite, after.state.value.look)
        onMain { after.shotTaken(true) }
        assertEquals(2, after.waitFor { it.pages.size == 2 && it.adding == 0 }.pages.size)
        withTimeout(10_000) { while (shot.exists()) delay(50) }
        before.leave(); after.leave()
    }

    /** Taken, back in Folio, the next one already open: the first is still being read when Folio goes. */
    @Test fun aPhotoThatWasStillBeingReadIsNotLost() = runBlocking {
        val handle = SavedStateHandle()
        val before = vm(handle)
        lateinit var shot: File
        onMain { shot = before.newShot()!! }
        File(photo("a.jpg").path!!).copyTo(shot, overwrite = true)
        lateinit var saved: SavedStateHandle
        onMain {
            before.shotTaken(true)
            saved = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
            assertTrue("leaving now has to ask", before.state.value.unsaved)
        }
        // Its process would be gone here; in the test it has to finish without taking the photo along.
        val copy = File(dir, "copy.jpg").also { shot.copyTo(it) }
        before.waitFor { it.pages.size == 1 && it.adding == 0 }
        withTimeout(10_000) { while (shot.exists()) delay(50) }
        copy.copyTo(shot)
        val after = vm(saved)
        assertEquals(1, after.waitFor { it.pages.size == 1 && it.adding == 0 }.pages.size)
        before.leave(); after.leave()
    }

    @Test fun aPhotoWithoutAPageAsksForTheCorners() = runBlocking {
        val vm = vm()
        onMain { vm.add(listOf(photo("desk.jpg", withSheet = false))) }
        val draft = vm.waitFor { it.editing?.photo != null }.editing!!
        assertEquals(Corners.whole, draft.corners)
        assertFalse(vm.state.value.pages[0].sure)
        onMain { vm.setCorners(draft.corners.moved(0, Spot(0.2f, 0.2f))); vm.doneEdit() }
        assertTrue(vm.state.value.pages[0].sure && vm.state.value.pages[0].corners != Corners.whole)
        vm.leave()
    }

    @Test fun leavingDeletesThePhotos() = runBlocking {
        val tools = File(app.cacheDir, "tools")
        fun folders() = tools.list().orEmpty().filter { it.startsWith("scan-") }.toSet()
        val others = folders()
        val vm = vm()
        onMain { vm.add(listOf(photo("a.jpg"))) }
        vm.waitFor { it.pages.size == 1 }
        assertEquals(1, (folders() - others).size)
        vm.leave()
        withContext(Dispatchers.IO) { withTimeout(10_000) { while ((folders() - others).isNotEmpty()) delay(50) } }
    }

    @Test fun somethingThatIsNoPictureIsRefused() = runBlocking {
        val vm = vm()
        dir.mkdirs()
        val file = File(dir, "no.jpg").apply { writeText("not a picture") }
        onMain { vm.add(listOf(Uri.fromFile(file))) }
        val s = vm.waitFor { it.adding == 0 && it.message != null }
        assertTrue(s.pages.isEmpty())
        vm.leave()
    }
}
