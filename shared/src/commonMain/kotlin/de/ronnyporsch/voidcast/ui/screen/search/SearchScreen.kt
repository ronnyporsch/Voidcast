package de.ronnyporsch.voidcast.ui.screen.search

import de.ronnyporsch.voidcast.ui.components.KeyboardSelection
import de.ronnyporsch.voidcast.ui.components.RefreshingIndicator
import de.ronnyporsch.voidcast.domain.model.isYouTubeId
import de.ronnyporsch.voidcast.ui.components.YouTubeIcon
import de.ronnyporsch.voidcast.ui.components.videoDownloadStatus
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Playlist
import de.ronnyporsch.voidcast.domain.model.youTubeArtistId
import de.ronnyporsch.voidcast.ui.LocalCoverArtUrlProvider
import de.ronnyporsch.voidcast.ui.components.ArtistImage
import de.ronnyporsch.voidcast.ui.components.DownloadedIndicator
import de.ronnyporsch.voidcast.ui.components.LocalDownloadedCollections
import de.ronnyporsch.voidcast.ui.components.ClickableArtistText
import de.ronnyporsch.voidcast.ui.components.CoverArtImage
import de.ronnyporsch.voidcast.ui.components.PluginMissingWarning
import de.ronnyporsch.voidcast.ui.components.SelectableAlbum
import de.ronnyporsch.voidcast.ui.components.SongRow
import de.ronnyporsch.voidcast.ui.components.rememberAlbumSelection
import de.ronnyporsch.voidcast.ui.components.RememberScrollPosition
import de.ronnyporsch.voidcast.ui.components.LocalScrollPositions
import de.ronnyporsch.voidcast.ui.components.ScrollPosition
import de.ronnyporsch.voidcast.ui.components.ScrollPositions
import de.ronnyporsch.voidcast.ui.components.VerticalScrollbar
import de.ronnyporsch.voidcast.ui.components.contextMenuSongs
import de.ronnyporsch.voidcast.ui.components.AlbumTouchSelectionBar
import de.ronnyporsch.voidcast.ui.components.TouchSelectionBar
import de.ronnyporsch.voidcast.ui.components.rememberAlbumTouchSelection
import de.ronnyporsch.voidcast.ui.components.rememberTouchSelection
import de.ronnyporsch.voidcast.ui.components.touchSelection
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.ui.components.YouTubeDownloadButton
import de.ronnyporsch.voidcast.ui.components.YouTubeDownloadMessage
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray

/** From this width on, library and YouTube Music results are shown side by side. */
private val SPLIT_WIDTH = 840.dp

/** How far the width has to go past [SPLIT_WIDTH] to switch, so resizing right at it doesn't flip back and forth. */
private val SPLIT_MARGIN = 20.dp

/** Names of the result lists for [RememberScrollPosition]: one list of all results, or the two columns. */
private const val SINGLE_LIST = "list"
private const val LIBRARY_LIST = "library"
private const val YOUTUBE_LIST = "youtube"

@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    currentSongId: String? = null,
) {
    val state by viewModel.state.collectAsState()
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val wasWide = remember { booleanArrayOf(false) }
        val wide = when {
            maxWidth >= SPLIT_WIDTH + SPLIT_MARGIN -> true
            maxWidth < SPLIT_WIDTH - SPLIT_MARGIN -> false
            else -> wasWide[0]
        }
        wasWide[0] = wide
        SearchContent(state, viewModel, currentSongId, split = wide && state.youTubeAvailable)
    }
}

/** Scroll states of the results: [library] is the one list of all of them, unless there is the [youTube] column. */
private class SearchLists(val library: LazyListState, val youTube: LazyListState?)

/**
 * The lists for the layout switched to, showing what was in view: the item at the top of the one list stays at the top
 * of its column, and the other way round, the column that was scrolled (the library's, if both were). [librarySize]
 * is the number of library items in the one list; the library column has its title above them. The positions are saved as well, so [RememberScrollPosition]
 * restores them rather than older ones.
 */
private fun SearchLists.switchedTo(split: Boolean, librarySize: Int, positions: ScrollPositions?): SearchLists {
    fun LazyListState.position() = ScrollPosition(firstVisibleItemIndex, firstVisibleItemScrollOffset)
    val top = ScrollPosition(0)
    val library: ScrollPosition
    var youTube: ScrollPosition? = null
    if (split) {
        val shown = this.library.position()
        if (shown.index < librarySize) {
            // The column has the library title above the items, unless at the top, where it stays in view
            library = if (shown == top) top else ScrollPosition(shown.index + 1, shown.offset)
            youTube = top
        } else {
            library = top
            youTube = ScrollPosition(shown.index - librarySize, shown.offset)
        }
        positions?.set(LIBRARY_LIST, library)
        positions?.set(YOUTUBE_LIST, youTube)
    } else {
        val shownLibrary = this.library.position()
        val shownYouTube = this.youTube?.position() ?: top
        library = if (shownLibrary == top && shownYouTube != top) {
            ScrollPosition(librarySize + shownYouTube.index, shownYouTube.offset)
        } else if (shownLibrary.index == 0) top
        else ScrollPosition(shownLibrary.index - 1, shownLibrary.offset)
        positions?.set(SINGLE_LIST, library)
    }
    return SearchLists(
        LazyListState(library.index, library.offset),
        youTube?.let { LazyListState(it.index, it.offset) },
    )
}

/** An item of the result lists, with its [key] in the lazy list. */
private sealed class SearchItem(val key: Any) {
    data object PluginMissing : SearchItem("plugin-missing")
    class Header(val text: String, key: String = "header-$text") : SearchItem(key)
    class LibraryArtist(val artist: Artist) : SearchItem("artist-${artist.id}")
    class LibraryAlbum(val album: Album) : SearchItem("album-${album.id}")
    class LibrarySong(val song: Song, val index: Int, key: Any) : SearchItem(key)
    class LibraryPlaylist(val playlist: Playlist) : SearchItem("playlist-${playlist.id}")
    class NoResults(val text: String) : SearchItem("no-results")
    /** Title of the library column, when results are shown side by side. */
    data object LibraryHeader : SearchItem("library-header")
    data object YouTubeHeader : SearchItem("yt-header")
    class YouTubeError(val message: String) : SearchItem("yt-error")
    data object YouTubeEmpty : SearchItem("yt-empty")
    class YouTubeArtist(val artist: Artist) : SearchItem("yt-artist-${artist.id}")
    class YouTubeSong(val song: Song, val index: Int, key: Any) : SearchItem(key)
}

/** Artists, albums, songs, then the user's own playlists; with [split], a note if there are none. */
private fun buildLibraryItems(state: SearchState, split: Boolean, songKey: (Int, Song) -> Any): List<SearchItem> = buildList {
    if (split) add(SearchItem.LibraryHeader)
    if (state.youTubePluginMissing) add(SearchItem.PluginMissing)
    if (state.artists.isNotEmpty()) {
        add(SearchItem.Header("Artists"))
        state.artists.mapTo(this) { SearchItem.LibraryArtist(it) }
    }
    if (state.albums.isNotEmpty()) {
        add(SearchItem.Header("Albums"))
        state.albums.mapTo(this) { SearchItem.LibraryAlbum(it) }
    }
    if (state.songs.isNotEmpty()) {
        add(SearchItem.Header("Songs"))
        state.songs.forEachIndexed { index, song -> add(SearchItem.LibrarySong(song, index, songKey(index, song))) }
    }
    if (state.playlists.isNotEmpty()) {
        add(SearchItem.Header("Playlists"))
        state.playlists.mapTo(this) { SearchItem.LibraryPlaylist(it) }
    }
    val noLibraryResults = state.artists.isEmpty() && state.playlists.isEmpty() && state.albums.isEmpty() && state.songs.isEmpty()
    if (noLibraryResults && split) add(SearchItem.NoResults("No results in your library"))
    else if (noLibraryResults && !state.youTubeAvailable) add(SearchItem.NoResults("No results found"))
}

private fun buildYouTubeItems(state: SearchState, songKey: (Int, Song) -> Any): List<SearchItem> = buildList {
    if (!state.youTubeAvailable) return@buildList
    add(SearchItem.YouTubeHeader)
    state.youTubeError?.let { add(SearchItem.YouTubeError(it)) }
    if (!state.isYouTubeLoading && state.youTubeError == null && state.youTubeArtists.isEmpty() && state.youTubeSongs.isEmpty()) {
        add(SearchItem.YouTubeEmpty)
    }
    if (state.youTubeArtists.isNotEmpty()) {
        add(SearchItem.Header("Artists", "yt-artists"))
        state.youTubeArtists.mapTo(this) { SearchItem.YouTubeArtist(it) }
    }
    if (state.youTubeSongs.isNotEmpty()) {
        add(SearchItem.Header(if (state.youTubeSongs.any { it.isVideo }) "Songs & videos" else "Songs", "yt-songs"))
        state.youTubeSongs.forEachIndexed { index, song -> add(SearchItem.YouTubeSong(song, index, songKey(index, song))) }
    }
}

@Composable
private fun SearchContent(
    state: SearchState,
    viewModel: SearchViewModel,
    currentSongId: String?,
    split: Boolean,
) {
    val songKey = { index: Int, song: Song -> "song-${song.id}::$index" }
    val youTubeSongKey = { index: Int, song: Song -> "yt-${song.id}::$index" }
    val libraryItems = remember(state, split) { buildLibraryItems(state, split, songKey) }
    val youTubeItems = remember(state) { buildYouTubeItems(state, youTubeSongKey) }

    // Kept when the layout switches, see switchedTo
    val scrollPositions = LocalScrollPositions.current
    val lastLists = remember { arrayOfNulls<SearchLists>(1) }
    val lists = remember(split) {
        val librarySize = buildLibraryItems(state, split = false, songKey).size
        (lastLists[0]?.switchedTo(split, librarySize, scrollPositions)
            ?: SearchLists(LazyListState(), if (split) LazyListState() else null))
            .also { lastLists[0] = it }
    }
    if (lists.youTube != null) {
        RememberScrollPosition(lists.library, LIBRARY_LIST)
        RememberScrollPosition(lists.youTube, YOUTUBE_LIST)
    } else {
        RememberScrollPosition(lists.library, SINGLE_LIST)
    }

    val albumSelection = rememberAlbumSelection()
    // Mobile: albums and songs are selected by touch, one kind at a time
    val albumTouchSelection = rememberAlbumTouchSelection(state.albums, albumSelection, key = { _, album -> "album-${album.id}" }) {
        if (it.isNotEmpty() && state.selectedSongIds.isNotEmpty()) viewModel.onEvent(SearchEvent.SongsSelected(emptySet()))
    }
    val songTouchSelection = rememberTouchSelection(
        items = state.songs,
        selectedIds = state.selectedSongIds,
        onChange = {
            viewModel.onEvent(SearchEvent.SongsSelected(it))
            if (it.isNotEmpty()) albumSelection.clear()
        },
        id = { it.id },
        key = songKey,
    )
    AlbumTouchSelectionBar(albumTouchSelection)
    TouchSelectionBar(songTouchSelection, songs = { songTouchSelection.selectedItems })
    // Library songs and YouTube Music songs form one list for the keyboard, in one list or two columns
    val keyboardSongs = remember(state.songs, state.youTubeSongs) { state.songs + state.youTubeSongs }
    KeyboardSelection(
        items = keyboardSongs,
        id = { it.id },
        isSelected = { it in state.selectedSongIds },
        onChange = {
            viewModel.onEvent(SearchEvent.SongsSelected(it))
            if (it.isNotEmpty()) albumSelection.clear()
        },
        key = { index, song -> if (index < state.songs.size) songKey(index, song) else youTubeSongKey(index - state.songs.size, song) },
        states = listOfNotNull(lists.library, lists.youTube),
        listIndex = { if (lists.youTube != null && it >= state.songs.size) 1 else 0 },
        onPlay = { index, song ->
            viewModel.onEvent(
                if (index < state.songs.size) SearchEvent.SongDoubleClicked(song, index)
                else SearchEvent.YouTubeSongDoubleClicked(song, index - state.songs.size)
            )
        },
    )
    val focusManager = LocalFocusManager.current
    // Clicking a result unfocuses the search bar, which hides the soft keyboard on mobile
    val onResultClick: (SearchEvent) -> Unit = { event ->
        focusManager.clearFocus()
        viewModel.onEvent(event)
    }

    val itemContent: @Composable (SearchItem) -> Unit = { item ->
        when (item) {
            SearchItem.PluginMissing -> PluginMissingWarning(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            is SearchItem.Header ->
                Text(item.text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            is SearchItem.LibraryArtist -> SearchArtistRow(item.artist) {
                onResultClick(SearchEvent.ArtistClicked(item.artist))
            }
            is SearchItem.LibraryAlbum -> SelectableAlbum(
                album = item.album,
                albums = state.albums,
                selection = albumSelection,
                onClick = { onResultClick(SearchEvent.AlbumClicked(item.album)) },
                touchSelection = albumTouchSelection,
            ) {
                SearchAlbumRow(
                    album = item.album,
                    onArtistClick = { name -> onResultClick(SearchEvent.ArtistNameClicked(name)) },
                )
            }
            is SearchItem.LibrarySong -> {
                val song = item.song
                val index = item.index
                SongRow(
                    song = song,
                    onArtistClick = { name -> onResultClick(SearchEvent.ArtistNameClicked(name)) },
                    onSongClick = { songTouchSelection.click(song) { onResultClick(SearchEvent.SongClicked(song, index)) } },
                    longPressSelects = songTouchSelection.isEnabled,
                    onSongDoubleClick = { onResultClick(SearchEvent.SongDoubleClicked(song, index)) },
                    onSongCtrlClick = { viewModel.onEvent(SearchEvent.SongSelectionToggled(song)) },
                    onSongShiftClick = { viewModel.onEvent(SearchEvent.SongRangeSelected(index)) },
                    contextMenuSongs = { state.songs.contextMenuSongs(song, state.selectedSongIds) },
                    isSelected = song.id in state.selectedSongIds,
                    isPlaying = currentSongId == song.id,
                    showAlbum = true
                )
            }
            is SearchItem.LibraryPlaylist -> SearchPlaylistRow(item.playlist) {
                onResultClick(SearchEvent.PlaylistClicked(item.playlist))
            }
            is SearchItem.NoResults ->
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(item.text, style = MaterialTheme.typography.bodyMedium)
                }
            SearchItem.LibraryHeader -> SectionTitle("Library")
            SearchItem.YouTubeHeader -> SectionTitle("YouTube Music") {
                if (state.isYouTubeLoading) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = AccentColor,
                        strokeWidth = 2.dp,
                    )
                }
            }
            is SearchItem.YouTubeError -> Text(
                item.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SearchItem.YouTubeEmpty -> Text(
                "No results on YouTube Music",
                style = MaterialTheme.typography.bodySmall,
                color = SpotifyLightGray,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            is SearchItem.YouTubeArtist -> SearchArtistRow(item.artist, subtitle = "Artist • YouTube Music") {
                onResultClick(SearchEvent.ArtistClicked(item.artist))
            }
            is SearchItem.YouTubeSong -> {
                val song = item.song
                val index = item.index
                val download = state.downloads[song.id]
                Column {
                    SongRow(
                        song = song,
                        onArtistClick = { name ->
                            onResultClick(SearchEvent.ArtistNameClicked(name, song.youTubeArtistId(name)))
                        },
                        onSongClick = { onResultClick(SearchEvent.YouTubeSongClicked(song, index)) },
                        onSongDoubleClick = { onResultClick(SearchEvent.YouTubeSongDoubleClicked(song, index)) },
                        isSelected = song.id in state.selectedSongIds,
                        isPlaying = currentSongId == song.id,
                        showAlbum = true,
                        audioFormat = state.youTubeFormats[song.id],
                        typeLabel = if (song.isVideo) "Video" else "Song",
                        trailingContent = if (state.youTubeDownloadAvailable) {
                            { YouTubeDownloadButton(song, download) { viewModel.onEvent(SearchEvent.DownloadYouTubeSong(it)) } }
                        } else null,
                    )
                    YouTubeDownloadMessage(download, videoDownloadStatus(song))
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        RefreshingIndicator(state.isRefreshing)

        if (state.isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentColor)
            }
        } else if (!state.hasSearched) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (state.youTubeAvailable) "Search your music library and YouTube Music" else "Search your music library", style = MaterialTheme.typography.bodyMedium, color = SpotifyLightGray)
            }
        } else {
            // Only library albums and songs can be selected by touch
            val libraryListModifier = Modifier
                .touchSelection(albumTouchSelection, lists.library)
                .touchSelection(songTouchSelection, lists.library)
            if (lists.youTube != null) {
                Row(Modifier.fillMaxSize()) {
                    SearchResultList(libraryItems, lists.library, libraryListModifier, Modifier.weight(1f), itemContent)
                    VerticalDivider()
                    SearchResultList(youTubeItems, lists.youTube, Modifier, Modifier.weight(1f), itemContent)
                }
            } else {
                SearchResultList(libraryItems + youTubeItems, lists.library, libraryListModifier, Modifier, itemContent)
            }
        }
    }
}

/** Title of a whole part of the results, above its headings; [trailing] follows it, e.g. a loading indicator. */
@Composable
private fun SectionTitle(text: String, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.headlineLarge)
        trailing()
    }
}

/** A scrolling list of [items]; [listModifier] goes to the list itself, [modifier] to the box around it and its scrollbar. */
@Composable
private fun SearchResultList(
    items: List<SearchItem>,
    state: LazyListState,
    listModifier: Modifier,
    modifier: Modifier,
    itemContent: @Composable (SearchItem) -> Unit,
) {
    Box(modifier.fillMaxHeight()) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(bottom = 100.dp),
            modifier = listModifier.fillMaxSize(),
        ) {
            items(items, key = { it.key }) { itemContent(it) }
        }
        VerticalScrollbar(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), state)
    }
}

@Composable
private fun SearchArtistRow(artist: Artist, subtitle: String = "Artist", onClick: () -> Unit) {
    val coverArt = LocalCoverArtUrlProvider.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistImage(
            url = coverArt.getUrl(artist.coverArtId),
            artistName = artist.name,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (artist.id.isYouTubeId) YouTubeIcon(Modifier.padding(end = 4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (artist in LocalDownloadedCollections.current) DownloadedIndicator(Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun SearchPlaylistRow(playlist: Playlist, onClick: () -> Unit) {
    val coverArt = LocalCoverArtUrlProvider.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArtImage(
            url = coverArt.getUrl(playlist.coverArtId),
            modifier = Modifier.size(48.dp),
            cornerRadius = 0.dp,
            placeholderFontSize = 18.sp,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(playlist.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Playlist \u2022 ${playlist.songCount} songs", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SearchAlbumRow(album: Album, onArtistClick: (String) -> Unit) {
    val coverArt = LocalCoverArtUrlProvider.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArtImage(
            url = coverArt.getUrl(album.coverArtId),
            modifier = Modifier.size(48.dp),
            cornerRadius = 0.dp,
            placeholderFontSize = 18.sp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(album.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ClickableArtistText(
                artists = album.artists,
                fallback = album.artist,
                onArtistClick = onArtistClick,
                prefix = "Album \u2022 ",
            )
        }
        if (album in LocalDownloadedCollections.current) DownloadedIndicator(Modifier.padding(start = 8.dp))
    }
}

