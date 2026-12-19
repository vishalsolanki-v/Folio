package com.folio.app.formats.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.folio.app.core.files.CacheCleaner
import com.folio.app.core.pdf.PdfLeftovers
import com.folio.app.core.viewer.ContentsEntry
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.PdfPasswordException
import io.legere.pdfiumandroid.api.PdfWriteCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The page size in PDF points (1/72 inch), after the page's own rotation. */
data class PageSize(val width: Int, val height: Int) {
    val aspect: Float get() = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
    fun aspect(crop: PageCrop): Float = aspect * crop.width / crop.height
}

/** One search hit. [rects] are fractions (0..1) of the page box, so they scale with any render size. */
class PdfMatch(val page: Int, val rects: List<RectF>)

/**
 * The only class that touches PDFium (plan M9). Every call runs on one shared single-thread dispatcher,
 * so renders, text extraction and close never overlap; queued work that is cancelled never starts.
 */
class PdfDocumentHandle private constructor(
    private val doc: PdfDocument,
    private val fd: ParcelFileDescriptor,
    private val password: String?,
    val pages: List<PageSize>,
) : Closeable {

    private var closed = false // only touched on the PDFium thread

    class NeedsPassword(val wrongPassword: Boolean) : Exception()

    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val pdfium = Dispatchers.IO.limitedParallelism(1)
        private val core by lazy { PdfiumCore() }
        private const val PROBE_WIDTH = 320
        private const val PROBED_PAGES = 5
        private const val MAX_CONTENTS = 5_000
        private const val MAX_CONTENTS_DEPTH = 16

        /** Opens [uri]. Throws [NeedsPassword] for encrypted files (and wrong passwords), anything else = damaged/unreadable. */
        suspend fun open(context: Context, uri: Uri, password: String?): PdfDocumentHandle {
            // Opening can't be interrupted. When the caller is cancelled meanwhile, it never gets the result: close it here.
            var opened: PdfDocumentHandle? = null
            try {
                return openNow(context, uri, password) { opened = it }
            } catch (e: CancellationException) {
                opened?.close()
                throw e
            }
        }

        private suspend fun openNow(context: Context, uri: Uri, password: String?, onOpened: (PdfDocumentHandle) -> Unit) = withContext(pdfium) {
            val fd = seekableDescriptor(context, uri)
            try {
                val doc = core.newDocument(fd, password)
                val sizes = doc.getPageSizes(72).map { PageSize(it.width, it.height) }
                if (sizes.isEmpty()) {
                    doc.close()
                    error("No pages")
                }
                PdfDocumentHandle(doc, fd, password, sizes).also(onOpened)
            } catch (e: PdfPasswordException) {
                runCatching { fd.close() }
                throw NeedsPassword(wrongPassword = password != null)
            } catch (e: Throwable) {
                runCatching { fd.close() }
                throw e
            }
        }

        private fun reopen(file: File, password: String?, use: (PdfDocument) -> Unit) =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> core.newDocument(fd, password).use(use) }

        private fun write(doc: PdfDocument, file: File, flags: Int) {
            var problem: IOException? = null
            val saved = file.outputStream().buffered(64 * 1024).use { out ->
                doc.saveAsCopy(object : PdfWriteCallback {
                    override fun WriteBlock(data: ByteArray?): Int = try { // called from native code, so it must not throw
                        out.write(data ?: ByteArray(0))
                        1
                    } catch (e: IOException) {
                        problem = e
                        0
                    }
                }, flags)
            }
            problem?.let { throw it }
            check(saved) { "PDFium couldn't save" }
        }

        /**
         * PDFium needs random access. Most providers give a real file descriptor; for streamed ones (pipes,
         * statSize -1) copy into cacheDir/open first.
         */
        private fun seekableDescriptor(context: Context, uri: Uri): ParcelFileDescriptor {
            val direct = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (direct != null && direct.statSize >= 0) return direct
            runCatching { direct?.close() }
            val name = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }
            val copy = File(context.cacheDir, "open/$name.pdf").apply { parentFile!!.mkdirs() }
            context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
            return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    /** Renders page [index] [widthPx] wide on white (PDF pages have no background of their own). */
    suspend fun render(index: Int, widthPx: Int): Bitmap = withContext(pdfium) {
        val size = pages[index]
        val heightPx = (widthPx / size.aspect).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        // true = draw annotations (form fields, highlights) too
        doc.openPage(index)!!.use { page -> page.renderPageBitmap(bitmap, 0, 0, widthPx, heightPx, true, false) }
        bitmap
    }

    /** Where page [index] has content, from a thumbnail-size render; null when the page is blank. */
    suspend fun contentCrop(index: Int): PageCrop? {
        val probe = render(index, PROBE_WIDTH)
        return withContext(Dispatchers.Default) {
            val pixels = IntArray(probe.width * probe.height)
            probe.getPixels(pixels, 0, probe.width, 0, 0, probe.width, probe.height)
            val crop = PageCrop.ofContent(pixels, probe.width, probe.height)
            probe.recycle()
            crop
        }
    }

    /** [contentCrop] for showing page [index]: a short strip when it's blank, the whole page when it can't be measured. */
    suspend fun ownCrop(index: Int): PageCrop = try {
        contentCrop(index) ?: PageCrop.Blank
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        PageCrop.Full
    }

    /** One trim for the whole document, from a few pages spread over it, so pages keep the same scale. */
    suspend fun documentCrop(): PageCrop {
        val step = (pages.size - 1).toFloat() / (PROBED_PAGES - 1)
        val sample = if (pages.size <= PROBED_PAGES) pages.indices.toList() else List(PROBED_PAGES) { (it * step).toInt() }
        return sample.mapNotNull { contentCrop(it) }.reduceOrNull(PageCrop::union) ?: PageCrop.Full
    }

    suspend fun info(): Map<String, String> = withContext(pdfium) {
        val meta = runCatching { doc.getDocumentMeta() }.getOrNull()
        buildMap {
            put("Pages", pages.size.toString())
            meta?.title?.takeIf { it.isNotBlank() }?.let { put("Title", it) }
            meta?.author?.takeIf { it.isNotBlank() }?.let { put("Author", it) }
            meta?.producer?.takeIf { it.isNotBlank() }?.let { put("Producer", it) }
        }
    }

    /**
     * The document's own chapters, or none. Entries that lead to no page are left out. Read entry by entry because the
     * library's getTableOfContents never ends on a damaged outline whose entries point back at each other.
     */
    suspend fun contents(): List<ContentsEntry> = withContext(pdfium) {
        if (closed) return@withContext emptyList()
        val entries = mutableListOf<ContentsEntry>()
        val inner = PdfInternals.unlocked(doc)
        val native = inner.nativeFactory.getNativeDocument()
        val seen = HashSet<Long>()
        fun add(first: Long, level: Int) {
            var item = first
            while (item != 0L && seen.size < MAX_CONTENTS && seen.add(item)) {
                val title = native.getBookmarkTitle(item).orEmpty().trim()
                val page = native.getBookmarkDestIndex(inner.mNativeDocPtr, item)
                if (title.isNotEmpty() && page in pages.indices) entries += ContentsEntry(title, page.toInt(), level)
                if (level < MAX_CONTENTS_DEPTH) add(native.getFirstChildBookmark(inner.mNativeDocPtr, item), level + 1)
                item = native.getSiblingBookmark(inner.mNativeDocPtr, item)
            }
        }
        add(native.getFirstChildBookmark(inner.mNativeDocPtr, 0), 0)
        entries
    }

    /** Case-insensitive search over every page's text, in page order. Yields between pages so rendering stays responsive. */
    suspend fun search(query: String): List<PdfMatch> = withContext(pdfium) {
        val matches = mutableListOf<PdfMatch>()
        for (index in pages.indices) {
            yield()
            if (closed) break
            // A damaged page has no text to find; the others still do.
            runCatching { doc.openPage(index)?.use { page ->
                page.openTextPage().use { text ->
                    val count = text.textPageCountChars()
                    if (count <= 0) return@use
                    val content = SearchText(text.textPageGetText(0, count) ?: return@use)
                    val size = pages[index]
                    var from = content.find(query, 0)
                    while (from >= 0) {
                        val rects = (0 until text.textPageCountRects(content.start(from), content.length(from, query))).mapNotNull { r ->
                            text.textPageGetRect(r)?.let { pageRect ->
                                // Device mapping handles page rotation and crop-box offsets for us.
                                val device = page.mapRectToDevice(0, 0, size.width * 10, size.height * 10, 0, pageRect)
                                RectF(
                                    device.left / (size.width * 10f), device.top / (size.height * 10f),
                                    device.right / (size.width * 10f), device.bottom / (size.height * 10f),
                                )
                            }
                        }
                        matches += PdfMatch(index, rects)
                        from = content.find(query, from + 1)
                    }
                }
            } }
        }
        matches
    }

    /**
     * Writes a new PDF to [out] with only the pages [keep], in their old order. Text stays text, and a password stays.
     * Nothing of the other pages is left inside ([PdfLeftovers]). Returns false when that couldn't be checked for
     * pictures. Throws [IOException] when it can't be written, anything else = can't be done.
     */
    suspend fun copyPages(keep: Set<Int>, out: File): Boolean = withContext(pdfium) {
        val first = File(out.path + CacheCleaner.UNFINISHED)
        val plain = File(out.path + ".plain" + CacheCleaner.UNFINISHED)
        try {
            check(!closed) { "closed" }
            fd.dup().use { again ->
                core.newDocument(again, password).use { copy ->
                    for (page in copy.getPageCount() - 1 downTo 0) if (page !in keep) { ensureActive(); copy.deletePage(page) }
                    write(copy, first, PdfDocument.FPDF_NO_INCREMENTAL)
                    // What is left over can only be read without the encryption; the cuts then go into the encrypted file.
                    if (PdfLeftovers.isEncrypted(first)) write(copy, plain, PdfDocument.FPDF_REMOVE_SECURITY)
                }
            }
            val found = withContext(Dispatchers.IO) { // PDFium isn't needed for this, so pages can be drawn meanwhile
                PdfLeftovers.find(if (plain.exists()) plain else first) { ensureActive() }.also {
                    plain.delete()
                    PdfLeftovers.blank(first, it.cuts)
                }
            }
            reopen(first, password) { write(it, out, PdfDocument.FPDF_NO_INCREMENTAL) }
            reopen(out, password) { check(it.getPageCount() == keep.size) { "${it.getPageCount()} pages instead of ${keep.size}" } }
            !found.unchecked
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            first.delete()
            plain.delete()
        }
    }

    /** Closes on the PDFium thread without waiting (after any queued work), so it is safe to call from onDispose. */
    override fun close() {
        CoroutineScope(pdfium).launch {
            closed = true
            runCatching { doc.close() }
            runCatching { fd.close() }
        }
    }
}
