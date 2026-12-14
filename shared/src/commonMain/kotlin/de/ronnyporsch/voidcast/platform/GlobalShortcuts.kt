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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

    private val _scanNewReleases = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    /** Starts a scan for new releases, a full one (true) or a quick one (false); only collected while one can be started. */
    val scanNewReleases: SharedFlow<Boolean> = _scanNewReleases.asSharedFlow()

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

    private val _goHome = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Opens the start page, the overview of the playlists; only collected while logged in. */
    val goHome: SharedFlow<Unit> = _goHome.asSharedFlow()

    private val _scroll = MutableSharedFlow<ScrollCommand>(extraBufferCapacity = 1)
    /** Moves the list of the main view; only collected while there is one. */
    val scroll: SharedFlow<ScrollCommand> = _scroll.asSharedFlow()

    private val _sidebarMoves = MutableSharedFlow<ListMove>(extraBufferCapacity = 1)
    private val _mainMoves = MutableSharedFlow<ListMove>(extraBufferCapacity = 1)

    /** Moves through the list of [area] (Up/Down); only collected while there is one. */
    fun listMoves(area: KeyboardArea): SharedFlow<ListMove> = when (area) {
        KeyboardArea.Sidebar -> _sidebarMoves.asSharedFlow()
        KeyboardArea.Main -> _mainMoves.asSharedFlow()
    }

    private val _sidebarPlays = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _mainPlays = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Plays the selected item of the list of [area] (Enter), like a double click; only collected while there is one. */
    fun listPlays(area: KeyboardArea): SharedFlow<Unit> = when (area) {
        KeyboardArea.Sidebar -> _sidebarPlays.asSharedFlow()
        KeyboardArea.Main -> _mainPlays.asSharedFlow()
    }

    /** Where Up/Down move: Tab switches between the sidebar and the main view, a click goes to where it is. */
    var keyboardArea by mutableStateOf(KeyboardArea.Main)

    /** How many text fields have the focus (one, or none); Tab moves between them then. See `textFieldFocus`. */
    var focusedTextFields = 0

    private val _moveSelectedSongs = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    /** Moves the selected songs one place up (-1) or down (1) in the queue; only collected while they can be moved. */
    val moveSelectedSongs: SharedFlow<Int> = _moveSelectedSongs.asSharedFlow()

    /** Whether the focused element handled the last press of Space, e.g. a button that it clicks. */
    private var spacePressConsumed = false

    /**
     * Ctrl+K focuses the search, Ctrl+F the filter of the songs shown, Ctrl+L shows or hides the lyrics, Ctrl+Q
     * the queue, Ctrl+H opens the start page (Cmd on macOS),
     * F5 and Ctrl+R reload what is shown; on the new releases page F5 scans and Ctrl+F5 does a full scan instead.
     * Only desktop gets the F5 and Ctrl+R shortcuts, in browsers they reload the page.
     * Tab switches between the sidebar and the main view, unless it moves the focus on from a text field.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (event.key == Key.Tab && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed && focusedTextFields == 0) {
            return requestSwitchArea()
        }
        // Taken by the focused element, unless the press makes it to onUnhandledKeyEvent
        if (event.key == Key.Spacebar) spacePressConsumed = true
        if (event.key == Key.F5 && !event.isAltPressed && !event.isShiftPressed) {
            val full = event.isCtrlPressed || event.isMetaPressed
            return requestScanNewReleases(full) || (!full && requestRefresh())
        }
        if (!event.isCtrlPressed && !event.isMetaPressed) return false
        return when (event.key) {
            Key.K -> {
                requestSearchFocus()
                true
            }
            Key.F -> requestFilterFocus()
            Key.L -> requestToggleLyrics()
            Key.Q -> requestToggleQueue()
            Key.H -> requestGoHome()
            Key.R -> requestRefresh()
            else -> false
        }
    }

    /**
     * Ctrl+Right/Left skips to the next/previous song (Cmd on macOS), Right/Left seek 5 s forward/back, Space pauses
     * or resumes, F enters or leaves fullscreen for a video, Home/End and Page Up/Down move the main view's list, Up/Down
     * select in the list of the [keyboardArea] (with Shift or Ctrl several), Enter plays the selection there, Page Up/Down move the selected songs of the
     * queue. Only for key events nothing else handled, as text fields move the cursor with them and type
     * spaces.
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
        if ((event.key == Key.DirectionUp || event.key == Key.DirectionDown) && !event.isAltPressed) {
            return requestListMove(
                ListMove(
                    step = if (event.key == Key.DirectionDown) 1 else -1,
                    range = event.isShiftPressed,
                    add = event.isCtrlPressed || event.isMetaPressed,
                )
            )
        }
        if (event.isShiftPressed || event.isAltPressed) return false
        // Not when a text field has the focus, which may take it, e.g. to submit
        if ((event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isCtrlPressed && !event.isMetaPressed &&
            focusedTextFields == 0
        ) return requestListPlay()
        if (!event.isCtrlPressed && !event.isMetaPressed) return when (event.key) {
            Key.DirectionRight -> requestSeek(forward = true)
            Key.DirectionLeft -> requestSeek(forward = false)
            Key.MoveHome -> requestScroll(ScrollCommand.Top)
            Key.MoveEnd -> requestScroll(ScrollCommand.Bottom)
            Key.PageUp -> requestMoveSelectedSongs(-1) || requestScroll(ScrollCommand.PageUp)
            Key.PageDown -> requestMoveSelectedSongs(1) || requestScroll(ScrollCommand.PageDown)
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

    /** Returns false if no scan for new releases can be started here, so F5 reloads what is shown instead. */
    fun requestScanNewReleases(full: Boolean): Boolean {
        if (_scanNewReleases.subscriptionCount.value == 0) return false
        _scanNewReleases.tryEmit(full)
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

    /** Returns false if there is no list to move in, so the key does what it does otherwise. */
    fun requestListMove(move: ListMove): Boolean {
        // Without a sidebar, e.g. on the player screen, the main view has the keyboard
        val flow = if (keyboardArea == KeyboardArea.Sidebar && _sidebarMoves.subscriptionCount.value > 0) _sidebarMoves else _mainMoves
        if (flow.subscriptionCount.value == 0) return false
        flow.tryEmit(move)
        return true
    }

    /** Returns false if there is no list to play from, so Enter does what it does otherwise. */
    fun requestListPlay(): Boolean {
        val flow = if (keyboardArea == KeyboardArea.Sidebar && _sidebarPlays.subscriptionCount.value > 0) _sidebarPlays else _mainPlays
        if (flow.subscriptionCount.value == 0) return false
        flow.tryEmit(Unit)
        return true
    }

    /** Returns false if there is no sidebar, so Tab does what it does otherwise, e.g. moving between text fields. */
    fun requestSwitchArea(): Boolean {
        if (_sidebarMoves.subscriptionCount.value == 0) return false
        keyboardArea = when (keyboardArea) {
            KeyboardArea.Sidebar -> KeyboardArea.Main
            KeyboardArea.Main -> KeyboardArea.Sidebar
        }
        return true
    }

    /** Returns false if no selected songs of the queue can be moved, so Page Up/Down scroll instead. */
    fun requestMoveSelectedSongs(step: Int): Boolean {
        if (keyboardArea != KeyboardArea.Main || _moveSelectedSongs.subscriptionCount.value == 0) return false
        _moveSelectedSongs.tryEmit(step)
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

    /** Returns false if not logged in, so the shortcut can do what it does otherwise, e.g. the browser's history. */
    fun requestGoHome(): Boolean {
        if (_goHome.subscriptionCount.value == 0) return false
        _goHome.tryEmit(Unit)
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

/** The parts of the window with lists to move through with the keyboard, see [GlobalShortcuts.keyboardArea]. */
enum class KeyboardArea { Sidebar, Main }

/**
 * One press of Up ([step] -1) or Down (1) in a list: selects the item there, with Shift ([range]) the items from where
 * the selection started on, with Ctrl ([add]) in addition to those selected.
 */
data class ListMove(val step: Int, val range: Boolean = false, val add: Boolean = false)

/** Hooks [GlobalShortcuts] into platforms whose window isn't reachable from the app's entry point. */
expect fun installGlobalShortcutListener()
