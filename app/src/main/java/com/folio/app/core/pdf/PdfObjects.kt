package com.folio.app.core.pdf

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.TreeSet
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A value inside a PDF object. [id] counts values in reading order, so it is the same in a copy of the object. */
internal sealed class PdfValue(val id: Int)
internal class PdfDict(id: Int, val entries: Map<String, PdfValue>) : PdfValue(id) {
    operator fun get(key: String): PdfValue? = entries[key]
}
internal class PdfArray(id: Int, val items: List<PdfValue>) : PdfValue(id)
internal class PdfRef(id: Int, val number: Int) : PdfValue(id)
/** A name, number, string or keyword, as written. */
internal class PdfToken(id: Int, val text: String) : PdfValue(id)

/** Reads one PDF value from [text], starting at [at]. */
internal class PdfParser(private val text: String, private var at: Int = 0) {
    /** Where each value is written, by id; a dictionary entry's place includes its key. */
    val places = ArrayList<IntRange>()
    val position: Int get() = at

    fun value(depth: Int = 0, from: Int? = null): PdfValue {
        if (depth > MAX_DEPTH) throw IOException("nested too deep")
        skipSpace()
        val id = places.size
        val start = from ?: at
        places += start..start
        val value = when {
            text.startsWith("<<", at) -> dict(id, depth)
            peek() == '[' -> {
                at++
                val items = ArrayList<PdfValue>()
                while (true) {
                    skipSpace()
                    if (peek() == ']') { at++; break }
                    items += value(depth + 1)
                }
                PdfArray(id, items)
            }
            else -> REF.matchAt(text, at)?.let { at = it.range.last + 1; PdfRef(id, it.groupValues[1].toInt()) } ?: PdfToken(id, token())
        }
        places[id] = start until at
        return value
    }

    private fun dict(id: Int, depth: Int): PdfDict {
        at += 2
        val entries = LinkedHashMap<String, PdfValue>()
        while (true) {
            skipSpace()
            if (text.startsWith(">>", at)) { at += 2; return PdfDict(id, entries) }
            if (peek() != '/') throw IOException("no key at $at")
            val start = at
            entries[name(token())] = value(depth + 1, from = start)
        }
    }

    private fun token(): String {
        val start = at
        when (val c = peek()) {
            '(' -> {
                var open = 0
                do {
                    when (peek()) { '\\' -> at++; '(' -> open++; ')' -> open-- }
                    at++
                } while (open > 0)
                if (at > text.length) throw EndOfText()
            }
            '<' -> at = text.indexOf('>', at).also { if (it < 0) throw EndOfText() } + 1
            else -> {
                if (c == '/') at++
                while (at < text.length && text[at] !in SPACE && text[at] !in DELIMITERS) at++
                if (at == text.length) throw EndOfText() // it may go on
                if (at == start) throw IOException("unexpected '$c' at $at")
            }
        }
        return text.substring(start, at)
    }

    private fun skipSpace() {
        while (at < text.length && (text[at] in SPACE || text[at] == '%')) {
            if (text[at] == '%') while (at < text.length && text[at] != '\n' && text[at] != '\r') at++ else at++
        }
    }

    private fun peek(): Char = if (at < text.length) text[at] else throw EndOfText()

    /** [text] stops in the middle of a value. */
    class EndOfText : IOException("the PDF ends too early")

    companion object {
        private const val MAX_DEPTH = 64
        private const val SPACE = "\u0000\t\n\u000c\r "
        private const val DELIMITERS = "()<>[]{}/%"
        private val REF = Regex("(\\d{1,9})[\\s\\x00]+\\d{1,5}[\\s\\x00]+R(?![^\\s\\x00()<>\\[\\]{}/%])")
        private val ESCAPE = Regex("#([0-9A-Fa-f]{2})")

        /** "/A#20B" as "A B". */
        fun name(token: String): String =
            token.removePrefix("/").let { n -> if ('#' in n) ESCAPE.replace(n) { it.groupValues[1].toInt(16).toChar().toString() } else n }
    }
}

/**
 * The objects of a PDF that PDFium has just written: every object on its own and one plain cross-reference table.
 * It is no reader for PDFs from elsewhere, and throws [IOException] for them.
 */
internal class PdfObjects(file: File, writable: Boolean = false) : Closeable {
    class Entry(val value: PdfValue, val places: List<IntRange>, val streamAt: Long?)

    private val raf = RandomAccessFile(file, if (writable) "rw" else "r")
    private val offsets = HashMap<Int, Long>()
    private val starts = TreeSet<Long>()
    val trailer: PdfDict
    private val recent = object : LinkedHashMap<Int, Entry?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Entry?>) = size > 500
    }

    init {
        try {
            val tail = read(maxOf(0, raf.length() - 1024), raf.length())
            val xref = Regex("startxref\\s+(\\d+)").findAll(tail).lastOrNull()?.groupValues?.get(1)?.toLongOrNull() ?: throw IOException("no startxref")
            starts += xref
            trailer = readTable(xref)
        } catch (e: Throwable) {
            raf.close()
            throw e
        }
    }

    private fun readTable(xref: Long): PdfDict {
        if (xref >= raf.length()) throw IOException("no table")
        val table = read(xref, raf.length())
        val end = table.indexOf("trailer")
        if (!table.startsWith("xref") || end < 0) throw IOException("not a plain table")
        val words = table.substring(4, end).split(' ', '\r', '\n').filter { it.isNotEmpty() }
        var i = 0
        fun next() = words.getOrNull(i++)?.toLongOrNull() ?: throw IOException("damaged table")
        while (i < words.size) {
            val first = next().toInt()
            repeat(next().toInt()) { n ->
                val offset = next()
                next()
                if (words.getOrNull(i++) == "n") { offsets[first + n] = offset; starts += offset }
            }
        }
        return PdfParser(table, end + "trailer".length).value() as? PdfDict ?: throw IOException("no trailer")
    }

    /** Object [number], or null when the file has none. */
    operator fun get(number: Int): Entry? {
        if (number in recent) return recent[number]
        return load(number).also { recent[number] = it }
    }

    private fun load(number: Int): Entry? {
        val start = offsets[number] ?: return null
        val end = starts.higher(start) ?: raf.length()
        var size = 16L * 1024
        while (true) { // a long stream follows its short dictionary, so don't read it all
            val text = read(start, minOf(end, start + size))
            try {
                val head = HEAD.matchAt(text, 0) ?: throw IOException("no object $number")
                val parser = PdfParser(text, head.range.last + 1)
                val value = parser.value()
                val stream = STREAM.matchAt(text, parser.position)
                return Entry(value, parser.places, stream?.let { start + it.range.last + 1 })
            } catch (e: PdfParser.EndOfText) {
                if (start + size >= end) throw e
                size *= 8
            }
        }
    }

    /** The unpacked bytes of stream [number] as Latin-1 text. Null when it is packed in a way Folio doesn't read. */
    fun content(number: Int): String? {
        val entry = get(number) ?: return null
        val from = entry.streamAt ?: return null
        val dict = entry.value as? PdfDict ?: return null
        val end = starts.higher(offsets.getValue(number)) ?: raf.length()
        val length = ((resolve(dict["Length"])?.value as? PdfToken)?.text?.toLongOrNull() ?: return null).takeIf { from + it <= end } ?: return null
        if (length > MAX_CONTENT) return null
        if (!plainParms(dict["DecodeParms"])) return null
        val filters = when (val f = resolve(dict["Filter"])?.value) {
            null -> emptyList()
            is PdfArray -> f.items.map { (resolve(it)?.value as? PdfToken)?.text }
            else -> listOf((f as? PdfToken)?.text)
        }
        var bytes = bytes(from, from + length)
        for (filter in filters) bytes = when (filter) {
            "/FlateDecode", "/Fl" -> inflate(bytes)
            "/ASCII85Decode", "/A85" -> ascii85(bytes)
            else -> null
        } ?: return null
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun plainParms(value: PdfValue?): Boolean = when (val v = resolve(value)?.value) {
        null -> true
        is PdfArray -> v.items.all { plainParms(it) }
        else -> false
    }

    /** Five characters stand for four bytes, "z" for four zeros, and "~>" ends it. */
    private fun ascii85(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(bytes.size)
        var group = 0L
        var count = 0
        fun flush(size: Int) { for (i in 0 until size) out.write((group shr (24 - 8 * i)).toInt()); group = 0; count = 0 }
        for (b in bytes) when (val c = b.toInt().toChar()) {
            '~' -> break
            'z' -> if (count == 0) flush(4) else return null
            in '!'..'u' -> { group = group * 85 + (c - '!'); if (++count == 5) flush(4) }
            else -> if (c > ' ') return null
        }
        if (count == 1) return null
        if (count > 1) { val size = count - 1; while (count < 5) { group = group * 85 + 84; count++ }; flush(size) }
        return out.toByteArray()
    }

    private fun inflate(bytes: ByteArray): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream(bytes.size * 4)
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 || out.size() > MAX_CONTENT) return null
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } catch (_: DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
    }

    /** A value, and the object it is written in. */
    class Found(val number: Int, val value: PdfValue)

    /** Follows references from [value], which is written in object [number]. */
    fun resolve(value: PdfValue?, number: Int = 0): Found? {
        var found = Found(number, value ?: return null)
        repeat(8) {
            val ref = found.value as? PdfRef ?: return found.takeUnless { (it.value as? PdfToken)?.text == "null" }
            found = Found(ref.number, get(ref.number)?.value ?: return null)
        }
        return null
    }

    /** Writes spaces over value [id] of object [number]. Nothing moves, so the table stays right. */
    fun blank(number: Int, id: Int) {
        val place = get(number)?.places?.getOrNull(id) ?: throw IOException("no value $id in object $number")
        raf.seek(offsets.getValue(number) + place.first)
        raf.write(ByteArray(place.last - place.first + 1) { ' '.code.toByte() })
    }

    private fun read(from: Long, to: Long) = String(bytes(from, to), Charsets.ISO_8859_1)

    private fun bytes(from: Long, to: Long): ByteArray {
        if (from < 0 || to < from || to - from > Int.MAX_VALUE - 16) throw IOException("damaged table")
        raf.seek(from)
        return ByteArray((to - from).toInt()).also { raf.readFully(it) }
    }

    override fun close() = raf.close()

    private companion object {
        const val MAX_CONTENT = 64 * 1024 * 1024
        val HEAD = Regex("\\s*\\d+\\s+\\d+\\s+obj")
        val STREAM = Regex("\\s*stream(\r\n|\n|\r)")
    }
}
