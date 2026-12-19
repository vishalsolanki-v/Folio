package com.folio.app.core.files

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Lossless text decoding/encoding for the viewer and editor (plan §4.5).
 * The text keeps its original line separators (the editor preserves them per line), so decode→encode
 * without edits gives back the exact original bytes. [TextDoc.lineSeparator] is only the default for new lines.
 */
object TextCodec {
    enum class Bom(val bytes: ByteArray, val charset: Charset) {
        None(ByteArray(0), Charsets.UTF_8),
        Utf8(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), Charsets.UTF_8),
        Utf16Le(byteArrayOf(0xFF.toByte(), 0xFE.toByte()), Charsets.UTF_16LE),
        Utf16Be(byteArrayOf(0xFE.toByte(), 0xFF.toByte()), Charsets.UTF_16BE),
    }

    class TextDoc(
        val text: String,
        val charset: Charset,
        val bom: Bom,
        val lineSeparator: String,
        /** False when the bytes aren't valid in any encoding we can write back exactly (shown read-only). */
        val editable: Boolean,
        /** The encoding is a guess, so letters outside English may be wrong. */
        val guessed: Boolean = false,
    )

    private val windows1252: Charset = Charset.forName("windows-1252")

    fun decode(bytes: ByteArray): TextDoc {
        val bom = Bom.entries.drop(1).firstOrNull { b -> bytes.size >= b.bytes.size && b.bytes.indices.all { bytes[it] == b.bytes[it] } } ?: Bom.None
        val body = ByteBuffer.wrap(bytes, bom.bytes.size, bytes.size - bom.bytes.size)
        val strict = try {
            bom.charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(body).toString()
        } catch (_: CharacterCodingException) {
            null
        }
        if (strict != null) return TextDoc(strict, bom.charset, bom, dominantSeparator(strict), editable = true)

        // One bad byte, or a character cut in half, in text that is otherwise clearly UTF-8 or UTF-16: only that is lost.
        if (bom != Bom.None || mostlyUtf8(bytes)) {
            val readable = String(bytes, bom.bytes.size, bytes.size - bom.bytes.size, bom.charset)
            return TextDoc(readable, bom.charset, bom, dominantSeparator(readable), editable = false)
        }

        // Not valid UTF-8/16: show it as windows-1252 (covers Latin-1) but never write it back.
        val lenient = String(bytes, windows1252)
        return TextDoc(lenient, windows1252, Bom.None, dominantSeparator(lenient), editable = false, guessed = true)
    }

    /** More whole multi-byte characters than broken ones. Other encodings hardly ever form valid ones by chance. */
    private fun mostlyUtf8(bytes: ByteArray): Boolean {
        var whole = 0
        var broken = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val more = when { b < 0x80 -> 0; b in 0xC2..0xDF -> 1; b in 0xE0..0xEF -> 2; b in 0xF0..0xF4 -> 3; else -> -1 }
            if (more > 0 && i + more < bytes.size && (1..more).all { bytes[i + it].toInt() and 0xC0 == 0x80 }) { whole++; i += more }
            else if (more != 0) broken++
            i++
        }
        return whole > broken * 4
    }

    fun encode(doc: TextDoc, text: String): ByteArray {
        check(doc.editable) { "This text can't be saved without changing its encoding" }
        return doc.bom.bytes + text.toByteArray(doc.charset)
    }

    private fun dominantSeparator(text: String): String {
        var crlf = 0
        var lf = 0
        var cr = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\r' -> if (i + 1 < text.length && text[i + 1] == '\n') { crlf++; i++ } else cr++
                '\n' -> lf++
            }
            i++
        }
        return when {
            crlf >= lf && crlf >= cr && crlf > 0 -> "\r\n"
            cr > lf -> "\r"
            else -> "\n"
        }
    }
}
