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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.files.GallerySaver
import com.folio.app.core.image.ImageWork
import com.folio.app.core.image.OutputFormat
import com.folio.app.core.image.PictureEdit

/** Resize, convert or compress up to 50 pictures at once. */
@Composable
fun ImageToolsScreen(onBack: () -> Unit) {
    val container = appContainer()
    val vm: ImageToolsViewModel = viewModel { ImageToolsViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    // The document picker, not the photo picker: it gives the real file names, which the results keep.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.add(uris) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) vm.save(tree) }

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }
    val list = rememberLazyListState() // out here, so it is where it was after the crop screen
    state.crop?.let { crop ->
        CropScreen(crop, onChange = vm::changeCrop, onShape = vm::shapeCrop, onTurn = vm::turnCrop, onReset = vm::resetCrop, onCancel = { vm.closeCrop(keep = false) }, onDone = { vm.closeCrop(keep = true) })
        return
    }
    var shared by rememberSaveable(state.results.map { it.file.path }) { mutableStateOf(false) } // another app has it now
    val leave = askBeforeLeaving(state.running, state.unsaved.isNotEmpty() && !shared, onBack)
    ImageToolsContent(
        state = state,
        list = list,
        imageLoader = container.imageLoader,
        snackbar = snackbar,
        onBack = leave,
        onAdd = { pick.launch(arrayOf("image/*")) },
        onCrop = vm::crop,
        onRemove = vm::remove,
        onOptions = vm::setOptions,
        onStart = vm::start,
        onCancel = vm::cancel,
        onSave = { if (GallerySaver.canSaveDirectly) vm.save() else folder.launch(null) },
        onShare = { shared = true; vm.share(context) },
    )
}

@Composable
internal fun ImageToolsContent(
    state: ImageToolsState,
    list: LazyListState,
    imageLoader: ImageLoader,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onCrop: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOptions: (ImageOptions) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val busy = state.running || state.saving
    Scaffold(
        topBar = {
            FolioTopBar("Resize and convert", onBack = onBack) {
                if (state.items.isNotEmpty() && !busy) IconAction(R.drawable.ic_add, "Add pictures", onAdd)
            }
        },
        bottomBar = { if (state.items.isNotEmpty()) ActionBar(state, onStart, onCancel, onSave, onShare) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (state.items.isEmpty()) {
                EmptyState(
                    title = "Make pictures smaller",
                    body = "Resize, crop, compress or change the format of up to ${ImageToolsViewModel.MAX_PICTURES} pictures. Press and hold to choose several.",
                    actionLabel = "Choose pictures",
                    onAction = onAdd,
                )
                return@Box
            }
            LazyColumn(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize().imePadding(), state = list) {
                item { Options(state.options, enabled = !busy, onOptions) }
                items(state.items, key = { it.uri }) { PictureRow(it, imageLoader, editable = !busy, onCrop, onRemove) }
            }
        }
    }
}

@Composable
private fun Options(options: ImageOptions, enabled: Boolean, onChange: (ImageOptions) -> Unit) {
    fun change(new: ImageOptions) { if (enabled && new != options) onChange(new) }
    val lossy = options.format != OutputFormat.Png
    Column(Modifier.padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChipsRow(SizeChoice.entries.map { it.label }, options.size.ordinal, { change(options.copy(size = SizeChoice.entries[it])) })
        FilterChipsRow(OutputFormat.entries.map { it.label }, options.format.ordinal, { change(options.copy(format = OutputFormat.entries[it])) })
        if (lossy) {
            if (options.maxKb.isEmpty()) {
                FilterChipsRow(QualityChoice.entries.map { it.label }, options.quality.ordinal, { change(options.copy(quality = QualityChoice.entries[it])) })
            }
            OutlinedTextField(
                value = options.maxKb,
                onValueChange = { typed -> change(options.copy(maxKb = typed.filter { it in '0'..'9' }.take(5))) },
                label = { Text("Largest size in KB (optional)") },
                supportingText = { Text(options.limitProblem ?: "Folio picks the best quality that fits. Very low limits also reduce the pixels.") },
                isError = options.limitProblem != null,
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen),
            )
        } else Text(
            "PNG keeps every detail, so it has no KB limit. Choose JPG or WebP for a small file.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .toggleable(options.keepDate, enabled = enabled, role = Role.Switch) { change(options.copy(keepDate = it)) }
                .padding(horizontal = Spacing.screen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Keep the date taken", style = MaterialTheme.typography.bodyLarge)
                Text("Location and camera details are always left out", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(options.keepDate, onCheckedChange = null, enabled = enabled, colors = SwitchDefaults.colors(uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PictureRow(item: PictureItem, imageLoader: ImageLoader, editable: Boolean, onCrop: (String) -> Unit, onRemove: (String) -> Unit) {
    val context = LocalContext.current
    val failed = item.outcome as? ImageWork.Failed
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.rowHeight).padding(start = Spacing.screen, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        AsyncImage(
            item.uri, contentDescription = null, imageLoader = imageLoader, contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).rotate(90f * item.edit.turns).clip(BadgeShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f).padding(vertical = Spacing.sm)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val before = if (item.bytes >= 0) Formatter.formatShortFileSize(context, item.bytes) else null
            val after = item.done?.let { "${Formatter.formatShortFileSize(context, it.file.length())} · ${it.width} × ${it.height}" }
            Text(
                failed?.message ?: listOfNotNull(listOfNotNull(before, after).joinToString(" → "), edited(item.edit)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (failed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (editable) IconAction(R.drawable.ic_crop, "Crop or rotate ${item.name}", { onCrop(item.uri) })
        if (editable) IconAction(R.drawable.ic_close, "Remove ${item.name}", { onRemove(item.uri) })
    }
}

private fun edited(edit: PictureEdit): String? = when {
    edit.cropped && edit.turns != 0 -> "cropped, rotated"
    edit.cropped -> "cropped"
    edit.turns != 0 -> "rotated"
    else -> null
}

@Composable
private fun ActionBar(state: ImageToolsState, onStart: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val count = state.items.size
    val ready = state.items.count { it.outcome != null }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        if (state.running) LinearProgressIndicator(progress = { ready.toFloat() / count }, modifier = Modifier.fillMaxWidth())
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
                    state.finished -> state.items.filter { it.done != null }.let { done ->
                        val after = size(state.results.sumOf { it.file.length() })
                        if (done.all { it.bytes >= 0 }) "${size(done.sumOf { it.bytes })} → $after" else after
                    }
                    else -> if (count == 1) "1 picture" else "$count pictures"
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            when {
                state.running -> PillButton("Cancel", onCancel, style = PillStyle.Outline)
                state.finished -> {
                    val left = state.unsaved.size
                    PillButton("Share", onShare, style = PillStyle.Outline, enabled = state.results.isNotEmpty() && !state.saving)
                    PillButton(saveLabel(state.results.size, left), onSave, enabled = left > 0 && !state.saving)
                }
                else -> PillButton("Start", onStart, enabled = state.options.limitProblem == null && !state.saving)
            }
        }
    }
}
