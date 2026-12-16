package com.folio.app.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.folio.app.core.viewer.ViewerError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ErrorStateTest {
    @get:Rule val compose = createComposeRule()

    /** "File info" used to be squeezed onto two lines beside the longer button. */
    @Test fun buttonsAreNeverSqueezed() {
        compose.setContent { FolioTheme { Box(Modifier.requiredWidth(360.dp)) { ViewerError() } } }
        fun button(text: String) = compose.onNode(hasText(text) and hasClickAction()).getUnclippedBoundsInRoot()
        val open = button("Open with another app")
        val info = button("File info")
        assertEquals(open.height.value, info.height.value, 0.5f)
        assertTrue("$info should be below $open", info.top >= open.bottom)
    }
}
