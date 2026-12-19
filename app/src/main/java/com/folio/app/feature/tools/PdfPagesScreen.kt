package com.folio.app.feature.tools

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.BadgeShape
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.EmptyState
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.files.GallerySaver
import com.folio.app.formats.pdf.PasswordPrompt

/** Extracts, deletes or splits the pages of a PDF, into new PDFs. */
@Composable
fun PdfPagesScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val vm: PdfPagesViewModel = viewModel { PdfPagesViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.choose(uri) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PdfPagesViewModel.MIME)) { uri -> if (uri != null) vm.save(uri) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) vm.saveAll(tree) }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val uri = state.savedUri
        val answer = snackbar.showSnackbar(message, actionLabel = if (uri != null) "Open" else null, withDismissAction = uri != null)
        vm.messageShown()
        if (answer == SnackbarResult.ActionPerformed && uri != null) onOpenFile(uri)
    }
    var shared by rememberSaveable(state.results.map { it.file.path }) { mutableStateOf(false) } // another app has it now
    val leave = askBeforeLeaving(state.running, state.unsaved.isNotEmpty() && !shared, onBack)
    PdfPagesContent(
        state = state,
        snackbar = snackbar,
        thumbnail = vm::thumbnail,
        onBack = leave,
        onChoose = { pick.launch(arrayOf(PdfPagesViewModel.MIME)) },
        onPassword = vm::unlock,
        onOptions = vm::setOptions,
        onToggle = vm::toggle,
        onStart = vm::start,
        onCancel = vm::cancel,
        onSave = {
            when {
                state.parts.size == 1 -> saveAs.launch(vm.outputName())
                GallerySaver.canSaveDirectly -> vm.saveAll()
                else -> folder.launch(null)
            }
        },
        onShare = { shared = true; vm.share(context) },
    )
}

@Composable
internal fun PdfPagesContent(
    state: PdfPagesState,
    snackbar: SnackbarHostState,
    thumbnail: suspend (Int) -> Bitmap?,
    onBack: () -> Unit,
    onChoose: () -> Unit,
    onPassword: (String) -> Unit,
    onOptions: (PdfPagesOptions) -> Unit,
    onToggle: (Int) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    Scaffold(
        topBar = {
            FolioTopBar("PDF pages", onBack = onBack) {
                if (state.uri != null && !state.busy) IconAction(R.drawable.ic_picture_as_pdf, "Choose another PDF", onChoose)
            }
        },
        bottomBar = { if (state.pageCount > 1) ActionBar(state, onStart, onCancel, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when {
                state.loading -> LoadingSkeleton()
                state.locked -> PasswordPrompt(state.wrongPassword, Modifier, onPassword)
                state.pageCount == 0 -> EmptyState(
                    title = if (state.error != null) "This PDF can't be opened" else "Only the pages you need",
                    body = state.error ?: "Extract or delete pages, or split a PDF into smaller ones. You get a new PDF, and the original stays as it is.",
                    actionLabel = if (state.error != null) "Choose another PDF" else "Choose PDF",
                    onAction = onChoose,
                )
                state.pageCount == 1 -> EmptyState(title = "This PDF has only one page", body = "There is nothing to extract, delete or split.", actionLabel = "Choose another PDF", onAction = onChoose)
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Options(state, onOptions) }
                    items(state.sizes.indices.toList(), key = { it }) { PageCell(it, state, thumbnail, onToggle) }
                }
            }
        }
    }
}

@Composable
private fun Options(state: PdfPagesState, onChange: (PdfPagesOptions) -> Unit) {
    val options = state.options
    val enabled = !state.busy
    val split = options.job == PagesJob.Split
    // Typing goes to the field at once, not by way of the view model, so fast typing keeps every character.
    var pages by rememberSaveable(state.uri, state.taps) { mutableStateOf(options.pages) }
    var every by rememberSaveable(state.uri) { mutableStateOf(options.every) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Column {
            Text(state.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text("${state.pageCount} pages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilterChipsRow(
            PagesJob.entries.map { it.label }, options.job.ordinal,
            { if (enabled && it != options.job.ordinal) onChange(options.copy(job = PagesJob.entries[it])) },
            contentPadding = PaddingValues(0.dp),
        )
        OutlinedTextField(
            value = if (split) every else pages,
            onValueChange = {
                if (split) { every = it.filter(Char::isDigit).take(5); onChange(options.copy(every = every)) }
                else { pages = it.take(1000); onChange(options.copy(pages = pages)) }
            },
            label = { Text(when (options.job) { PagesJob.Extract -> "Pages to keep"; PagesJob.Delete -> "Pages to remove"; PagesJob.Split -> "Pages in each file" }) },
            supportingText = { Text(state.problem ?: if (split) "Makes ${state.parts.size} files" else if (state.reordered) "Pages stay in their old order." else "For example 1-3, 7") },
            isError = state.mistake,
            singleLine = true,
            enabled = enabled,
            // Not the number pad for page lists: it has no comma or dash on some phones.
            keyboardOptions = KeyboardOptions(keyboardType = if (split) KeyboardType.Number else KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            when {
                state.unchecked -> "Folio couldn't check this PDF fully. Pictures from the other pages may still be inside the new one, so don't rely on them being gone."
                state.hasPassword -> "Text and form fields on the pages stay. The password stays too. Chapters, attachments and some links aren't copied."
                else -> "Text and form fields on the pages stay. Chapters, attachments and some links aren't copied."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state.unchecked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PageCell(page: Int, state: PdfPagesState, thumbnail: suspend (Int) -> Bitmap?, onToggle: (Int) -> Unit) {
    val job = state.options.job
    val split = job == PagesJob.Split
    val chosen = !split && page in state.chosen.orEmpty()
    val colour = if (job == PagesJob.Delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val bitmap by produceState<Bitmap?>(null, page, state.uri) { value = thumbnail(page) }
    val file = if (split && state.parts.isNotEmpty()) page / state.parts[0].size + 1 else null
    val label = "Page ${page + 1}"
    Column(
        Modifier.clip(BadgeShape)
            .then(
                if (split) Modifier.clearAndSetSemantics { contentDescription = if (file != null) "$label, file $file" else label }
                else Modifier.toggleable(chosen, enabled = !state.busy, role = Role.Checkbox) { onToggle(page) }.semantics { contentDescription = label },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(BadgeShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(if (chosen) Modifier.border(2.dp, colour, BadgeShape) else Modifier)
                .padding(Spacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, alpha = if (chosen && job == PagesJob.Delete) 0.4f else 1f, modifier = Modifier.background(Color.White)) }
            if (chosen) Icon(
                painterResource(if (job == PagesJob.Delete) R.drawable.ic_close else R.drawable.ic_check), contentDescription = null,
                tint = if (job == PagesJob.Delete) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).size(22.dp).background(colour, CircleShape).padding(3.dp),
            )
        }
        Text(
            if (file != null) "${page + 1} · file $file" else "${page + 1}",
            style = MaterialTheme.typography.bodySmall,
            color = if (chosen) colour else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun ActionBar(state: PdfPagesState, onStart: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val count = state.parts.size
    val ready = state.results.size
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        when {
            // One file gives no steps to count.
            state.running && count == 1 -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            state.running -> LinearProgressIndicator(progress = { ready.toFloat() / count }, modifier = Modifier.fillMaxWidth())
            else -> HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        }
        // Here as well as at the top of the list, which may be far away by now.
        if (state.unchecked && ready > 0) Text(
            "Folio couldn't check this PDF fully. Pictures from the other pages may still be inside.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = Spacing.screen).padding(top = Spacing.sm),
        )
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            val pages = state.parts.firstOrNull()?.size ?: 0
            Text(
                when {
                    count == 0 -> ""
                    state.running && count == 1 -> "Working"
                    state.running -> "$ready of $count"
                    state.finished -> listOfNotNull(
                        if (count == 1) (if (pages == 1) "1 page" else "$pages pages") else null,
                        Formatter.formatShortFileSize(context, state.results.sumOf { it.bytes }),
                    ).joinToString(" · ")
                    count > 1 -> "$count files"
                    state.options.job == PagesJob.Delete -> if (pages == 1) "1 page left" else "$pages pages left"
                    pages == 1 -> "1 page"
                    else -> "$pages pages"
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            when {
                state.running -> PillButton("Cancel", onCancel, style = PillStyle.Outline)
                state.finished -> {
                    PillButton("Share", onShare, style = PillStyle.Outline, enabled = !state.saving)
                    PillButton(saveLabel(ready, state.unsaved.size), onSave, enabled = state.unsaved.isNotEmpty() && !state.saving)
                }
                ready > 0 -> PillButton("Continue", onStart, enabled = !state.saving)
                else -> PillButton(if (count > 1) "Create PDFs" else "Create PDF", onStart, enabled = count > 0 && !state.saving)
            }
        }
    }
}
