package com.folio.app.feature.tools

import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.folio.app.core.fill.FieldKind
import com.folio.app.core.fill.FormField
import com.folio.app.core.fill.ItemPainter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_ZOOM = 5f

/** Marks form boxes and the selected item. The paper is white in both themes, so this is not a theme colour. */
private val PaperBlue = Color(0xFF2563EB)

/** How the page sits in its area: [fit] pixels per point at zoom 1, its top-left corner at [origin]. */
private data class Placement(val fit: Float, val origin: Offset, val areaW: Float, val areaH: Float)

/**
 * One page with the user's additions on top. Two fingers zoom and move the page; one finger moves an item, or the
 * page when zoomed in; a tap is passed on in page points with what it hit.
 */
@Composable
internal fun FillPage(
    state: FillSignState,
    painter: ItemPainter,
    render: suspend (page: Int, width: Int) -> Bitmap?,
    onTap: (x: Float, y: Float, item: Long?, field: FormField?) -> Unit,
    onBeginMove: (Long) -> Unit,
    onMove: (id: Long, x: Float, y: Float) -> Unit,
    onEndMove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val g = state.pages[state.page]
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop
    val highlight = PaperBlue
    BoxWithConstraints(
        modifier
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .semantics { contentDescription = "Page ${state.page + 1} of ${state.pages.size}" },
    ) {
        val areaW = constraints.maxWidth.toFloat()
        val areaH = constraints.maxHeight.toFloat()
        val pad = with(density) { 12.dp.toPx() }
        val fit = max(0.01f, min((areaW - 2 * pad) / g.shownWidth, (areaH - 2 * pad) / g.shownHeight)) // pixels per point
        val pageW = g.shownWidth * fit
        val pageH = g.shownHeight * fit
        val origin = Offset((areaW - pageW) / 2, (areaH - pageH) / 2)
        var zoom by remember(state.page) { mutableFloatStateOf(1f) }
        var pan by remember(state.page) { mutableStateOf(Offset.Zero) }
        val current by rememberUpdatedState(state)
        // Read through state, so a gesture that started before the page area changed size keeps going with the new sizes.
        val now by rememberUpdatedState(Placement(fit, origin, areaW, areaH))

        fun clampPan(p: Offset, z: Float) = Offset(p.x.coerceIn(min(0f, now.areaW - now.areaW * z), 0f), p.y.coerceIn(min(0f, now.areaH - now.areaH * z), 0f))
        fun toPage(p: Offset) = ((p - pan) / zoom - now.origin) / now.fit
        fun hitItem(point: Offset): Long? {
            val s = current
            val reach = with(density) { 16.dp.toPx() } / (now.fit * zoom)
            val onPage = s.draft.items.filter { it.page == s.page }
            // The selected item first, then the top-most.
            return (onPage.filter { it.id == s.selected } + onPage.reversed()).firstOrNull { item ->
                val b = painter.bounds(item)
                point.x in b.x - reach..b.right + reach && point.y in b.y - reach..b.bottom + reach
            }?.id
        }
        fun hitField(point: Offset): FormField? = current.fields.lastOrNull { it.page == current.page && (point.x to point.y) in it.box }

        val width = (pageW * 2).roundToInt().coerceIn(1, 2400) // sharp up to twice the size
        val bitmap by produceState<Bitmap?>(null, state.page, width) { value = render(state.page, width) }

        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
                transformOrigin = TransformOrigin(0f, 0f)
            },
        ) {
            Box(
                Modifier
                    .offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                    .size(with(density) { pageW.toDp() }, with(density) { pageH.toDp() })
                    .background(Color.White),
            ) {
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            }
        }

        val boxPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
        val clear = remember { Paint().apply { color = android.graphics.Color.WHITE } }
        // Drawn without the layer's scaling, so text and lines stay sharp when zoomed in.
        Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { c ->
                val n = c.nativeCanvas
                val scale = fit * zoom
                n.save()
                n.translate(pan.x + origin.x * zoom, pan.y + origin.y * zoom)
                n.scale(scale, scale)
                val hairline = 1.5f / scale
                for (field in state.fields) {
                    if (field.page != state.page || field.readOnly) continue
                    val b = field.box
                    boxPaint.style = Paint.Style.FILL
                    boxPaint.color = highlight.copy(alpha = 0.10f).toArgb()
                    boxPaint.pathEffect = null
                    n.drawRect(b.x, b.y, b.right, b.bottom, boxPaint)
                    val mine = state.draft.fields[field.name]
                    if (mine != null) {
                        n.drawRect(b.x, b.y, b.right, b.bottom, clear) // covers what the PDF had there
                        when (field.kind) {
                            FieldKind.Text -> painter.drawFieldText(n, field, mine, state.draft.pen)
                            FieldKind.Choice -> painter.drawFieldText(n, field, field.shown(mine), state.draft.pen)
                            FieldKind.Check, FieldKind.Radio -> if (field.isOn(mine)) painter.drawFieldTick(n, field, state.draft.pen)
                            FieldKind.Signature -> Unit
                        }
                    }
                    boxPaint.style = Paint.Style.STROKE
                    boxPaint.strokeWidth = hairline
                    boxPaint.color = highlight.copy(alpha = 0.55f).toArgb()
                    n.drawRect(b.x, b.y, b.right, b.bottom, boxPaint)
                }
                for (item in state.draft.items) if (item.page == state.page) painter.draw(n, item, state.draft.pen)
                state.draft.item(state.selected)?.takeIf { it.page == state.page }?.let { item ->
                    val b = painter.bounds(item)
                    val gap = 3f / fit
                    boxPaint.style = Paint.Style.STROKE
                    boxPaint.strokeWidth = 2f / scale
                    boxPaint.color = highlight.toArgb()
                    boxPaint.pathEffect = DashPathEffect(floatArrayOf(6f / scale, 4f / scale), 0f)
                    n.drawRect(b.x - gap, b.y - gap, b.right + gap, b.bottom + gap, boxPaint)
                    boxPaint.pathEffect = null
                }
                n.restore()
            }
        }

        // Gestures go on top of everything.
        Box(
            Modifier.fillMaxSize().pointerInput(state.page) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = toPage(down.position)
                    val item = hitItem(start)
                    val itemStart = current.draft.item(item)?.let { Offset(it.x, it.y) }
                    var moved = Offset.Zero
                    var dragging = false
                    var zoomed = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) break
                        if (pressed >= 2) {
                            if (dragging && item != null) { onEndMove(); dragging = false }
                            zoomed = true
                            val centroid = event.calculateCentroid()
                            val newZoom = (zoom * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                            pan = clampPan(centroid - (centroid - pan) * (newZoom / zoom) + event.calculatePan(), newZoom)
                            zoom = newZoom
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        if (zoomed) continue // lifting one of two fingers shouldn't start a drag
                        val change = event.changes.first { it.pressed }
                        moved += change.positionChange()
                        if (!dragging && moved.getDistance() > slop) {
                            dragging = true
                            if (item != null) onBeginMove(item)
                        }
                        if (dragging) {
                            if (item != null && itemStart != null) {
                                val d = moved / (now.fit * zoom)
                                onMove(item, itemStart.x + d.x, itemStart.y + d.y)
                            } else if (zoom > 1f) {
                                pan = clampPan(pan + change.positionChange(), zoom)
                            }
                            change.consume()
                        }
                    }
                    if (dragging && item != null) onEndMove()
                    if (!dragging && !zoomed) onTap(start.x, start.y, item, hitField(start))
                }
            },
        )
    }
}
