package com.folio.app.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Resizing, converting and compressing real files. */
@RunWith(AndroidJUnit4::class)
class ImageWorkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.cacheDir, "image-work-test")

    @Before fun clean() { out.deleteRecursively(); out.mkdirs() }

    private fun photo(name: String = "IMG_7.jpg"): File {
        val random = java.util.Random(3)
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(IntArray(1600 * 1200) { Color.rgb(it % 256, random.nextInt(256), 90) }, 0, 1600, 0, 0, 1600, 1200)
        return File(out, name).also { f ->
            f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            ExifInterface(f).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:15 13:02:11")
                setLatLong(12.97, 77.59)
                setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
                saveAttributes()
            }
        }
    }

    private suspend fun run(source: File, job: ImageJob): ImageWork.Done =
        ImageWork.run(context, Uri.fromFile(source), source.name, job, File(out, "results")) as ImageWork.Done

    private fun size(file: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }.let { it.outWidth to it.outHeight }

    @Test fun resizesUprightKeepsTheNameAndDateAndDropsTheLocation() = runTest {
        val source = photo()
        val before = source.readBytes()
        val done = run(source, ImageJob(Resize.Percent(50)))
        assertEquals("IMG_7.jpg", done.file.name)
        assertEquals(600 to 800, size(done.file)) // stored sideways, so upright is portrait
        val exif = ExifInterface(done.file)
        assertEquals("2026:12:15 13:02:11", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(1, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) // not turned a second time
        assertNull(exif.latLong)
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun dateIsLeftOutWhenAsked() = runTest {
        assertNull(ExifInterface(run(photo(), ImageJob(keepDate = false)).file).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
    }

    @Test fun staysUnderTheLimitEvenWithTheDateAdded() = runTest {
        for (format in listOf(OutputFormat.Jpg, OutputFormat.WebP)) {
            val done = run(photo("$format.jpg"), ImageJob(format = format, maxKb = 100))
            assertTrue("$format ${done.file.length()}", done.file.length() in 20_000..100_000)
            assertEquals(size(done.file), done.width to done.height)
        }
    }

    @Test fun seeThroughPicturesStaySeeThroughUnlessTheyBecomeJpg() = runTest {
        val clear = File(out, "logo.png").also { f ->
            val b = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).also { Canvas(it).drawRect(0f, 0f, 50f, 100f, android.graphics.Paint().apply { color = Color.RED }) }
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun corner(f: File) = BitmapFactory.decodeFile(f.path).getPixel(90, 20)
        assertEquals(0, Color.alpha(corner(run(clear, ImageJob(Resize.Percent(50), OutputFormat.Png)).file)))
        assertEquals(0, Color.alpha(corner(run(clear, ImageJob(Resize.Percent(50), OutputFormat.WebP)).file)))
        assertTrue(Color.red(corner(run(clear, ImageJob(Resize.Percent(50), OutputFormat.Jpg)).file)) > 240)
    }

    @Test fun damagedPictureFailsWithAMessage() = runTest {
        val bad = File(out, "bad.jpg").apply { writeText("nope") }
        assertTrue(ImageWork.run(context, Uri.fromFile(bad), "bad.jpg", ImageJob(), File(out, "results")) is ImageWork.Failed)
    }
}
