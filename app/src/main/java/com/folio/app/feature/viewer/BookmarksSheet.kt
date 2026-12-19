package com.folio.app.feature.viewer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folio.app.R
import com.folio.app.core.data.Bookmark
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FilterChipsRow
import com.folio.app.core.designsystem.components.FolioBottomSheet
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.viewer.ContentsEntry

/** The user's own bookmarks, and the document's chapters when it has any. */
@Composable
internal fun BookmarksSheet(
    bookmarks: List<Bookmark>,
    contents: List<ContentsEntry>,
    /** The page on screen, from 0. */
    page: Int,
    onJump: (Int) -> Unit,
    onName: (Bookmark, String) -> Unit,
    onRemove: (Bookmark) -> Unit,
    onRestore: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    // Chapters first only when there is nothing else to show.
    var showContents by rememberSaveable { mutableStateOf(bookmarks.isEmpty() && contents.isNotEmpty()) }
    var naming by rememberSaveable { mutableStateOf<Int?>(null) } // a page
    // Removed ones stay in the list with Undo until the sheet closes.
    val removed = remember { mutableStateMapOf<Int, Bookmark>() }
    FolioBottomSheet(onDismiss, title = if (contents.isEmpty()) "Bookmarks" else null) {
        if (contents.isNotEmpty()) {
            FilterChipsRow(listOf("Bookmarks", "Contents"), if (showContents) 1 else 0, { showContents = it == 1 }, Modifier.padding(start = Spacing.xs, bottom = Spacing.sm))
        }
        if (showContents && contents.isNotEmpty()) {
            Contents(contents, page, Modifier.weight(1f, fill = false)) { onDismiss(); onJump(it) }
        } else {
            val rows = (bookmarks + removed.values.filter { gone -> bookmarks.none { it.page == gone.page } }).sortedBy { it.page }
            if (rows.isEmpty()) Text(
                "No bookmarks yet. Tap the bookmark button at the top to mark the page you're on.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.lg),
            )
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(rows, key = { it.page }) { bookmark ->
                    val gone = bookmarks.none { it.page == bookmark.page }
                    BookmarkRow(
                        bookmark, gone,
                        onOpen = { onDismiss(); onJump(bookmark.page) },
                        onName = { naming = bookmark.page },
                        onRemove = { removed[bookmark.page] = bookmark; onRemove(bookmark) },
                        onUndo = { removed.remove(bookmark.page); onRestore(bookmark) },
                    )
                }
            }
        }
    }
    bookmarks.firstOrNull { it.page == naming }?.let { bookmark -> NameDialog(bookmark, onConfirm = { onName(bookmark, it); naming = null }, onDismiss = { naming = null }) }
}

@Composable
private fun BookmarkRow(bookmark: Bookmark, gone: Boolean, onOpen: () -> Unit, onName: () -> Unit, onRemove: () -> Unit, onUndo: () -> Unit) {
    val place = "Page ${bookmark.page + 1}"
    val title = bookmark.label.ifEmpty { place }
    val alpha = if (gone) 0.38f else 1f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = !gone, onClick = onOpen).padding(start = Spacing.xl, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Spacing.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (gone) Text("Removed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (bookmark.label.isNotEmpty()) Text(place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (gone) {
            TextButton(onUndo) { Text("Undo") }
        } else {
            IconAction(R.drawable.ic_edit, "Name $title", onName)
            IconAction(R.drawable.ic_close, "Remove $title", onRemove)
        }
    }
}

@Composable
private fun Contents(contents: List<ContentsEntry>, page: Int, modifier: Modifier, onOpen: (Int) -> Unit) {
    // The chapter being read: the last one that starts on this page or before it.
    val current = remember(contents, page) { contents.indices.filter { contents[it].page <= page }.maxByOrNull { contents[it].page * 10_000L + it } ?: -1 }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    LazyColumn(modifier, state = list) {
        itemsIndexed(contents) { index, entry ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOpen(entry.page) }
                    .padding(start = Spacing.xl + 16.dp * entry.level.coerceAtMost(4), end = Spacing.xl, top = Spacing.sm, bottom = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                val colour = if (index == current) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                Text(
                    entry.title, color = colour, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    style = if (entry.level == 0) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                )
                Text("${entry.page + 1}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NameDialog(bookmark: Bookmark, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(bookmark.label, TextRange(0, bookmark.label.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name this bookmark", style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                label = { Text("Name") },
                placeholder = { Text("Page ${bookmark.page + 1}") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(field.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton({ onConfirm(field.text) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
}
