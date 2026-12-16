package com.folio.app.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.DeflaterOutputStream

/** PDFs as PDFium writes them after a page was deleted: the page is null, what it brought along is still there. */
class PdfLeftoversTest {
    @get:Rule val temp = TemporaryFolder()

    private fun stream(content: String, dict: String = "", filter: String = "/FlateDecode"): String {
        val bytes = if (filter == "/FlateDecode") ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(content.toByteArray()) } }.toByteArray() else content.toByteArray()
        return "<<$dict/Filter$filter/Length ${bytes.size}>>stream\r\n${String(bytes, Charsets.ISO_8859_1)}\r\nendstream"
    }

    /** Object 1 is the catalog, object 2 the page tree. */
    private fun pdf(vararg objects: Pair<Int, String>, trailer: String = ""): File {
        val out = StringBuilder("%PDF-1.7\r\n")
        val offsets = objects.toMap().toSortedMap().mapValues { (number, body) -> out.length.also { out.append("$number 0 obj\r\n$body\r\nendobj\r\n") } }
        val xref = out.length
        out.append("xref\r\n0 1\r\n0000000000 65535 f\r\n")
        for ((number, offset) in offsets) out.append("$number 1\r\n${"%010d".format(offset)} 00000 n\r\n")
        out.append("trailer\r\n<</Root 1 0 R /Size 99$trailer>>\r\nstartxref\r\n$xref\r\n%%EOF\r\n")
        return temp.newFile().apply { writeBytes(out.toString().toByteArray(Charsets.ISO_8859_1)) }
    }

    /** Everything the file's catalog still leads to: what PDFium keeps when it saves again. */
    private fun reachable(pdf: File): String = PdfObjects(pdf).use { objects ->
        val seen = LinkedHashSet<Int>()
        val text = StringBuilder()
        fun walk(value: PdfValue) {
            when (value) {
                is PdfRef -> if (seen.add(value.number)) objects[value.number]?.let { text.append(" obj${value.number} "); walk(it.value); text.append(objects.content(value.number).orEmpty()) }
                is PdfArray -> value.items.forEach(::walk)
                is PdfDict -> value.entries.forEach { (key, v) -> text.append("/$key "); walk(v) }
                is PdfToken -> text.append(value.text).append(' ')
            }
        }
        walk(objects.trailer["Root"]!!)
        text.toString()
    }

    private fun cleaned(pdf: File): String {
        val length = pdf.length()
        PdfLeftovers.blank(pdf, PdfLeftovers.find(pdf).cuts)
        assertEquals(length, pdf.length())
        return reachable(pdf)
    }

    private fun assertHas(text: String, vararg parts: String) = parts.forEach { assertTrue("$it in $text", it in text) }
    private fun assertLacks(text: String, vararg parts: String) = parts.forEach { assertFalse("$it in $text", it in text) }

    private val pages = "<</Type/Pages/Count 1/Kids[ 3 0 R ]>>"

    @Test fun chaptersTagsAndAttachmentsGo() {
        val text = cleaned(pdf(
            1 to "<</Lang(en-IN)/MarkInfo<</Marked true>>/Names<</EmbeddedFiles 9 0 R >>/Outlines 5 0 R /PageMode/UseOutlines/Pages 2 0 R /StructTreeRoot 7 0 R /Type/Catalog>>",
            2 to pages, 3 to "<</Type/Page/Parent 2 0 R /Annots[ 8 0 R ]>>", 4 to " null",
            5 to "<</First 6 0 R /Last 6 0 R >>", 6 to "<</Title(SECRET chapter)/Dest[ 4 0 R /Fit]>>",
            7 to "<</K<</ActualText(SECRET tag)/Pg 4 0 R >>>>", 8 to "<</Subtype/Link/Dest[ 4 0 R /Fit]>>", 9 to "(SECRET file)",
        ))
        assertLacks(text, "SECRET", "UseOutlines")
        assertHas(text, "en-IN", "/Link")
    }

    /** Older PDFium versions leave the page itself as it was. */
    @Test fun aRemovedPageGoesEvenWhenLinksLeadToIt() {
        val text = cleaned(pdf(
            1 to "<</AcroForm<</Fields[ 9 0 R ]>>/Pages 2 0 R /Type/Catalog>>", 2 to pages,
            3 to "<</Type/Page/Parent 2 0 R /Annots[ 5 0 R  6 0 R  7 0 R  8 0 R  9 0 R ]>>",
            4 to "<</Type/Page/Parent 2 0 R /Contents 10 0 R >>",
            5 to "<</T(link 5)/Dest[ 4 0 R /XYZ 0 0 0]>>", 6 to "<</T(link 6)/A<</S/GoTo/D 11 0 R >>>>",
            7 to "<</T(link 7)/A<</S/GoTo/D[ 3 0 R /Fit]/Next[<</S/GoTo/D[ 4 0 R /Fit]>>]>>>>",
            8 to "<</T(note 8)/P 4 0 R >>", 9 to "<</T(field 9)/Subtype/Widget/P 3 0 R >>",
            10 to stream("SECRET"), 11 to "[ 4 0 R /Fit]",
        ))
        assertLacks(text, "SECRET", "/XYZ", "obj4 ")
        assertHas(text, "link 5", "link 6", "link 7", "note 8", "field 9")
        // The good link's place, and what is left of object 11: a list on its own only loses the page.
        assertEquals(2, Regex("/Fit").findAll(text).count())
    }

    @Test fun fieldsOfRemovedPagesGoAndOthersStay() {
        val text = cleaned(pdf(
            1 to "<</AcroForm 5 0 R /Pages 2 0 R /Type/Catalog>>", 2 to pages,
            3 to "<</Type/Page/Parent 2 0 R /Annots 12 0 R >>", 4 to " null",
            // As in many government forms: one field at the top that holds all the others, and the same data again as XFA.
            5 to "<</CO[ 8 0 R ]/Fields[ 6 0 R  11 0 R ]/XFA[(datasets) 10 0 R ]>>",
            6 to "<</T(form)/Kids[ 7 0 R  8 0 R  9 0 R ]>>",
            7 to "<</Subtype/Widget/FT/Tx/T(name)/V(stays 7)/Parent 6 0 R /P 3 0 R >>",
            8 to "<</Subtype/Widget/FT/Tx/T(account)/V(SECRET 8)/Parent 6 0 R /P 4 0 R >>",
            9 to "<</T(both)/V(stays 9)/Parent 6 0 R /Kids[ 13 0 R  14 0 R ]>>",
            10 to stream("<SECRET/>"),
            11 to "<</Subtype/Widget/T(alone)/V(SECRET 11)/P 4 0 R >>",
            12 to "[ 7 0 R  13 0 R ]",
            13 to "<</Subtype/Widget/Parent 9 0 R /P 3 0 R >>", 14 to "<</Subtype/Widget/Parent 9 0 R /P 4 0 R /MK<</CA(SECRET 14)>>>>",
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "stays 7", "stays 9", "(form)")
    }

    @Test fun fieldsOutsideTheFormsListAreCheckedToo() {
        val text = cleaned(pdf(
            1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page/Annots[ 4 0 R ]>>",
            4 to "<</Subtype/Widget/Parent 5 0 R >>", 5 to "<</T(group)/Kids[ 4 0 R  6 0 R ]>>", 6 to "<</Subtype/Widget/V(SECRET)/Parent 5 0 R >>",
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "(group)")
    }

    @Test fun picturesOnlyRemovedPagesUsedGo() {
        val text = cleaned(pdf(
            1 to "<</Pages 2 0 R /Type/Catalog>>",
            2 to "<</Type/Pages/Count 2/Kids[ 3 0 R  4 0 R ]/Resources 5 0 R >>",
            3 to "<</Type/Page/Contents[ 10 0 R  11 0 R ]>>",
            4 to "<</Type/Page/Contents 12 0 R /Resources<</XObject<</Own 22 0 R /Old 23 0 R >>>>>>",
            5 to "<</ColorSpace<</CS0 30 0 R >>/Font<</F1 15 0 R /F#202 16 0 R >>/XObject 6 0 R >>",
            6 to "<</I1 20 0 R /I2 21 0 R /X 24 0 R >>",
            10 to stream("q /CS0 cs /I1 Do"), 11 to stream("Q BT /F#202 9 Tf ET /X Do"), 12 to stream("/Own Do"),
            15 to "(SECRET font)", 16 to "(kept font)",
            20 to stream("kept one"), 21 to stream("SECRET two"), 22 to stream("kept own"), 23 to stream("SECRET old"),
            // A drawing without resources of its own uses the page's; one with its own list has that checked as well.
            24 to stream("/Inner Do", "/Subtype/Form/Resources<</XObject<</Inner 25 0 R /Unused 26 0 R >>>>"),
            25 to stream("kept inner"), 26 to stream("SECRET unused"), 30 to "(kept space)",
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "kept one", "kept own", "kept inner", "kept font", "kept space")
    }

    @Test fun drawingsFoundThroughPatternsAndStampsCountAsUse() {
        val text = cleaned(pdf(
            1 to "<</AcroForm<</DR<</Font 17 0 R >>/Fields[]>>/Pages 2 0 R /Type/Catalog>>", 2 to pages,
            3 to "<</Type/Page/Annots[ 4 0 R ]/Contents 10 0 R /Resources 5 0 R >>",
            4 to "<</Subtype/Stamp/AP<</N 6 0 R >>>>",
            5 to "<</ExtGState<</G<</SMask<</G 7 0 R >>>>>>/Font 17 0 R /Pattern<</P1 8 0 R >>/XObject 9 0 R >>",
            6 to stream("/Stamp Do", "/Subtype/Form/Resources 5 0 R "),
            7 to stream("/Mask Do", "/Subtype/Form"),
            8 to stream("/Tile Do", "/PatternType 1/Resources 5 0 R "),
            9 to "<</Mask 21 0 R /Stamp 20 0 R /Tile 22 0 R /Gone 23 0 R >>",
            10 to stream("/G gs /Pattern cs /P1 scn"),
            17 to "<</Helv 18 0 R >>", 18 to "(form font)",
            20 to stream("kept stamp"), 21 to stream("kept mask"), 22 to stream("kept tile"), 23 to stream("SECRET"),
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "kept stamp", "kept mask", "kept tile", "form font")
    }

    /** PDFium looks in the page's list when a drawing's own resources have none of that kind. */
    @Test fun aDrawingWithoutAPictureListUsesThePages() {
        val text = cleaned(pdf(
            1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to "<</Kids[ 3 0 R  4 0 R ]>>",
            3 to "<</Type/Page/Contents 10 0 R /Resources<</XObject<</Fm 7 0 R /Pic 20 0 R /Old 21 0 R >>>>>>",
            4 to "<</Type/Page/Contents 10 0 R /Resources<</XObject<</Fm 7 0 R /Pic 22 0 R /Old 23 0 R >>>>>>",
            7 to stream("/Pic Do", "/Subtype/Form/Resources<</Font<<>>>>"), 10 to stream("/Fm Do"),
            20 to stream("kept 20"), 21 to stream("SECRET 21"), 22 to stream("kept 22"), 23 to stream("SECRET 23"),
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "kept 20", "kept 22")
    }

    @Test fun masksLayersAndPreviewsOfRemovedPagesGo() {
        val text = cleaned(pdf(
            1 to "<</Metadata 9 0 R /OCProperties<</D<</Order[ 14 0 R [(sub) 15 0 R  16 0 R ]]>>/OCGs 12 0 R >>/Pages 2 0 R /Type/Catalog>>",
            2 to pages,
            3 to "<</Type/Page/Contents 10 0 R /Annots[<</OC 16 0 R >>]/Resources<</ColorSpace<</DefaultRGB 13 0 R /CS1 8 0 R >>/ExtGState<</G1 6 0 R /G2 7 0 R >>/Properties<</M1 14 0 R /M2 15 0 R >>>>>>",
            6 to "(kept mask)", 7 to "(SECRET mask)", 8 to "(SECRET space)", 9 to stream("SECRET preview", filter = "/None"),
            10 to stream("/G1 gs /OC /M1 BDC EMC"), 12 to "[ 14 0 R  15 0 R  16 0 R ]", 13 to "(kept default)",
            14 to "<</Name(kept layer)/Type/OCG>>", 15 to "<</Name(SECRET layer)/Type/OCG>>", 16 to "<</Name(note layer)/Type/OCG>>",
        ))
        assertLacks(text, "SECRET", "/Metadata")
        assertHas(text, "kept mask", "kept default", "kept layer", "note layer")
    }

    @Test fun canBeStopped() {
        val file = pdf(1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page>>")
        assertThrows(InterruptedException::class.java) { PdfLeftovers.find(file) { throw InterruptedException() } }
    }

    @Test fun keepsEverythingAndSaysSoWhenAPageCantBeRead() {
        val file = pdf(
            1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page/Contents 4 0 R /Resources<</XObject<</A 5 0 R /B 6 0 R >>>>>>",
            4 to stream("80 0B", filter = "/LZWDecode"), 5 to stream("a"), 6 to stream("b"),
        )
        val found = PdfLeftovers.find(file)
        assertTrue(found.unchecked)
        assertTrue(found.cuts.isEmpty())
    }

    /** "q /A Do Q" the way ReportLab packs it: deflated, then as ASCII85. */
    @Test fun readsPagesPackedAsText() {
        val text = cleaned(pdf(
            1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page/Contents 4 0 R /Resources<</XObject<</A 5 0 R /B 6 0 R >>>>>>",
            4 to stream("Gap9`d!&H.a]A`N!\"3-87K~>", filter = "[/ASCII85Decode/FlateDecode]"), 5 to stream("kept"), 6 to stream("SECRET"),
        ))
        assertLacks(text, "SECRET")
        assertHas(text, "kept")
    }

    @Test fun loopsEnd() {
        val file = pdf(
            1 to "<</AcroForm<</Fields[ 4 0 R ]>>/Pages 2 0 R /Type/Catalog>>", 2 to "<</Kids[ 3 0 R  2 0 R ]>>",
            3 to "<</Type/Page/Annots[ 5 0 R ]/Contents 6 0 R /Resources<</XObject<</X 7 0 R >>>>>>",
            4 to "<</Kids[ 4 0 R  5 0 R ]/Parent 5 0 R >>", 5 to "<</Subtype/Widget/Parent 4 0 R >>",
            6 to stream("/X Do"), 7 to stream("/X Do", "/Subtype/Form/Resources<</XObject<</X 7 0 R >>>>"),
        )
        assertFalse(PdfLeftovers.find(file).unchecked)
    }

    /** Cuts are found in the plain file and made in the encrypted one, where texts have other lengths. */
    @Test fun cutsFitACopyWithOtherTexts() {
        fun file(a: String, b: String, trailer: String = "") = pdf(
            1 to "<</Lang$a/Outlines$b/Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page>>", trailer = trailer,
        )
        val plain = file("(en)", "(SECRET)")
        val locked = file("<0011AA>", "(\\)>>\\(xÿ\u0000)", "/Encrypt 50 0 R ")
        assertFalse(PdfLeftovers.isEncrypted(plain))
        assertTrue(PdfLeftovers.isEncrypted(locked))
        PdfLeftovers.blank(locked, PdfLeftovers.find(plain).cuts)
        val text = reachable(locked)
        assertHas(text, "<0011AA>", "/Pages")
        assertLacks(text, "Outlines", "(x")
    }

    @Test fun otherFilesAreRefused() {
        assertThrows(IOException::class.java) { PdfLeftovers.find(temp.newFile().apply { writeText("%PDF-1.4 nope") }) }
        assertThrows(IOException::class.java) { PdfLeftovers.find(temp.newFile().apply { writeText("%PDF-1.4\nstartxref\n2\n%%EOF") }) }
    }

    @Test fun longDictionariesAreReadWhole() {
        val many = (1..9000).joinToString("") { "/K$it($it)" }
        assertHas(cleaned(pdf(1 to "<</Pages 2 0 R /Type/Catalog>>", 2 to pages, 3 to "<</Type/Page/Own<<$many>>>>")), "/K9000 (9000)")
    }
}
