package com.folio.app.feature.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.folio.app.R
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.image.CropHandle
import com.folio.app.core.image.PictureEdit

/** Crops and turns one picture. Nothing is made here; the resize tool does that with its other choices. */
@Composable
internal fun CropScreen(
    crop: CropDraft,
    onChange: (PictureEdit) -> Unit,
    onShape: (CropShape) -> Unit,
    onTurn: () -> Unit,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    // On a phone on its side height is scarce, so the shapes go next to the buttons and the picture gets theirs.
    val low = LocalConfiguration.current.screenHeightDp < 480
    val shapes: @Composable (Modifier) -> Unit = { modifier ->
        FilterChipsRow(CropShape.entries.map { it.label }, crop.shape.ordinal, { onShape(CropShape.entries[it]) }, modifier, if (low) PaddingValues(0.dp) else PaddingValues(horizontal = Spacing.screen))
    }
    Scaffold(
        topBar = {
            FolioTopBar("Crop and rotate", onBack = onCancel) {
                if (crop.picture != null) IconAction(R.drawable.ic_rotate, "Rotate", onTurn)
            }
        },
        bottomBar = { if (crop.picture != null) DoneBar(crop, onReset, onDone, shapes.takeIf { low }) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (crop.picture == null) {
                LoadingSkeleton()
                return@Column
            }
            CropArea(crop, onChange, Modifier.weight(1f).fillMaxWidth())
            if (!low) shapes(Modifier.padding(vertical = Spacing.md))
        }
    }
}

private val TOUCH = 28.dp
private val SMALLEST = 56.dp

@Composable
private fun CropArea(crop: CropDraft, onChange: (PictureEdit) -> Unit, modifier: Modifier) {
    val picture = crop.picture ?: return
    val image = remember(picture) { picture.asImageBitmap() }
    val now by rememberUpdatedState(crop)
    val change by rememberUpdatedState(onChange)
    fun cut(left: Float = 0f, top: Float = 0f, right: Float = 0f, bottom: Float = 0f): Boolean {
        val e = crop.edit
        fun PictureEdit.pull(handle: CropHandle, x: Float, y: Float) = dragged(handle, x * e.width, y * e.height, null, 0.02f, 0.02f)
        onChange(e.pull(CropHandle.TopLeft, left, top).pull(CropHandle.BottomRight, -right, -bottom))
        return true
    }
    // Clear of the sides of the screen, where a drag means Back and would close the crop screen. How wide that is
    // depends on the phone and its settings.
    val insets = WindowInsets.systemGestures
    val margins = with(LocalDensity.current) {
        val direction = LocalLayoutDirection.current
        val side = maxOf(insets.getLeft(this, direction), insets.getRight(this, direction), Spacing.lg.roundToPx())
        Size(side + Spacing.sm.toPx(), Spacing.lg.toPx())
    }
    val clear by rememberUpdatedState(margins)
    var look by remember { mutableStateOf(Look()) }
    LaunchedEffect(crop.edit.turns, crop.shape, crop.edit == PictureEdit()) { look = Look() } // the frame has gone somewhere else
    // The canvas itself reaches the sides, so a finger that lands a little outside the frame still holds it.
    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().handlesBeforeBack(crop, margins, look)
                .semantics {
                    contentDescription = "Crop frame. Drag the corners or edges, pinch to zoom."
                    if (crop.shape == CropShape.Free) customActions = listOf(
                        CustomAccessibilityAction("Cut a tenth off the left") { cut(left = 0.1f) },
                        CustomAccessibilityAction("Cut a tenth off the right") { cut(right = 0.1f) },
                        CustomAccessibilityAction("Cut a tenth off the top") { cut(top = 0.1f) },
                        CustomAccessibilityAction("Cut a tenth off the bottom") { cut(bottom = 0.1f) },
                    ) else {
                        fun pull(label: String, handle: CropHandle, x: Float, y: Float) = CustomAccessibilityAction(label) { onChange(crop.edit.dragged(handle, x, y, crop.ratio, 0.05f, 0.05f)); true }
                        customActions = listOf(
                            pull("Move left", CropHandle.Inside, -0.1f, 0f), pull("Move right", CropHandle.Inside, 0.1f, 0f),
                            pull("Move up", CropHandle.Inside, 0f, -0.1f), pull("Move down", CropHandle.Inside, 0f, 0.1f),
                            pull("Smaller", CropHandle.BottomRight, -0.1f, -0.1f), pull("Larger", CropHandle.BottomRight, 0.1f, 0.1f),
                        )
                    }
                }
                .clipToBounds()
                .pointerInput(Unit) {
                    val room = { Size(size.width.toFloat(), size.height.toFloat()) }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = now
                        val handle = handleAt(down.position, frame(place(start, room(), clear, look), start.edit), TOUCH.toPx(), edges = start.shape == CropShape.Free)
                        var pulled = Offset.Zero
                        var dragging = false
                        var looking = false // once a second finger is down, this touch is for looking only
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) {
                                looking = true
                                look = look.moved(event.calculateCentroid(useCurrent = false), event.calculatePan(), event.calculateZoom(), place(now, room(), clear, Look()), room(), clear)
                                event.changes.forEach { it.consume() }
                            } else if (!looking && handle != null) {
                                pulled += event.calculatePan()
                                if (pulled.getDistance() > viewConfiguration.touchSlop) dragging = true
                                // Rotate or a shape can be tapped with another finger meanwhile; then this drag is over.
                                if (dragging && now.edit.turns == start.edit.turns && now.shape == start.shape) {
                                    // From where the drag began, so a finger that goes too far has to come all the way back.
                                    val shown = place(now, room(), clear, look)
                                    change(start.edit.dragged(handle, pulled.x / shown.width, pulled.y / shown.height, start.ratio, smallest(SMALLEST.toPx(), shown.width, now.turnedWidth), smallest(SMALLEST.toPx(), shown.height, now.turnedHeight)))
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val shown = place(crop, size, margins, look)
            val turns = crop.edit.turns
            rotate(90f * turns, shown.center) {
                val flat = if (turns % 2 == 0) shown.size else Size(shown.height, shown.width)
                drawImage(
                    image,
                    dstOffset = IntOffset((shown.center.x - flat.width / 2).toInt(), (shown.center.y - flat.height / 2).toInt()),
                    dstSize = IntSize(flat.width.toInt().coerceAtLeast(1), flat.height.toInt().coerceAtLeast(1)),
                    filterQuality = FilterQuality.Medium,
                )
            }
            drawFrame(shown, frame(shown, crop.edit), edges = crop.shape == CropShape.Free)
        }
    }
}

/** A finger that misses a handle by a little, towards the side of the screen, must not go Back either. */
@Composable
private fun Modifier.handlesBeforeBack(crop: CropDraft, margins: Size, look: Look): Modifier {
    val reach = with(LocalDensity.current) { TOUCH.toPx() }
    // Android allows 200 dp for each side of the screen, which is enough for three handles but not for the whole frame.
    return listOf(CropHandle.TopLeft, CropHandle.Left, CropHandle.BottomLeft, CropHandle.TopRight, CropHandle.Right, CropHandle.BottomRight).fold(this) { modifier, handle ->
        modifier.systemGestureExclusion { area ->
            val frame = frame(place(crop, Size(area.size.width.toFloat(), area.size.height.toFloat()), margins, look), crop.edit)
            val at = Offset(if (handle.x < 0) frame.left else frame.right, if (handle.y < 0) frame.top else if (handle.y > 0) frame.bottom else frame.center.y)
            Rect(at, reach)
        }
    }
}

/** The smallest frame side: big enough to hold, unless the picture itself is narrow, and at least a pixel of it. */
private fun smallest(touch: Float, shown: Float, pixels: Int): Float = maxOf((touch / shown).coerceAtMost(0.2f), 1f / pixels.coerceAtLeast(1)).coerceAtMost(1f)

/** How the picture is looked at: [zoom] times its fitted size, and moved by [shift]. Has no say in the crop. */
internal data class Look(val zoom: Float = 1f, val shift: Offset = Offset.Zero) {
    /** After a pinch around [centroid]. [fitted] is where the picture is drawn at zoom 1. It can't be moved out of sight. */
    fun moved(centroid: Offset, pan: Offset, by: Float, fitted: Rect, room: Size, margins: Size): Look {
        val width = (room.width - 2 * margins.width).coerceAtLeast(1f)
        val height = (room.height - 2 * margins.height).coerceAtLeast(1f)
        // A long screenshot is a thin strip at first, and has to fill the screen to be read.
        val next = (zoom * by).coerceIn(1f, maxOf(8f, 1.5f * width / fitted.width, 1.5f * height / fitted.height))
        val fromCentre = centroid - fitted.center
        val moved = (shift - fromCentre) * (next / zoom) + fromCentre + pan
        val x = ((fitted.width * next - width) / 2).coerceAtLeast(0f)
        val y = ((fitted.height * next - height) / 2).coerceAtLeast(0f)
        return Look(next, Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y)))
    }
}

/** Where the turned picture is drawn: in the middle of [room], with at least [margins] around it, until [look] changes that. */
private fun place(crop: CropDraft, room: Size, margins: Size, look: Look): Rect {
    val scale = minOf((room.width - 2 * margins.width) / crop.turnedWidth, (room.height - 2 * margins.height) / crop.turnedHeight).coerceAtLeast(0f) * look.zoom
    val size = Size((crop.turnedWidth * scale).coerceAtLeast(1f), (crop.turnedHeight * scale).coerceAtLeast(1f))
    return Rect(Offset((room.width - size.width) / 2, (room.height - size.height) / 2) + look.shift, size)
}

private fun frame(shown: Rect, edit: PictureEdit) = Rect(
    shown.left + edit.left * shown.width, shown.top + edit.top * shown.height,
    shown.left + edit.right * shown.width, shown.top + edit.bottom * shown.height,
)

/** The nearest corner within reach, then the nearest edge, then the inside. */
internal fun handleAt(at: Offset, frame: Rect, reach: Float, edges: Boolean): CropHandle? {
    fun distance(handle: CropHandle): Float {
        val x = if (handle.x < 0) frame.left else if (handle.x > 0) frame.right else at.x.coerceIn(frame.left, frame.right)
        val y = if (handle.y < 0) frame.top else if (handle.y > 0) frame.bottom else at.y.coerceIn(frame.top, frame.bottom)
        return (Offset(x, y) - at).getDistance()
    }
    fun nearest(handles: List<CropHandle>) = handles.minBy(::distance).takeIf { distance(it) <= reach }
    val (corners, others) = CropHandle.entries.filter { it != CropHandle.Inside }.partition { it.corner }
    return nearest(corners) ?: (if (edges) nearest(others) else null) ?: CropHandle.Inside.takeIf { frame.contains(at) }
}

private fun DrawScope.drawFrame(shown: Rect, frame: Rect, edges: Boolean) {
    val shade = Color.Black.copy(alpha = 0.6f)
    drawRect(shade, shown.topLeft, Size(shown.width, frame.top - shown.top))
    drawRect(shade, Offset(shown.left, frame.bottom), Size(shown.width, shown.bottom - frame.bottom))
    drawRect(shade, Offset(shown.left, frame.top), Size(frame.left - shown.left, frame.height))
    drawRect(shade, Offset(frame.right, frame.top), Size(shown.right - frame.right, frame.height))
    // White on a dark line, so the frame shows on any picture.
    fun line(from: Offset, to: Offset, width: Float) {
        drawLine(Color.Black.copy(alpha = 0.5f), from, to, width + 2.dp.toPx(), StrokeCap.Square)
        drawLine(Color.White, from, to, width, StrokeCap.Square)
    }
    drawRect(Color.Black.copy(alpha = 0.5f), frame.topLeft, frame.size, style = Stroke(3.dp.toPx()))
    drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(1.dp.toPx()))
    for (third in 1..2) {
        val x = frame.left + frame.width * third / 3
        val y = frame.top + frame.height * third / 3
        drawLine(Color.White.copy(alpha = 0.4f), Offset(x, frame.top), Offset(x, frame.bottom), Spacing.hairline.toPx())
        drawLine(Color.White.copy(alpha = 0.4f), Offset(frame.left, y), Offset(frame.right, y), Spacing.hairline.toPx())
    }
    val arm = minOf(18.dp.toPx(), frame.width / 3, frame.height / 3)
    val thick = 3.dp.toPx()
    for (corner in listOf(frame.topLeft to Offset(1f, 1f), frame.topRight to Offset(-1f, 1f), frame.bottomLeft to Offset(1f, -1f), frame.bottomRight to Offset(-1f, -1f))) {
        val (at, inward) = corner
        line(at, at + Offset(arm * inward.x, 0f), thick)
        line(at, at + Offset(0f, arm * inward.y), thick)
    }
    if (edges) {
        for (at in listOf(frame.topCenter, frame.bottomCenter)) line(at - Offset(arm / 2, 0f), at + Offset(arm / 2, 0f), thick)
        for (at in listOf(frame.centerLeft, frame.centerRight)) line(at - Offset(0f, arm / 2), at + Offset(0f, arm / 2), thick)
    }
}

@Composable
private fun DoneBar(crop: CropDraft, onReset: () -> Unit, onDone: () -> Unit, shapes: (@Composable (Modifier) -> Unit)?) {
    val (width, height) = crop.edit.size(crop.width, crop.height)
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Column(if (shapes == null) Modifier.weight(1f) else Modifier) {
                Text("$width × $height px", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text("Pinch to zoom in", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            shapes?.invoke(Modifier.weight(1f).padding(horizontal = Spacing.sm))
            PillButton("Reset", onReset, style = PillStyle.Outline, enabled = crop.edit != PictureEdit() || crop.shape != CropShape.Free)
            PillButton("Done", onDone)
        }
    }
}
