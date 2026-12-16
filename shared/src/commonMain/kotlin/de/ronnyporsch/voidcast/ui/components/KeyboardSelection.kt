package de.ronnyporsch.voidcast.ui.components

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.platform.GlobalShortcuts
import de.ronnyporsch.voidcast.platform.KeyboardArea
import de.ronnyporsch.voidcast.platform.ListMove
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Height of [CollapsedHeaderOverlay], which covers the top of the list below it. */
val COLLAPSED_HEADER_HEIGHT = 60.dp

/** Marks a text field, so Tab moves the focus on from it rather than switching [KeyboardArea]s. */
fun Modifier.textFieldFocus(): Modifier = composed {
    val focused = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (focused[0]) GlobalShortcuts.focusedTextFields-- }
    }
    onFocusChanged {
        if (it.isFocused != focused[0]) {
            focused[0] = it.isFocused
            GlobalShortcuts.focusedTextFields += if (it.isFocused) 1 else -1
        }
    }
}

/** Makes [area] the one Up/Down move in when the pointer presses within this element, e.g. clicking a song. */
fun Modifier.keyboardArea(area: KeyboardArea): Modifier = pointerInput(area) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        GlobalShortcuts.keyboardArea = area
    }
}

/**
 * Selects the [items] of a list with the keyboard (desktop and web): Up/Down select the next or previous one, with
 * Shift the ones from where the selection started on, with Ctrl in addition to those selected. The list scrolls to it.
 * Enter plays from the one moved to last ([onPlay], as a double click would; the first selected if it got clicked).
 * [key] gives the keys of the lazy list's items; only the list of the [area] that has the keyboard moves, see
 * [GlobalShortcuts.keyboardArea]. [topInset] is how much of the list's top is covered, e.g. by [CollapsedHeaderOverlay].
 */
@Composable
fun <T> KeyboardSelection(
    items: List<T>,
    id: (T) -> String,
    isSelected: (String) -> Boolean,
    onChange: (Set<String>) -> Unit,
    key: (index: Int, item: T) -> Any,
    state: LazyListState,
    topInset: Dp = 0.dp,
    area: KeyboardArea = KeyboardArea.Main,
    onPlay: ((index: Int, item: T) -> Unit)? = null,
) {
    val revealer = rememberRevealer(state, topInset)
    KeyboardSelection(items, id, isSelected, onChange, key, { revealer }, area, onPlay)
}

/**
 * See [KeyboardSelection]; for [items] spread over lists side by side, e.g. columns. [listIndex] tells which of the
 * [states] holds the item at an index; the item keeps the key [key] gives it there.
 */
@Composable
fun <T> KeyboardSelection(
    items: List<T>,
    id: (T) -> String,
    isSelected: (String) -> Boolean,
    onChange: (Set<String>) -> Unit,
    key: (index: Int, item: T) -> Any,
    states: List<LazyListState>,
    listIndex: (index: Int) -> Int,
    area: KeyboardArea = KeyboardArea.Main,
    onPlay: ((index: Int, item: T) -> Unit)? = null,
) {
    val revealers = states.map { state -> androidx.compose.runtime.key(state) { rememberRevealer(state, 0.dp) } }
    KeyboardSelection(items, id, isSelected, onChange, key, { revealers[listIndex(it).coerceIn(revealers.indices)] }, area, onPlay)
}

/** See [KeyboardSelection]; for songs that span whole rows of a grid. */
@Composable
fun <T> KeyboardSelection(
    items: List<T>,
    id: (T) -> String,
    isSelected: (String) -> Boolean,
    onChange: (Set<String>) -> Unit,
    key: (index: Int, item: T) -> Any,
    state: LazyGridState,
    topInset: Dp = 0.dp,
    area: KeyboardArea = KeyboardArea.Main,
    onPlay: ((index: Int, item: T) -> Unit)? = null,
) {
    val revealer = rememberRevealer(state, topInset)
    KeyboardSelection(items, id, isSelected, onChange, key, { revealer }, area, onPlay)
}

/** See [KeyboardSelection]; for the items of a [TouchSelection]. */
@Composable
fun <T> KeyboardSelection(
    selection: TouchSelection<T>,
    state: LazyListState,
    topInset: Dp = 0.dp,
    area: KeyboardArea = KeyboardArea.Main,
    onPlay: ((index: Int, item: T) -> Unit)? = null,
) = KeyboardSelection(
    items = selection.items,
    id = selection.id,
    isSelected = { it in selection.selectedIds },
    onChange = selection.onChange,
    key = selection.key,
    state = state,
    topInset = topInset,
    area = area,
    onPlay = onPlay,
)

/** See [KeyboardSelection]; for the items of a [TouchSelection] that span whole rows of a grid. */
@Composable
fun <T> KeyboardSelection(
    selection: TouchSelection<T>,
    state: LazyGridState,
    topInset: Dp = 0.dp,
    area: KeyboardArea = KeyboardArea.Main,
    onPlay: ((index: Int, item: T) -> Unit)? = null,
) = KeyboardSelection(
    items = selection.items,
    id = selection.id,
    isSelected = { it in selection.selectedIds },
    onChange = selection.onChange,
    key = selection.key,
    state = state,
    topInset = topInset,
    area = area,
    onPlay = onPlay,
)

/** Where the keyboard is in a list: the item moved to last, and where a selection with Shift started. */
private class Cursor {
    var index = -1
    var anchor = -1
    /** The selection after the last move; another one means it got changed since, e.g. by a click. */
    var selection: Set<String>? = null
}

@Composable
private fun <T> KeyboardSelection(
    items: List<T>,
    id: (T) -> String,
    isSelected: (String) -> Boolean,
    onChange: (Set<String>) -> Unit,
    key: (index: Int, item: T) -> Any,
    /** The revealer of the list that holds the item at an index. */
    revealer: (Int) -> Revealer,
    area: KeyboardArea,
    onPlay: ((Int, T) -> Unit)?,
) {
    val currentRevealer by rememberUpdatedState(revealer)
    val currentItems by rememberUpdatedState(items)
    val currentId by rememberUpdatedState(id)
    val currentIsSelected by rememberUpdatedState(isSelected)
    val currentOnChange by rememberUpdatedState(onChange)
    val currentKey by rememberUpdatedState(key)
    val currentOnPlay by rememberUpdatedState(onPlay)
    val cursor = remember { Cursor() }
    if (onPlay != null) LaunchedEffect(area) {
        GlobalShortcuts.listPlays(area).collect {
            val items = currentItems
            val selected = items.indices.filter { currentIsSelected(currentId(items[it])) }
            val selectedIds = selected.mapTo(mutableSetOf()) { currentId(items[it]) }
            val index = cursor.index.takeIf { cursor.selection == selectedIds && it in selected } ?: selected.firstOrNull()
            if (index != null) currentOnPlay?.invoke(index, items[index])
        }
    }
    LaunchedEffect(area) {
        GlobalShortcuts.listMoves(area).collect { move ->
            val items = currentItems
            if (items.isEmpty()) return@collect
            val selected = items.indices.filter { currentIsSelected(currentId(items[it])) }
            val selectedIds = selected.mapTo(mutableSetOf()) { currentId(items[it]) }
            if (cursor.selection != selectedIds || cursor.index !in selected) {
                // Go on from the selection as it is, at its end in the direction moved
                cursor.index = (if (move.step > 0) selected.lastOrNull() else selected.firstOrNull()) ?: -1
                cursor.anchor = (if (move.step > 0) selected.firstOrNull() else selected.lastOrNull()) ?: -1
            }
            val target = if (cursor.index < 0) 0 else (cursor.index + move.step).coerceIn(items.indices)
            if (cursor.anchor !in items.indices || !move.range) cursor.anchor = target
            val selection = when {
                move.range -> items.subList(min(cursor.anchor, target), max(cursor.anchor, target) + 1).mapTo(mutableSetOf(), currentId)
                move.add -> selectedIds + currentId(items[target])
                else -> setOf(currentId(items[target]))
            }
            cursor.index = target
            cursor.selection = selection
            currentOnChange(selection)
            currentRevealer(target).reveal(items, target, currentKey)
        }
    }
}

/**
 * Moves through the [items] of a sidebar with the keyboard: Up/Down open the next or previous one. [selectedIndex] is
 * the one open, -1 if none is; [key] gives the keys of the lazy list's items. Items that can't be opened, e.g. folders,
 * get skipped.
 */
@Composable
fun <T> KeyboardSidebarNavigation(
    items: List<T>,
    selectedIndex: Int,
    key: (index: Int, item: T) -> Any,
    state: LazyListState,
    onOpen: (T) -> Unit,
    canOpen: (T) -> Boolean = { true },
    /** Plays the open item (Enter), as a double click would; null where items can't be played. */
    onPlay: ((T) -> Unit)? = null,
) {
    val currentItems by rememberUpdatedState(items)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentKey by rememberUpdatedState(key)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentCanOpen by rememberUpdatedState(canOpen)
    val currentOnPlay by rememberUpdatedState(onPlay)
    val revealer = rememberRevealer(state, 0.dp)
    // The item opened last, and the one open before: opening takes a moment, keys held down move on meanwhile
    val cursor = remember { Cursor() }
    fun openIndex(): Int {
        val selectedIndex = currentSelectedIndex
        return if (selectedIndex == cursor.anchor || selectedIndex == cursor.index) cursor.index else selectedIndex
    }
    if (onPlay != null) LaunchedEffect(Unit) {
        GlobalShortcuts.listPlays(KeyboardArea.Sidebar).collect {
            val item = currentItems.getOrNull(openIndex())?.takeIf(currentCanOpen) ?: return@collect
            currentOnPlay?.invoke(item)
        }
    }
    LaunchedEffect(revealer) {
        GlobalShortcuts.listMoves(KeyboardArea.Sidebar).collect { move ->
            val items = currentItems
            val selectedIndex = currentSelectedIndex
            val from = openIndex()
            val direction = if (move.step > 0) 1 else -1
            var target = if (from !in items.indices) (if (direction > 0) 0 else items.lastIndex) else from + direction
            while (target in items.indices && !currentCanOpen(items[target])) target += direction
            if (target !in items.indices) return@collect
            cursor.anchor = selectedIndex
            cursor.index = target
            currentOnOpen(items[target])
            revealer.reveal(items, target, currentKey)
        }
    }
}

/** Brings items of a lazy list or grid into view. */
private class Revealer(
    private val visibleItems: () -> List<VisibleItem>,
    /** The part of the list not covered by its content padding (and the [CollapsedHeaderOverlay]). */
    private val viewport: () -> IntRange,
    private val totalItems: () -> Int,
    private val scrollToItem: suspend (Int) -> Unit,
    private val scrollBy: suspend (Float) -> Unit,
) {
    class VisibleItem(val index: Int, val key: Any, val offset: Int, val size: Int)

    /** Scrolls so the item at [target] of [items] is in full view, as little as possible. */
    suspend fun <T> reveal(items: List<T>, target: Int, key: (Int, T) -> Any) {
        val targetKey = key(target, items[target])
        var item = visibleItems().firstOrNull { it.key == targetKey }
        if (item == null) {
            // The list may hold other items (headers) as well: count on from a visible one of the items
            val nearby = (max(0, target - NEARBY) until min(items.size, target + NEARBY + 1)).associateBy { key(it, items[it]) }
            val reference = visibleItems()
                .mapNotNull { visible -> nearby[visible.key]?.let { visible to it } }
                .minByOrNull { abs(it.second - target) }
                ?: return
            val below = target > reference.second
            scrollToItem((reference.first.index + target - reference.second).coerceIn(0, max(0, totalItems() - 1)))
            item = visibleItems().firstOrNull { it.key == targetKey } ?: return
            // Moving down, it is the last in view rather than the first
            if (below) {
                scrollBy(-(viewport().last - item.offset - item.size).coerceAtLeast(0).toFloat())
                return
            }
        }
        val view = viewport()
        when {
            item.offset < view.first -> scrollBy((item.offset - view.first).toFloat())
            item.offset + item.size > view.last -> scrollBy((item.offset + item.size - view.last).toFloat())
        }
    }

    private companion object {
        /** How many items away a visible one may be to work out where the item to reveal is. */
        const val NEARBY = 200
    }
}

@Composable
private fun rememberRevealer(state: LazyListState, topInset: Dp): Revealer {
    val inset = with(LocalDensity.current) { topInset.roundToPx() }
    return remember(state, inset) {
        Revealer(
            visibleItems = { state.layoutInfo.visibleItemsInfo.map { Revealer.VisibleItem(it.index, it.key, it.offset, it.size) } },
            viewport = {
                val info = state.layoutInfo
                (info.viewportStartOffset + info.beforeContentPadding + inset)..(info.viewportEndOffset - info.afterContentPadding)
            },
            totalItems = { state.layoutInfo.totalItemsCount },
            scrollToItem = { state.scrollToItem(it) },
            scrollBy = { state.scrollBy(it) },
        )
    }
}

@Composable
private fun rememberRevealer(state: LazyGridState, topInset: Dp): Revealer {
    val inset = with(LocalDensity.current) { topInset.roundToPx() }
    return remember(state, inset) {
        Revealer(
            visibleItems = {
                state.layoutInfo.visibleItemsInfo.map { Revealer.VisibleItem(it.index, it.key, it.offset.y, it.size.height) }
            },
            viewport = {
                val info = state.layoutInfo
                (info.viewportStartOffset + info.beforeContentPadding + inset)..(info.viewportEndOffset - info.afterContentPadding)
            },
            totalItems = { state.layoutInfo.totalItemsCount },
            scrollToItem = { state.scrollToItem(it) },
            scrollBy = { state.scrollBy(it) },
        )
    }
}
