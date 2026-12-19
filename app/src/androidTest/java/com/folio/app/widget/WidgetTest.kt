package com.folio.app.widget

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.ExternalOpenActivity
import com.folio.app.FolioApp
import com.folio.app.MainActivity
import com.folio.app.R
import com.folio.app.core.files.FileKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class WidgetTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as FolioApp
    private val library = app.container.library
    private val file = File(app.cacheDir, "widget-test/book.pdf")

    @Before fun setUp() = runBlocking {
        app.container.settings.setWelcomeSeen(true)
        library.clearRecents()
    }

    @After fun tearDown() = runBlocking {
        library.clearRecents()
        app.container.reading.setLastPage(FileKey.of(app, Uri.fromFile(file)) ?: "", 0)
        file.parentFile!!.deleteRecursively()
        Unit
    }

    private fun shown(text: String) = compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Draws it the way a home screen does, which fails on anything a widget may not contain. */
    private fun draw(views: RemoteViews): View {
        lateinit var view: View
        instrumentation.runOnMainSync { view = views.apply(app, FrameLayout(app)) }
        return view
    }

    private val wide = Room(340, 80)
    private val icon = Room(64, 72)

    @Test fun continueWidgetShowsTheBookAtEverySize() {
        val reading = ContinueReading("Book.pdf", "Page 42 of 310", 42, 310)
        val view = draw(continueViews(app, reading, wide))
        assertEquals("Book.pdf", view.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("Page 42 of 310", view.findViewById<TextView>(R.id.widget_place).text.toString())
        val small = draw(continueViews(app, reading, icon))
        assertEquals("42 / 310", small.findViewById<TextView>(R.id.widget_place).text.toString())
        for (bar in listOf(view, small).map { it.findViewById<ProgressBar>(R.id.widget_progress) }) {
            assertEquals(listOf(View.VISIBLE, 42, 310), listOf(bar.visibility, bar.progress, bar.max))
        }
    }

    @Test fun emptyWidgetAndPreviewsDraw() {
        for (room in listOf(wide, icon)) {
            val empty = draw(continueViews(app, ContinueReading.of(null, hideName = false), room))
            assertEquals(View.GONE, empty.findViewById<View>(R.id.widget_progress).visibility)
        }
        draw(RemoteViews(app.packageName, R.layout.widget_continue_preview))
        draw(RemoteViews(app.packageName, R.layout.widget_tools_preview))
    }

    private fun buttons(view: View): List<String> = when {
        view.hasOnClickListeners() -> listOf(view.contentDescription.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun toolsWidgetShowsWhatWasChosenAndFits() {
        assertEquals(listOf("Scan", "Form photo", "Resize", "Make PDF", "PDF pages", "PDF to image"), buttons(draw(toolsViews(app, HomeAction.tools, wide))))
        assertEquals(listOf("Resize"), buttons(draw(toolsViews(app, listOf(HomeAction.Resize), icon))))
        assertEquals(listOf("Scan"), buttons(draw(toolsViews(app, HomeAction.tools, icon))))
        assertEquals(HomeAction.tools.size, buttons(draw(toolsViews(app, HomeAction.tools, Room(160, 160)))).size)
    }

    @Test fun eachWidgetKeepsItsOwnTools() = runBlocking {
        val settings = app.container.settings
        val items = app.container.homeScreen
        val ids = intArrayOf(0, 9001, 9002)
        val before = settings.widgetTools(0)
        try {
            settings.forgetWidgets(ids)
            assertEquals(HomeAction.usual, items.toolsOn(9001))
            items.setTools(9001, listOf(HomeAction.Pages))
            items.setTools(0, listOf(HomeAction.Resize)) // for the next one
            assertEquals(listOf(HomeAction.Pages), items.toolsOn(9001))
            assertEquals(listOf(HomeAction.Resize), items.toolsOn(9002))
            items.forget(intArrayOf(9001))
            assertNull(settings.widgetTools(9001))
        } finally {
            settings.forgetWidgets(ids)
            before?.let { settings.setWidgetTools(0, it) }
        }
    }

    /** Glance or WorkManager would bring some in. */
    @Test fun appAsksForNoPermissions() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(emptyList<String>(), asked.filterNot { it.startsWith(app.packageName) })
    }

    @Test fun anotherAppCannotChooseTheFile() {
        assertNull(HomeAction.from(null))
        assertNull(HomeAction.from(Intent().putExtra("homeAction", "content://secret")))
        assertNull(HomeAction.from(HomeAction.Resize.intent(app).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertEquals(HomeAction.Resize, HomeAction.from(HomeAction.Resize.intent(app)))
    }

    @Test fun toolButtonOpensItsTool() {
        ActivityScenario.launch<MainActivity>(HomeAction.Pages.intent(app)).use { shown("Choose PDF") }
    }

    /** Reading a book puts it on the widget at the page reached, and the widget opens it there. */
    @Test fun continuesTheBookAtItsPage() {
        file.parentFile!!.mkdirs()
        instrumentation.context.assets.open("book.pdf").use { input -> file.outputStream().use { input.copyTo(it) } }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        runBlocking { app.container.reading.setLastPage(FileKey.of(app, uri)!!, 11) }
        ActivityScenario.launch<ExternalOpenActivity>(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClass(app, ExternalOpenActivity::class.java),
        ).use {
            compose.waitUntil(15_000) { runBlocking { library.observeLastRead().first() }?.let { it.page to it.pages } == (11 to 30) }
        }
        val shortcuts = app.getSystemService(ShortcutManager::class.java)
        compose.waitUntil(5_000) { shortcuts.dynamicShortcuts.any { it.id == HomeAction.Continue.name } }
        ActivityScenario.launch<MainActivity>(HomeAction.Continue.intent(app)).use { shown("12 / 30") }
        runBlocking { library.clearRecents() }
        compose.waitUntil(5_000) { shortcuts.dynamicShortcuts.none { it.id == HomeAction.Continue.name } }
        assertTrue(shortcuts.dynamicShortcuts.isNotEmpty())
    }
}
