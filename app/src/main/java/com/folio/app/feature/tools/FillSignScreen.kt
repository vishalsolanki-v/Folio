package com.folio.app.feature.tools

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.EmptyState
import com.folio.app.core.designsystem.components.FolioBottomSheet
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.fill.FieldKind
import com.folio.app.core.fill.FormField
import com.folio.app.core.fill.ItemPainter
import com.folio.app.core.fill.Pen
import com.folio.app.core.fill.PhotoSignature
import com.folio.app.core.fill.Signature
import com.folio.app.core.fill.TextItem
import com.folio.app.formats.pdf.PasswordPrompt

/** Fill and sign: type into a PDF's form, add text, ticks, dates and a signature, and save a copy. */
@Composable
fun FillSignScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val vm: FillSignViewModel = viewModel { FillSignViewModel(container, createSavedStateHandle()) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.choose(uri) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FillSignViewModel.MIME)) { uri -> if (uri != null) vm.save(uri) }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val uri = state.savedUri
        val answer = snackbar.showSnackbar(message, actionLabel = if (uri != null) "Open" else null, withDismissAction = uri != null)
        vm.messageShown()
        if (answer == SnackbarResult.ActionPerformed && uri != null) onOpenFile(uri)
    }
    val leave = askBeforeLeaving(state.working, state.unsaved, onBack)
    var signing by rememberSaveable { mutableStateOf(false) }
    var listing by rememberSaveable { mutableStateOf(false) }

    FillSignContent(
        state = state,
        painter = vm.painter,
        snackbar = snackbar,
        render = vm::render,
        onBack = leave,
        onChoose = { pick.launch(arrayOf(FillSignViewModel.MIME)) },
        onPassword = vm::unlock,
        onTap = vm::tap,
        onBeginMove = vm::beginMove,
        onMove = vm::moveTo,
        onEndMove = vm::endMove,
        onPlace = { if (it == Placing.Sign) signing = true else vm.startPlacing(it) },
        onStopPlacing = vm::stopPlacing,
        onResize = vm::resize,
        onEdit = vm::editSelected,
        onDelete = { vm.delete() },
        onDeselect = vm::deselect,
        onPage = vm::showPage,
        onUndo = vm::undo,
        onList = { listing = true },
        onSave = { saveAs.launch(vm.outputName()) },
        onShare = { vm.share(context) },
    )

    state.typing?.let { typing ->
        val field = typing.field?.let { name -> state.fields.firstOrNull { it.name == name } }
        if (field?.kind == FieldKind.Choice) ChoiceDialog(field, state.value(field), onChosen = { vm.typed(typing, it) }, onDismiss = vm::cancelTyping)
        else TextDialog(typing, field, onDone = { vm.typed(typing, it) }, onDismiss = vm::cancelTyping)
    }
    if (signing) SignaturePad(
        painter = vm.painter,
        pen = state.draft.pen,
        onPen = vm::setPen,
        loadRemembered = vm::rememberedSignature,
        fromPhoto = vm::signatureFromPhoto,
        onChosen = { signature: Signature, keep: Boolean ->
            if (keep) vm.rememberSignature(signature)
            signing = false
            vm.startPlacing(Placing.Sign, signature)
        },
        onDismiss = { signing = false },
    )
    if (listing) FieldList(state, onDismiss = { listing = false }, onField = { field ->
        listing = false
        vm.stopPlacing()
        vm.showPage(field.page)
        vm.tap(field.box.x, field.box.y, null, field)
    })
}

@Composable
internal fun FillSignContent(
    state: FillSignState,
    painter: ItemPainter,
    snackbar: SnackbarHostState,
    render: suspend (Int, Int) -> Bitmap?,
    onBack: () -> Unit,
    onChoose: () -> Unit,
    onPassword: (String) -> Unit,
    onTap: (Float, Float, Long?, FormField?) -> Unit,
    onBeginMove: (Long) -> Unit,
    onMove: (Long, Float, Float) -> Unit,
    onEndMove: () -> Unit,
    onPlace: (Placing) -> Unit,
    onStopPlacing: () -> Unit,
    onResize: (Float) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDeselect: () -> Unit,
    onPage: (Int) -> Unit,
    onUndo: () -> Unit,
    onList: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    Scaffold(
        topBar = {
            FolioTopBar(if (state.ready) state.name.ifBlank { "Fill and sign" } else "Fill and sign", onBack = onBack) {
                if (state.ready) {
                    IconAction(R.drawable.ic_undo, "Undo", onUndo, enabled = state.canUndo && !state.working)
                    if (state.fields.any { !it.readOnly && it.kind != FieldKind.Signature }) IconAction(R.drawable.ic_description, "Form boxes", onList)
                    IconAction(R.drawable.ic_share, "Share", onShare, enabled = !state.working)
                } else if (state.uri != null && !state.loading) IconAction(R.drawable.ic_picture_as_pdf, "Choose another PDF", onChoose)
            }
        },
        bottomBar = { if (state.ready) FillBar(state, painter, onPlace, onStopPlacing, onResize, onEdit, onDelete, onDeselect, onPage, onSave) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when {
                state.loading -> LoadingSkeleton()
                state.locked -> PasswordPrompt(state.wrongPassword, Modifier, onPassword)
                !state.ready -> EmptyState(
                    title = if (state.error != null) "This PDF can't be opened" else "Fill in and sign a PDF",
                    body = state.error ?: "Type into a form, add text, ticks and the date, and sign. You get a new PDF, and the original stays as it is.",
                    actionLabel = if (state.error != null) "Choose another PDF" else "Choose PDF",
                    onAction = onChoose,
                )
                else -> Column(Modifier.fillMaxSize()) {
                    Notes(state)
                    if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth())
                    FillPage(state, painter, render, onTap, onBeginMove, onMove, onEndMove, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Notes(state: FillSignState) {
    val notes = buildList {
        if (state.signed) add("This PDF has a digital signature. Your copy is changed, so that signature will show as no longer valid.")
        if (state.xfa) add("This form was made for Adobe Reader. Folio fills its usual boxes; where there are none, tap Text and type on the page.")
        if (state.hasPassword) add("Your copy keeps the same password.")
        if (state.draft.isEmpty && state.placing == null) add(
            if (state.fields.any { !it.readOnly }) "Tap a blue box to fill it, or add text, ticks, the date and your signature anywhere."
            else "Choose what to add, then tap the page where it goes.",
        )
    }
    if (notes.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun FillBar(
    state: FillSignState,
    painter: ItemPainter,
    onPlace: (Placing) -> Unit,
    onStopPlacing: () -> Unit,
    onResize: (Float) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDeselect: () -> Unit,
    onPage: (Int) -> Unit,
    onSave: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.navigationBarsPadding().padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val selected = state.draft.item(state.selected)
            when {
                // Icons, so that Done stays on screen on a narrow phone.
                selected != null -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(R.drawable.ic_remove, "Smaller", { onResize(1 / 1.2f) })
                    IconAction(R.drawable.ic_add, "Bigger", { onResize(1.2f) })
                    if (selected is TextItem) IconAction(R.drawable.ic_edit, "Edit", onEdit)
                    IconAction(R.drawable.ic_delete, "Delete", onDelete)
                    Box(Modifier.weight(1f))
                    PillButton("Done", onDeselect, modifier = Modifier.padding(end = Spacing.sm))
                }
                state.placing != null -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.screen).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when (state.placing) {
                            Placing.Text -> "Tap where the text goes."
                            Placing.Date -> "Tap where the date goes."
                            Placing.Tick -> "Tap each place for a tick."
                            Placing.Sign -> if (state.fields.any { it.kind == FieldKind.Signature && it.page == state.page }) "Tap the signature box, or anywhere on the page." else "Tap where your signature goes."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(if (state.placing == Placing.Tick) "Done" else "Cancel", onStopPlacing, style = if (state.placing == Placing.Tick) PillStyle.Filled else PillStyle.Outline)
                }
                else -> Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    ToolButton("Text", R.drawable.ic_text_fields, !state.working) { onPlace(Placing.Text) }
                    ToolButton("Tick", R.drawable.ic_check, !state.working) { onPlace(Placing.Tick) }
                    ToolButton("Date", R.drawable.ic_event, !state.working) { onPlace(Placing.Date) }
                    ToolButton("Sign", R.drawable.ic_signature, !state.working) { onPlace(Placing.Sign) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                if (state.pages.size > 1) {
                    IconAction(R.drawable.ic_chevron_right, "Previous page", { onPage(state.page - 1) }, Modifier.rotate(180f), enabled = state.page > 0)
                    Text("Page ${state.page + 1} of ${state.pages.size}", style = MaterialTheme.typography.labelLarge)
                    IconAction(R.drawable.ic_chevron_right, "Next page", { onPage(state.page + 1) }, enabled = state.page < state.pages.size - 1)
                }
                Box(Modifier.weight(1f))
                PillButton(
                    if (!state.unsaved && !state.draft.isEmpty) "Saved" else "Save",
                    onSave,
                    modifier = Modifier.padding(end = Spacing.sm),
                    icon = R.drawable.ic_save,
                    enabled = !state.draft.isEmpty && !state.working,
                )
            }
        }
    }
}

/** Icon above label, all the same width, so that the four tools always fit. */
@Composable
private fun RowScope.ToolButton(label: String, @DrawableRes icon: Int, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.weight(1f),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
    ) {
        Column(
            Modifier.heightIn(min = 56.dp).padding(vertical = Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun TextDialog(typing: Typing, field: FormField?, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable(typing) { mutableStateOf(typing.text) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val limit = field?.maxLength?.takeIf { it > 0 } ?: TextItem.MAX_LENGTH
    val oneLine = field != null && !field.multiline
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field?.label ?: if (typing.itemId != null) "Edit text" else "Add text", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = (if (oneLine) it.replace('\n', ' ') else it).take(limit) },
                singleLine = oneLine,
                minLines = if (oneLine) 1 else 2,
                maxLines = if (oneLine) 1 else 6,
                supportingText = if (field?.maxLength?.let { it > 0 } == true) ({ Text("${text.length} of $limit") }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton({ onDone(text) }) { Text(if (field != null || typing.itemId != null) "Done" else "Add") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
}

@Composable
private fun ChoiceDialog(field: FormField, value: String, onChosen: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(field.options.indices.toList()) { i ->
                    val stored = field.optionValues.getOrElse(i) { field.options[i] }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(stored == value, role = Role.RadioButton) { onChosen(stored) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = stored == value, onClick = null)
                        Text(field.options[i], Modifier.padding(start = Spacing.md), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
}

/** Every box of the form as a list: easier than small boxes on a page, and readable with a screen reader. */
@Composable
private fun FieldList(state: FillSignState, onDismiss: () -> Unit, onField: (FormField) -> Unit) {
    // A radio group shows once; its buttons are chosen on the page.
    val shown = state.fields.filter { !it.readOnly && it.kind != FieldKind.Signature }.distinctBy { it.name to (it.kind == FieldKind.Radio) }
    FolioBottomSheet(onDismiss, title = "Form boxes") {
        LazyColumn(Modifier.heightIn(max = 520.dp)) {
            items(shown, key = { it.name + it.page + it.box.x + it.box.y }) { field ->
                val value = state.value(field)
                val shownValue = when (field.kind) {
                    FieldKind.Check -> if (field.isOn(value)) "Ticked" else "Not ticked"
                    FieldKind.Radio -> state.fields.firstOrNull { it.name == field.name && it.isOn(value) }?.let { "Chosen: ${it.onValue}" } ?: "Not chosen"
                    FieldKind.Choice -> field.shown(value).ifBlank { "Empty" }
                    else -> value.ifBlank { "Empty" }
                }
                Column(
                    Modifier.fillMaxWidth().clickable { onField(field) }.padding(horizontal = Spacing.xl, vertical = Spacing.md),
                ) {
                    Text(field.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("$shownValue · page ${field.page + 1}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider()
            }
        }
    }
}
