package com.folio.app.feature.tools

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.folio.app.core.image.PictureEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real touches on the crop frame. */
@RunWith(AndroidJUnit4::class)
class CropScreenTest {
    @get:Rule val rule = createComposeRule()
    private var crop by mutableStateOf(CropDraft("test"))
    private val frame = SemanticsMatcher("the crop frame") { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Crop frame") } == true }

    private fun show(width: Int, height: Int) {
        crop = CropDraft("test", Bitmap.createBitmap(width / 10, height / 10, Bitmap.Config.ARGB_8888), width, height)
        rule.setContent { CropScreen(crop, onChange = { crop = crop.copy(edit = it) }, onShape = {}, onTurn = {}, onReset = {}, onCancel = {}, onDone = {}) }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        rule.onNode(frame).performTouchInput(block)
        rule.waitForIdle()
    }

    /** Just outside the top left corner of an uncropped square picture, which is drawn at least 24 dp from the sides. */
    private fun TouchInjectionScope.nearTopLeft() = center - Offset(width / 2f, width / 2f) + Offset(24.dp.toPx(), 24.dp.toPx())

    @Test fun aDragFromJustOutsideTheCornerCrops() {
        show(3000, 3000)
        touch { down(nearTopLeft()); repeat(10) { moveBy(Offset(30f, 20f)) }; up() }
        assertTrue("${crop.edit}", crop.edit.left > 0.15f && crop.edit.top > 0.1f && crop.edit.right == 1f && crop.edit.bottom == 1f)
    }

    @Test fun aLongScreenshotCanBeCutIntoAThinSliceAfterZoomingIn() {
        show(1080, 20_000)
        touch { repeat(3) { pinch(center + Offset(0f, -40f), center + Offset(0f, -400f), center + Offset(0f, 40f), center + Offset(0f, 400f)) } }
        assertEquals(PictureEdit(), crop.edit) // looking isn't cropping
        // Zoomed in, so the same small movement moves the frame by much less than before.
        crop = crop.copy(edit = PictureEdit(0, 0f, 0.45f, 1f, 0.55f))
        rule.waitForIdle()
        touch { pinch(center + Offset(0f, -40f), center + Offset(0f, -400f), center + Offset(0f, 40f), center + Offset(0f, 400f)) }
        val before = crop.edit
        touch { down(center); repeat(10) { moveBy(Offset(0f, 20f)) }; up() }
        val moved = crop.edit.top - before.top
        assertTrue("$moved", moved > 0f && moved < 200f / 1200f / 4)
    }

    @Test fun aTurnDuringADragEndsTheDrag() {
        show(3000, 3000)
        touch { down(nearTopLeft()); repeat(5) { moveBy(Offset(30f, 20f)) } }
        assertTrue(crop.edit.cropped)
        crop = crop.copy(edit = crop.edit.turned())
        rule.waitForIdle()
        val turned = crop.edit
        touch { repeat(5) { moveBy(Offset(30f, 20f)) }; up() }
        assertEquals(turned, crop.edit)
    }
}
