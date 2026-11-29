package de.ronnyporsch.voidcast.platform

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * App-wide keyboard shortcuts that work no matter which element has focus (or whether any has).
 * Compose only routes key events to the focused node, so platforms feed them in from the window:
 * desktop via `Window(onPreviewKeyEvent, onKeyEvent)`, web via a document listener ([installGlobalShortcutListener]).
 */
object GlobalShortcuts {
    private val _focusSearch = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val focusSearch: SharedFlow<Unit> = _focusSearch.asSharedFlow()

    private val _focusFilter = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Focuses the filter of the songs shown, e.g. those of a playlist; only collected while there is one. */
    val focusFilter: SharedFlow<Unit> = _focusFilter.asSharedFlow()

    private val _skip = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    /** Skips to the next song (true) or the previous one (false). */
    val skip: SharedFlow<Boolean> = _skip.asSharedFlow()

    private val _seek = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    /** Seeks [SEEK_STEP_MS] forward (true) or back (false) in the song. */
    val seek: SharedFlow<Boolean> = _seek.asSharedFlow()

    /** How far Left/Right seek. */
    const val SEEK_STEP_MS = 5_000L

    private val _refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Reloads what the screen (and the sidebar) shows. */
    val refresh: SharedFlow<Unit> = _refresh.asSharedFlow()

    private val _playPause = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Pauses or resumes playback. */
    val playPause: SharedFlow<Unit> = _playPause.asSharedFlow()

    private val _toggleVideoFullscreen = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Enters or leaves fullscreen for the video playing; only collected while one is. */
    val toggleVideoFullscreen: SharedFlow<Unit> = _toggleVideoFullscreen.asSharedFlow()

    private val _toggleLyrics = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Shows or hides the lyrics of the current song; only collected while it has some. */
    val toggleLyrics: SharedFlow<Unit> = _toggleLyrics.asSharedFlow()

    private val _toggleQueue = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Shows or hides the queue; only collected while a song is playing. */
    val toggleQueue: SharedFlow<Unit> = _toggleQueue.asSharedFlow()

    private val _scroll = MutableSharedFlow<ScrollCommand>(extraBufferCapacity = 1)
    /** Moves the list of the main view; only collected while there is one. */
    val scroll: SharedFlow<ScrollCommand> = _scroll.asSharedFlow()

    /** Whether the focused element handled the last press of Space, e.g. a button that it clicks. */
    private var spacePressConsumed = false

    /**
     * Ctrl+K focuses the search, Ctrl+F the filter of the songs shown, Ctrl+L shows or hides the lyrics, Ctrl+Q
     * the queue (Cmd on macOS),
     * F5 and Ctrl+R reload what is shown. Only desktop gets the reload shortcuts, in browsers they reload the page.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        // Taken by the focused element, unless the press makes it to onUnhandledKeyEvent
        if (event.key == Key.Spacebar) spacePressConsumed = true
        if (event.key == Key.F5 && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed) return requestRefresh()
        if (!event.isCtrlPressed && !event.isMetaPressed) return false
        return when (event.key) {
            Key.K -> {
                requestSearchFocus()
                true
            }
            Key.F -> requestFilterFocus()
            Key.L -> requestToggleLyrics()
            Key.Q -> requestToggleQueue()
            Key.R -> requestRefresh()
            else -> false
        }
    }

    /**
     * Ctrl+Right/Left skips to the next/previous song (Cmd on macOS), Right/Left seek 5 s forward/back, Space pauses
     * or resumes, F enters or leaves fullscreen for a video, Home/End and Page Up/Down move the main view's list. Only
     * for key events nothing else handled, as text fields move the cursor with them and type spaces.
     */
    fun onUnhandledKeyEvent(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyDown && event.key == Key.Spacebar) spacePressConsumed = false
        // Text fields only take the typed character, not the key press, so react to the former. Focused buttons
        // (a click focuses them) do the opposite: Space clicks them, and must not pause or resume on top of that
        if (event.type == KeyEventType.Unknown && event.utf16CodePoint == ' '.code &&
            !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
        ) {
            return !spacePressConsumed && requestPlayPause()
        }
        if (event.type == KeyEventType.Unknown && (event.utf16CodePoint == 'f'.code || event.utf16CodePoint == 'F'.code) &&
            !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
        ) {
            return requestToggleVideoFullscreen()
        }
        if (event.type != KeyEventType.KeyDown) return false
        if (event.isShiftPressed || event.isAltPressed) return false
        if (!event.isCtrlPressed && !event.isMetaPressed) return when (event.key) {
            Key.DirectionRight -> requestSeek(forward = true)
            Key.DirectionLeft -> requestSeek(forward = false)
            Key.MoveHome -> requestScroll(ScrollCommand.Top)
            Key.MoveEnd -> requestScroll(ScrollCommand.Bottom)
            Key.PageUp -> requestScroll(ScrollCommand.PageUp)
            Key.PageDown -> requestScroll(ScrollCommand.PageDown)
            else -> false
        }
        return when (event.key) {
            Key.DirectionRight -> requestSkip(next = true)
            Key.DirectionLeft -> requestSkip(next = false)
            else -> false
        }
    }

    fun requestSearchFocus() {
        _focusSearch.tryEmit(Unit)
    }

    /** Returns false if no filter is shown, so the shortcut can do what it does otherwise, e.g. the browser's search. */
    fun requestFilterFocus(): Boolean {
        if (_focusFilter.subscriptionCount.value == 0) return false
        _focusFilter.tryEmit(Unit)
        return true
    }

    fun requestSkip(next: Boolean): Boolean {
        _skip.tryEmit(next)
        return true
    }

    fun requestSeek(forward: Boolean): Boolean {
        _seek.tryEmit(forward)
        return true
    }

    fun requestRefresh(): Boolean {
        _refresh.tryEmit(Unit)
        return true
    }

    fun requestPlayPause(): Boolean {
        _playPause.tryEmit(Unit)
        return true
    }

    /** Returns false if the main view has no list to move, so the key does what it does otherwise. */
    fun requestScroll(command: ScrollCommand): Boolean {
        if (_scroll.subscriptionCount.value == 0) return false
        _scroll.tryEmit(command)
        return true
    }

    /** Returns false if the current song has no lyrics, so the shortcut can do what it does otherwise, e.g. in browsers. */
    fun requestToggleLyrics(): Boolean {
        if (_toggleLyrics.subscriptionCount.value == 0) return false
        _toggleLyrics.tryEmit(Unit)
        return true
    }

    /** Returns false if nothing is playing, so the shortcut can do what it does otherwise. */
    fun requestToggleQueue(): Boolean {
        if (_toggleQueue.subscriptionCount.value == 0) return false
        _toggleQueue.tryEmit(Unit)
        return true
    }

    /** Returns false if no video is playing, so F does what it does otherwise. */
    fun requestToggleVideoFullscreen(): Boolean {
        if (_toggleVideoFullscreen.subscriptionCount.value == 0) return false
        _toggleVideoFullscreen.tryEmit(Unit)
        return true
    }
}

/** How [GlobalShortcuts.scroll] moves the list of the main view. */
enum class ScrollCommand { Top, Bottom, PageUp, PageDown }

/** Hooks [GlobalShortcuts] into platforms whose window isn't reachable from the app's entry point. */
expect fun installGlobalShortcutListener()
