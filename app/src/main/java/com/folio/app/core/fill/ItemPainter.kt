package com.folio.app.core.fill

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil

/**
 * Not for two threads at once: saving uses a painter of its own.
 *
 * Draws what the user adds, on screen and into the saved PDF with the same code, so the PDF looks like the screen.
 * The canvas is in page points (scale it for the screen). Android lays out the text, so Hindi and every other script
 * Android can show come out right.
 */
class ItemPainter(private val photos: (String) -> Bitmap?) {
    /** Whether every picture [items] need is there; a signature from a photo can be forgotten in Settings meanwhile. */
    fun canDraw(items: List<FillItem>): Boolean = items.all { it !is SignItem || it.signature !is PhotoSignature || photos(it.signature.file) != null }

    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.SANS_SERIF }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val layouts = HashMap<Pair<String, Float>, StaticLayout>()
    private val tints = HashMap<Pair<String, Pen>, Bitmap>()

    fun draw(canvas: Canvas, item: FillItem, pen: Pen) {
        when (item) {
            is TextItem -> {
                val layout = layout(item.text, item.size, pen)
                canvas.save()
                canvas.translate(item.x, item.y)
                layout.draw(canvas)
                canvas.restore()
            }
            is TickItem -> {
                line.color = pen.argb.toInt()
                line.strokeWidth = item.size * 0.13f
                canvas.drawPath(tick(item.x, item.y, item.size), line)
            }
            is SignItem -> drawSignature(canvas, item.signature, RectF(item.x, item.y, item.x + item.width, item.y + item.height), pen)
        }
    }

    /** Where [item] is drawn, in page points. */
    fun bounds(item: FillItem): Box = when (item) {
        is TextItem -> layout(item.text, item.size, Pen.Black).let { Box(item.x, item.y, it.width.toFloat(), it.height.toFloat()) }
        is TickItem -> Box(item.x, item.y, item.size, item.size)
        is SignItem -> Box(item.x, item.y, item.width, item.height)
    }

    fun drawSignature(canvas: Canvas, signature: Signature, into: RectF, pen: Pen) {
        when (signature) {
            is InkSignature -> {
                val w = into.width()
                line.color = pen.argb.toInt()
                line.strokeWidth = signature.stroke * w
                for (s in signature.strokes) canvas.drawPath(inkPath(s, into.left, into.top, w), line)
            }
            is PhotoSignature -> canvas.drawBitmap(tinted(signature.file, pen) ?: return, null, into, picture)
        }
    }

    /** A value typed into a form box, drawn over the box: on screen, and in the PDF when the box's font can't write it. */
    fun drawFieldText(canvas: Canvas, field: FormField, value: String, pen: Pen) {
        val size = FormField.textSize(field.fontSize, field.box, field.multiline)
        val pad = 2f
        val width = (field.box.width - 2 * pad).coerceAtLeast(1f)
        val layout = layout(if (field.multiline) value else value.replace('\n', ' '), size, pen, width, wrap = field.multiline)
        canvas.save()
        canvas.clipRect(field.box.x, field.box.y, field.box.right, field.box.bottom)
        val top = if (field.multiline) field.box.y + pad else field.box.y + (field.box.height - layout.height) / 2
        canvas.translate(field.box.x + pad, top)
        layout.draw(canvas)
        canvas.restore()
    }

    /** A tick in a form's check box or radio button. */
    fun drawFieldTick(canvas: Canvas, field: FormField, pen: Pen) {
        val s = minOf(field.box.width, field.box.height)
        line.color = pen.argb.toInt()
        line.strokeWidth = s * 0.13f
        canvas.drawPath(tick(field.box.x + (field.box.width - s) / 2, field.box.y + (field.box.height - s) / 2, s), line)
    }

    /**
     * The photo's ink in the pen's colour. The ink is kept in the alpha channel; it is coloured into a new picture
     * rather than with a colour filter, which a PDF may not keep.
     */
    private fun tinted(file: String, pen: Pen): Bitmap? = tints[file to pen] ?: photos(file)?.let { source ->
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(source, 0f, 0f, Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(pen.argb.toInt(), android.graphics.PorterDuff.Mode.SRC_IN) })
        if (tints.size > 6) tints.clear()
        tints[file to pen] = out
        out
    }

    private fun layout(value: String, size: Float, pen: Pen, width: Float? = null, wrap: Boolean = false): StaticLayout {
        text.textSize = size
        text.color = pen.argb.toInt()
        if (width == null) layouts[value to size]?.let { it.paint.color = text.color; return it }
        val lines = value.split('\n')
        val natural = ceil(lines.maxOf { StaticLayout.getDesiredWidth(it, text) }).toInt().coerceAtLeast(1)
        val w = if (width != null && wrap) width.toInt().coerceAtLeast(1) else natural
        val made = StaticLayout.Builder.obtain(value, 0, value.length, TextPaint(text), w)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
        if (width == null) {
            if (layouts.size > 200) layouts.clear()
            layouts[value to size] = made
        }
        return made
    }

    private fun tick(x: Float, y: Float, s: Float) = Path().apply {
        moveTo(x + 0.15f * s, y + 0.55f * s)
        lineTo(x + 0.4f * s, y + 0.8f * s)
        lineTo(x + 0.88f * s, y + 0.18f * s)
    }

    private fun inkPath(points: List<Float>, left: Float, top: Float, scale: Float) = Path().apply {
        fun px(i: Int) = left + points[i] * scale
        fun py(i: Int) = top + points[i + 1] * scale
        moveTo(px(0), py(0))
        if (points.size <= 4) { lineTo(px(points.size - 2) + 0.01f, py(points.size - 2)); return@apply }
        // Smooth curves through the middle of each step, so a fast stroke doesn't look like a chain of lines.
        var i = 2
        while (i < points.size - 2) {
            val mx = (px(i) + px(i + 2)) / 2; val my = (py(i) + py(i + 2)) / 2
            quadTo(px(i), py(i), mx, my)
            i += 2
        }
        lineTo(px(points.size - 2), py(points.size - 2))
    }
}
