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

    private suspend fun run(source: File, job: ImageJob, edit: PictureEdit = PictureEdit()): ImageWork.Done =
        ImageWork.run(context, Uri.fromFile(source), source.name, job, File(out, "results"), edit) as ImageWork.Done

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

    /** Seen upright: red and green on top, blue and white below. [sideways] stores it turned, as phones do. */
    private fun quarters(width: Int, height: Int, sideways: Boolean): File {
        val upright = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint()
        Canvas(upright).apply {
            listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { i, colour ->
                paint.color = colour
                val x = i % 2 * width / 2f
                val y = i / 2 * height / 2f
                drawRect(x, y, x + width / 2f, y + height / 2f, paint)
            }
        }
        val stored = if (!sideways) upright else Bitmap.createBitmap(upright, 0, 0, width, height, android.graphics.Matrix().apply { postRotate(-90f) }, true)
        return File(out, "quarters-$width-$sideways.jpg").also { f ->
            f.outputStream().use { stored.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            if (sideways) ExifInterface(f).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}"); saveAttributes() }
        }
    }

    /** The nearest plain colour at a place given in fractions of the picture. */
    private fun colour(file: File, x: Float, y: Float): String {
        val b = BitmapFactory.decodeFile(file.path)
        val c = b.getPixel((x * (b.width - 1)).toInt(), (y * (b.height - 1)).toInt())
        return listOf(Color.red(c), Color.green(c), Color.blue(c)).joinToString("") { if (it > 150) "1" else "0" }
    }
    private val red = "100"; private val green = "010"; private val blue = "001"; private val white = "111"

    @Test fun cropsAndTurnsWhatThePersonSees() = runTest {
        for (sideways in listOf(false, true)) {
            val source = quarters(600, 400, sideways)
            val right = run(source, ImageJob(), PictureEdit(0, 0.5f, 0f, 1f, 1f)) // the right half
            assertEquals(300 to 400, size(right.file))
            assertEquals(300 to 400, right.width to right.height)
            assertEquals("$sideways", green, colour(right.file, 0.5f, 0.2f))
            assertEquals("$sideways", white, colour(right.file, 0.5f, 0.8f))
            val turned = run(source, ImageJob(), PictureEdit().turned()) // clockwise, the left side goes on top
            assertEquals(400 to 600, size(turned.file))
            assertEquals(listOf(blue, red, white, green), listOf(0.2f to 0.2f, 0.8f to 0.2f, 0.2f to 0.8f, 0.8f to 0.8f).map { (x, y) -> colour(turned.file, x, y) })
            val both = run(source, ImageJob(), PictureEdit(0, 0f, 0f, 0.5f, 0.5f).turned().turned().turned())
            assertEquals(200 to 300, size(both.file))
            assertEquals(red, colour(both.file, 0.1f, 0.1f))
            assertEquals(red, colour(both.file, 0.9f, 0.9f))
        }
    }

    @Test fun aCropIsResizedByItsOwnSize() = runTest {
        for (sideways in listOf(false, true)) {
            val source = quarters(2400, 1600, sideways)
            val corner = PictureEdit(0, 0.5f, 0.5f, 1f, 1f)
            assertEquals(400 to 600, size(run(source, ImageJob(Resize.Percent(50)), corner.turned()).file))
            val small = run(source, ImageJob(Resize.LongestSide(800)), corner)
            assertEquals(800 to 533, size(small.file))
            assertEquals(white, colour(small.file, 0.5f, 0.5f))
            // Already smaller than asked for: never enlarged.
            assertEquals(1200 to 800, size(run(source, ImageJob(Resize.LongestSide(1920)), corner).file))
            assertTrue(run(source, ImageJob(maxKb = 20), corner).file.length() in 1..20_000)
        }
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
