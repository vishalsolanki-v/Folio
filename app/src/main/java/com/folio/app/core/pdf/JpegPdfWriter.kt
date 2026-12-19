package com.folio.app.core.pdf

import java.io.OutputStream
import java.util.Locale

/**
 * Writes a PDF with one JPEG on each page, straight to [out], so only one picture is in memory at a time.
 * Android's own PdfDocument keeps every page's bitmap until the end and stores them without JPEG compression.
 */
class JpegPdfWriter(private val out: OutputStream) {
    private var position = 0L
    private val offsets = sortedMapOf<Int, Long>() // object number to where it starts
    private val pages = mutableListOf<Int>()
    private var next = 3 // 1 is the catalogue and 2 the page list, both written last

    init {
        write("%PDF-1.4\n%")
        write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte())) // marks the file as binary
    }

    /** [jpeg] must be an ordinary three-channel JPEG, which is what Android writes. */
    fun addPage(jpeg: ByteArray, pixelWidth: Int, pixelHeight: Int, at: Placement) {
        val image = next++
        val drawing = next++
        val page = next++
        begin(image)
        write("<< /Type /XObject /Subtype /Image /Width $pixelWidth /Height $pixelHeight /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
        write(jpeg)
        write("\nendstream\nendobj\n")
        val commands = "q ${n(at.width)} 0 0 ${n(at.height)} ${n(at.x)} ${n(at.y)} cm /P Do Q"
        begin(drawing)
        write("<< /Length ${commands.length} >>\nstream\n$commands\nendstream\nendobj\n")
        begin(page)
        write("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${n(at.pageWidth)} ${n(at.pageHeight)}] /Resources << /XObject << /P $image 0 R >> >> /Contents $drawing 0 R >>\nendobj\n")
        pages += page
    }

    /** Writes the page list and index. The file is not a PDF without them. Doesn't close the stream. */
    fun finish() {
        check(pages.isNotEmpty()) { "A PDF needs a page" }
        begin(1)
        write("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        begin(2)
        write("<< /Type /Pages /Count ${pages.size} /Kids [${pages.joinToString(" ") { "$it 0 R" }}] >>\nendobj\n")
        val index = position
        write("xref\n0 $next\n0000000000 65535 f \n") // every entry must be exactly 20 bytes
        offsets.values.forEach { write(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        write("trailer\n<< /Size $next /Root 1 0 R >>\nstartxref\n$index\n%%EOF\n")
        out.flush()
    }

    private fun begin(number: Int) {
        offsets[number] = position
        write("$number 0 obj\n")
    }

    private fun n(value: Float) = String.format(Locale.ROOT, "%.2f", value)

    private fun write(text: String) = write(text.toByteArray(Charsets.US_ASCII))

    private fun write(bytes: ByteArray) {
        out.write(bytes)
        position += bytes.size
    }
}
