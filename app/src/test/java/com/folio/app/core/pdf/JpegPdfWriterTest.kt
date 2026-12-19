package com.folio.app.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Locale

class JpegPdfWriterTest {
    private fun write(pages: Int): String {
        val out = ByteArrayOutputStream()
        JpegPdfWriter(out).apply {
            repeat(pages) { addPage(ByteArray(500) { i -> (i * 7).toByte() }, 30, 40, PageLayout.place(30, 40, PaperSize.A4, 18f)) }
            finish()
        }
        return out.toByteArray().toString(Charsets.ISO_8859_1)
    }

    /** Strict readers and upload forms reject a PDF whose index points to the wrong places. */
    @Test fun indexPointsAtEveryObject() {
        val pdf = write(pages = 3)
        val index = pdf.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        val heading = "xref\n0 12\n"
        assertTrue(pdf.startsWith(heading, index))
        val entries = pdf.substring(index + heading.length).chunked(20).take(12)
        assertEquals("0000000000 65535 f \n", entries[0])
        for (n in 1..11) assertTrue("object $n", pdf.startsWith("$n 0 obj\n", entries[n].take(10).toInt()))
        assertTrue(pdf.contains("/Count 3 /Kids [5 0 R 8 0 R 11 0 R]"))
        assertTrue(pdf.endsWith("%%EOF\n"))
    }

    @Test fun numbersDontFollowThePhonesLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertTrue(write(1).contains("/MediaBox [0 0 595.28 841.89]"))
        } finally {
            Locale.setDefault(before)
        }
    }
}
