package com.folio.app.feature.tools

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Start, cancel, save and leave, with real files and the real gallery. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ImageToolsViewModelTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "image-tools-test")
    private val prefix = "folio-test-${System.nanoTime()}"
    private val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val store = ViewModelStore()

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }

    @After fun removeOwnResults() {
        saved().forEach { (id, _) -> app.contentResolver.delete(ContentUris.withAppendedId(images, id), null, null) }
        dir.deleteRecursively()
    }

    private fun saved(): List<Pair<Long, String>> = buildList {
        app.contentResolver.query(
            images, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$prefix%"), null,
        )?.use { while (it.moveToNext()) add(it.getLong(0) to it.getString(1)) }
    }

    private fun model(pictures: Int, side: Int): ImageToolsViewModel {
        val random = java.util.Random(5)
        val uris = List(pictures) { n ->
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(IntArray(side * side) { Color.rgb(random.nextInt(256), n * 40, 90) }, 0, side, 0, 0, side, side)
            Uri.fromFile(File(dir, "$prefix-$n.jpg").apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }).toString()
        }
        return ImageToolsViewModel(app.container, SavedStateHandle(mapOf("pictures" to uris.toTypedArray()))).also { store.put("tools", it) }
    }

    private fun uri(n: Int) = Uri.fromFile(File(dir, "$prefix-$n.jpg")).toString()

    private suspend fun ImageToolsViewModel.until(what: (ImageToolsState) -> Boolean) = withTimeout(60_000) { state.first(what) }

    private fun test(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    @Test fun savingTwiceAddsNoSecondCopies() = test {
        val vm = model(pictures = 3, side = 300)
        vm.until { it.items.size == 3 }
        vm.start()
        vm.until { it.finished }
        repeat(2) {
            vm.save()
            vm.until { !it.saving }
        }
        assertTrue(vm.state.value.unsaved.isEmpty())
        assertEquals(List(3) { "$prefix-$it.jpg" }, saved().map { it.second }.sorted())
        vm.setOptions(vm.state.value.options.copy(size = SizeChoice.P50)) // new results can be saved again
        assertFalse(vm.state.value.items.any { it.saved })
    }

    @Test fun startAfterCancelFinishesEveryPicture() = test {
        val vm = model(pictures = 2, side = 2400)
        vm.until { it.items.size == 2 }
        vm.setOptions(vm.state.value.options.copy(maxKb = "5"))
        vm.start()
        delay(150)
        vm.cancel()
        assertFalse(vm.state.value.running)
        vm.start()
        assertTrue(vm.until { it.finished }.results.all { it.file.length() in 1..5_000 })
    }

    @Test fun croppingOnePictureMakesOnlyThatOneAgain() = test {
        val vm = model(pictures = 2, side = 400)
        vm.until { it.items.size == 2 }
        vm.start()
        val first = vm.until { it.finished }.items
        vm.crop(uri(1))
        vm.until { it.crop?.picture != null }
        vm.turnCrop()
        vm.closeCrop(keep = false) // changed nothing
        assertEquals(first, vm.state.value.items)
        vm.crop(uri(1))
        vm.until { it.crop?.picture != null }
        vm.shapeCrop(CropShape.W4H3)
        vm.turnCrop()
        assertEquals(CropShape.W3H4, vm.state.value.crop?.shape)
        vm.closeCrop(keep = true)
        vm.until { !it.finished }
        vm.start()
        val second = vm.until { it.finished }.items
        assertTrue(first[0].outcome === second[0].outcome)
        assertEquals(300 to 400, second[1].done!!.let { it.width to it.height })
    }

    /** What Android keeps when it closes Folio: the list, what was done to each picture, and the open crop screen. */
    @Test fun editsAndTheOpenCropScreenComeBack() = test {
        model(pictures = 2, side = 300) // only for its files
        val edit = com.folio.app.core.image.PictureEdit(1, 0f, 0f, 0.5f, 1f)
        val handle = SavedStateHandle(mapOf("pictures" to arrayOf(uri(0), uri(1)), "edits" to arrayOf("0 0.0 0.0 1.0 1.0", edit.store()), "crop" to arrayOf(uri(0), edit.store(), "Square")))
        val vm = ImageToolsViewModel(app.container, handle).also { store.put("again", it) }
        val s = vm.until { it.items.size == 2 && it.crop?.picture != null }
        assertEquals(edit, s.items[1].edit)
        assertEquals(edit, s.crop!!.edit)
        assertEquals(CropShape.Square, s.crop.shape)
        vm.closeCrop(keep = true)
        vm.until { it.items[0].edit == edit }
    }

    @Test fun aPictureThatCantBeReadClosesTheCropScreen() = test {
        val bad = File(dir, "$prefix-9.jpg").apply { writeText("nope") }
        val vm = ImageToolsViewModel(app.container, SavedStateHandle(mapOf("pictures" to arrayOf(Uri.fromFile(bad).toString())))).also { store.put("bad", it) }
        vm.until { it.items.size == 1 }
        vm.crop(uri(9))
        assertEquals("Folio couldn't read this picture.", vm.until { it.crop == null && it.message != null }.message)
    }

    @Test fun leavingDuringASaveStillSavesEverything() = test {
        val vm = model(pictures = 4, side = 1200)
        vm.until { it.items.size == 4 }
        vm.start()
        val results = vm.until { it.finished }.results
        vm.save()
        store.clear()
        vm.until { !it.saving }
        assertEquals(4, saved().size)
        withTimeout(5_000) { while (results.any { it.file.exists() }) delay(20) }
    }
}
