package com.folio.app.core.fill

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Something the user puts on a page. Places and sizes are in PDF points on the page as it is shown (its rotation
 * applied), from the top-left corner, so they don't depend on the zoom or the phone.
 */
@Serializable
sealed interface FillItem {
    val id: Long
    val page: Int
    val x: Float
    val y: Float
    fun movedTo(x: Float, y: Float): FillItem

    /** Bigger or smaller by [factor], within sensible limits. */
    fun scaled(factor: Float): FillItem
}

@Serializable
@SerialName("text")
data class TextItem(
    override val id: Long,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    val text: String,
    val size: Float = DEFAULT_SIZE,
) : FillItem {
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun scaled(factor: Float) = copy(size = (size * factor).coerceIn(MIN_SIZE, MAX_SIZE))

    companion object {
        const val DEFAULT_SIZE = 11f
        const val MIN_SIZE = 5f
        const val MAX_SIZE = 72f
        const val MAX_LENGTH = 2_000
    }
}

@Serializable
@SerialName("tick")
data class TickItem(
    override val id: Long,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    val size: Float = DEFAULT_SIZE,
) : FillItem {
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun scaled(factor: Float) = copy(size = (size * factor).coerceIn(MIN_SIZE, MAX_SIZE))

    companion object {
        const val DEFAULT_SIZE = 12f
        const val MIN_SIZE = 5f
        const val MAX_SIZE = 72f
    }
}

@Serializable
@SerialName("sign")
data class SignItem(
    override val id: Long,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    val width: Float,
    val signature: Signature,
) : FillItem {
    val height: Float get() = width * signature.aspect
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun scaled(factor: Float) = copy(width = (width * factor).coerceIn(MIN_WIDTH, MAX_WIDTH))

    companion object {
        const val DEFAULT_WIDTH = 120f
        const val MIN_WIDTH = 24f
        const val MAX_WIDTH = 600f
    }
}

/** A signature, as drawn or from a photo. [aspect] is its height divided by its width. */
@Serializable
sealed interface Signature {
    val aspect: Float
}

/**
 * Drawn with a finger. Each stroke is x, y pairs, where x runs from 0 to 1 across the signature and y from 0 to
 * [aspect] down it. [stroke] is the line width as a part of the signature's width.
 */
@Serializable
@SerialName("ink")
data class InkSignature(val strokes: List<List<Float>>, override val aspect: Float, val stroke: Float) : Signature

/** A picture of a signature on paper with the paper taken away, kept as a PNG under files/signature. */
@Serializable
@SerialName("photo")
data class PhotoSignature(val file: String, override val aspect: Float) : Signature

/** The colour of everything the user adds. Blue is usual for signatures in India. */
@Serializable
enum class Pen(val argb: Long, val label: String) {
    Black(0xFF111111, "Black"),
    Blue(0xFF1A3DA8, "Blue"),
}

/**
 * All the user's changes to one PDF: what they put on pages, what they typed into its form, and the pen. [fields]
 * holds only the boxes they changed, by full field name.
 */
@Serializable
data class FillDraft(
    val items: List<FillItem> = emptyList(),
    val fields: Map<String, String> = emptyMap(),
    val pen: Pen = Pen.Black,
    val nextId: Long = 1,
) {
    val isEmpty: Boolean get() = items.isEmpty() && fields.isEmpty()

    fun add(make: (id: Long) -> FillItem): FillDraft = copy(items = items + make(nextId), nextId = nextId + 1)
    fun replace(item: FillItem): FillDraft = copy(items = items.map { if (it.id == item.id) item else it })
    fun remove(id: Long): FillDraft = copy(items = items.filterNot { it.id == id })
    fun field(name: String, value: String): FillDraft = copy(fields = fields + (name to value))
    fun item(id: Long?): FillItem? = items.firstOrNull { it.id == id }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when [text] isn't a draft, for example one from an older Folio. */
        fun fromJson(text: String): FillDraft? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** Keeps the steps back, for Undo. */
class DraftHistory(private val limit: Int = 50) {
    private val past = ArrayDeque<FillDraft>()
    val canUndo: Boolean get() = past.isNotEmpty()

    /** Call with the draft as it was before a change. */
    fun push(before: FillDraft) {
        past.addLast(before)
        while (past.size > limit) past.removeFirst()
    }

    fun undo(): FillDraft? = past.removeLastOrNull()
    fun clear() = past.clear()
}
