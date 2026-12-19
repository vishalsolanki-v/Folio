package com.folio.app.feature.tools

import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.EmptyState
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle

/** Makes a photo or signature match an application form: exact pixels, and a file size inside the allowed range. */
@Composable
fun ExamPhotoScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val vm: ExamPhotoViewModel = viewModel { ExamPhotoViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.choose(uri) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri -> if (uri != null) vm.save(uri) }
    fun choosePicture() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val uri = state.savedUri
        val answer = snackbar.showSnackbar(message, actionLabel = if (uri != null) "Open" else null, withDismissAction = uri != null)
        vm.messageShown()
        if (answer == SnackbarResult.ActionPerformed && uri != null) onOpenFile(uri)
    }

    ExamPhotoContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onChoosePicture = ::choosePicture,
        onCommonSize = vm::choose,
        onFields = vm::setFields,
        onMove = vm::move,
        onRotate = vm::rotate,
        onSave = { saveAs.launch(vm.outputName()) },
        onShare = { vm.share(context) },
    )
}

@Composable
internal fun ExamPhotoContent(
    state: ExamPhotoState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onChoosePicture: () -> Unit,
    onCommonSize: (CommonSize) -> Unit,
    onFields: (FormFields) -> Unit,
    onMove: (panX: Float, panY: Float, zoomBy: Float) -> Unit,
    onRotate: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val picture = state.picture
    Scaffold(
        topBar = {
            FolioTopBar("Photo and signature", onBack = onBack) {
                if (picture != null) {
                    IconAction(R.drawable.ic_rotate, "Rotate", onRotate)
                    IconAction(R.drawable.ic_image, "Choose another picture", onChoosePicture)
                }
            }
        },
        bottomBar = { if (picture != null) ResultBar(state, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when {
                state.loading -> LoadingSkeleton()
                picture == null -> EmptyState(
                    title = "Get the size your form asks for",
                    body = "Choose a photo, or a picture of your signature. Folio makes a new file with the exact pixels and KB.",
                    actionLabel = "Choose picture",
                    onAction = onChoosePicture,
                )
                else -> Column(
                    Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize().imePadding().verticalScroll(rememberScrollState()),
                ) {
                    CropPreview(state, onMove)
                    FilterChipsRow(
                        CommonSize.entries.map { it.label },
                        CommonSize.matching(state.fields)?.ordinal ?: -1,
                        { onCommonSize(CommonSize.entries[it]) },
                    )
                    SizeFields(state.fields, onFields)
                    Text(
                        state.fields.problem() ?: "Limits change between notices, so check these against your form's instructions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.fields.problem() != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.screen).padding(top = Spacing.sm, bottom = Spacing.xl),
                    )
                }
            }
        }
    }
}

/** Shows exactly what will be saved. Drag to move, pinch to zoom. */
@Composable
private fun CropPreview(state: ExamPhotoState, onMove: (Float, Float, Float) -> Unit) {
    val picture = state.picture ?: return
    val aspect = state.fields.size()?.aspect
    val image = remember(picture) { picture.asImageBitmap() }
    val move by rememberUpdatedState(onMove)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Box(Modifier.height(PREVIEW_HEIGHT).fillMaxWidth().padding(horizontal = Spacing.screen), contentAlignment = Alignment.Center) {
            if (aspect != null) {
                val area = state.frame.area(picture.width, picture.height, aspect)
                Canvas(
                    Modifier
                        .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                        .background(androidx.compose.ui.graphics.Color.White)
                        .border(Spacing.hairline, MaterialTheme.colorScheme.outline)
                        .systemGestureExclusion() // a wide preview reaches the side of the screen, where a drag would mean Back
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ -> move(pan.x / size.width, pan.y / size.height, zoom) }
                        }
                        .semantics {
                            contentDescription = "Crop preview. Drag to move, pinch to zoom."
                            customActions = listOf("Show more of the left" to Triple(0.1f, 0f, 1f), "Show more of the right" to Triple(-0.1f, 0f, 1f), "Show more of the top" to Triple(0f, 0.1f, 1f), "Show more of the bottom" to Triple(0f, -0.1f, 1f), "Zoom in" to Triple(0f, 0f, 1.2f), "Zoom out" to Triple(0f, 0f, 1 / 1.2f))
                                .map { (label, by) -> CustomAccessibilityAction(label) { move(by.first, by.second, by.third); true } }
                        },
                ) {
                    drawImage(
                        image,
                        srcOffset = IntOffset(area.left, area.top),
                        srcSize = IntSize(area.width, area.height),
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.Medium,
                    )
                }
            }
        }
        Text("Drag to move, pinch to zoom", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val PREVIEW_HEIGHT = 260.dp

@Composable
private fun SizeFields(fields: FormFields, onFields: (FormFields) -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.screen).padding(top = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            NumberField("Width (px)", fields.width, Modifier.weight(1f)) { onFields(fields.copy(width = it)) }
            NumberField("Height (px)", fields.height, Modifier.weight(1f)) { onFields(fields.copy(height = it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            NumberField("Smallest (KB)", fields.minKb, Modifier.weight(1f)) { onFields(fields.copy(minKb = it)) }
            NumberField("Largest (KB)", fields.maxKb, Modifier.weight(1f), ImeAction.Done) { onFields(fields.copy(maxKb = it)) }
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, action: ImeAction = ImeAction.Next, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> onChange(typed.filter { it in '0'..'9' }.take(5)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = action),
        modifier = modifier,
    )
}

@Composable
private fun ResultBar(state: ExamPhotoState, onSave: () -> Unit, onShare: () -> Unit) {
    val ready = state.result as? ExamPhotoResult.Ready
    val blocked = state.fields.problem() != null
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(
                    when (val r = state.result) {
                        is ExamPhotoResult.Ready -> "%.1f KB".format(r.jpeg.size / 1000f)
                        is ExamPhotoResult.Impossible -> r.message
                        ExamPhotoResult.Working -> if (blocked) "Check the numbers" else "Working…"
                    },
                    style = if (ready != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                )
                if (ready != null) {
                    Text(
                        if (ready.soft) "May look soft: the picture is small" else "${state.fields.width} × ${state.fields.height} px, JPG",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PillButton("Share", onShare, style = PillStyle.Outline, enabled = ready != null && !state.saving)
            PillButton("Save", onSave, enabled = ready != null && !state.saving)
        }
    }
}
