package com.folio.app.feature.tools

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.files.GallerySaver
import com.folio.app.core.image.OutputFormat
import com.folio.app.formats.pdf.PasswordPrompt

/** Saves pages of a PDF as JPG or PNG. */
@Composable
fun PdfToImagesScreen(onBack: () -> Unit) {
    val container = appContainer()
    val vm: PdfToImagesViewModel = viewModel { PdfToImagesViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.choose(uri) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) vm.save(tree) }

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }
    var shared by rememberSaveable(state.results.map { it.file.path }) { mutableStateOf(false) } // another app has it now
    val leave = askBeforeLeaving(state.running, state.results.any { !it.saved } && !shared, onBack)
    PdfToImagesContent(
        state = state,
        imageLoader = container.imageLoader,
        snackbar = snackbar,
        onBack = leave,
        onChoose = { pick.launch(arrayOf("application/pdf")) },
        onPassword = vm::unlock,
        onOptions = vm::setOptions,
        onStart = vm::start,
        onCancel = vm::cancel,
        onSave = { if (GallerySaver.canSaveDirectly) vm.save() else folder.launch(null) },
        onShare = { shared = true; vm.share(context) },
    )
}

@Composable
internal fun PdfToImagesContent(
    state: PdfToImagesState,
    imageLoader: ImageLoader,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onChoose: () -> Unit,
    onPassword: (String) -> Unit,
    onOptions: (PdfToImagesOptions) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    Scaffold(
        topBar = {
            FolioTopBar("PDF to pictures", onBack = onBack) {
                if (state.uri != null && !state.busy) IconAction(R.drawable.ic_picture_as_pdf, "Choose another PDF", onChoose)
            }
        },
        bottomBar = { if (state.pageCount > 0) ActionBar(state, onStart, onCancel, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when {
                state.loading -> LoadingSkeleton()
                state.locked -> PasswordPrompt(state.wrongPassword, Modifier, onPassword)
                state.pageCount == 0 -> EmptyState(
                    title = if (state.error != null) "This PDF can't be opened" else "Pictures from a PDF",
                    body = state.error ?: "Save all pages, or only the ones you need, as JPG or PNG.",
                    actionLabel = if (state.error != null) "Choose another PDF" else "Choose PDF",
                    onAction = onChoose,
                )
                else -> LazyColumn(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize().imePadding()) {
                    item { Options(state, onOptions) }
                    items(state.results, key = { it.page }) { PageRow(it, imageLoader) }
                }
            }
        }
    }
}

@Composable
private fun Options(state: PdfToImagesState, onChange: (PdfToImagesOptions) -> Unit) {
    val options = state.options
    val enabled = !state.busy
    fun change(new: PdfToImagesOptions) { if (enabled && new != options) onChange(new) }
    // Typing goes to the field at once, not by way of the view model, so fast typing keeps every character.
    var typed by rememberSaveable(state.uri) { mutableStateOf(options.pages) }
    Column(Modifier.padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Column(Modifier.padding(horizontal = Spacing.screen)) {
            Text(state.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                if (state.pageCount == 1) "1 page" else "${state.pageCount} pages",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilterChipsRow(FORMATS.map { it.label }, FORMATS.indexOf(options.format), { change(options.copy(format = FORMATS[it])) })
        FilterChipsRow(Sharpness.entries.map { it.label }, options.sharpness.ordinal, { change(options.copy(sharpness = Sharpness.entries[it])) })
        if (state.pageCount > 1) OutlinedTextField(
            value = typed,
            onValueChange = { typed = it.take(200); change(options.copy(pages = typed)) },
            label = { Text("Pages (empty for all)") },
            supportingText = { Text(state.problem ?: "For example 1-3, 7") },
            isError = state.problem != null,
            singleLine = true,
            enabled = enabled,
            // Not the number pad: it has no comma or dash on some phones.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

private val FORMATS = listOf(OutputFormat.Jpg, OutputFormat.Png)

@Composable
private fun PageRow(image: PageImage, imageLoader: ImageLoader) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.rowHeight).padding(horizontal = Spacing.screen),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        AsyncImage(
            image.file, contentDescription = null, imageLoader = imageLoader, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
            modifier = Modifier.size(44.dp).clip(BadgeShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f).padding(vertical = Spacing.sm)) {
            Text("Page ${image.page + 1}", style = MaterialTheme.typography.titleMedium)
            Text(
                "${Formatter.formatShortFileSize(context, image.bytes)} · ${image.width} × ${image.height}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionBar(state: PdfToImagesState, onStart: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val count = state.chosen?.size ?: 0
    val ready = state.results.size + state.failed.size
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        if (state.running) LinearProgressIndicator(progress = { if (count == 0) 0f else ready.toFloat() / count }, modifier = Modifier.fillMaxWidth())
        else HorizontalDivider(thickness = Spacing.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                when {
                    state.running -> "$ready of $count"
                    state.finished && state.results.isEmpty() -> "Nothing to save"
                    state.finished -> Formatter.formatShortFileSize(context, state.results.sumOf { it.bytes })
                    state.problem != null -> ""
                    ready > 0 -> "$ready of $count"
                    count == 1 -> "1 picture"
                    else -> "$count pictures"
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            when {
                state.running -> PillButton("Cancel", onCancel, style = PillStyle.Outline)
                state.finished -> {
                    PillButton("Share", onShare, style = PillStyle.Outline, enabled = state.results.isNotEmpty() && !state.saving)
                    PillButton(saveLabel(state.results.size, state.unsaved.size), onSave, enabled = state.unsaved.isNotEmpty() && !state.saving)
                }
                // Stopped partway: what is there can be saved, or the rest made first.
                state.results.isNotEmpty() -> {
                    PillButton("Continue", onStart, style = PillStyle.Outline, enabled = !state.saving)
                    PillButton(if (state.unsaved.isEmpty()) "Saved" else "Save ${state.unsaved.size}", onSave, enabled = state.unsaved.isNotEmpty() && !state.saving)
                }
                else -> PillButton("Create pictures", onStart, enabled = state.problem == null && !state.saving)
            }
        }
    }
}
