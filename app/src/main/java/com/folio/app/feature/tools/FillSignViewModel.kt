package com.folio.app.feature.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.folio.app.AppContainer
import com.folio.app.core.files.FileSaver
import com.folio.app.core.files.LocalCopies
import com.folio.app.core.files.SaveResult
import com.folio.app.core.files.Sharing
import com.folio.app.core.files.ToolOutput
import com.folio.app.core.fill.DateText
import com.folio.app.core.fill.DraftHistory
import com.folio.app.core.fill.FieldKind
import com.folio.app.core.fill.FillDraft
import com.folio.app.core.fill.FillItem
import com.folio.app.core.fill.FormField
import com.folio.app.core.fill.ItemPainter
import com.folio.app.core.fill.PageGeometry
import com.folio.app.core.fill.Pen
import com.folio.app.core.fill.PdfForms
import com.folio.app.core.fill.PhotoSignature
import com.folio.app.core.fill.SignItem
import com.folio.app.core.fill.Signature
import com.folio.app.core.fill.TextItem
import com.folio.app.core.fill.TickItem
import com.folio.app.formats.pdf.PdfDocumentHandle
import com.folio.app.formats.pdf.PdfPasswords
import com.folio.app.navigation.FillSign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** What the next tap on the page puts there. */
enum class Placing { Text, Tick, Date, Sign }

/** A text to type for a spot that was tapped, or for an item or form box being changed. */
data class Typing(val page: Int = 0, val x: Float = 0f, val y: Float = 0f, val itemId: Long? = null, val field: String? = null, val text: String = "")

data class FillSignState(
    val uri: String? = null,
    val name: String = "",
    val loading: Boolean = false,
    val locked: Boolean = false,
    val wrongPassword: Boolean = false,
    val error: String? = null,
    val pages: List<PageGeometry> = emptyList(),
    val fields: List<FormField> = emptyList(),
    /** It has a digital signature, which saving changes makes invalid. */
    val signed: Boolean = false,
    val xfa: Boolean = false,
    val hasPassword: Boolean = false,
    val draft: FillDraft = FillDraft(),
    /** The draft as it was last saved or shared. */
    val kept: FillDraft? = null,
    val page: Int = 0,
    val placing: Placing? = null,
    /** The signature the next tap puts down, chosen before the tap. */
    val signature: Signature? = null,
    val selected: Long? = null,
    val typing: Typing? = null,
    val canUndo: Boolean = false,
    val working: Boolean = false,
    val message: String? = null,
    val savedUri: String? = null,
) {
    val ready: Boolean get() = pages.isNotEmpty()
    val unsaved: Boolean get() = !draft.isEmpty && draft != kept

    /** The value the user sees in form box [name]: theirs, or what the PDF had. */
    fun value(field: FormField): String = draft.fields[field.name] ?: field.value
}

/** Fill and sign: form boxes, text, ticks, dates and signatures on a copy of a PDF. The PDF itself is only read. */
class FillSignViewModel(private val container: AppContainer, private val handle: SavedStateHandle) : SavingViewModel(container.context) {
    companion object {
        const val MIME = "application/pdf"
        private const val URI = "pdf"
        private const val DRAFT = "draft"
        private const val PAGE = "page"
        private const val RENDER_BYTES = 48 * 1024 * 1024
        private const val TOO_LARGE = "This PDF is too large for this phone."
        private const val OVER_TEXT = "Some boxes can't hold this script, so the text is on the page over them."
    }

    private val context: Context = container.context
    private val signatures = container.signatures
    val painter = ItemPainter { signatures.picture(it) }
    private val folder = ResultFolder(context, "fill")
    private val work = File(context.cacheDir, "fill")
    private val _state = MutableStateFlow(FillSignState())
    val state: StateFlow<FillSignState> = _state
    private val history = DraftHistory()
    private var source: File? = null
    private var pdf: PdfDocumentHandle? = null
    private var loading: Job? = null
    private val renders = object : LruCache<Pair<Int, Int>, Bitmap>(RENDER_BYTES) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.allocationByteCount
    }

    init {
        PdfForms.init(context)
        val restored = handle.get<String>(DRAFT)?.let(FillDraft::fromJson)
        (handle.get<String>(URI) ?: handle.toRoute<FillSign>().uri)?.let { load(Uri.parse(it), restored ?: FillDraft(), handle.get<Int>(PAGE) ?: 0) }
        if (restored == null) scope.launch(Dispatchers.IO) { signatures.tidy(emptySet()) }
    }

    override fun onLeft() {
        pdf?.close()
        pdf = null
        renders.evictAll()
        folder.clear()
        dropSource()
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { signatures.tidy(emptySet()) } // photos nobody chose to keep
    }

    /** The copy of the PDF Folio worked on: it may be private, so it goes as soon as it isn't needed. */
    private fun dropSource() {
        val dir = source?.parentFile ?: return
        source = null
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { dir.deleteRecursively() }
    }

    fun choose(uri: Uri) {
        if (_state.value.working) return
        history.clear()
        if (uri.toString() != _state.value.uri) dropSource()
        handle[URI] = uri.toString()
        handle[DRAFT] = null
        load(uri, FillDraft(), 0)
    }

    fun unlock(password: String) {
        val s = _state.value
        PdfPasswords[s.uri ?: return] = password
        load(Uri.parse(s.uri), s.draft, s.page)
    }

    private fun load(uri: Uri, draft: FillDraft, page: Int) {
        loading?.cancel()
        loading = scope.launch {
            pdf?.close(); pdf = null
            renders.evictAll()
            _state.update { FillSignState(uri = uri.toString(), loading = true, draft = draft, page = page) }
            val password = PdfPasswords[uri.toString()]
            try {
                val (name, copy) = withContext(Dispatchers.IO) {
                    val name = nameAndSize(context, uri).first
                    val dir = File(work, LocalCopies.keyHash(uri.toString())).apply { mkdirs() }
                    val copy = File(dir, "source.pdf")
                    if (copy != source || !copy.exists()) context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                    name to copy
                }
                source = copy
                _state.update { it.copy(name = name) }
                val info = withContext(Dispatchers.IO) { PdfForms.read(copy, password, File(work, "temp")) }
                pdf = PdfDocumentHandle.open(context, Uri.fromFile(copy), password)
                _state.update {
                    it.copy(
                        loading = false, locked = false, wrongPassword = false, hasPassword = password != null,
                        pages = info.pages, fields = info.fields, signed = info.signed, xfa = info.xfa,
                        page = page.coerceIn(0, info.pages.size - 1), kept = if (draft.isEmpty) draft else null, canUndo = history.canUndo,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfForms.WrongPassword) {
                if (e.given) PdfPasswords.forget(uri.toString())
                _state.update { it.copy(loading = false, locked = true, wrongPassword = e.given) }
            } catch (e: PdfDocumentHandle.NeedsPassword) {
                if (e.wrongPassword) PdfPasswords.forget(uri.toString())
                _state.update { it.copy(loading = false, locked = true, wrongPassword = e.wrongPassword) }
            } catch (_: OutOfMemoryError) {
                _state.update { it.copy(loading = false, error = TOO_LARGE) }
            } catch (_: Throwable) {
                _state.update { it.copy(loading = false, error = "Folio couldn't read this PDF. It may be damaged, moved or deleted.") }
            }
        }
    }

    /** Page [page] drawn [width] pixels wide, or null when it can't be. */
    suspend fun render(page: Int, width: Int): Bitmap? {
        renders[page to width]?.let { return it }
        val source = pdf ?: return null
        return try {
            source.render(page, width).also { if (source === pdf) renders.put(page to width, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    fun showPage(page: Int) {
        val s = _state.value
        if (page !in s.pages.indices) return
        handle[PAGE] = page
        _state.update { it.copy(page = page, selected = null) }
    }

    private fun change(make: (FillDraft) -> FillDraft, select: (FillDraft) -> Long? = { _state.value.selected }) {
        val before = _state.value.draft
        val after = make(before)
        if (after == before) return
        history.push(before)
        handle[DRAFT] = after.toJson()
        _state.update { it.copy(draft = after, selected = select(after), canUndo = true) }
    }

    fun undo() {
        val previous = history.undo() ?: return
        handle[DRAFT] = previous.toJson()
        _state.update { s -> s.copy(draft = previous, selected = s.selected?.takeIf { id -> previous.item(id) != null }, canUndo = history.canUndo) }
    }

    fun startPlacing(what: Placing, signature: Signature? = null) =
        _state.update { it.copy(placing = what, signature = signature ?: it.signature.takeIf { what == Placing.Sign }, selected = null) }

    fun stopPlacing() = _state.update { it.copy(placing = null) }

    /** A tap at [x], [y] (page points) on the shown page. */
    fun tap(x: Float, y: Float, hitItem: Long?, hitField: FormField?) {
        val s = _state.value
        val page = s.page
        when {
            s.placing != null -> place(s.placing, page, x, y, hitField)
            hitItem != null -> {
                val item = s.draft.item(hitItem)
                if (item is TextItem && s.selected == hitItem) _state.update { it.copy(typing = Typing(itemId = item.id, text = item.text)) }
                else _state.update { it.copy(selected = hitItem) }
            }
            hitField != null && !hitField.readOnly -> fieldTapped(hitField)
            else -> _state.update { it.copy(selected = null) }
        }
    }

    private fun place(what: Placing, page: Int, x: Float, y: Float, field: FormField?) {
        val g = _state.value.pages[page]
        fun at(w: Float, h: Float) = g.clamp(x - w / 2, y - h / 2, w, h)
        when (what) {
            Placing.Text -> _state.update { it.copy(typing = Typing(page, x, y - TextItem.DEFAULT_SIZE * 0.6f), placing = null) }
            Placing.Date -> {
                val text = DateText.of(LocalDate.now(), Locale.getDefault())
                val (px, py) = g.clamp(x, y - TextItem.DEFAULT_SIZE * 0.6f, painter.bounds(TextItem(0, page, 0f, 0f, text)).width, TextItem.DEFAULT_SIZE * 1.2f)
                change({ d -> d.add { TextItem(it, page, px, py, text) } }, { it.items.last().id })
                _state.update { it.copy(placing = null) }
            }
            Placing.Tick -> {
                val (px, py) = at(TickItem.DEFAULT_SIZE, TickItem.DEFAULT_SIZE)
                change({ d -> d.add { TickItem(it, page, px, py) } }, { null }) // the tool stays: forms have many boxes
            }
            Placing.Sign -> {
                val signature = _state.value.signature ?: return
                // In a form's own signature box, fill the box; elsewhere, a usual size.
                val box = field?.takeIf { it.kind == FieldKind.Signature }?.box
                // A tall scribble at the usual width could be taller than the page.
                val width = if (box != null) minOf(box.width, box.height / signature.aspect) else minOf(SignItem.DEFAULT_WIDTH, g.shownHeight * 0.4f / signature.aspect)
                val (px, py) = if (box != null) (box.x + (box.width - width) / 2) to (box.y + (box.height - width * signature.aspect) / 2)
                else at(width, width * signature.aspect)
                change({ d -> d.add { SignItem(it, page, px, py, width, signature) } }, { it.items.last().id })
                _state.update { it.copy(placing = null) }
            }
        }
    }

    private fun fieldTapped(field: FormField) {
        val s = _state.value
        when (field.kind) {
            FieldKind.Text -> _state.update { it.copy(typing = Typing(field = field.name, text = s.value(field)), selected = null) }
            FieldKind.Check -> setField(field.name, if (field.isOn(s.value(field))) FormField.OFF else field.onValue)
            FieldKind.Radio -> setField(field.name, field.onValue)
            FieldKind.Choice -> _state.update { it.copy(typing = Typing(field = field.name, text = s.value(field)), selected = null) }
            FieldKind.Signature -> _state.update { it.copy(selected = null) } // the screen offers to sign there
        }
    }

    fun setField(name: String, value: String) = change({ it.field(name, value) })

    /** What was typed for [typing]; blank removes a text item and adds nothing new. */
    fun typed(typing: Typing, text: String) {
        val choice = typing.field != null && _state.value.fields.any { it.name == typing.field && it.kind == FieldKind.Choice }
        val clean = if (choice) text else text.trimEnd().take(TextItem.MAX_LENGTH) // a list's stored value must stay exact
        _state.update { it.copy(typing = null) }
        when {
            typing.field != null -> setField(typing.field, clean)
            typing.itemId != null -> if (clean.isBlank()) delete(typing.itemId) else change({ d -> (d.item(typing.itemId) as? TextItem)?.let { d.replace(it.copy(text = clean)) } ?: d })
            clean.isNotBlank() -> {
                val g = _state.value.pages[typing.page]
                val bounds = painter.bounds(TextItem(0, typing.page, 0f, 0f, clean))
                val (px, py) = g.clamp(typing.x, typing.y, bounds.width, bounds.height)
                change({ d -> d.add { TextItem(it, typing.page, px, py, clean) } }, { it.items.last().id })
            }
        }
    }

    fun cancelTyping() = _state.update { it.copy(typing = null) }

    fun editSelected() {
        val item = _state.value.draft.item(_state.value.selected) as? TextItem ?: return
        _state.update { it.copy(typing = Typing(itemId = item.id, text = item.text)) }
    }

    /** Called once when a drag starts, so the whole drag is one step for Undo. */
    fun beginMove(id: Long) {
        history.push(_state.value.draft)
        _state.update { it.copy(selected = id, canUndo = true) }
    }

    /** Moves an item during a drag; [beginMove] has already kept the step for Undo. */
    fun moveTo(id: Long, x: Float, y: Float) {
        val s = _state.value
        val item = s.draft.item(id) ?: return
        val b = painter.bounds(item)
        val (px, py) = s.pages[item.page].clamp(x, y, b.width, b.height)
        val after = s.draft.replace(item.movedTo(px, py))
        _state.update { it.copy(draft = after) }
    }

    fun endMove() { handle[DRAFT] = _state.value.draft.toJson() }

    fun resize(factor: Float) {
        val s = _state.value
        val item = s.draft.item(s.selected) ?: return
        val bigger = item.scaled(factor)
        val b = painter.bounds(bigger)
        if (factor > 1f && (b.width > s.pages[item.page].shownWidth || b.height > s.pages[item.page].shownHeight)) return // as big as the page already
        val (px, py) = s.pages[item.page].clamp(bigger.x, bigger.y, b.width, b.height)
        change({ it.replace(bigger.movedTo(px, py)) })
    }

    fun delete(id: Long? = _state.value.selected) {
        if (id == null) return
        change({ it.remove(id) }, { null })
    }

    fun deselect() = _state.update { it.copy(selected = null) }

    fun setPen(pen: Pen) = change({ it.copy(pen = pen) })

    /** Keeps [signature] on this phone for next time, or forgets the one kept. */
    fun rememberSignature(signature: Signature?) = scope.launch(Dispatchers.IO) {
        if (signature == null) signatures.forget() else signatures.remember(signature)
    }

    suspend fun rememberedSignature(): Signature? = withContext(Dispatchers.IO) { signatures.remembered() }

    /** Takes a signature out of a photo of it. Null, with a message, when there is none to see. */
    suspend fun signatureFromPhoto(uri: Uri): PhotoSignature? = try {
        signatures.fromPhoto(context, uri).also { if (it == null) _state.update { s -> s.copy(message = "Folio couldn't find a signature in that photo. Use dark ink on plain paper, close up.") } }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        _state.update { it.copy(message = "Folio couldn't open that photo.") }
        null
    }

    fun outputName(): String = ToolOutput.name(LocalCopies.safeName(_state.value.name.ifBlank { "PDF" }), "filled", "pdf")

    /** What the last [make] couldn't do as asked. */
    private var written = PdfForms.Written(0, 0)

    /** What to tell the user about [written], or null. */
    private fun note(): String? = when {
        written.skipped > 0 -> "Folio couldn't change ${if (written.skipped == 1) "one box" else "${written.skipped} boxes"} of this form. Check the PDF."
        written.overText > 0 -> OVER_TEXT
        else -> null
    }

    /** Writes the filled-in PDF into Folio's cache. Null, with a message, when it can't. */
    private suspend fun make(): File? {
        loading?.join()
        if (_state.value.locked) { // passwords aren't kept, so it has to be typed again
            _state.update { it.copy(message = "Type the password to finish.", savedUri = null) }
            awaitUser(_state) { !it.loading && !it.locked } ?: return null
        }
        val s = _state.value
        val from = source ?: return null
        // Its own painter: the screen keeps drawing with the other one meanwhile.
        val painter = ItemPainter { signatures.picture(it) }
        if (!withContext(Dispatchers.IO) { painter.canDraw(s.draft.items) }) {
            _state.update { it.copy(message = "A signature from a photo is no longer on this phone. Delete it and sign again.", savedUri = null) }
            return null
        }
        folder.clear() // a new folder each time: a file another app was given is never overwritten
        val out = File(folder.dir, outputName())
        return try {
            written = withContext(Dispatchers.IO) { PdfForms.write(from, PdfPasswords[s.uri.orEmpty()], File(work, "temp"), s.draft, s.fields, painter, out) }
            out
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            _state.update { it.copy(message = TOO_LARGE, savedUri = null) }
            null
        } catch (_: Throwable) {
            _state.update { it.copy(message = if (context.cacheDir.usableSpace < 50L * 1024 * 1024) "There isn't enough free space for the new PDF." else "Folio couldn't make the new PDF.", savedUri = null) }
            null
        }
    }

    /** Saves where the user chose in the save dialog. */
    fun save(target: Uri) = launchSave {
        _state.update { it.copy(working = true) }
        val draft = _state.value.draft
        var made: File? = null
        val result = saveResult(container, target) { make()?.let { file -> made = file; { t, w -> FileSaver.overwrite(t, file, w) } } }
        val saved = result is SaveResult.Saved
        val message = if (made == null) null else if (saved && note() != null) "Saved. ${note()}" else result.message()
        _state.update { s ->
            s.copy(working = false, kept = if (saved) draft else s.kept, message = message ?: s.message, savedUri = target.toString().takeIf { saved })
        }
        message
    }

    fun share(activity: Context) = scope.launch {
        if (_state.value.working) return@launch
        _state.update { it.copy(working = true) }
        val draft = _state.value.draft
        val file = make()
        _state.update { it.copy(working = false, kept = if (file != null) draft else it.kept) }
        if (file != null) {
            note()?.let { n -> _state.update { it.copy(message = n) } }
            folder.keepShared()
            Sharing.share(activity, Uri.fromFile(file), MIME, file.name)
        }
    }

    fun messageShown() = _state.update { it.copy(message = null, savedUri = null) }
}
