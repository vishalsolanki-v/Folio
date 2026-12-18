package com.folio.app.feature.viewer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.width
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.ExternalOpenActivity
import com.folio.app.FolioApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Things only a finger finds out. */
@RunWith(AndroidJUnit4::class)
class ViewerGesturesTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FolioApp
    private val dir = File(app.cacheDir, "gestures-test")

    @Before @After fun clean() = runBlocking {
        dir.deleteRecursively()
        app.container.library.clearRecents()
        app.container.reading.forgetPlaces()
    }

    private fun open(name: String, mime: String, write: (File) -> Unit): ActivityScenario<ExternalOpenActivity> {
        val file = File(dir, name).apply { parentFile!!.mkdirs() }
        write(file)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        return ActivityScenario.launch(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClass(app, ExternalOpenActivity::class.java),
        )
    }

    private fun openBook() = open("book.pdf", "application/pdf") { f -> instrumentation.context.assets.open("book.pdf").use { i -> f.outputStream().use { i.copyTo(it) } } }
    private fun waitFor(description: String) = compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
    private fun waitForText(text: String) = compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Zoomed in, the top of the first page and the end of the last one used to stay out of reach. */
    @Test fun aZoomedPdfCanBeReadToItsEdges() {
        openBook().use {
            waitFor("Page 1")
            val width = compose.onNodeWithContentDescription("Page 1").getBoundsInRoot().width
            compose.onRoot().performTouchInput { doubleClick(center) }
            compose.waitForIdle()
            val zoomed = compose.onNodeWithContentDescription("Page 1").fetchSemanticsNode()
            assertTrue("it did not zoom", zoomed.boundsInRoot.width >= with(zoomed.layoutInfo.density) { width.toPx() } * 0.99f)
            repeat(6) { compose.onRoot().performTouchInput { swipeDown(startY = height * 0.4f, endY = height * 0.9f) }; compose.waitForIdle() }
            val bar = compose.onNodeWithContentDescription("More options").fetchSemanticsNode().boundsInRoot.bottom
            val page = compose.onNodeWithContentDescription("Page 1").fetchSemanticsNode()
            val top = page.positionInRoot.y
            assertTrue("the top of page 1 is at $top, above the bar's end at $bar", top >= bar - 1)
            // And back down: the page moves on, it isn't stuck at the edge.
            repeat(3) { compose.onRoot().performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.3f) }; compose.waitForIdle() }
            val after = compose.onAllNodesWithContentDescription("Page 1").fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y ?: -10_000f
            assertTrue("$after", after < top - 200)
        }
    }

    @Test fun searchingWhileZoomedKeepsThePageInSight() {
        openBook().use {
            waitFor("Page 1")
            compose.onRoot().performTouchInput { doubleClick(center) }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Find in file").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Page 9")
            waitFor("Page 9")
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Page 9").assertIsDisplayed()
        }
    }

    @Test fun aMarkdownLinkAsksBeforeLeavingFolio() {
        open("links.md", "text/markdown") { it.writeText("[bank](https://example.com/evil)\n") }.use {
            waitForText("bank")
            compose.onNodeWithText("bank").performTouchInput { down(topLeft + androidx.compose.ui.geometry.Offset(12f, height / 2f)); up() }
            waitForText("https://example.com/evil") // says where it really goes
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText("Open in your browser?").assertCountEquals(0)
        }
    }

    /** A download that stopped halfway used to close Folio. */
    @Test fun halfAPhotoIsShownAndExplained() {
        open("half.jpg", "image/jpeg") { file ->
            val bitmap = Bitmap.createBitmap(3000, 4000, Bitmap.Config.RGB_565)
            Canvas(bitmap).apply { drawColor(Color.BLUE); for (i in 0..200) drawCircle(i * 15f, i * 20f, 60f, Paint().apply { color = Color.rgb(i, 255 - i, 90) }) }
            val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            file.writeBytes(bytes.copyOf(bytes.size / 2))
        }.use {
            waitForText("Part of this image is missing. It may not have finished downloading.")
            Thread.sleep(1500) // the crash came a moment after the first picture
            compose.onNodeWithContentDescription("half.jpg").assertIsDisplayed()
        }
    }

    @Test fun oneHugeLineOpensWithoutFreezing() {
        open("data.json", "application/json") { f -> f.writeText((1..120_000).joinToString(",", "[", "]") { "{\"i\":$it}" }) }.use {
            val start = System.currentTimeMillis()
            waitFor("More options")
            Thread.sleep(3000)
            compose.onNodeWithContentDescription("More options").performClick()
            waitForText("File info")
            assertTrue("took ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 15_000)
        }
    }
}
