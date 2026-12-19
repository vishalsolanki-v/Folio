package com.folio.app.core.fill

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import kotlin.math.ceil

/**
 * Reads a PDF's form boxes and writes the filled-in copy. The only class that touches pdfbox. Blocking: call it off the
 * main thread. The PDF is read from [File]s Folio made; the original is never written.
 */
object PdfForms {
    /** pdfbox keeps up to this much of a PDF in memory and the rest in [open]'s temp folder. */
    private const val MEMORY_BYTES = 24L * 1024 * 1024
    private val HELV = COSName.getPDFName("Helv")

    class WrongPassword(val given: Boolean) : Exception()

    @Volatile private var ready = false

    fun init(context: Context) {
        if (ready) return
        PDFBoxResourceLoader.init(context.applicationContext)
        ready = true
    }

    private fun open(file: File, password: String?, temp: File): PDDocument = try {
        temp.mkdirs()
        PDDocument.load(file, password.orEmpty(), MemoryUsageSetting.setupMixed(MEMORY_BYTES).setTempDir(temp))
    } catch (_: InvalidPasswordException) {
        throw WrongPassword(given = password != null)
    }

    private fun geometry(page: PDPage): PageGeometry {
        val box = page.cropBox
        return PageGeometry(box.lowerLeftX, box.lowerLeftY, box.width, box.height, page.rotation)
    }

    fun read(file: File, password: String?, temp: File): FillInfo = open(file, password, temp).use { doc ->
        val pages = doc.pages.map(::geometry)
        val form = doc.documentCatalog.acroForm ?: return FillInfo(pages, emptyList(), signed = false, xfa = false)
        val pageOf = pageFinder(doc)
        val fields = ArrayList<FormField>()
        var signed = false
        for (field in form.fieldTree) {
            if (field !is PDTerminalField) continue
            val name = field.fullyQualifiedName ?: continue
            val kind = when (field) {
                is PDTextField -> FieldKind.Text
                is PDCheckBox -> FieldKind.Check
                is PDRadioButton -> FieldKind.Radio
                is PDChoice -> FieldKind.Choice
                is PDSignatureField -> FieldKind.Signature.also { if (field.signature != null) signed = true }
                else -> continue // push buttons run scripts; nothing to fill
            }
            val label = field.alternateFieldName?.trim()?.takeIf { it.isNotEmpty() } ?: field.partialName ?: name
            val value = runCatching { field.valueAsString }.getOrNull().orEmpty()
            // With an /Opt list, a button's values are its export values, one per widget; without, its appearance names.
            val exports = (field as? PDButton)?.let { runCatching { it.exportValues }.getOrNull() }.orEmpty()
            for ((index, widget) in field.widgets.withIndex()) {
                if (widget.isHidden || widget.isNoView) continue
                val r = widget.rectangle ?: continue
                val page = pageOf(widget)
                if (page !in pages.indices) continue
                val box = pages[page].toShown(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY)
                if (box.width < 2f || box.height < 2f) continue
                fields += FormField(
                    name = name,
                    label = label,
                    kind = kind,
                    page = page,
                    box = box,
                    value = if (kind == FieldKind.Choice) (field as PDChoice).value.firstOrNull().orEmpty() else value,
                    options = (field as? PDChoice)?.optionsDisplayValues.orEmpty(),
                    optionValues = (field as? PDChoice)?.optionsExportValues.orEmpty(),
                    onValue = when (field) {
                        is PDButton -> exports.getOrNull(index) ?: onValueOf(widget)
                        else -> ""
                    },
                    multiline = (field as? PDTextField)?.isMultiline == true,
                    maxLength = (field as? PDTextField)?.maxLen?.coerceAtLeast(0) ?: 0,
                    // A tick box with no "on" look can't be ticked by anyone.
                    readOnly = field.isReadOnly || (field is PDButton && (exports.getOrNull(index) ?: onValueOf(widget)).isEmpty()),
                    fontSize = (field as? PDTextField)?.let { FormField.sizeIn(it.defaultAppearance) } ?: 0f,
                )
            }
        }
        FillInfo(pages, fields, signed, xfa = form.xfa != null)
    }

    private fun onValueOf(widget: PDAnnotationWidget): String =
        widget.appearance?.normalAppearance?.subDictionary?.keys?.firstOrNull { it.name != FormField.OFF }?.name.orEmpty()

    /** Widgets usually name their page; when one doesn't, the pages' own lists of widgets say. */
    private fun pageFinder(doc: PDDocument): (PDAnnotationWidget) -> Int {
        var byWidget: Map<Any, Int>? = null
        return { widget ->
            widget.page?.let { doc.pages.indexOf(it) }?.takeIf { it >= 0 } ?: run {
                val map = byWidget ?: HashMap<Any, Int>().also { m ->
                    doc.pages.forEachIndexed { i, p -> runCatching { p.annotations }.getOrNull()?.forEach { a -> m[a.cosObject] = i } }
                    byWidget = m
                }
                map[widget.cosObject] ?: -1
            }
        }
    }

    /**
     * Writes [source] with [draft] into [out]. Form boxes are filled where the form can write the text; text it can't
     * (often Hindi in a box made for English letters) is put on the page over the box instead. Returns how many boxes
     * that happened to, so the user can be told.
     */
    fun write(source: File, password: String?, temp: File, draft: FillDraft, fields: List<FormField>, painter: ItemPainter, out: File): Written =
        open(source, password, temp).use { doc ->
            val overText = ArrayList<Pair<FormField, String>>()
            var skipped = 0
            val form = doc.documentCatalog.acroForm
            if (form != null && draft.fields.isNotEmpty()) {
                giveDefaultFont(form)
                for ((name, value) in draft.fields) {
                    val field = form.getField(name) as? PDTerminalField ?: continue
                    if (field.isReadOnly) continue
                    var written = true
                    try {
                        when (field) {
                            is PDTextField -> field.value = value
                            is PDCheckBox -> if (value == FormField.OFF) field.unCheck() else field.value = value
                            is PDRadioButton -> field.value = value
                            is PDComboBox -> written = choose(field, value)
                            is PDChoice -> field.setValue(value)
                        }
                    } catch (_: Exception) {
                        if (field !is PDTextField) { skipped++; continue } // one odd box mustn't sink the whole save
                        runCatching { field.value = "" }
                        written = false
                    }
                    if (!written) {
                        // The text goes on the page instead, and widgets are painted after the page: an empty look
                        // keeps the box from covering it.
                        for (widget in field.widgets) widget.appearance = PDAppearanceDictionary().apply {
                            normalAppearance = PDAppearanceEntry(PDAppearanceStream(doc).apply { bBox = widget.rectangle ?: PDRectangle(1f, 1f) }.cosObject)
                        }
                        fields.filter { it.name == name }.forEach { overText += it to it.shown(value) }
                    }
                }
                // A viewer that remade the looks would undo the empty ones above. Only then: other forms may rely on it.
                if (overText.isNotEmpty()) form.needAppearances = false
                // Adobe Reader would show the XFA form, without what was typed; every other app reads the boxes.
                if (form.xfa != null) form.xfa = null
            }
            val pages = (draft.items.map { it.page } + overText.map { it.first.page }).filter { it in 0 until doc.numberOfPages }.distinct().sorted()
            if (pages.isEmpty()) return@use finish(doc, password, out, Written(overText.size, skipped))
            val drawn = android.graphics.pdf.PdfDocument()
            val heights = FloatArray(pages.size)
            try {
                pages.forEachIndexed { i, index ->
                    val g = geometry(doc.getPage(index))
                    val w = ceil(g.shownWidth).toInt().coerceAtLeast(1)
                    val h = ceil(g.shownHeight).toInt().coerceAtLeast(1)
                    heights[i] = h.toFloat()
                    val page = drawn.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(w, h, i + 1).create())
                    for ((field, value) in overText) if (field.page == index) painter.drawFieldText(page.canvas, field, value, draft.pen)
                    for (item in draft.items) if (item.page == index) painter.draw(page.canvas, item, draft.pen)
                    drawn.finishPage(page)
                }
                val bytes = ByteArrayOutputStream().also { drawn.writeTo(it) }.toByteArray()
                PDDocument.load(bytes).use { overlay ->
                    val layers = LayerUtility(doc)
                    pages.forEachIndexed { i, index ->
                        val page = doc.getPage(index)
                        val xObject = layers.importPageAsForm(overlay, i)
                        val m = geometry(page).overlayMatrix(heights[i])
                        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
                            content.saveGraphicsState()
                            content.transform(Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
                            content.drawForm(xObject)
                            content.restoreGraphicsState()
                        }
                    }
                    // The drawings are read from the overlay while saving, so save before it closes.
                    finish(doc, password, out, Written(overText.size, skipped))
                }
            } finally {
                drawn.close()
            }
        }

    /**
     * Picks [value] in a drop-down list. pdfbox would draw the stored value ("MH") where people expect the label
     * ("Maharashtra"), so the label is drawn while it stands in for the value. False when the box's font can't write it.
     */
    private fun choose(field: PDComboBox, value: String): Boolean {
        val label = field.optionsDisplayValues.getOrNull(field.optionsExportValues.indexOf(value))
        if (label == null) { field.setValue(value); return true }
        val dict = field.cosObject
        val options = dict.getItem(COSName.OPT)
        return try {
            field.setOptions(field.optionsDisplayValues)
            field.setValue(label)
            true
        } catch (_: Exception) {
            false
        } finally {
            dict.setItem(COSName.OPT, options)
            dict.setString(COSName.V, value)
        }
    }

    /** The usual "Helv" font, for forms that type with it but forgot to include it. */
    private fun giveDefaultFont(form: PDAcroForm) {
        val resources = form.defaultResources ?: PDResources().also { form.defaultResources = it }
        if (runCatching { resources.getFont(HELV) }.getOrNull() == null) resources.put(HELV, PDType1Font.HELVETICA)
        if (form.defaultAppearance.isNullOrBlank()) form.defaultAppearance = "/Helv 0 Tf 0 g"
    }

    /** Saves, with the same password as the original when it had one. */
    private fun finish(doc: PDDocument, password: String?, out: File, written: Written): Written {
        if (doc.isEncrypted) {
            val permissions = AccessPermission(doc.currentAccessPermission.permissionBytes)
            val owner = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val policy = StandardProtectionPolicy(owner, password.orEmpty(), permissions)
            policy.encryptionKeyLength = if ((doc.encryption?.length ?: 128) >= 256) 256 else 128
            doc.protect(policy)
        }
        out.parentFile?.mkdirs()
        doc.save(out)
        return written
    }

    /** [overText] boxes got their text on the page over them; [skipped] boxes couldn't be changed at all. */
    data class Written(val overText: Int, val skipped: Int)
}
