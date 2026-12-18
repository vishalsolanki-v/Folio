package com.folio.app.feature.tools

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.BadgeShape
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.EmptyState
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.pdf.PageMargin
import com.folio.app.core.pdf.PaperSize
import com.folio.app.core.pdf.PdfOptions
import com.folio.app.core.pdf.PdfQuality

/** Puts photos or scans into one PDF, a page each, in the order the user arranges. */
@Composable
fun ImagesToPdfScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val vm: ImagesToPdfViewModel = viewModel { ImagesToPdfViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.add(uris) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> if (uri != null) vm.save(uri) }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val uri = state.savedUri
        val answer = snackbar.showSnackbar(message, actionLabel = if (uri != null) "Open" else null, withDismissAction = uri != null)
        vm.messageShown()
        if (answer == SnackbarResult.ActionPerformed && uri != null) onOpenFile(uri)
    }
    var saved by rememberSaveable(state.result?.path) { mutableStateOf(false) }
    LaunchedEffect(state.savedUri) { if (state.savedUri != null) saved = true }
    var shared by rememberSaveable(state.result?.path) { mutableStateOf(false) } // another app has it now
    val leave = askBeforeLeaving(state.running, state.result != null && !saved && !shared, onBack)
    ImagesToPdfContent(
        state = state,
        imageLoader = container.imageLoader,
        snackbar = snackbar,
        onBack = leave,
        onAdd = { pick.launch(arrayOf("image/*")) },
        onRemove = vm::remove,
        onMove = vm::move,
        onOptions = vm::setOptions,
        onStart = vm::start,
        onCancel = vm::cancel,
        onSave = { saveAs.launch(vm.outputName()) },
        onShare = { shared = true; vm.share(context) },
    )
}

@Composable
internal fun ImagesToPdfContent(
    state: ImagesToPdfState,
    imageLoader: ImageLoader,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onOptions: (PdfOptions) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val list = rememberLazyListState()
    val reorder = rememberReorderState(list, first = 1, count = state.pages.size, onMove)
    Scaffold(
        topBar = {
            FolioTopBar("Pictures to PDF", onBack = onBack) {
                if (state.pages.isNotEmpty() && !state.busy) IconAction(R.drawable.ic_add, "Add pictures", onAdd)
            }
        },
        bottomBar = { if (state.pages.isNotEmpty()) ActionBar(state, onStart, onCancel, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (state.loading) return@Box
            if (state.pages.isEmpty()) {
                EmptyState(
                    title = "One PDF from your pictures",
                    body = "Choose photos, scans or screenshots. Each one becomes a page. Press and hold to choose several.",
                    actionLabel = "Choose pictures",
                    onAction = onAdd,
                )
                return@Box
            }
            LazyColumn(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize(), state = list) {
                item { Options(state.options, enabled = !state.busy, onOptions) }
                itemsIndexed(state.pages, key = { _, page -> page.uri }) { index, page ->
                    val held = reorder.dragged == page.uri
                    PageRow(
                        page, index, state.pages.size, imageLoader, editable = !state.busy, onRemove, onMove,
                        handle = Modifier.reorderHandle(reorder, page.uri),
                        // The dragged row follows the finger; the others slide into place.
                        modifier = if (held) Modifier.zIndex(1f).graphicsLayer { translationY = reorder.shift; shadowElevation = 4.dp.toPx() }
                        else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    )
                }
            }
        }
    }
}

@Composable
private fun Options(options: PdfOptions, enabled: Boolean, onChange: (PdfOptions) -> Unit) {
    fun change(new: PdfOptions) { if (enabled && new != options) onChange(new) }
    Column(Modifier.padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChipsRow(PaperSize.entries.map { it.label }, options.paper.ordinal, { change(options.copy(paper = PaperSize.entries[it])) })
        FilterChipsRow(PageMargin.entries.map { it.label }, options.margin.ordinal, { change(options.copy(margin = PageMargin.entries[it])) })
        FilterChipsRow(PdfQuality.entries.map { it.label }, options.quality.ordinal, { change(options.copy(quality = PdfQuality.entries[it])) })
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PageRow(
    page: PagePicture,
    index: Int,
    count: Int,
    imageLoader: ImageLoader,
    editable: Boolean,
    onRemove: (String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    handle: Modifier,
    modifier: Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).heightIn(min = Spacing.rowHeight).padding(start = Spacing.screen, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            page.uri, contentDescription = null, imageLoader = imageLoader, contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(BadgeShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f).padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            Text(page.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val size = if (page.bytes >= 0) Formatter.formatShortFileSize(context, page.bytes) else null
            Text(
                page.problem ?: listOfNotNull("Page ${index + 1}", size).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (page.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (editable) {
            IconAction(R.drawable.ic_close, "Remove ${page.name}", { onRemove(page.uri) })
            if (count > 1) Box(
                handle.size(48.dp).semantics {
                    contentDescription = "Move ${page.name}"
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction("Move up") { onMove(index, index - 1); true })
                        if (index < count - 1) add(CustomAccessibilityAction("Move down") { onMove(index, index + 1); true })
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_drag_handle), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActionBar(state: ImagesToPdfState, onStart: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val count = state.pages.size
    val pages = if (count == 1) "1 page" else "$count pages"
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
            Text(
                if (state.running) "${state.ready} of $count" else listOfNotNull(pages, size).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            when {
                state.running -> PillButton("Cancel", onCancel, style = PillStyle.Outline)
                result != null -> {
                    PillButton("Share", onShare, style = PillStyle.Outline, enabled = !state.saving)
                    PillButton("Save", onSave, enabled = !state.saving)
                }
                else -> PillButton("Create PDF", onStart, enabled = !state.saving)
            }
        }
    }
}
