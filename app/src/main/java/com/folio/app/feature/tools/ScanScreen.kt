package com.folio.app.feature.tools

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.BadgeShape
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.ConfirmDialog
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.pdf.PaperSize
import com.folio.app.core.pdf.PdfQuality
import com.folio.app.core.scan.ScanLook

/**
 * The phone's own camera app takes the photo, which is why Folio needs no camera permission. It may write only to the
 * one file it is given.
 */
private object TakePhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri(null, input)
        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** Photographs paper and makes one clean PDF of it. */
@Composable
fun ScanScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val vm: ScanViewModel = viewModel { ScanViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val camera = rememberLauncherForActivityResult(TakePhoto) { taken -> vm.shotTaken(taken) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.add(uris) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> if (uri != null) vm.save(uri) }
    var leaving by rememberSaveable { mutableStateOf(false) }

    fun leave() { if (state.unsaved) leaving = true else onBack() }
    fun photograph() {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", vm.newShot() ?: return)
        try { camera.launch(uri) } catch (_: ActivityNotFoundException) { vm.shotTaken(false); vm.noCamera() } catch (_: SecurityException) { vm.shotTaken(false); vm.noCamera() }
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val uri = state.savedUri
        val answer = snackbar.showSnackbar(message, actionLabel = if (uri != null) "Open" else null, withDismissAction = uri != null)
        vm.messageShown()
        if (answer == SnackbarResult.ActionPerformed && uri != null) onOpenFile(uri)
    }
    val list = rememberLazyListState() // out here, so it is where it was after setting corners
    val editing = state.editing
    if (editing != null) {
        CornersScreen(editing, onChange = vm::setCorners, onCancel = vm::cancelEdit, onDone = vm::doneEdit)
        return
    }
    BackHandler(enabled = state.unsaved, onBack = ::leave)
    ScanContent(
        state, list, snackbar, onBack = ::leave, onPhoto = ::photograph, onChoose = { pick.launch(arrayOf("image/*")) },
        onEdit = { vm.edit(it) }, onTurn = vm::turn, onRemove = vm::remove, onMove = vm::move,
        onLook = vm::setLook, onPaper = vm::setPaper, onQuality = vm::setQuality,
        onStart = vm::start, onCancel = vm::cancel, onSave = { saveAs.launch(vm.outputName()) }, onShare = { vm.share(context) },
    )
    if (leaving) ConfirmDialog(
        title = "Discard this scan?",
        text = "Its pages haven't been saved. Photos you took here are only in this scan, and will be deleted.",
        confirmLabel = "Discard",
        onConfirm = { leaving = false; onBack() },
        dismissLabel = "Keep",
        onDismiss = { leaving = false },
    )
}

@Composable
internal fun ScanContent(
    state: ScanState,
    list: LazyListState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onPhoto: () -> Unit,
    onChoose: () -> Unit,
    onEdit: (String) -> Unit,
    onTurn: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onLook: (ScanLook) -> Unit,
    onPaper: (PaperSize) -> Unit,
    onQuality: (PdfQuality) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val reorder = rememberReorderState(list, first = 1, count = state.pages.size, onMove)
    val empty = state.pages.isEmpty() && state.adding == 0
    Scaffold(
        topBar = {
            FolioTopBar("Scan a document", onBack = onBack) {
                if (!empty && !state.busy && !state.full) IconAction(R.drawable.ic_image, "Add photos you already have", onChoose)
            }
        },
        bottomBar = { if (!empty) ActionBar(state, onPhoto, onStart, onCancel, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (empty) {
                Start(onPhoto, onChoose)
                return@Box
            }
            LazyColumn(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize(), state = list) {
                item { Options(state, onLook, onPaper, onQuality) }
                itemsIndexed(state.pages, key = { _, page -> page.id }) { index, page ->
                    val held = reorder.dragged == page.id
                    PageRow(
                        page, index, state.pages.size, editable = !state.busy, onEdit, onTurn, onRemove, onMove,
                        handle = Modifier.reorderHandle(reorder, page.id),
                        modifier = if (held) Modifier.zIndex(1f).graphicsLayer { translationY = reorder.shift; shadowElevation = 4.dp.toPx() }
                        else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    )
                }
                if (state.adding > 0) item {
                    Row(Modifier.padding(Spacing.screen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Finding the page", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
    }
}

@Composable
private fun Start(onPhoto: () -> Unit, onChoose: () -> Unit) {
    // Scrolls on a phone on its side, where the buttons would be out of reach.
    Column(Modifier.fillMaxSize().wrapContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.xxl, vertical = Spacing.lg), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.ic_scan), contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(72.dp))
        Text("Paper to a clean PDF", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = Spacing.xl, bottom = Spacing.sm))
        Text(
            "Photograph each page with your camera. Folio finds its edges, straightens it and removes shadows. No watermark, and nothing is uploaded.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 320.dp).padding(bottom = Spacing.xl),
        )
        PillButton("Take a photo", onPhoto)
        PillButton("Choose photos", onChoose, style = PillStyle.Outline, modifier = Modifier.padding(top = Spacing.sm))
    }
}

@Composable
private fun Options(state: ScanState, onLook: (ScanLook) -> Unit, onPaper: (PaperSize) -> Unit, onQuality: (PdfQuality) -> Unit) {
    Column(Modifier.padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChipsRow(ScanLook.entries.map { it.label }, state.look.ordinal, { onLook(ScanLook.entries[it]) })
        FilterChipsRow(PaperSize.entries.map { if (it == PaperSize.Fit) "Fit to page" else it.label }, state.paper.ordinal, { onPaper(PaperSize.entries[it]) })
        FilterChipsRow(PdfQuality.entries.map { it.label }, state.quality.ordinal, { onQuality(PdfQuality.entries[it]) })
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PageRow(
    page: ScannedPage,
    index: Int,
    count: Int,
    editable: Boolean,
    onEdit: (String) -> Unit,
    onTurn: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    handle: Modifier,
    modifier: Modifier,
) {
    val name = "page ${index + 1}"
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .clickable(enabled = editable, onClickLabel = "Adjust the corners") { onEdit(page.id) }
            .padding(start = Spacing.screen, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 84.dp, height = 104.dp), contentAlignment = Alignment.Center) {
            val picture = page.preview
            if (picture == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Image(
                remember(picture) { picture.asImageBitmap() }, contentDescription = null,
                modifier = Modifier.clip(BadgeShape).border(Spacing.hairline, MaterialTheme.colorScheme.outlineVariant, BadgeShape),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
            Text("Page ${index + 1}", style = MaterialTheme.typography.titleMedium)
            Text(
                page.problem ?: if (page.sure) "Tap to adjust" else "Edges not found. Tap to set them",
                style = MaterialTheme.typography.bodySmall,
                color = if (page.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (editable) {
            IconAction(R.drawable.ic_rotate, "Rotate $name", { onTurn(page.id) })
            IconAction(R.drawable.ic_close, "Remove $name", { onRemove(page.id) })
            if (count > 1) Box(
                handle.size(48.dp).semantics {
                    contentDescription = "Move $name"
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction("Move up") { onMove(index, index - 1); true })
                        if (index < count - 1) add(CustomAccessibilityAction("Move down") { onMove(index, index + 1); true })
                    }
                },
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_drag_handle), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun ActionBar(state: ScanState, onPhoto: () -> Unit, onStart: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val count = state.pages.size
    val result = state.result
    val size = remember(result) { result?.let { Formatter.formatShortFileSize(context, it.length()) } }
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        if (state.running) LinearProgressIndicator(progress = { state.ready.toFloat() / count }, modifier = Modifier.fillMaxWidth())
        else HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            when {
                state.running -> {
                    Text("${state.ready} of $count", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    PillButton("Cancel", onCancel, style = PillStyle.Outline)
                }
                result != null -> {
                    IconAction(R.drawable.ic_add, "Add page", onPhoto, enabled = !state.saving && !state.full)
                    Text(size.orEmpty(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    PillButton("Share", onShare, style = PillStyle.Outline, enabled = !state.saving)
                    PillButton("Save", onSave, enabled = !state.saving)
                }
                else -> {
                    PillButton("Add page", onPhoto, style = PillStyle.Outline, icon = R.drawable.ic_add, enabled = !state.saving && !state.full)
                    Box(Modifier.weight(1f))
                    PillButton("Create PDF", onStart, enabled = !state.saving && state.adding == 0 && count > 0)
                }
            }
        }
    }
}
