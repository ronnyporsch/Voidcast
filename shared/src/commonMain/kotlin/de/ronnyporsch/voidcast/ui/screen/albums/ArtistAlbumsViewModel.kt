package de.ronnyporsch.voidcast.ui.screen.albums

import androidx.lifecycle.viewModelScope
import de.ronnyporsch.voidcast.data.offline.OfflineMusicRepository
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.isYouTubeId
import de.ronnyporsch.voidcast.getPlatform
import de.ronnyporsch.voidcast.mvi.MviStore
import de.ronnyporsch.voidcast.ui.components.selectedThrough
import de.ronnyporsch.voidcast.ui.components.toggled
import de.ronnyporsch.voidcast.util.newestAlbumsFirst
import de.ronnyporsch.voidcast.util.newestFirst
import de.ronnyporsch.voidcast.data.youtube.DownloadStatus
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ArtistAlbumsViewModel(
    private val artistId: String?,
    private val artistName: String,
    private val repository: OfflineMusicRepository,
    private val youTube: YouTubeService,
) : MviStore<ArtistAlbumsState, ArtistAlbumsEvent, ArtistAlbumsEffect>(
    ArtistAlbumsState(artistId = artistId, artistName = artistName, isYouTube = artistId?.isYouTubeId == true)
) {

    private var resolvedArtistId: String? = artistId
    private var storedShown = false
    /** Whether the server told the music videos, which then aren't replaced by the stored ones. */
    private var videosLoaded = false

    init {
        if (artistId != null && artistId.isYouTubeId) {
            loadYouTubeArtist(artistId)
            // Found alongside loading the artist, which takes a moment
            if (artistName.isNotBlank()) findLibraryArtist(artistName)
        } else if (artistId != null) {
            loadAlbums(artistId)
            loadArtistInfo(artistId)
            loadMusicVideos()
            findYouTubeArtist()
        } else {
            resolveArtistByName()
            loadMusicVideos()
            findYouTubeArtist()
        }
    }

    /** The YouTube Music artist of the same name, to switch to: as last found right away, then as searched for. */
    private fun findYouTubeArtist() {
        if (artistName.isBlank()) return
        launch {
            val stored = repository.storedYouTubeArtist(artistName)
            if (stored != null) setState { copy(otherSourceArtist = otherSourceArtist ?: stored) }
            youTube.capabilities.first { it.available }
            runCatching { youTube.searchArtists(artistName) }
                .onSuccess { artists ->
                    val match = artists.firstOrNull { it.name.equals(artistName, ignoreCase = true) }
                    setState { copy(otherSourceArtist = match) }
                    repository.putYouTubeArtist(artistName, match)
                }
        }
    }

    /**
     * The library artist of the same name as the YouTube Music artist, to switch to: as last found right away, then as
     * the server finds it (which remembers it for the next time).
     */
    private fun findLibraryArtist(name: String) {
        launch {
            repository.storedArtistId(name)?.let { id ->
                setState { copy(otherSourceArtist = otherSourceArtist ?: Artist(id = id, name = name)) }
            }
            repository.findArtistByName(name)
                .onSuccess { artist -> setState { copy(otherSourceArtist = artist?.takeIf { it.id.isNotBlank() }) } }
        }
    }

    /** Music videos credit artists by name, so they are found also for artists that aren't in the music library. */
    private fun loadMusicVideos() {
        launch {
            repository.getArtistMusicVideos(artistName)
                .onSuccess {
                    videosLoaded = true
                    setState { copy(musicVideos = it) }
                }
        }
    }

    override fun onEvent(event: ArtistAlbumsEvent) {
        when (event) {
            is ArtistAlbumsEvent.SongsSelected -> setState { copy(selectedSongIds = event.ids) }
            is ArtistAlbumsEvent.SongSelectionToggled ->
                setState { copy(selectedSongIds = selectedSongIds.toggled(event.song.id)) }
            is ArtistAlbumsEvent.SongRangeSelected ->
                setState { copy(selectedSongIds = songs.selectedThrough(event.index, selectedSongIds)) }
            is ArtistAlbumsEvent.AlbumClicked ->
                emitEffect(ArtistAlbumsEffect.NavigateToAlbum(event.album.id))
            is ArtistAlbumsEvent.SimilarArtistClicked ->
                emitEffect(ArtistAlbumsEffect.NavigateToArtist(event.artist.id, event.artist.name))
            is ArtistAlbumsEvent.SongClicked -> {
                if (getPlatform().isMobile) {
                    emitEffect(ArtistAlbumsEffect.PlaySongs(state.value.songs, event.index))
                } else {
                    setState { copy(selectedSongIds = setOf(event.song.id)) }
                }
            }
            is ArtistAlbumsEvent.SongDoubleClicked -> {
                setState { copy(selectedSongIds = setOf(event.song.id)) }
                emitEffect(ArtistAlbumsEffect.PlaySongs(state.value.songs, event.index))
            }
            is ArtistAlbumsEvent.MusicVideoClicked ->
                emitEffect(ArtistAlbumsEffect.PlayVideos(event.videos, event.index))
            is ArtistAlbumsEvent.ArtistNameClicked -> {
                // The videos all credit this artist
                if (!event.name.equals(currentState.artistName, ignoreCase = true)) {
                    emitEffect(ArtistAlbumsEffect.NavigateToArtist(null, event.name))
                }
            }
            is ArtistAlbumsEvent.PlayAllSongs -> {
                val songs = state.value.songs
                if (songs.isNotEmpty()) emitEffect(ArtistAlbumsEffect.PlaySongs(songs, 0))
            }
            is ArtistAlbumsEvent.ShuffleAllSongs -> {
                val songs = state.value.songs
                if (songs.isNotEmpty()) emitEffect(ArtistAlbumsEffect.PlaySongs(songs, 0, shuffle = true))
            }
            is ArtistAlbumsEvent.DownloadSong -> youTube.download(event.request)
            is ArtistAlbumsEvent.DownloadArtist -> {
                // Albums first: a song that is on an album and a single gets the album's tags
                val (albums, singles) = currentState.albums.filter { it.id !in currentState.downloadedAlbumIds }
                    .partition { it.isFullAlbum }
                youTube.downloadAlbums(if (event.includeSingles) albums + singles else albums)
            }
            is ArtistAlbumsEvent.SwitchSource ->
                currentState.otherSourceArtist?.let { emitEffect(ArtistAlbumsEffect.SwitchToArtist(it.id, it.name)) }
        }
    }

    /** YouTube Music artists come with their releases and top songs; they have no library albums to search. */
    private fun loadYouTubeArtist(id: String) {
        setState { copy(isLoading = true, isSongsLoading = true) }
        viewModelScope.launch {
            youTube.capabilities.collect { setState { copy(canDownload = it.canDownload) } }
        }
        viewModelScope.launch {
            youTube.downloads.collect { setState { copy(downloads = it) } }
        }
        viewModelScope.launch {
            youTube.knownFormats.collect { setState { copy(libraryFormats = it) } }
        }
        viewModelScope.launch {
            youTube.albumDownloads.collect { setState { copy(albumDownloads = it) } }
        }
        viewModelScope.launch {
            // Once downloads have finished, more albums may be complete
            var running = false
            youTube.downloads.map { downloads -> downloads.values.any { it == DownloadStatus.InProgress } }
                .distinctUntilChanged()
                .collect { inProgress ->
                    if (running && !inProgress) refreshDownloadedAlbums()
                    running = inProgress
                }
        }
        launch {
            runCatching { youTube.getArtist(id) }
                .onSuccess { page ->
                    setState {
                        copy(
                            artistName = page.artist.name,
                            coverArtId = page.artist.coverArtId,
                            biography = page.info.biography,
                            largeImageUrl = page.info.largeImageUrl,
                            albums = page.albums.newestFirst(),
                            songs = page.songs,
                            similarArtists = page.info.similarArtists,
                            isLoading = false,
                            isSongsLoading = false,
                        )
                    }
                    // Unless found by the name the artist was opened with already
                    if (!page.artist.name.equals(artistName, ignoreCase = true)) findLibraryArtist(page.artist.name)
                    refreshDownloadedAlbums()
                }
                .onFailure { setState { copy(error = it.message, isLoading = false, isSongsLoading = false) } }
        }
    }

    /** The server looks up the albums' track lists, which takes a moment the first time. */
    private suspend fun refreshDownloadedAlbums() {
        val albums = currentState.albums
        if (albums.isEmpty()) return
        runCatching { youTube.downloadedAlbumIds(albums) }
            .onSuccess { setState { copy(downloadedAlbumIds = it) } }
    }

    private fun resolveArtistByName() {
        setState { copy(isLoading = true) }
        launch {
            showStored(null)
            repository.findArtistByName(artistName)
                .onSuccess { artist ->
                    if (artist != null) {
                        resolvedArtistId = artist.id
                        setState { copy(artistId = artist.id) }
                        loadAlbums(artist.id)
                        loadArtistInfo(artist.id)
                    } else {
                        // Artist not in index (e.g. featured/collaborative artist) — search songs
                        setState { copy(isLoading = false) }
                        loadAppearsOnAlbums(artistName, emptyList())
                        loadSongs(emptyList())
                    }
                }
                .onFailure {
                    setState { copy(isLoading = false) }
                    loadAppearsOnAlbums(artistName, emptyList())
                    loadSongs(emptyList())
                }
        }
    }

    private fun loadAlbums(id: String) {
        setState { copy(isLoading = true) }
        launch {
            showStored(id)
            repository.getArtistAlbums(id)
                .onSuccess { albums ->
                    val dedupedAlbums = albums.distinctBy { it.id.ifEmpty { "${it.name}_${it.artist}" } }.newestFirst()
                    setState { copy(albums = dedupedAlbums, isLoading = false) }
                    loadAppearsOnAlbums(artistName, dedupedAlbums.map { it.id })
                    loadSongs(dedupedAlbums.map { it.id })
                }
                .onFailure { setState { copy(error = it.message, isLoading = false, isRefreshing = false) } }
        }
    }

    /**
     * Shows the artist as last loaded, or what the downloaded songs tell about it, until the server answers, which on a
     * bad connection can take long. Call before asking the server, so its answers replace this.
     */
    private suspend fun showStored(id: String?) {
        if (storedShown) return
        storedShown = true
        val stored = repository.storedArtist(id, artistName).takeUnless { it.isEmpty } ?: return
        setState {
            copy(
                albums = stored.albums.newestFirst(),
                appearsOnAlbums = stored.appearsOn.newestFirst(),
                songs = stored.songs.newestAlbumsFirst(),
                biography = biography ?: stored.info?.biography,
                largeImageUrl = largeImageUrl ?: stored.info?.largeImageUrl,
                similarArtists = similarArtists.ifEmpty { stored.info?.similarArtists.orEmpty() },
                artistGenres = artistGenres.ifEmpty { stored.info?.genres.orEmpty() },
                musicVideos = if (videosLoaded) musicVideos else stored.videos,
                isLoading = false,
                isSongsLoading = stored.songs.isEmpty() && isSongsLoading,
                isRefreshing = true,
            )
        }
    }

    private fun loadAppearsOnAlbums(artistName: String, albumIds: List<String>) {
        launch {
            repository.getAppearsOnAlbums(artistName, albumIds)
                .onSuccess { setState { copy(appearsOnAlbums = it.newestFirst()) } }
        }
    }

    private fun loadSongs(albumIds: List<String>) {
        // Stored songs stay visible until the server's replace them
        setState { copy(isSongsLoading = songs.isEmpty()) }
        launch {
            repository.getSongsForArtist(artistName, albumIds)
                .onSuccess { songs -> setState { copy(songs = songs.newestAlbumsFirst(), isSongsLoading = false, isRefreshing = false) } }
                .onFailure { setState { copy(isSongsLoading = false, isRefreshing = false) } }
        }
    }

    private fun loadArtistInfo(id: String) {
        launch {
            repository.getArtistInfo(id)
                .onSuccess { info ->
                    setState {
                        copy(
                            biography = info.biography,
                            largeImageUrl = info.largeImageUrl,
                            similarArtists = info.similarArtists,
                            artistGenres = info.genres,
                        )
                    }
                }
        }
    }
}

