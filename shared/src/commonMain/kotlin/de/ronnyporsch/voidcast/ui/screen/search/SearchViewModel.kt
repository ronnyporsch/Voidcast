package de.ronnyporsch.voidcast.ui.screen.search

import androidx.lifecycle.viewModelScope
import de.ronnyporsch.voidcast.data.offline.OfflineMusicRepository
import de.ronnyporsch.voidcast.data.repository.SearchResults
import de.ronnyporsch.voidcast.data.youtube.ShazamShare
import de.ronnyporsch.voidcast.data.youtube.YouTubeLink
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Playlist
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.domain.model.YOUTUBE_SONG_ID_PREFIX
import de.ronnyporsch.voidcast.getPlatform
import de.ronnyporsch.voidcast.mvi.MviStore
import de.ronnyporsch.voidcast.ui.components.selectedThrough
import de.ronnyporsch.voidcast.ui.components.toggled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long the library search waits for the server before showing what the downloaded songs match. */
private const val STORED_RESULTS_DELAY_MS = 1_000L

/** How many YouTube Music songs a song shared from Shazam shows, to pick the right one from. */
private const val SHAZAM_RESULTS = 5

class SearchViewModel(
    private val repository: OfflineMusicRepository,
    private val youTube: YouTubeService,
) : MviStore<SearchState, SearchEvent, SearchEffect>(SearchState()) {

    private var librarySearchJob: Job? = null
    private var youTubeSearchJob: Job? = null
    /** The song last shared from Shazam, whose query replaced the shared text, see [performSearch]. */
    private var shazamShare: ShazamShare? = null

    init {
        // Server-side YouTube support depends on the connected server
        viewModelScope.launch {
            youTube.capabilities.collect { capabilities ->
                val becameAvailable = capabilities.available && !currentState.youTubeAvailable
                setState {
                    copy(
                        youTubeAvailable = capabilities.available,
                        youTubeDownloadAvailable = capabilities.canDownload,
                    )
                }
                // A search before the server answered, e.g. a song shared from Shazam right at start, now also covers YouTube Music
                if (becameAvailable && currentState.hasSearched && currentState.query.isNotBlank()) performSearch(currentState.query)
            }
        }
        viewModelScope.launch {
            youTube.pluginMissing.collect { setState { copy(youTubePluginMissing = it) } }
        }
        viewModelScope.launch {
            youTube.downloads.collect { setState { copy(downloads = it) } }
        }
        viewModelScope.launch {
            youTube.knownFormats.collect { setState { copy(youTubeFormats = it) } }
        }
    }

    override fun onEvent(event: SearchEvent) {
        when (event) {
            is SearchEvent.SongsSelected -> setState { copy(selectedSongIds = event.ids) }
            is SearchEvent.SongSelectionToggled ->
                setState { copy(selectedSongIds = selectedSongIds.toggled(event.song.id)) }
            is SearchEvent.SongRangeSelected ->
                setState { copy(selectedSongIds = songs.selectedThrough(event.index, selectedSongIds)) }
            is SearchEvent.QueryChanged -> {
                setState { copy(query = event.query) }
                if (event.query.length >= 2) {
                    performSearch(event.query)
                }
            }
            is SearchEvent.Search -> performSearch(currentState.query)
            is SearchEvent.ArtistClicked ->
                emitEffect(SearchEffect.NavigateToArtist(event.artist.id, event.artist.name))
            is SearchEvent.ArtistNameClicked ->
                emitEffect(SearchEffect.NavigateToArtist(event.artistId, event.artistName))
            is SearchEvent.AlbumClicked ->
                emitEffect(SearchEffect.NavigateToAlbum(event.album.id))
            is SearchEvent.PlaylistClicked ->
                emitEffect(SearchEffect.NavigateToPlaylist(event.playlist.id))
            is SearchEvent.SongClicked -> selectOrPlay(currentState.songs, event.song, event.index)
            is SearchEvent.SongDoubleClicked -> play(currentState.songs, event.song, event.index)
            is SearchEvent.YouTubeSongClicked -> selectOrPlay(currentState.youTubeSongs, event.song, event.index)
            is SearchEvent.YouTubeSongDoubleClicked -> play(currentState.youTubeSongs, event.song, event.index)
            is SearchEvent.DownloadYouTubeSong -> youTube.download(event.request)
        }
    }

    private fun selectOrPlay(songs: List<Song>, song: Song, index: Int) {
        if (getPlatform().isMobile) {
            emitEffect(SearchEffect.PlaySongs(songs, index))
        } else {
            setState { copy(selectedSongIds = setOf(song.id)) }
        }
    }

    private fun play(songs: List<Song>, song: Song, index: Int) {
        setState { copy(selectedSongIds = setOf(song.id)) }
        emitEffect(SearchEffect.PlaySongs(songs, index))
    }

    private fun performSearch(query: String) {
        if (query.isBlank()) return
        ShazamShare.parse(query)?.let { shazam ->
            shazamShare = shazam
            setState { copy(query = shazam.query) }
            searchShazamSong(shazam)
            return
        }
        shazamShare?.takeIf { it.query == query.trim() }?.let { return searchShazamSong(it) }
        shazamShare = null
        val link = YouTubeLink.parse(query)
        if (link != null && currentState.youTubeAvailable) {
            openYouTubeLink(link)
            return
        }
        setState { copy(isLoading = true, isRefreshing = false) }
        librarySearchJob?.cancel()
        librarySearchJob = viewModelScope.launch {
            val term = query.trim()
            // The search APIs don't cover playlists, so match them by name
            val playlists = async { repository.getPlaylists().getOrDefault(emptyList()).matching(term) }
            val results = async { repository.search(query) }
            // On a bad connection the server takes long to answer or to fail; meanwhile show what is on the device
            if (withTimeoutOrNull(STORED_RESULTS_DELAY_MS) { results.join(); playlists.join() } == null) {
                showResults(repository.searchStored(query), repository.cachedPlaylists().matching(term), refreshing = true)
            }
            val matchingPlaylists = playlists.await()
            results.await()
                .onSuccess { showResults(it, matchingPlaylists) }
                .onFailure { setState { copy(playlists = matchingPlaylists, isLoading = false, isRefreshing = false, hasSearched = true) } }
        }
        if (currentState.youTubeAvailable) searchYouTube(query)
    }

    /**
     * Shows whether the library has [shazam]'s song, and the best few YouTube Music matches to download it from:
     * Shazam's title and artist can match several songs, e.g. live versions and remixes.
     */
    private fun searchShazamSong(shazam: ShazamShare) {
        setState { copy(isLoading = true, isRefreshing = false) }
        librarySearchJob?.cancel()
        librarySearchJob = viewModelScope.launch {
            // The library search matches names, which don't contain the artist
            repository.search(shazam.libraryQuery)
                .onSuccess { results ->
                    val artist = shazam.artist
                    val songs = if (artist == null) results.songs else results.songs.sortedByDescending { song ->
                        song.artist.isNotEmpty() && (song.artist.contains(artist, ignoreCase = true) || artist.contains(song.artist, ignoreCase = true))
                    }
                    showResults(results.copy(songs = songs), emptyList())
                }
                .onFailure { showResults(repository.searchStored(shazam.libraryQuery), emptyList()) }
        }
        if (currentState.youTubeAvailable) {
            loadYouTube { emptyList<Artist>() to youTube.searchSongs(shazam.query).take(SHAZAM_RESULTS) }
        }
    }

    private fun List<Playlist>.matching(term: String) = filter { it.name.contains(term, ignoreCase = true) }

    private fun showResults(results: SearchResults, playlists: List<Playlist>, refreshing: Boolean = false) = setState {
        copy(
            artists = results.artists,
            playlists = playlists,
            albums = results.albums,
            songs = results.songs,
            isLoading = false,
            isRefreshing = refreshing,
            hasSearched = true,
        )
    }

    private fun searchYouTube(query: String) = loadYouTube {
        // Debounce: the query changes on every keystroke
        delay(400)
        // Artists are optional: plugins before artist search answer with 404
        val artists = async { runCatching { youTube.searchArtists(query) }.onFailure { if (it is CancellationException) throw it } }
        val songs = youTube.searchSongs(query)
        artists.await().getOrDefault(emptyList()) to songs
    }

    /** Shows just what [link] points to; the library has nothing to match a link. */
    private fun openYouTubeLink(link: YouTubeLink) {
        librarySearchJob?.cancel()
        setState {
            copy(artists = emptyList(), playlists = emptyList(), albums = emptyList(), songs = emptyList(), isLoading = false, hasSearched = true)
        }
        loadYouTube {
            when (link) {
                is YouTubeLink.Video -> {
                    if (!youTube.currentCapabilities.songLookup) error("Update the Voidcast plugin on the server to open YouTube links")
                    emptyList<Artist>() to listOf(youTube.getSong(link.videoId))
                }
                is YouTubeLink.Channel -> listOf(youTube.getArtist(YOUTUBE_SONG_ID_PREFIX + link.channelId).artist) to emptyList()
            }
        }
    }

    /** Replaces the YouTube Music results with those [load] finds, cancelling a previous search. */
    private fun loadYouTube(load: suspend CoroutineScope.() -> Pair<List<Artist>, List<Song>>) {
        youTubeSearchJob?.cancel()
        setState { copy(isYouTubeLoading = true) }
        youTubeSearchJob = viewModelScope.launch {
            try {
                val (artists, songs) = load()
                setState {
                    copy(
                        youTubeArtists = artists,
                        youTubeSongs = songs,
                        isYouTubeLoading = false,
                        youTubeError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState {
                    copy(
                        youTubeArtists = emptyList(),
                        youTubeSongs = emptyList(),
                        isYouTubeLoading = false,
                        youTubeError = e.message ?: "YouTube Music search failed",
                    )
                }
            }
        }
    }
}
