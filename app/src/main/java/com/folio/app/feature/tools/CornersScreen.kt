package com.folio.app.feature.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.scan.Corners
import com.folio.app.core.scan.Spot

/** Puts the four corners on the page in a photo. */
@Composable
internal fun CornersScreen(draft: CornersDraft, onChange: (Corners) -> Unit, onCancel: () -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onCancel)
    Scaffold(
        topBar = { FolioTopBar("Set the corners", onBack = onCancel) },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text("Drag each corner onto the page", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    PillButton("Whole photo", { onChange(Corners.whole) }, style = PillStyle.Outline, enabled = draft.corners != Corners.whole)
                    PillButton("Done", onDone, enabled = draft.photo != null)
                }
            }
        },
    ) { padding ->
        val photo = draft.photo
        if (photo == null) LoadingSkeleton(Modifier.padding(padding))
        else CornersArea(remember(photo) { photo.asImageBitmap() }, draft.corners, onChange, Modifier.fillMaxSize().padding(padding))
    }
}

private val REACH = 40.dp
private val LENS = 56.dp

@Composable
private fun CornersArea(photo: ImageBitmap, corners: Corners, onChange: (Corners) -> Unit, modifier: Modifier) {
    val now by rememberUpdatedState(corners)
    val change by rememberUpdatedState(onChange)
    var held by remember { mutableStateOf<Int?>(null) }
    // Clear of the sides of the screen, where a drag means Back.
    val insets = WindowInsets.systemGestures
    val margin = with(LocalDensity.current) {
        val direction = LocalLayoutDirection.current
        maxOf(insets.getLeft(this, direction), insets.getRight(this, direction), Spacing.lg.roundToPx()).toFloat()
    }
    val clear by rememberUpdatedState(margin)
    val reach = with(LocalDensity.current) { REACH.toPx() }
    val guarded = (0..3).fold(modifier) { m, i ->
        m.systemGestureExclusion { area -> Rect(at(now.all[i], place(photo, Size(area.size.width.toFloat(), area.size.height.toFloat()), clear)), reach) }
    }
    Canvas(
        guarded
            .semantics {
                contentDescription = "The photo with the page outlined. Drag the corners, or use Whole photo."
                customActions = listOf(
                    CustomAccessibilityAction("Move the left side in") { change(now.narrowed(left = 0.05f)); true },
                    CustomAccessibilityAction("Move the right side in") { change(now.narrowed(right = 0.05f)); true },
                    CustomAccessibilityAction("Move the top in") { change(now.narrowed(top = 0.05f)); true },
                    CustomAccessibilityAction("Move the bottom in") { change(now.narrowed(bottom = 0.05f)); true },
                )
            }
            .pointerInput(photo) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val shown = place(photo, Size(size.width.toFloat(), size.height.toFloat()), clear)
                    val index = (0..3).minBy { (at(now.all[it], shown) - down.position).getDistance() }
                    if ((at(now.all[index], shown) - down.position).getDistance() > reach) return@awaitEachGesture
                    held = index
                    // Kept apart from the finger, so the corner doesn't jump under it.
                    var spot = at(now.all[index], shown)
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                            spot += finger.positionChange()
                            finger.consume()
                            change(now.moved(index, Spot((spot.x - shown.left) / shown.width, (spot.y - shown.top) / shown.height)))
                        } while (finger.pressed)
                    } finally {
                        held = null
                    }
                }
            },
    ) {
        val shown = place(photo, size, margin)
        drawPhoto(photo, shown)
        val points = corners.all.map { at(it, shown) }
        val page = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
        val outside = Path().apply { fillType = PathFillType.EvenOdd; addRect(shown); addPath(page) }
        drawPath(outside, Color.Black.copy(alpha = 0.5f))
        outline(page, 2.dp.toPx())
        points.forEachIndexed { i, p ->
            drawCircle(Color.Black.copy(alpha = 0.5f), 12.dp.toPx(), p)
            drawCircle(Color.White, 11.dp.toPx(), p, style = Stroke((if (held == i) 4 else 2).dp.toPx()))
        }
        held?.let { lens(photo, shown, points[it], page) }
    }
}

private fun DrawScope.drawPhoto(photo: ImageBitmap, shown: Rect) = drawImage(
    photo, dstOffset = IntOffset(shown.left.toInt(), shown.top.toInt()),
    dstSize = IntSize(shown.width.toInt().coerceAtLeast(1), shown.height.toInt().coerceAtLeast(1)), filterQuality = FilterQuality.Medium,
)

/** White on a dark line, so it shows on any photo. */
private fun DrawScope.outline(page: Path, width: Float) {
    drawPath(page, Color.Black.copy(alpha = 0.5f), style = Stroke(width * 2))
    drawPath(page, Color.White, style = Stroke(width))
}

/** What is under the finger, twice as large, in the top corner the finger isn't near. */
private fun DrawScope.lens(photo: ImageBitmap, shown: Rect, corner: Offset, page: Path) {
    val radius = LENS.toPx()
    val edge = radius + Spacing.sm.toPx()
    val middle = Offset(if (corner.x < size.width / 2) size.width - edge else edge, edge)
    val circle = Path().apply { addOval(Rect(middle, radius)) }
    clipPath(circle) {
        drawRect(Color.Black, middle - Offset(radius, radius), Size(2 * radius, 2 * radius))
        val by = 2.5f
        val moved = Rect(middle + (shown.topLeft - corner) * by, Size(shown.width * by, shown.height * by))
        drawPhoto(photo, moved)
        val large = Path().apply {
            addPath(page)
            transform(Matrix().apply { translate(middle.x - corner.x * by, middle.y - corner.y * by); scale(by, by) })
        }
        outline(large, 2.dp.toPx())
    }
    drawCircle(Color.White, radius, middle, style = Stroke(2.dp.toPx()))
}

private fun at(spot: Spot, shown: Rect) = Offset(shown.left + spot.x * shown.width, shown.top + spot.y * shown.height)

private fun place(photo: ImageBitmap, room: Size, margin: Float): Rect {
    val scale = minOf((room.width - 2 * margin) / photo.width, (room.height - 2 * margin) / photo.height).coerceAtLeast(0f)
    val size = Size((photo.width * scale).coerceAtLeast(1f), (photo.height * scale).coerceAtLeast(1f))
    return Rect(Offset((room.width - size.width) / 2, (room.height - size.height) / 2), size)
}
