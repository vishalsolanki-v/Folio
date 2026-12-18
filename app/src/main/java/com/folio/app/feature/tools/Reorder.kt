package com.folio.app.feature.tools

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback

/** Drag-to-reorder for a lazy list whose movable rows have String keys. Only the [count] rows from [first] on move. */
@Stable
class ReorderState(private val list: LazyListState, private val first: Int, private val count: () -> Int, private val onMove: (from: Int, to: Int) -> Unit) {
    var dragged by mutableStateOf<String?>(null)
        private set

    /** How far the dragged row is drawn from its place in the list, in pixels. */
    var shift by mutableFloatStateOf(0f)
        private set
    private var expectedIndex = -1

    private fun row(): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { item -> item.key == dragged }

    fun start(key: String) {
        dragged = key
        shift = 0f
        expectedIndex = row()?.index ?: -1
    }

    fun stop() {
        dragged = null
        shift = 0f
    }

    fun dragBy(distance: Float) {
        if (dragged == null) return
        shift += distance
        val row = row() ?: return
        if (row.index != expectedIndex) return // the last swap isn't laid out yet
        val middle = row.offset + shift + row.size / 2f
        val over = list.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            item.index in first until first + count() && item.index != row.index && middle >= item.offset && middle < item.offset + item.size
        } ?: return
        val newOffset = if (over.index > row.index) over.offset + over.size - row.size else over.offset
        val topIndex = list.firstVisibleItemIndex
        // A lazy list follows its top row when that row moves; keep it where it is instead.
        if (topIndex in minOf(row.index, over.index)..maxOf(row.index, over.index)) list.requestScrollToItem(topIndex, list.firstVisibleItemScrollOffset)
        shift += row.offset - newOffset
        expectedIndex = over.index
        onMove(row.index - first, over.index - first)
    }

    /** While the row is held past an edge, scrolls the list towards it. */
    internal suspend fun scrollAtEdges() {
        while (dragged != null) {
            withFrameNanos { }
            val row = row() ?: continue
            val top = row.offset + shift
            val info = list.layoutInfo
            val over = when {
                top < info.viewportStartOffset -> top - info.viewportStartOffset
                top + row.size > info.viewportEndOffset -> top + row.size - info.viewportEndOffset
                else -> 0f
            }
            if (over != 0f) dragBy(list.scrollBy((over * 0.15f).coerceIn(-30f, 30f)))
        }
    }
}

@Composable
fun rememberReorderState(list: LazyListState, first: Int, count: Int, onMove: (Int, Int) -> Unit): ReorderState {
    val rows by rememberUpdatedState(count)
    val move by rememberUpdatedState(onMove)
    val state = remember(list, first) { ReorderState(list, first, { rows }) { from, to -> move(from, to) } }
    LaunchedEffect(state.dragged) { state.scrollAtEdges() }
    return state
}

/** Put on a row's handle: it drags at once, without a long press. */
@Composable
fun Modifier.reorderHandle(state: ReorderState, key: String): Modifier {
    val haptics = LocalHapticFeedback.current
    return pointerInput(state, key) {
        detectDragGestures(
            onDragStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); state.start(key) },
            onDragEnd = state::stop,
            onDragCancel = state::stop,
        ) { change, amount ->
            change.consume()
            state.dragBy(amount.y)
        }
    }
}
