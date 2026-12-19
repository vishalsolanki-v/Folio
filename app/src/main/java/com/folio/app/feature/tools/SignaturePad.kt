package com.folio.app.feature.tools

import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.fill.InkShape
import com.folio.app.core.fill.InkSignature
import com.folio.app.core.fill.ItemPainter
import com.folio.app.core.fill.Pen
import com.folio.app.core.fill.PhotoSignature
import com.folio.app.core.fill.Signature
import kotlinx.coroutines.launch

/**
 * Asks for a signature: the remembered one, a new one drawn with a finger, or one from a photo of it on paper.
 * [remember] keeps a new one on this phone for next time.
 */
@Composable
internal fun SignaturePad(
    painter: ItemPainter,
    pen: Pen,
    onPen: (Pen) -> Unit,
    loadRemembered: suspend () -> Signature?,
    fromPhoto: suspend (android.net.Uri) -> PhotoSignature?,
    onChosen: (signature: Signature, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var remembered by remember { mutableStateOf<Signature?>(null) }
    LaunchedEffect(Unit) { remembered = loadRemembered() }
    var keep by rememberSaveable { mutableStateOf(true) }
    var reading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val strokes = remember { mutableStateListOf<List<Float>>() }
    var drawing by remember { mutableStateOf<List<Float>>(emptyList()) }
    val lineWidth = with(LocalDensity.current) { 3.dp.toPx() }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            val found = fromPhoto(uri)
            reading = false
            if (found != null) onChosen(found, keep)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(Spacing.lg).widthIn(max = 560.dp).fillMaxWidth(),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text("Your signature", style = MaterialTheme.typography.titleLarge)
                remembered?.let { saved ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Box(
                            Modifier.weight(1f).height(56.dp).background(Color.White, MaterialTheme.shapes.small)
                                .semantics { contentDescription = "Your saved signature" },
                        ) {
                            Canvas(Modifier.matchParentSize()) {
                                drawIntoCanvas { c ->
                                    val h = size.height - 8f
                                    val w = minOf(size.width - 16f, h / saved.aspect)
                                    painter.drawSignature(c.nativeCanvas, saved, RectF(8f, 4f + (h - w * saved.aspect) / 2, 8f + w, 4f + (h + w * saved.aspect) / 2), pen)
                                }
                            }
                        }
                        PillButton("Use this", { onChosen(saved, true) })
                    }
                    HorizontalDivider()
                    Text("Or sign again", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(
                    Modifier.fillMaxWidth().height(180.dp)
                        .background(Color.White, MaterialTheme.shapes.medium)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                        .clipToBounds()
                        .semantics { contentDescription = "Signing area. Draw your signature with one finger." }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                val points = arrayListOf(down.position.x, down.position.y)
                                drawing = points.toList()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    // Every point Android saw since the last frame, so fast strokes stay round.
                                    c.historical.forEach { points += it.position.x; points += it.position.y }
                                    points += c.position.x; points += c.position.y
                                    c.consume()
                                    drawing = points.toList()
                                }
                                strokes.add(points.toList())
                                drawing = emptyList()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (strokes.isEmpty() && drawing.isEmpty()) Text("Sign here", color = Color(0xFF8A8A8A), style = MaterialTheme.typography.bodyLarge)
                    Canvas(Modifier.matchParentSize()) {
                        drawIntoCanvas { c ->
                            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                style = android.graphics.Paint.Style.STROKE
                                strokeWidth = lineWidth
                                strokeCap = android.graphics.Paint.Cap.ROUND
                                strokeJoin = android.graphics.Paint.Join.ROUND
                                color = pen.argb.toInt()
                            }
                            for (s in strokes + listOf(drawing)) {
                                if (s.size < 2) continue
                                val path = android.graphics.Path().apply {
                                    moveTo(s[0], s[1])
                                    if (s.size == 2) lineTo(s[0] + 0.1f, s[1])
                                    for (i in 2 until s.size step 2) lineTo(s[i], s[i + 1])
                                }
                                c.nativeCanvas.drawPath(path, paint)
                            }
                        }
                    }
                }
                if (reading) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FilterChipsRow(
                        Pen.entries.map { it.label }, pen.ordinal, { onPen(Pen.entries[it]) },
                        modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    )
                    // Always there, so that the window doesn't move under the finger after the first stroke.
                    TextButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Clear") }
                }
                Row(
                    Modifier.fillMaxWidth().toggleable(keep, role = Role.Checkbox, onValueChange = { keep = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = keep, onCheckedChange = null)
                    Column(Modifier.padding(start = Spacing.sm)) {
                        Text("Remember on this phone", style = MaterialTheme.typography.bodyLarge)
                        Text("Kept only in Folio. Settings can forget it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // Wraps on a narrow phone or with large text; a plain row squeezed Use until its label was gone.
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton({ photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !reading) { Text("Use a photo") }
                    TextButton(onDismiss) { Text("Cancel") }
                    PillButton(
                        "Use",
                        {
                            val signature: InkSignature? = InkShape.signature(strokes.toList(), lineWidth)
                            if (signature != null) onChosen(signature, keep)
                        },
                        enabled = strokes.isNotEmpty() && !reading,
                        style = PillStyle.Filled,
                    )
                }
            }
        }
    }
}
