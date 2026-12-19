package com.folio.app.feature.tools

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.folio.app.core.fill.Box
import com.folio.app.core.fill.FieldKind
import com.folio.app.core.fill.FillDraft
import com.folio.app.core.fill.FormField
import com.folio.app.core.fill.InkSignature
import com.folio.app.core.fill.ItemPainter
import com.folio.app.core.fill.PageGeometry
import com.folio.app.core.fill.Pen
import com.folio.app.core.fill.Signature
import com.folio.app.core.fill.TextItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real touches on the Fill and sign page: taps land in page points, items drag, boxes answer. */
@RunWith(AndroidJUnit4::class)
class FillSignScreenTest {
    @get:Rule val rule = createComposeRule()
    private val a4 = PageGeometry(0f, 0f, 595.28f, 841.89f)
    private val nameBox = FormField("name", "Full name", FieldKind.Text, 0, Box(50f, 120f, 200f, 20f), "")
    private var state by mutableStateOf(FillSignState(uri = "test", name = "form.pdf", pages = listOf(a4, a4), fields = listOf(nameBox)))
    private val taps = mutableListOf<Triple<Float, Float, Any?>>()
    private val moves = mutableListOf<Pair<Long, Offset>>()
    private var begun: Long? = null
    private val placed = mutableListOf<Placing>()
    private var page = 0

    private fun show() = rule.setContent {
        FillSignContent(
            state = state, painter = ItemPainter { null }, snackbar = SnackbarHostState(), render = { _, _ -> null },
            onBack = {}, onChoose = {}, onPassword = {},
            onTap = { x, y, item, field -> taps += Triple(x, y, item ?: field?.name) },
            onBeginMove = { begun = it }, onMove = { id, x, y -> moves += id to Offset(x, y) }, onEndMove = {},
            onPlace = { placed += it }, onStopPlacing = {}, onResize = {}, onEdit = {}, onDelete = {}, onDeselect = {},
            onPage = { page = it }, onUndo = {}, onList = {}, onSave = {}, onShare = {},
        )
    }

    /** Where page point [x], [y] is on screen, for an A4 page fitted into the page area as FillPage does. */
    private fun TouchInjectionScope.at(x: Float, y: Float): Offset {
        val pad = 12.dp.toPx()
        val fit = minOf((width - 2 * pad) / a4.shownWidth, (height - 2 * pad) / a4.shownHeight)
        return Offset((width - a4.shownWidth * fit) / 2 + x * fit, (height - a4.shownHeight * fit) / 2 + y * fit)
    }

    @Test fun aTapArrivesInPagePoints() {
        show()
        rule.onNodeWithContentDescription("Page 1 of 2").performTouchInput { click(at(400f, 700f)) }
        rule.waitForIdle()
        val (x, y, hit) = taps.single()
        assertEquals(400f, x, 3f); assertEquals(700f, y, 3f)
        assertEquals(null, hit)
    }

    @Test fun aTapOnAFormBoxNamesIt() {
        show()
        rule.onNodeWithContentDescription("Page 1 of 2").performTouchInput { click(at(150f, 130f)) }
        rule.waitForIdle()
        assertEquals("name", taps.single().third)
    }

    @Test fun anItemFollowsTheFinger() {
        state = state.copy(draft = FillDraft().add { TextItem(it, 0, 100f, 300f, "Asha Verma", 14f) })
        show()
        rule.onNodeWithContentDescription("Page 1 of 2").performTouchInput {
            down(at(110f, 306f)); repeat(10) { moveBy(Offset(15f, 10f)) }; up()
        }
        rule.waitForIdle()
        assertEquals(1L, begun)
        val last = moves.last()
        assertEquals(1L, last.first)
        assertTrue("moved to ${last.second}", last.second.x > 110f && last.second.y > 305f)
        assertTrue(taps.isEmpty()) // a drag is not a tap
    }

    @Test fun toolsPagesAndSelectionShowTheRightButtons() {
        show()
        val right = rule.onRoot().getUnclippedBoundsInRoot().right
        for (label in listOf("Text", "Tick", "Date", "Sign")) {
            assertTrue("$label is cut off", rule.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot().right <= right)
        }
        rule.onNodeWithText("Tap a blue box to fill it, or add text, ticks, the date and your signature anywhere.").assertIsDisplayed()
        rule.onNodeWithText("Tick").performClick()
        assertEquals(listOf(Placing.Tick), placed)
        rule.onNodeWithContentDescription("Next page").performClick()
        assertEquals(1, page)
        rule.onNodeWithContentDescription("Form boxes").assertIsDisplayed()

        state = state.copy(draft = FillDraft().add { TextItem(it, 0, 100f, 300f, "Asha") }, selected = 1)
        rule.waitForIdle()
        for (label in listOf("Smaller", "Bigger", "Edit", "Delete")) rule.onNodeWithContentDescription(label).assertIsDisplayed()
        rule.onNodeWithText("Done").assertIsDisplayed()

        state = state.copy(selected = null, placing = Placing.Tick, signed = true)
        rule.waitForIdle()
        rule.onNodeWithText("Tap each place for a tick.").assertIsDisplayed()
        rule.onNodeWithText("This PDF has a digital signature", substring = true).assertIsDisplayed()
    }

    /** On a 360dp phone with large text, "Use" was squeezed to a strip without a label. */
    @Test fun theSignatureWindowKeepsItsButtonsReadable() {
        var chosen: Signature? = null
        var scale by mutableStateOf(1f)
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                SignaturePad(ItemPainter { null }, Pen.Black, {}, { null }, { null }, { s, _ -> chosen = s }, {})
            }
        }
        val area = rule.onNodeWithContentDescription("Signing area", substring = true)
        val before = area.getUnclippedBoundsInRoot()
        area.performTouchInput { swipe(Offset(width * 0.2f, height * 0.7f), Offset(width * 0.8f, height * 0.3f)) }
        rule.waitForIdle()
        assertEquals(before, area.getUnclippedBoundsInRoot()) // the paper stays put under the finger
        for (size in listOf(1f, 1.5f)) {
            scale = size
            rule.waitForIdle()
            for (label in listOf("Use a photo", "Clear", "Cancel", "Use")) {
                val b = rule.onNodeWithText(label).performScrollTo().getUnclippedBoundsInRoot()
                assertTrue("$label at $size is ${b.width} x ${b.height}", b.width >= 48.dp && b.height < 72.dp)
            }
        }
        rule.onNodeWithText("Use").performClick()
        assertTrue(chosen is InkSignature)
    }
}
