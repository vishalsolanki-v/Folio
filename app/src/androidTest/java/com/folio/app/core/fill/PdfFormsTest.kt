package com.folio.app.core.fill

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folio.app.formats.pdf.PdfDocumentHandle
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDXFAResource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Fill and sign writes what the user sees, where they see it, and keeps what the original had. */
@RunWith(AndroidJUnit4::class)
class PdfFormsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "fill-test")
    private val temp = File(dir, "temp")
    private val painter = ItemPainter { null }

    @Before fun setUp() {
        dir.deleteRecursively(); dir.mkdirs()
        PdfForms.init(context)
    }

    /** One A4 page (turned by [rotation]) with a name box, a tick box and a list, at known places in PDF space. */
    private fun formPdf(name: String, rotation: Int = 0, protect: String? = null, signed: Boolean = false, xfa: Boolean = false): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4).apply { this.rotation = rotation }
            doc.addPage(page)
            val form = PDAcroForm(doc)
            doc.documentCatalog.acroForm = form
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            form.defaultAppearance = "/Helv 0 Tf 0 g"

            val text = PDTextField(form).apply { partialName = "name"; alternateFieldName = "Full name"; defaultAppearance = "/Helv 12 Tf 0 g" }
            text.widgets[0].apply {
                rectangle = PDRectangle(50f, 700f, 200f, 20f); this.page = page; isPrinted = true
                // An opaque grey look, as many government forms have: anything drawn under it is hidden.
                appearance = PDAppearanceDictionary().apply {
                    normalAppearance = PDAppearanceEntry(PDAppearanceStream(doc).apply {
                        bBox = PDRectangle(200f, 20f)
                        resources = PDResources()
                        cosObject.createRawOutputStream().use { it.write("0.85 g 0 0 200 20 re f".toByteArray()) }
                    }.cosObject)
                }
            }
            page.annotations.add(text.widgets[0])

            val tick = PDCheckBox(form).apply { partialName = "agree" }
            tick.widgets[0].apply {
                rectangle = PDRectangle(50f, 650f, 14f, 14f); this.page = page
                appearance = PDAppearanceDictionary().apply {
                    val states = COSDictionary()
                    for (state in listOf("Yes", "Off")) states.setItem(state, PDAppearanceStream(doc).apply { bBox = PDRectangle(14f, 14f) })
                    normalAppearance = PDAppearanceEntry(states)
                }
            }
            page.annotations.add(tick.widgets[0])

            val list = PDComboBox(form).apply { partialName = "state"; defaultAppearance = "/Helv 10 Tf 0 g" }
            list.cosObject.setItem(COSName.OPT, COSArray().apply {
                for ((export, shown) in listOf("DL" to "Delhi", "MH" to "Maharashtra")) add(COSArray().apply { add(COSString(export)); add(COSString(shown)) })
            })
            list.widgets[0].apply { rectangle = PDRectangle(50f, 600f, 120f, 18f); this.page = page }
            page.annotations.add(list.widgets[0])
            form.fields.addAll(listOf(text, tick, list))

            if (signed) {
                val sign = PDSignatureField(form).apply { partialName = "sig" }
                sign.widgets[0].apply { rectangle = PDRectangle(300f, 100f, 150f, 40f); this.page = page }
                page.annotations.add(sign.widgets[0])
                sign.value = PDSignature().apply { setFilter(PDSignature.FILTER_ADOBE_PPKLITE); setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED) }
                form.fields.add(sign)
            }
            if (xfa) form.xfa = PDXFAResource(PDStream(doc, "<xdp:xdp xmlns:xdp=\"http://ns.adobe.com/xdp/\"/>".byteInputStream()).cosObject)
            if (protect != null) doc.protect(StandardProtectionPolicy("owner-$protect", protect, AccessPermission()).apply { encryptionKeyLength = 128 })
            doc.save(file)
        }
        return file
    }

    private fun render(file: File, password: String? = null, width: Int = 595): Bitmap = runBlocking {
        val handle = PdfDocumentHandle.open(context, Uri.fromFile(file), password)
        try { handle.render(0, width) } finally { handle.close() }
    }

    /** How many dark pixels [bitmap] has in the shown box, in points of a [pageWidth] wide page. */
    private fun ink(bitmap: Bitmap, box: Box, pageWidth: Float): Int {
        val s = bitmap.width / pageWidth
        var n = 0
        for (y in (box.y * s).toInt() until (box.bottom * s).toInt().coerceAtMost(bitmap.height))
            for (x in (box.x * s).toInt() until (box.right * s).toInt().coerceAtMost(bitmap.width))
                if (Color.red(bitmap.getPixel(x, y)) < 100) n++
        return n
    }

    @Test fun findsFormBoxesWhereTheyAreShown() {
        val info = PdfForms.read(formPdf("plain.pdf"), null, temp)
        assertEquals(1, info.pages.size)
        assertEquals(595.28f, info.pages[0].shownWidth, 0.01f)
        val name = info.fields.single { it.name == "name" }
        assertEquals(FieldKind.Text, name.kind)
        assertEquals("Full name", name.label)
        assertEquals(12f, name.fontSize)
        assertEquals(50f, name.box.x, 0.01f)
        assertEquals(841.89f - 720f, name.box.y, 0.01f) // the box's top edge, from the top of the page
        assertEquals("Yes", info.fields.single { it.name == "agree" }.onValue)
        val list = info.fields.single { it.name == "state" }
        assertEquals(listOf("Delhi", "Maharashtra"), list.options)
        assertEquals(listOf("DL", "MH"), list.optionValues)
        assertEquals("Maharashtra", list.shown("MH"))
        assertFalse(info.signed); assertFalse(info.xfa)
    }

    @Test fun fillsTheFormAndAddsRealText() = runBlocking {
        val source = formPdf("form.pdf")
        val info = PdfForms.read(source, null, temp)
        val draft = FillDraft()
            .field("name", "Asha Verma").field("agree", "Yes").field("state", "MH")
            .add { TextItem(it, 0, 300f, 400f, "Folio overlay 123") }
        val out = File(dir, "out.pdf")
        assertEquals(PdfForms.Written(0, 0), PdfForms.write(source, null, temp, draft, info.fields, painter, out))

        PDDocument.load(out).use { doc ->
            val form = doc.documentCatalog.acroForm
            assertEquals("Asha Verma", form.getField("name").valueAsString)
            assertTrue((form.getField("agree") as PDCheckBox).isChecked)
            assertEquals(listOf("MH"), (form.getField("state") as PDComboBox).value)
        }
        val handle = PdfDocumentHandle.open(context, Uri.fromFile(out), null)
        try {
            val hit = handle.search("overlay").single().rects.first()
            // Shown at 300, 400 points on a 595 x 842 page.
            assertTrue("left ${hit.left}", hit.left in 0.49f..0.58f)
            assertTrue("top ${hit.top}", hit.top in 0.46f..0.5f)
        } finally {
            handle.close()
        }
        // The original is untouched.
        PDDocument.load(source).use { assertEquals("", it.documentCatalog.acroForm.getField("name").valueAsString) }
    }

    @Test fun textTheFormsFontCantWriteGoesOverTheBox() {
        val source = formPdf("hindi.pdf")
        val info = PdfForms.read(source, null, temp)
        val out = File(dir, "hindi-out.pdf")
        val written = PdfForms.write(source, null, temp, FillDraft().field("name", "आशा वर्मा"), info.fields, painter, out)
        assertEquals(PdfForms.Written(1, 0), written)
        val box = info.fields.single { it.name == "name" }.box
        assertTrue("no Hindi drawn in the box", ink(render(out), box, info.pages[0].shownWidth) > 30)
        assertEquals(0, ink(render(source), box, info.pages[0].shownWidth))
    }

    @Test fun aListShowsItsLabelAndKeepsItsCode() = runBlocking {
        val source = formPdf("list.pdf")
        val options = listOf("DL" to "Delhi", "MH" to "Maharashtra", "UP" to "\u0909\u0924\u094d\u0924\u0930 \u092a\u094d\u0930\u0926\u0947\u0936")
        PDDocument.load(source).use { doc ->
            doc.documentCatalog.acroForm.getField("state").cosObject.setItem(COSName.OPT, COSArray().apply {
                for ((export, shown) in options) add(COSArray().apply { add(COSString(export)); add(COSString(shown)) })
            })
            doc.save(source)
        }
        val info = PdfForms.read(source, null, temp)
        val out = File(dir, "out.pdf")
        fun state(check: (PDComboBox) -> Unit) = PDDocument.load(out).use { check(it.documentCatalog.acroForm.getField("state") as PDComboBox) }

        assertEquals(PdfForms.Written(0, 0), PdfForms.write(source, null, temp, FillDraft().field("state", "MH"), info.fields, painter, out))
        state { list ->
            assertEquals(listOf("MH"), list.value)
            assertEquals(options.map { it.first }, list.optionsExportValues)
            assertEquals(options.map { it.second }, list.optionsDisplayValues)
            val look = list.widgets[0].normalAppearanceStream.contents.use { String(it.readBytes(), Charsets.ISO_8859_1) }
            assertTrue(look, "Maharashtra" in look)
        }

        // Helvetica can't write Hindi: the label goes over the box, the code is still stored.
        assertEquals(PdfForms.Written(1, 0), PdfForms.write(source, null, temp, FillDraft().field("state", "UP"), info.fields, painter, out))
        state { list ->
            assertEquals(listOf("UP"), list.value)
            assertEquals(options.map { it.second }, list.optionsDisplayValues)
        }
        val handle = PdfDocumentHandle.open(context, Uri.fromFile(out), null)
        try {
            assertTrue("the code is on the page, not the label", handle.search("UP").isEmpty())
        } finally {
            handle.close()
        }
        val box = info.fields.single { it.name == "state" }.box
        assertTrue("no Hindi drawn in the box", ink(render(out), box, info.pages[0].shownWidth) > 30)
    }

    @Test fun radioGroupsWithExportValuesCanBeChosen() {
        val source = File(dir, "radio.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            val form = PDAcroForm(doc); doc.documentCatalog.acroForm = form
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            // As Acrobat writes them: the looks are named 0 and 1, the values come from /Opt.
            val radio = com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton(form).apply { partialName = "gender" }
            radio.cosObject.setItem(COSName.OPT, COSArray().apply { add(COSString("Female")); add(COSString("Male")) })
            val widgets = (0..1).map { i ->
                com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget().apply {
                    rectangle = PDRectangle(50f + 40f * i, 500f, 14f, 14f); this.page = page; cosObject.setItem(COSName.PARENT, radio.cosObject)
                    appearance = PDAppearanceDictionary().apply {
                        val states = COSDictionary()
                        for (state in listOf("$i", "Off")) states.setItem(state, PDAppearanceStream(doc).apply { bBox = PDRectangle(14f, 14f) })
                        normalAppearance = PDAppearanceEntry(states)
                    }
                }
            }
            radio.widgets = widgets
            widgets.forEach { page.annotations.add(it) }
            form.fields.add(radio)
            doc.save(source)
        }
        val info = PdfForms.read(source, null, temp)
        assertEquals(listOf("Female", "Male"), info.fields.filter { it.name == "gender" }.map { it.onValue })
        val out = File(dir, "radio-out.pdf")
        assertEquals(PdfForms.Written(0, 0), PdfForms.write(source, null, temp, FillDraft().field("gender", "Male"), info.fields, painter, out))
        PDDocument.load(out).use { assertEquals("Male", it.documentCatalog.acroForm.getField("gender").valueAsString) }
        assertTrue(PdfForms.read(out, null, temp).fields.single { it.onValue == "Male" }.isOn("Male"))
    }

    @Test fun marksLandWhereTheyWereShownOnTurnedPages() {
        for (rotation in listOf(90, 180, 270)) {
            val source = formPdf("turned-$rotation.pdf", rotation = rotation)
            val info = PdfForms.read(source, null, temp)
            val g = info.pages[0]
            assertEquals(if (rotation == 180) 595.28f else 841.89f, g.shownWidth, 0.01f)
            val draft = FillDraft().add { TickItem(it, 0, 40f, 40f, 40f) }
            val out = File(dir, "turned-out-$rotation.pdf")
            PdfForms.write(source, null, temp, draft, info.fields, painter, out)
            val bitmap = render(out, width = g.shownWidth.toInt())
            assertTrue("rotation $rotation: tick missing at top-left", ink(bitmap, Box(40f, 40f, 40f, 40f), g.shownWidth) > 40)
            assertEquals("rotation $rotation: tick in the wrong corner", 0, ink(bitmap, Box(g.shownWidth - 80f, g.shownHeight - 80f, 80f, 80f), g.shownWidth))

            // The form's box comes out where PDFium draws it: fill it and look there.
            val name = info.fields.single { it.name == "name" }
            val filled = File(dir, "turned-filled-$rotation.pdf")
            PdfForms.write(source, null, temp, FillDraft().field("name", "आशा"), info.fields, painter, filled)
            assertTrue("rotation $rotation: box text missing", ink(render(filled, width = g.shownWidth.toInt()), name.box, g.shownWidth) > 10)
        }
    }

    @Test fun lockedPdfKeepsItsPassword() {
        val source = formPdf("locked.pdf", protect = "abc")
        assertTrue(runCatching { PdfForms.read(source, null, temp) }.exceptionOrNull() is PdfForms.WrongPassword)
        assertTrue((runCatching { PdfForms.read(source, "nope", temp) }.exceptionOrNull() as PdfForms.WrongPassword).given)
        val info = PdfForms.read(source, "abc", temp)
        val out = File(dir, "locked-out.pdf")
        PdfForms.write(source, "abc", temp, FillDraft().field("name", "Asha").add { TickItem(it, 0, 10f, 10f) }, info.fields, painter, out)
        val noPassword = runCatching { runBlocking { PdfDocumentHandle.open(context, Uri.fromFile(out), null).close() } }.exceptionOrNull()
        assertTrue("opened without the password: $noPassword", noPassword is PdfDocumentHandle.NeedsPassword)
        PDDocument.load(out, "abc").use { assertEquals("Asha", it.documentCatalog.acroForm.getField("name").valueAsString) }
    }

    @Test fun saysWhenAPdfIsSignedOrMadeForXfa() {
        assertTrue(PdfForms.read(formPdf("signed.pdf", signed = true), null, temp).signed)
        val xfa = formPdf("xfa.pdf", xfa = true)
        val info = PdfForms.read(xfa, null, temp)
        assertTrue(info.xfa)
        val out = File(dir, "xfa-out.pdf")
        PdfForms.write(xfa, null, temp, FillDraft().field("name", "Asha"), info.fields, painter, out)
        PDDocument.load(out).use { assertNull("XFA left in, so Adobe would hide the answers", it.documentCatalog.acroForm.xfa) }
    }

    @Test fun pdfWithoutAFormTakesMarksAndSignatures() {
        val source = File(dir, "plain-page.pdf")
        PDDocument().use { it.addPage(PDPage(PDRectangle.A4)); it.save(source) }
        val info = PdfForms.read(source, null, temp)
        assertTrue(info.fields.isEmpty())
        val ink = InkShape.signature(listOf(listOf(0f, 0f, 100f, 30f, 200f, 0f)), 6f)!!
        val out = File(dir, "plain-out.pdf")
        PdfForms.write(source, null, temp, FillDraft(pen = Pen.Blue).add { SignItem(it, 0, 100f, 100f, 150f, ink) }, info.fields, painter, out)
        val bitmap = render(out)
        var blue = 0
        for (y in 100 until 160) for (x in 100 until 250) bitmap.getPixel(x, y).let { if (Color.blue(it) > 120 && Color.red(it) < 90) blue++ }
        assertTrue("signature not drawn in blue: $blue", blue > 50)
        assertNotNull(PDDocument.load(out).use { it.getPage(0) })
    }
}
