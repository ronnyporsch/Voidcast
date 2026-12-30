package de.ronnyporsch.voidcast.data.offline

import de.ronnyporsch.voidcast.data.repository.MusicRepository
import de.ronnyporsch.voidcast.data.repository.SearchResults
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.ArtistInfo
import de.ronnyporsch.voidcast.domain.model.AudioStreamInfo
import de.ronnyporsch.voidcast.domain.model.Genre
import de.ronnyporsch.voidcast.domain.model.Playlist
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.domain.model.audioFormat
import de.ronnyporsch.voidcast.platform.SongFileStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** See [OfflineMusicRepository.storedArtist]. */
class StoredArtist(
    val albums: List<Album>,
    val appearsOn: List<Album>,
    val songs: List<Song>,
    val info: ArtistInfo?,
    /** Music videos crediting the artist, see [MusicRepository.getArtistMusicVideos]. */
    val videos: List<Song>,
) {
    val isEmpty: Boolean get() = albums.isEmpty() && appearsOn.isEmpty() && songs.isEmpty() && videos.isEmpty()
}

/**
 * [server], except that while the server isn't reachable playlists come from [cache] and [downloads], and artists,
 * albums and search results from the downloaded songs ([OfflineLibrary]); downloaded songs play from their [files].
 * Albums and artists as last loaded are kept in [pages], to show them right away the next time, and where songs came
 * from in [sourceUrls].
 */
class OfflineMusicRepository(
    private val server: MusicRepository,
    private val cache: PlaylistCache,
    private val pages: PageCache,
    private val sourceUrls: SourceUrlCache,
    private val downloads: PlaylistDownloads,
    private val files: SongFileStore?,
) : MusicRepository by server {

    private val _playlistChanges = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Ids of playlists that got changed through this repository. */
    val playlistChanges: SharedFlow<String> = _playlistChanges.asSharedFlow()

    override suspend fun getPlaylists(): Result<List<Playlist>> =
        server.getPlaylists()
            .onSuccess {
                cache.putPlaylists(it)
                downloads.onPlaylistsFetched(it)
            }
            .recoverOffline { cachedPlaylists().ifEmpty { null } }

    /** The playlists stored on the device (without songs): those last loaded from the server and the downloaded ones. */
    suspend fun cachedPlaylists(): List<Playlist> {
        val cached = cache.playlists()
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return (cached + downloads.playlists().filterNot { it.id in cachedIds }.map { it.copy(songs = emptyList()) })
            .sortedBy { it.name.lowercase() }
    }

    override suspend fun getPlaylist(playlistId: String): Result<Playlist> =
        server.getPlaylist(playlistId)
            .onSuccess {
                cache.putPlaylist(it)
                downloads.onPlaylistsFetched(listOf(it))
            }
            .recoverOffline { storedPlaylist(playlistId) }

    /** The playlist with its songs as stored on the device (downloaded, or as last opened), without asking the server. */
    suspend fun storedPlaylist(playlistId: String): Playlist? = downloads.playlist(playlistId) ?: cache.playlist(playlistId)

    /** The album as last loaded, else with its downloaded songs, without asking the server. */
    suspend fun storedAlbum(albumId: String): Album? = pages.album(albumId) ?: offMainThread { library().album(albumId) }

    /**
     * The artist [artistId] (without one, the one named [artistName]) as last loaded, else what the downloaded songs
     * tell about it, without asking the server.
     */
    suspend fun storedArtist(artistId: String?, artistName: String): StoredArtist = offMainThread {
        // Only what the page cache doesn't have is looked for among the downloaded songs
        var cached: OfflineLibrary? = null
        suspend fun downloaded() = cached ?: library().also { cached = it }
        val id = artistId ?: pages.artistId(artistName) ?: downloaded().artist(artistName)?.id?.takeIf { it.isNotBlank() }
        val albums = id?.let { pages.artistAlbums(it) ?: downloaded().albumsOf(it) }.orEmpty()
        val albumIds = albums.map { it.id }
        StoredArtist(
            albums = albums,
            appearsOn = pages.appearsOn(artistName) ?: downloaded().appearsOn(artistName, albumIds),
            songs = pages.artistSongs(artistName) ?: downloaded().songsOf(artistName, albumIds),
            info = id?.let { pages.artistInfo(it) },
            videos = pages.artistVideos(artistName).orEmpty(),
        )
    }

    /** The id of the library artist named [artistName] as last found, see [findArtistByName], without asking the server. */
    suspend fun storedArtistId(artistName: String): String? =
        pages.artistId(artistName) ?: offMainThread { library().artist(artistName)?.id?.takeIf { it.isNotBlank() } }

    /** The YouTube Music artist named like the library artist [artistName] as last found. */
    suspend fun storedYouTubeArtist(artistName: String): Artist? = pages.youTubeArtist(artistName)

    /** Remembers the YouTube Music artist named like the library artist [artistName], or that there is none. */
    suspend fun putYouTubeArtist(artistName: String, artist: Artist?) = pages.putYouTubeArtist(artistName, artist)

    /** What [search] finds among the downloaded songs, without asking the server. */
    suspend fun searchStored(query: String): SearchResults = offMainThread { library().search(query) }

    override suspend fun getArtists(): Result<List<Artist>> =
        server.getArtists().recoverOffline { library().artists.ifEmpty { null } }

    override suspend fun getArtistAlbums(artistId: String): Result<List<Album>> =
        server.getArtistAlbums(artistId)
            .onSuccess { pages.putArtistAlbums(artistId, it) }
            .recoverOffline { library().albumsOf(artistId) }

    override suspend fun getAppearsOnAlbums(artistName: String, ownAlbumIds: List<String>): Result<List<Album>> =
        server.getAppearsOnAlbums(artistName, ownAlbumIds)
            .onSuccess { pages.putAppearsOn(artistName, it) }
            .recoverOffline { library().appearsOn(artistName, ownAlbumIds) }

    override suspend fun getArtistInfo(artistId: String): Result<ArtistInfo> =
        server.getArtistInfo(artistId)
            .onSuccess { pages.putArtistInfo(artistId, it) }
            .recoverOffline { ArtistInfo() }

    override suspend fun getAlbum(albumId: String): Result<Album> =
        server.getAlbum(albumId)
            .onSuccess { pages.putAlbum(it) }
            .recoverOffline { library().album(albumId) }

    override suspend fun getAlbums(): Result<List<Album>> =
        server.getAlbums().recoverOffline { library().albums.map { it.copy(songs = emptyList()) }.ifEmpty { null } }

    override suspend fun getAllSongs(): Result<List<Song>> =
        server.getAllSongs().recoverOffline { library().songs.ifEmpty { null } }

    override suspend fun getAllSongsWithSize(): Result<List<Song>> =
        server.getAllSongsWithSize().recoverOffline { library().songs.ifEmpty { null } }

    override suspend fun getSongSizes(): Result<Map<String, Long?>> = server.getSongSizes()

    override suspend fun getGenres(): Result<List<Genre>> =
        server.getGenres().recoverOffline { library().genres.ifEmpty { null } }

    override suspend fun getGenreSongs(genre: Genre): Result<List<Song>> =
        server.getGenreSongs(genre).recoverOffline { library().songsOfGenre(genre.name) }

    override suspend fun getGenreAlbums(genre: Genre): Result<List<Album>> =
        server.getGenreAlbums(genre).recoverOffline { library().albumsOfGenre(genre.name) }

    // Downloaded songs don't tell the genres of artists
    override suspend fun getGenreArtists(genre: Genre): Result<List<Artist>> =
        server.getGenreArtists(genre).recoverOffline { emptyList() }

    // Artists without an id are looked up by name again, so the songs crediting them get found
    override suspend fun findArtistByName(name: String): Result<Artist?> =
        server.findArtistByName(name)
            .onSuccess { artist -> artist?.id?.takeIf { it.isNotBlank() }?.let { pages.putArtistId(name, it) } }
            .recoverOffline { library().artist(name)?.takeIf { it.id.isNotBlank() } }

    override suspend fun getArtistMusicVideos(artistName: String): Result<List<Song>> =
        server.getArtistMusicVideos(artistName).onSuccess { pages.putArtistVideos(artistName, it) }

    override suspend fun findSongsByArtistName(name: String): Result<List<Song>> =
        server.findSongsByArtistName(name).recoverOffline { library().songsOf(name, emptyList()) }

    override suspend fun getSongsForArtist(artistName: String, albumIds: List<String>): Result<List<Song>> =
        server.getSongsForArtist(artistName, albumIds)
            .onSuccess { pages.putArtistSongs(artistName, it) }
            .recoverOffline { library().songsOf(artistName, albumIds) }

    override suspend fun search(query: String): Result<SearchResults> =
        server.search(query).recoverOffline { searchStored(query) }

    // Also for sharing a song's link while the server can't be reached
    override suspend fun getSourceUrl(song: Song): Result<String?> {
        val result = server.getSourceUrl(song).onSuccess { sourceUrls.put(song.id, it) }
        val error = result.exceptionOrNull() ?: return result
        if (error is CancellationException || !sourceUrls.contains(song.id)) return result
        return Result.success(sourceUrls.get(song.id))
    }

    override suspend fun getAudioFormat(song: Song): Result<AudioStreamInfo?> =
        server.getAudioFormat(song).recoverOffline { song.audioFormat }

    override suspend fun createPlaylist(name: String, songIds: List<String>): Result<Playlist> =
        server.createPlaylist(name, songIds).onSuccess { _playlistChanges.emit(it.id) }

    override suspend fun addSongsToPlaylist(playlistId: String, songIds: List<String>): Result<Unit> =
        server.addSongsToPlaylist(playlistId, songIds).onSuccess { changed(playlistId) }

    override suspend fun removeSongsFromPlaylist(playlistId: String, songIndices: List<Int>): Result<Unit> =
        server.removeSongsFromPlaylist(playlistId, songIndices).onSuccess { changed(playlistId) }

    override suspend fun moveSongsInPlaylist(playlistId: String, songIndices: List<Int>, to: Int): Result<Unit> =
        server.moveSongsInPlaylist(playlistId, songIndices, to).onSuccess { changed(playlistId) }

    override fun getStreamUrl(songId: String): String = files?.uriOf(songId) ?: server.getStreamUrl(songId)

    // Downloaded covers also show while the server can't be reached
    override fun getCoverArtUrl(coverArtId: String, size: Int): String =
        files?.coverUriOf(coverArtId) ?: server.getCoverArtUrl(coverArtId, size)

    private val libraryMutex = Mutex()
    private var cachedLibrary: OfflineLibrary? = null
    private var cachedLibrarySongs: List<Song>? = null

    /**
     * The library of the downloaded songs, kept until they change, so its parts aren't worked out again for each page.
     * Use it [offMainThread]: with many downloaded songs, working them out takes a moment.
     */
    private suspend fun library(): OfflineLibrary {
        val songs = downloads.downloadedSongs()
        return libraryMutex.withLock {
            cachedLibrary?.takeIf { cachedLibrarySongs == songs }
                ?: OfflineLibrary(songs).also {
                    cachedLibrary = it
                    cachedLibrarySongs = songs
                }
        }
    }

    private suspend fun <T> offMainThread(block: suspend () -> T): T = withContext(Dispatchers.Default) { block() }

    /** Tells about a change of a playlist made without this repository, e.g. by the server. */
    suspend fun changed(playlistId: String) {
        downloads.onPlaylistChanged(playlistId)
        _playlistChanges.emit(playlistId)
    }

    /** Replaces a failure with [fallback], unless that is null too. */
    private suspend fun <T> Result<T>.recoverOffline(fallback: suspend () -> T?): Result<T> {
        val error = exceptionOrNull() ?: return this
        if (error is CancellationException) return this
        return offMainThread { fallback() }?.let { Result.success(it) } ?: this
    }
}
