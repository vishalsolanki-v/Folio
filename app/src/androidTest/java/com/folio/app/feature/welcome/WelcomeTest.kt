package com.folio.app.feature.welcome

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.FolioApp
import com.folio.app.MainActivity
import com.folio.app.widget.HomeAction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WelcomeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FolioApp
    private val settings = app.container.settings
    private val first = "Open almost any file"
    private val second = "Small jobs, done on this phone"
    private val third = "Carry on where you stopped"

    @Before fun notSeen() = runBlocking { settings.setWelcomeSeen(false); Unit }
    @After fun seen() = runBlocking { settings.setWelcomeSeen(true); Unit }

    private fun isSeen() = runBlocking { settings.settings.first().welcomeSeen }
    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) { compose.waitUntil(10_000) { shown(text) }; compose.waitForIdle() }

    @Test fun skipGoesHomeAndItNeverComesBack() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(first)
            compose.onNodeWithText("Skip").performClick()
            waitFor("Tools")
            compose.waitUntil(5_000) { isSeen() }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Tools")
            assertFalse(shown(first))
        }
    }

    @Test fun nextReachesTheEndAndBackGoesBack() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(first)
            compose.onNodeWithText("Next").performClick()
            waitFor(second)
            compose.onNodeWithText("Next").performClick()
            waitFor("Get started")
            compose.onNodeWithText(third).assertIsDisplayed()
            Espresso.pressBack()
            waitFor("Next")
            compose.onNodeWithText(second).assertIsDisplayed()
            compose.onNodeWithText("Next").performClick()
            waitFor("Get started")
            compose.onNodeWithText("Get started").performClick()
            waitFor("Tools")
            compose.waitUntil(5_000) { isSeen() }
        }
    }

    @Test fun tryingAToolReturnsToTheGuide() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            waitFor(first)
            compose.onNodeWithText("Next").performClick()
            waitFor(second)
            compose.onNodeWithText("PDF pages").performScrollTo().performClick()
            waitFor("Choose PDF")
            compose.waitUntil(5_000) { isSeen() }
            Espresso.pressBack()
            waitFor(second)
            activity.recreate() // a rotation keeps the page
            waitFor(second)
            compose.onNodeWithText(second).assertIsDisplayed()
        }
    }

    /** They asked for something else; the guide waits for the next plain start. */
    @Test fun widgetTapSkipsTheGuideWithoutUsingItUp() {
        ActivityScenario.launch<MainActivity>(HomeAction.Pages.intent(app)).use {
            waitFor("Choose PDF")
            assertFalse(isSeen())
            Espresso.pressBack()
            waitFor("Tools")
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(first)
            assertTrue(shown("Skip"))
        }
    }
}
