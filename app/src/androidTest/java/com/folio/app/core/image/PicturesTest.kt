package com.folio.app.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The whole path a form photo takes, with real bitmaps: load, crop, size, and read the result back. */
@RunWith(AndroidJUnit4::class)
class PicturesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun file(name: String, bitmap: Bitmap, format: Bitmap.CompressFormat) =
        File(context.cacheDir, name).apply { outputStream().use { bitmap.compress(format, 95, it) } }

    /** Red on the left half, blue on the right. */
    private fun twoTone(width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
        }
    }

    private fun isRed(c: Int) = Color.red(c) > 200 && Color.blue(c) < 60
    private fun isBlue(c: Int) = Color.blue(c) > 200 && Color.red(c) < 60

    @Test fun sidewaysPhonePhotoLoadsUpright() = runTest {
        val photo = file("sideways.jpg", twoTone(400, 200), Bitmap.CompressFormat.JPEG)
        ExifInterface(photo).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}"); saveAttributes() }
        val loaded = Pictures.load(context, Uri.fromFile(photo))!!
        assertEquals(200 to 400, loaded.width to loaded.height)
        assertTrue(isRed(loaded.getPixel(100, 50))) // a quarter turn clockwise puts the left side on top
        assertTrue(isBlue(loaded.getPixel(100, 350)))
    }

    @Test fun seeThroughPictureGetsAWhiteBackground() = runTest {
        val clear = file("clear.png", Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.PNG)
        val loaded = Pictures.load(context, Uri.fromFile(clear))!!
        val out = Pictures.render(loaded, CropArea(0, 0, 300, 300), 100, 100)
        assertEquals(Color.WHITE, out.getPixel(50, 50))
    }

    @Test fun formPhotoHasTheExactPixelsAndSize() = runTest {
        val noisy = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888).also { b ->
            val random = java.util.Random(1)
            b.setPixels(IntArray(1200 * 1600) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }, 0, 1200, 0, 0, 1200, 1600)
        }
        val range = KbRange(20, 50)
        val sized = Pictures.render(noisy, CropFrame().area(1200, 1600, 200f / 230), 200, 230)
        val bytes = SizeFit.fit(range) { Pictures.jpeg(sized, it) }!!
        assertTrue("${bytes.size}", bytes.size in range.minBytes..range.maxBytes)
        val back = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(200 to 230, back.width to back.height)
    }

    @Test fun plainSignatureReachesTheMinimumAndStillOpens() = runTest {
        val paper = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawLine(100f, 300f, 700f, 100f, Paint().apply { strokeWidth = 12f }) }
        }
        val range = KbRange(10, 20)
        val sized = Pictures.render(paper, CropFrame().area(800, 400, 140f / 60), 140, 60)
        val bytes = SizeFit.fit(range) { Pictures.jpeg(sized, it) }!!
        assertTrue("${bytes.size}", bytes.size in range.minBytes..range.maxBytes)
        val back = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(140 to 60, back.width to back.height)
        assertTrue(Color.red(back.getPixel(2, 2)) > 240)
    }

    @Test fun unreadableFileIsNull() = runTest {
        val bad = File(context.cacheDir, "bad.jpg").apply { writeText("not a picture") }
        assertNull(Pictures.load(context, Uri.fromFile(bad)))
    }
}
