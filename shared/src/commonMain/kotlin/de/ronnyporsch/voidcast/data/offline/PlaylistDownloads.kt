package de.ronnyporsch.voidcast.data.offline

import de.ronnyporsch.voidcast.data.repository.MusicRepository
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Playlist
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.platform.SharedSongFile
import de.ronnyporsch.voidcast.platform.SongFileSharer
import de.ronnyporsch.voidcast.platform.SongFileStore
import de.ronnyporsch.voidcast.platform.readAppFile
import de.ronnyporsch.voidcast.platform.writeAppFile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Serializable
private data class DownloadedPlaylist(val server: String, val playlist: Playlist)

@Serializable
private data class DownloadedSong(val server: String, val song: Song)

@Serializable
private data class DownloadedAlbum(
    val server: String,
    val albumId: String,
    val name: String,
    val songs: List<Song>,
    val artist: String = "",
    val coverArtId: String? = null,
) {
    fun toAlbum() = Album(
        id = albumId,
        name = name,
        artist = artist,
        coverArtId = coverArtId ?: songs.firstNotNullOfOrNull { it.coverArtId },
        songCount = songs.size,
        duration = songs.sumOf { it.duration },
        songs = songs,
    )
}

/** An artist with all of its songs: those of its albums and those on other albums crediting it. */
@Serializable
private data class DownloadedArtist(
    val server: String,
    val artistId: String,
    val name: String,
    val songs: List<Song>,
    val coverArtId: String? = null,
) {
    fun toArtist() = Artist(
        id = artistId,
        name = name,
        albumCount = songs.map { it.albumId }.filter { it.isNotBlank() }.distinct().size,
        coverArtId = coverArtId,
        songCount = songs.size,
    )
}

/** All songs of a server's library, downloaded as a whole. */
@Serializable
private data class DownloadedLibrary(val server: String, val songs: List<Song>)

/** How many songs something has and how big their files are together; [bytes] is 0 if the server doesn't tell. */
data class DownloadSize(val songCount: Int, val bytes: Long)

/** What is downloaded for the current server, for an overview. */
data class OfflineContent(
    val playlists: List<Playlist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    /** All songs whose files are on the device, also those of [playlists], [albums] and [artists]. */
    val songs: List<Song> = emptyList(),
)

/** How far the songs of a downloaded playlist or album are downloaded. */
data class PlaylistDownloadStatus(
    val downloadedSongs: Int,
    val totalSongs: Int,
    /** Songs are being downloaded right now. */
    val isRunning: Boolean,
    /** The size of all songs in bytes, as far as the server tells it; 0 if it doesn't. */
    val totalBytes: Long = 0,
) {
    val isComplete: Boolean get() = !isRunning && downloadedSongs >= totalSongs
}

/** The artists and albums of the current server whose songs are all on the device, for marking them in lists. */
data class DownloadedCollections(
    /** Artists downloaded as a whole whose songs are all there. */
    val artistIds: Set<String> = emptySet(),
    /** Albums downloaded as a whole whose songs are all there. */
    val albumIds: Set<String> = emptySet(),
    /** How many songs of an album are on the device, however they got there, by album id. */
    val albumSongCounts: Map<String, Int> = emptyMap(),
) {
    operator fun contains(artist: Artist): Boolean = artist.id in artistIds

    /** Also true for an album that wasn't downloaded itself, e.g. one of a downloaded artist. */
    operator fun contains(album: Album): Boolean =
        album.id in albumIds || (album.songCount > 0 && (albumSongCounts[album.id] ?: 0) >= album.songCount)
}

/**
 * Playlists (one by one or all of them), albums, artists, songs and the whole library the user downloaded for offline playback. Their songs are downloaded in original quality
 * into [files], along with their cover art; playlists, albums and artists are kept in sync with the server: songs added to them get downloaded, removed ones
 * deleted. A song's file stays as long as a downloaded playlist, album or artist contains it or it got downloaded on its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistDownloads(
    /** Must talk to the server, not fall back to offline data. */
    private val repository: MusicRepository,
    private val files: SongFileStore?,
    private val serverKey: () -> String,
    private val sharer: SongFileSharer? = null,
    /** Where the downloaded songs came from gets looked up into it, so their links can be shared offline. */
    private val sourceUrls: SourceUrlCache? = null,
    /** Whether files may be downloaded right now, e.g. not over mobile data if the user wants that; checked before each. */
    private val canDownload: () -> Boolean = { true },
) {
    val isSupported: Boolean get() = files != null

    /** Whether songs and links can be sent to other apps, see [shareSongs] and [shareLinks]. */
    val canShare: Boolean get() = sharer != null

    // One thread, so the state below needs no locking; the downloads themselves run on the file store's dispatcher
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var entries: List<DownloadedPlaylist>? = null
    private var songEntries: List<DownloadedSong>? = null
    private var albumEntries: List<DownloadedAlbum>? = null
    private var artistEntries: List<DownloadedArtist>? = null
    private var libraryEntries: List<DownloadedLibrary>? = null
    /** The servers all of whose playlists are downloaded, see [downloadAllPlaylists]. */
    private var allPlaylistsServers: List<String>? = null
    /** The songs of each server's library, by id, with their sizes in bytes as far as known; see [loadSizes]. */
    private val songSizes = mutableMapOf<String, Map<String, Long?>>()
    /** The songs of each server's playlists, by id, with their sizes as far as known; see [loadSizes]. */
    private val playlistSongSizes = mutableMapOf<String, Map<String, Long?>>()
    /** The servers [loadSizes] is fetching the library's or the playlists' sizes of, by what it fetches. */
    private val sizesLoading = mutableSetOf<String>()
    /** The single songs changed since [syncSongs]' job read them. */
    private var songsChanged = false
    private val jobs = mutableMapOf<String, Job>()

    private val _status = MutableStateFlow<Map<String, PlaylistDownloadStatus>>(emptyMap())
    /** The downloaded playlists of the current server, by playlist id. */
    val status: StateFlow<Map<String, PlaylistDownloadStatus>> = _status.asStateFlow()

    private val _albumStatus = MutableStateFlow<Map<String, PlaylistDownloadStatus>>(emptyMap())
    /** The downloaded albums of the current server, by album id. */
    val albumStatus: StateFlow<Map<String, PlaylistDownloadStatus>> = _albumStatus.asStateFlow()

    private val _artistStatus = MutableStateFlow<Map<String, PlaylistDownloadStatus>>(emptyMap())
    /** The downloaded artists of the current server, by artist id. */
    val artistStatus: StateFlow<Map<String, PlaylistDownloadStatus>> = _artistStatus.asStateFlow()

    private val _libraryStatus = MutableStateFlow<PlaylistDownloadStatus?>(null)
    /** The download of the whole library of the current server; null if it isn't downloaded. */
    val libraryStatus: StateFlow<PlaylistDownloadStatus?> = _libraryStatus.asStateFlow()

    private val _allPlaylistsStatus = MutableStateFlow<PlaylistDownloadStatus?>(null)
    /** The download of all playlists of the current server; null if they aren't downloaded as a whole. */
    val allPlaylistsStatus: StateFlow<PlaylistDownloadStatus?> = _allPlaylistsStatus.asStateFlow()

    private val _librarySize = MutableStateFlow<DownloadSize?>(null)
    /** How big the current server's library is; null until [loadSizes] got it. */
    val librarySize: StateFlow<DownloadSize?> = _librarySize.asStateFlow()

    private val _allPlaylistsSize = MutableStateFlow<DownloadSize?>(null)
    /** How big all playlists of the current server are together; null until [loadSizes] got it. */
    val allPlaylistsSize: StateFlow<DownloadSize?> = _allPlaylistsSize.asStateFlow()

    private val _collections = MutableStateFlow(DownloadedCollections())
    /** The artists and albums of the current server that are downloaded completely. */
    val collections: StateFlow<DownloadedCollections> = _collections.asStateFlow()

    private val _downloadedSongIds = MutableStateFlow<Set<String>>(emptySet())
    /** The songs of the current server whose files are on the device. */
    val downloadedSongIds: StateFlow<Set<String>> = _downloadedSongIds.asStateFlow()

    private val _queuedSongIds = MutableStateFlow<Set<String>>(emptySet())
    /** Songs of the current server waiting to be downloaded by a running sync. */
    val queuedSongIds: StateFlow<Set<String>> = _queuedSongIds.asStateFlow()

    private val _downloadingSongIds = MutableStateFlow<Set<String>>(emptySet())
    /** Songs whose files are being downloaded right now. */
    val downloadingSongIds: StateFlow<Set<String>> = _downloadingSongIds.asStateFlow()
    private val transferring = mutableSetOf<String>()
    /** When [publish] last ran, see [publishTransfer]. */
    private var lastPublish: TimeMark? = null

    private val _pendingSongCount = MutableStateFlow(0)
    /**
     * How many songs are being downloaded or waiting for it in a running sync: [downloadingSongIds] and
     * [queuedSongIds] together, which as separate flows don't always change at the same time.
     */
    val pendingSongCount: StateFlow<Int> = _pendingSongCount.asStateFlow()

    private val _hasPendingDownloads = MutableStateFlow(false)
    /** Whether [pendingSongCount] is above 0. */
    val hasPendingDownloads: StateFlow<Boolean> = _hasPendingDownloads.asStateFlow()

    private val _content = MutableStateFlow(OfflineContent())
    /** The downloaded playlists, artists, albums and songs of the current server. */
    val content: StateFlow<OfflineContent> = _content.asStateFlow()

    private val _singleSongIds = MutableStateFlow<Set<String>>(emptySet())
    /** The songs of the current server that got downloaded on their own, whether their files are there yet or not. */
    val singleSongIds: StateFlow<Set<String>> = _singleSongIds.asStateFlow()

    private val _deferred = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emits when a download got requested while [canDownload] says no, so its files follow later. */
    val deferred: SharedFlow<Unit> = _deferred.asSharedFlow()

    private val _requested = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emits when the user asks for something to be downloaded, unlike the syncs that keep downloads up to date. */
    val requested: SharedFlow<Unit> = _requested.asSharedFlow()

    private val _shareErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Why [shareSongs] failed. */
    val shareErrors: SharedFlow<String> = _shareErrors.asSharedFlow()

    init {
        if (files != null) {
            scope.launch { publish() }
            // Picks up songs added to downloaded playlists elsewhere, e.g. by another client, while the app runs
            scope.launch {
                while (true) {
                    delay(SYNC_INTERVAL)
                    if (repository.isConfigured) syncAll()
                }
            }
        }
    }

    /**
     * Lets the user send the files of [songs] to another app: those that are downloaded from the device, the others
     * fetched from the server first, in their original format. The returned job ends once the app picker is shown.
     */
    fun shareSongs(songs: List<Song>): Job {
        val sharer = sharer ?: return Job().apply { complete() }
        return scope.launch {
            try {
                files?.awaitLoaded()
                val shared = songs.map { song ->
                    val artist = song.artists.joinToString { it.name }.ifBlank { song.artist }
                    val uri = files?.uriOf(song.id) ?: repository.getDownloadUrl(song.id)
                    SharedSongFile(uri, if (artist.isBlank()) song.title else "$artist - ${song.title}")
                }
                if (shared.isEmpty()) return@launch
                sharer.share(shared)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _shareErrors.tryEmit("Couldn't share: ${e.message}")
            }
        }
    }

    /** Lets the user send [urls], one per line, to another app. */
    fun shareLinks(urls: List<String>) {
        val sharer = sharer ?: return
        if (urls.isEmpty()) return
        scope.launch {
            try {
                sharer.shareText(urls.joinToString("\n"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _shareErrors.tryEmit("Couldn't share: ${e.message}")
            }
        }
    }

    /** Downloads [playlist] and keeps it downloaded. */
    fun download(playlist: Playlist) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            if (entry(server, playlist.id) == null) {
                save(load() + DownloadedPlaylist(server, playlist))
            }
            sync(server, playlist.id)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    fun remove(playlistId: String) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            jobs.remove(key(server, playlistId))?.cancelAndJoin()
            val entry = entry(server, playlistId) ?: return@launch
            save(load() - entry)
            deleteUnused(entry.playlist.songs, listOf(entry.playlist.coverArtId))
            publish()
        }
    }

    /** Downloads [album] (with its songs, as far as known) and keeps it downloaded. */
    fun downloadAlbum(album: Album) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            if (albumEntry(server, album.id) == null) {
                saveAlbums(loadAlbums() + DownloadedAlbum(server, album.id, album.name, album.songs, album.artist, album.coverArtId))
            }
            syncAlbum(server, album.id)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    fun removeAlbum(albumId: String) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            jobs.remove(albumKey(server, albumId))?.cancelAndJoin()
            val entry = albumEntry(server, albumId) ?: return@launch
            saveAlbums(loadAlbums() - entry)
            deleteUnused(entry.songs, listOf(entry.coverArtId))
            publish()
        }
    }

    /**
     * Downloads all songs of the artist [artistId] (of which [songs] are known so far) and keeps them downloaded,
     * also those it gets later.
     */
    fun downloadArtist(artistId: String, name: String, songs: List<Song> = emptyList(), coverArtId: String? = null) {
        if (files == null || artistId.isBlank()) return
        scope.launch {
            val server = serverKey()
            if (artistEntry(server, artistId) == null) {
                saveArtists(loadArtists() + DownloadedArtist(server, artistId, name, songs.distinctBy { it.id }, coverArtId))
            }
            syncArtist(server, artistId)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    fun removeArtist(artistId: String) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            jobs.remove(artistKey(server, artistId))?.cancelAndJoin()
            val entry = artistEntry(server, artistId) ?: return@launch
            saveArtists(loadArtists() - entry)
            deleteUnused(entry.songs, listOf(entry.coverArtId))
            publish()
        }
    }

    /**
     * Downloads all songs of the current server's library and keeps them downloaded, also those added to it later.
     * Songs removed from the library get deleted unless something else downloaded keeps them.
     */
    fun downloadLibrary() {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            if (libraryEntry(server) == null) saveLibraries(loadLibraries() + DownloadedLibrary(server, emptyList()))
            syncLibrary(server)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    fun removeLibrary() {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            jobs.remove(libraryKey(server))?.cancelAndJoin()
            val entry = libraryEntry(server) ?: return@launch
            saveLibraries(loadLibraries() - entry)
            deleteUnused(entry.songs)
            publish()
        }
    }

    /** Fetches [librarySize] and [allPlaylistsSize] for the current server, unless that already happened. */
    fun loadSizes() {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            publish()
            // Both at once, the playlists don't need the library's sizes
            launch {
                if (server in songSizes || !sizesLoading.add(key(server, "library:"))) return@launch
                try {
                    repository.getSongSizes().onSuccess { songSizes[server] = it }
                } finally {
                    sizesLoading -= key(server, "library:")
                }
                publish()
            }
            launch {
                if (server in playlistSongSizes || !sizesLoading.add(key(server, "playlists:"))) return@launch
                try {
                    // Playlists list no songs
                    repository.getPlaylists().onSuccess { playlists ->
                        val limit = Semaphore(PLAYLIST_FETCHES)
                        val songs = coroutineScope {
                            playlists.map { playlist ->
                                async { limit.withPermit { repository.getPlaylist(playlist.id).getOrNull()?.songs } }
                            }.awaitAll()
                        }
                        // Unless one failed, then the next time tries again
                        if (songs.all { it != null }) {
                            playlistSongSizes[server] = songs.flatMap { it.orEmpty() }.associate { it.id to it.size }
                        }
                    }
                } finally {
                    sizesLoading -= key(server, "playlists:")
                }
                publish()
            }
        }
    }

    /** How big [songs] of [server] are together, by what they or the library tell. */
    private fun sizeOf(server: String, songs: Collection<Song>): DownloadSize {
        val sizes = songSizes[server].orEmpty()
        val distinct = songs.distinctBy { it.id }
        return DownloadSize(distinct.size, distinct.sumOf { it.size ?: sizes[it.id] ?: 0L })
    }

    /**
     * Downloads all playlists of the current server and keeps them downloaded, also those created later. Playlists
     * deleted on the server get removed.
     */
    fun downloadAllPlaylists() {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            if (server !in loadAllPlaylists()) saveAllPlaylists(loadAllPlaylists() + server)
            syncAllPlaylists(server)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    /** Stops keeping all playlists downloaded and removes every downloaded playlist of the current server. */
    fun removeAllPlaylists() {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            jobs.remove(allPlaylistsKey(server))?.cancelAndJoin()
            saveAllPlaylists(loadAllPlaylists() - server)
            val removed = load().filter { it.server == server }
            removed.forEach { jobs.remove(key(server, it.playlist.id))?.cancelAndJoin() }
            save(load() - removed.toSet())
            deleteUnused(removed.flatMap { it.playlist.songs }, removed.map { it.playlist.coverArtId })
            publish()
        }
    }

    /** Downloads [songs] on their own and keeps them until [removeSongs]. */
    fun downloadSongs(songs: List<Song>) {
        if (files == null || songs.isEmpty()) return
        scope.launch {
            val server = serverKey()
            val known = loadSongs().filter { it.server == server }.mapTo(mutableSetOf()) { it.song.id }
            val new = songs.distinctBy { it.id }.filterNot { it.id in known }
            if (new.isNotEmpty()) saveSongs(loadSongs() + new.map { DownloadedSong(server, it) })
            syncSongs(server)
        }
        _requested.tryEmit(Unit)
        tellIfDeferred()
    }

    /** Removes the downloads of [songIds] made by [downloadSongs]; files that downloaded playlists need stay. */
    fun removeSongs(songIds: Collection<String>) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            val removed = loadSongs().filter { it.server == server && it.song.id in songIds }
            if (removed.isEmpty()) return@launch
            // A running download of one of them must not write its file after the deletion
            jobs.remove(songsKey(server))?.cancelAndJoin()
            saveSongs(loadSongs() - removed.toSet())
            deleteUnused(removed.map { it.song })
            syncSongs(server)
        }
    }

    private fun tellIfDeferred() {
        if (!canDownload()) _deferred.tryEmit(Unit)
    }

    /** Resumes unfinished downloads and syncs all downloaded playlists of the current server, e.g. after connecting. */
    fun syncAll() {
        if (files == null) return
        scope.launch { startSyncs() }
    }

    /** Like [syncAll], but returns only once all syncs are through, also those started meanwhile by anything else. */
    suspend fun syncAllAndAwait() {
        if (files == null) return
        withContext(dispatcher) { startSyncs() }
        while (true) {
            val running = withContext(dispatcher) { jobs.values.filter { it.isActive } }
            if (running.isEmpty()) return
            running.joinAll()
        }
    }

    private suspend fun startSyncs() {
        val server = serverKey()
        if (server in loadAllPlaylists()) syncAllPlaylists(server)
        load().filter { it.server == server }.forEach { sync(server, it.playlist.id) }
        loadAlbums().filter { it.server == server }.forEach { syncAlbum(server, it.albumId) }
        loadArtists().filter { it.server == server }.forEach { syncArtist(server, it.artistId) }
        if (libraryEntry(server) != null) syncLibrary(server)
        syncSongs(server)
    }

    /** Call after [playlistId] got changed, to download its new songs. */
    fun onPlaylistChanged(playlistId: String) {
        if (files == null) return
        scope.launch {
            val server = serverKey()
            if (entry(server, playlistId) == null) return@launch
            // A running sync may have fetched the playlist before the change
            jobs.remove(key(server, playlistId))?.cancelAndJoin()
            sync(server, playlistId)
        }
    }

    /**
     * Call with [playlists] just fetched from the server: syncs those downloaded ones that changed since, e.g. got
     * songs added by another client. Playlists without their songs are compared by their number of songs.
     */
    fun onPlaylistsFetched(playlists: List<Playlist>) {
        if (files == null || playlists.isEmpty()) return
        scope.launch {
            val server = serverKey()
            // A playlist created elsewhere
            if (server in loadAllPlaylists() && playlists.any { entry(server, it.id) == null }) syncAllPlaylists(server)
            for (playlist in playlists) {
                val stored = entry(server, playlist.id)?.playlist ?: continue
                val changed = if (playlist.songs.isNotEmpty()) {
                    playlist.songs.map { it.id } != stored.songs.map { it.id }
                } else {
                    playlist.songCount != stored.songs.size
                }
                if (changed) sync(server, playlist.id)
            }
        }
    }

    /** The downloaded [playlistId] of the current server, with its songs. */
    suspend fun playlist(playlistId: String): Playlist? = withContext(dispatcher) {
        entry(serverKey(), playlistId)?.playlist?.takeIf { it.songs.isNotEmpty() }
    }

    suspend fun playlists(): List<Playlist> = withContext(dispatcher) {
        val server = serverKey()
        load().filter { it.server == server }.map { it.playlist }
    }

    /** The songs of the current server whose files are on the device, with what is known about them. */
    suspend fun downloadedSongs(): List<Song> = withContext(dispatcher) {
        val files = files ?: return@withContext emptyList()
        files.awaitLoaded()
        val server = serverKey()
        (loadSongs().filter { it.server == server }.map { it.song } +
            load().filter { it.server == server }.flatMap { it.playlist.songs } +
            loadAlbums().filter { it.server == server }.flatMap { it.songs } +
            loadArtists().filter { it.server == server }.flatMap { it.songs } +
            libraryEntry(server)?.songs.orEmpty())
            .distinctBy { it.id }
            .filter { files.isDownloaded(it.id) }
    }

    private suspend fun sync(server: String, playlistId: String) {
        val files = files ?: return
        val key = key(server, playlistId)
        if (jobs[key]?.isActive == true) return
        jobs[key] = scope.launch {
            // Picks up changes made elsewhere; offline the stored song list is downloaded as far as possible
            repository.getPlaylist(playlistId).onSuccess { fresh ->
                val entry = entry(server, playlistId) ?: return@launch
                if (serverKey() != server) return@launch
                save(load().map { if (it == entry) entry.copy(playlist = fresh) else it })
                val freshIds = fresh.songs.mapTo(mutableSetOf()) { it.id }
                deleteUnused(entry.playlist.songs.filterNot { it.id in freshIds }, listOf(entry.playlist.coverArtId))
            }
            publish()
            val playlist = entry(server, playlistId)?.playlist
            downloadCovers(files, listOf(playlist?.coverArtId))
            downloadMissing(files, server, playlist?.songs.orEmpty())
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[key] === job) jobs.remove(key)
                    publish()
                }
            }
        }
        publish()
    }

    private suspend fun syncAlbum(server: String, albumId: String) {
        val files = files ?: return
        val key = albumKey(server, albumId)
        if (jobs[key]?.isActive == true) return
        jobs[key] = scope.launch {
            // Offline the stored song list is downloaded as far as possible
            repository.getAlbum(albumId).onSuccess { fresh ->
                val entry = albumEntry(server, albumId) ?: return@launch
                if (serverKey() != server) return@launch
                saveAlbums(loadAlbums().map { if (it == entry) entry.copy(name = fresh.name, songs = fresh.songs, artist = fresh.artist, coverArtId = fresh.coverArtId) else it })
                val freshIds = fresh.songs.mapTo(mutableSetOf()) { it.id }
                deleteUnused(entry.songs.filterNot { it.id in freshIds }, listOf(entry.coverArtId))
            }
            publish()
            val album = albumEntry(server, albumId)
            downloadCovers(files, listOf(album?.coverArtId))
            downloadMissing(files, server, album?.songs.orEmpty())
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[key] === job) jobs.remove(key)
                    publish()
                }
            }
        }
        publish()
    }

    private suspend fun syncArtist(server: String, artistId: String) {
        val files = files ?: return
        val key = artistKey(server, artistId)
        if (jobs[key]?.isActive == true) return
        jobs[key] = scope.launch {
            // Offline the stored song list is downloaded as far as possible
            val name = artistEntry(server, artistId)?.name ?: return@launch
            repository.getArtistAlbums(artistId).onSuccess { albums ->
                val albumIds = albums.map { it.id }.filter { it.isNotBlank() }.distinct()
                repository.getSongsForArtist(name, albumIds).onSuccess { songs ->
                    val fresh = songs.distinctBy { it.id }
                    val entry = artistEntry(server, artistId) ?: return@launch
                    if (serverKey() != server) return@launch
                    saveArtists(loadArtists().map { if (it == entry) entry.copy(songs = fresh) else it })
                    val freshIds = fresh.mapTo(mutableSetOf()) { it.id }
                    deleteUnused(entry.songs.filterNot { it.id in freshIds })
                }
            }
            publish()
            val artist = artistEntry(server, artistId)
            downloadCovers(files, listOf(artist?.coverArtId))
            downloadMissing(files, server, artist?.songs.orEmpty())
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[key] === job) jobs.remove(key)
                    publish()
                }
            }
        }
        publish()
    }

    private suspend fun syncLibrary(server: String) {
        val files = files ?: return
        val key = libraryKey(server)
        if (jobs[key]?.isActive == true) return
        jobs[key] = scope.launch {
            // Offline the stored song list is downloaded as far as possible
            // With the sizes, for showing how big the library is
            repository.getAllSongsWithSize().onSuccess { songs ->
                val fresh = songs.distinctBy { it.id }
                val entry = libraryEntry(server) ?: return@launch
                if (serverKey() != server) return@launch
                songSizes[server] = fresh.associate { it.id to it.size }
                saveLibraries(loadLibraries().map { if (it == entry) entry.copy(songs = fresh) else it })
                val freshIds = fresh.mapTo(mutableSetOf()) { it.id }
                deleteUnused(entry.songs.filterNot { it.id in freshIds })
            }
            publish()
            downloadMissing(files, server, libraryEntry(server)?.songs.orEmpty())
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[key] === job) jobs.remove(key)
                    publish()
                }
            }
        }
        publish()
    }

    /** Adds the playlists of the server that aren't downloaded yet, removes those deleted on it and syncs them all. */
    private suspend fun syncAllPlaylists(server: String) {
        if (files == null) return
        val jobKey = allPlaylistsKey(server)
        if (jobs[jobKey]?.isActive == true) return
        jobs[jobKey] = scope.launch {
            // Offline the playlists downloaded so far are synced as far as possible
            repository.getPlaylists().onSuccess { playlists ->
                if (server !in loadAllPlaylists() || serverKey() != server) return@launch
                val known = load().filter { it.server == server }
                val knownIds = known.mapTo(mutableSetOf()) { it.playlist.id }
                val freshIds = playlists.mapTo(mutableSetOf()) { it.id }
                val deleted = known.filterNot { it.playlist.id in freshIds }
                deleted.forEach { jobs.remove(key(server, it.playlist.id))?.cancelAndJoin() }
                save(load() - deleted.toSet() + playlists.filterNot { it.id in knownIds }.map { DownloadedPlaylist(server, it) })
                deleteUnused(deleted.flatMap { it.playlist.songs }, deleted.map { it.playlist.coverArtId })
            }
            load().filter { it.server == server }.forEach { sync(server, it.playlist.id) }
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[jobKey] === job) jobs.remove(jobKey)
                    publish()
                }
            }
        }
        publish()
    }

    /** Downloads the missing files of the songs downloaded on their own. */
    private fun syncSongs(server: String) {
        val files = files ?: return
        val key = songsKey(server)
        songsChanged = true
        // A running job picks up the change once it is through its current list
        if (jobs[key]?.isActive == true) return
        jobs[key] = scope.launch {
            while (songsChanged && serverKey() == server) {
                songsChanged = false
                downloadMissing(files, server, loadSongs().filter { it.server == server }.map { it.song })
            }
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (jobs[key] === job) jobs.remove(key)
                    publish()
                }
            }
        }
        scope.launch { publish() }
    }

    private suspend fun downloadMissing(files: SongFileStore, server: String, songs: List<Song>) {
        // Otherwise files already there would be downloaded again
        files.awaitLoaded()
        // Also for songs downloaded before covers were kept
        downloadCovers(files, songs.map { it.coverArtId })
        lookUpSourceUrls(server, songs)
        for (song in songs.distinctBy { it.id }) {
            if (files.isDownloaded(song.id)) continue
            // Stays missing; the next sync downloads it
            if (serverKey() != server || !canDownload()) break
            transferring += song.id
            publishTransfer(files, song.id)
            try {
                files.download(song.id, repository.getDownloadUrl(song.id))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Stays missing; the next sync tries again
            } finally {
                transferring -= song.id
            }
            publishTransfer(files, song.id)
        }
    }

    /** Looks up where those of [songs] not looked up yet came from, see [sourceUrls]. */
    private suspend fun lookUpSourceUrls(server: String, songs: List<Song>) {
        val sourceUrls = sourceUrls ?: return
        val missing = songs.distinctBy { it.id }.filterNot { sourceUrls.contains(it.id) }
        if (missing.isEmpty() || serverKey() != server) return
        // E.g. offline; the next sync tries again
        repository.getSourceUrls(missing).onSuccess { sourceUrls.putAll(it) }
    }

    /** Downloads the missing ones of [coverArtIds]; a cover that can't be downloaded doesn't hold up the songs. */
    private suspend fun downloadCovers(files: SongFileStore, coverArtIds: List<String?>) {
        files.awaitLoaded()
        for (coverArtId in coverArtIds.filterNotNull().distinct()) {
            if (files.coverUriOf(coverArtId) != null) continue
            if (!canDownload()) return
            try {
                files.downloadCover(coverArtId, repository.getCoverArtUrl(coverArtId, COVER_SIZE))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // E.g. offline; the next sync tries again
            }
        }
    }

    /**
     * Deletes the files of [songs] and the covers of them and [coverArtIds] that no downloaded playlist, album,
     * artist or library nor a single download (of any server) needs anymore.
     */
    private suspend fun deleteUnused(songs: Collection<Song>, coverArtIds: Collection<String?> = emptyList()) {
        val files = files ?: return
        val usedSongs = load().flatMap { it.playlist.songs } + loadAlbums().flatMap { it.songs } +
            loadArtists().flatMap { it.songs } + loadSongs().map { it.song } + loadLibraries().flatMap { it.songs }
        val usedIds = usedSongs.mapTo(mutableSetOf()) { it.id }
        songs.map { it.id }.distinct().filterNot { it in usedIds }.forEach { files.delete(it) }
        val usedCovers = (usedSongs.map { it.coverArtId } + load().map { it.playlist.coverArtId } + loadAlbums().map { it.coverArtId } +
            loadArtists().map { it.coverArtId })
            .filterNotNullTo(mutableSetOf())
        (songs.map { it.coverArtId } + coverArtIds).filterNotNull().distinct()
            .filterNot { it in usedCovers }
            .forEach { files.deleteCover(it) }
    }

    /**
     * Shows that [songId] started or finished downloading. A full [publish] goes through all downloaded songs, too much
     * for each song of a large download: in between the ones at most every [PUBLISH_INTERVAL], only this song's state
     * changes. The full one when the sync is through brings everything up to date.
     */
    private suspend fun publishTransfer(files: SongFileStore, songId: String) {
        if (lastPublish.let { it == null || it.elapsedNow() >= PUBLISH_INTERVAL }) return publish()
        _downloadingSongIds.value = transferring.toSet()
        if (songId in transferring) {
            _queuedSongIds.value -= songId
        } else if (files.isDownloaded(songId)) {
            _downloadedSongIds.value += songId
        }
        _pendingSongCount.value = transferring.size + _queuedSongIds.value.size
        _hasPendingDownloads.value = _pendingSongCount.value > 0
    }

    private suspend fun publish() {
        val files = files ?: return
        files.awaitLoaded()
        lastPublish = TimeSource.Monotonic.markNow()
        val server = serverKey()
        val entries = load().filter { it.server == server }
        val singleSongs = loadSongs().filter { it.server == server }
        val albums = loadAlbums().filter { it.server == server }
        val artists = loadArtists().filter { it.server == server }
        val library = libraryEntry(server)
        val collectionSongs = entries.flatMap { it.playlist.songs } + albums.flatMap { it.songs } + artists.flatMap { it.songs } +
            library?.songs.orEmpty()
        _singleSongIds.value = singleSongs.mapTo(mutableSetOf()) { it.song.id }
        // Every song below is one of these, so the file store is asked once per song
        val downloadedIds = (collectionSongs + singleSongs.map { it.song })
            .mapNotNullTo(mutableSetOf()) { song -> song.id.takeIf { files.isDownloaded(it) } }
        _downloadedSongIds.value = downloadedIds
        val pending = entries.filter { jobs[key(server, it.playlist.id)]?.isActive == true }.flatMap { it.playlist.songs } +
            albums.filter { jobs[albumKey(server, it.albumId)]?.isActive == true }.flatMap { it.songs } +
            artists.filter { jobs[artistKey(server, it.artistId)]?.isActive == true }.flatMap { it.songs } +
            (if (jobs[libraryKey(server)]?.isActive == true) library?.songs.orEmpty() else emptyList()) +
            (if (jobs[songsKey(server)]?.isActive == true) singleSongs.map { it.song } else emptyList())
        _downloadingSongIds.value = transferring.toSet()
        _queuedSongIds.value = pending.mapNotNullTo(mutableSetOf()) { song ->
            song.id.takeIf { it !in downloadedIds && it !in transferring }
        }
        _pendingSongCount.value = transferring.size + _queuedSongIds.value.size
        _hasPendingDownloads.value = _pendingSongCount.value > 0
        _status.value = entries
            .associate { entry ->
                val songs = entry.playlist.songs.distinctBy { it.id }
                val downloaded = songs.count { it.id in downloadedIds }
                // Until the songs got fetched only the count is known
                val total = if (songs.isEmpty()) entry.playlist.songCount else songs.size
                entry.playlist.id to PlaylistDownloadStatus(
                    downloadedSongs = downloaded,
                    totalSongs = total,
                    // A sync of a playlist whose songs are all there only checks the server, nothing to show for that
                    isRunning = jobs[key(server, entry.playlist.id)]?.isActive == true && downloaded < total,
                )
            }
        val content = OfflineContent(
            playlists = entries.map { it.playlist },
            albums = albums.map { it.toAlbum() },
            artists = artists.map { it.toArtist() },
            songs = (singleSongs.map { it.song } + collectionSongs)
                .distinctBy { it.id }
                .filter { it.id in downloadedIds },
        )
        _content.value = content
        _albumStatus.value = albums.associate { entry ->
            val songs = entry.songs.distinctBy { it.id }
            val downloaded = songs.count { it.id in downloadedIds }
            entry.albumId to PlaylistDownloadStatus(
                downloadedSongs = downloaded,
                totalSongs = songs.size,
                isRunning = jobs[albumKey(server, entry.albumId)]?.isActive == true && downloaded < songs.size,
            )
        }
        _artistStatus.value = artists.associate { entry ->
            val downloaded = entry.songs.count { it.id in downloadedIds }
            entry.artistId to PlaylistDownloadStatus(
                downloadedSongs = downloaded,
                totalSongs = entry.songs.size,
                // Until the songs got fetched there is nothing to count
                isRunning = jobs[artistKey(server, entry.artistId)]?.isActive == true &&
                    (entry.songs.isEmpty() || downloaded < entry.songs.size),
            )
        }
        _libraryStatus.value = library?.let { entry ->
            val songs = entry.songs.distinctBy { it.id }
            val downloaded = songs.count { it.id in downloadedIds }
            PlaylistDownloadStatus(
                downloadedSongs = downloaded,
                totalSongs = songs.size,
                // Until the songs got fetched there is nothing to count
                isRunning = jobs[libraryKey(server)]?.isActive == true && (songs.isEmpty() || downloaded < songs.size),
                totalBytes = sizeOf(server, songs).bytes,
            )
        }
        _librarySize.value = songSizes[server]?.let { sizes -> DownloadSize(sizes.size, sizes.values.sumOf { it ?: 0L }) }
        _allPlaylistsSize.value = playlistSongSizes[server]?.let { songs ->
            val librarySizes = songSizes[server].orEmpty()
            // Songs of playlists tell their size on Jellyfin and Subsonic; the library's is for any that don't
            DownloadSize(songs.size, songs.entries.sumOf { (id, size) -> size ?: librarySizes[id] ?: 0L })
        }
        _allPlaylistsStatus.value = if (server in loadAllPlaylists()) {
            val songs = entries.flatMap { it.playlist.songs }.distinctBy { it.id }
            val downloaded = songs.count { it.id in downloadedIds }
            // Playlists whose songs aren't fetched yet count with their number of songs
            val total = songs.size + entries.filter { it.playlist.songs.isEmpty() }.sumOf { it.playlist.songCount }
            PlaylistDownloadStatus(
                downloadedSongs = downloaded,
                totalSongs = total,
                // Fetching the playlists shows as running only while there is something to download
                isRunning = (jobs[allPlaylistsKey(server)]?.isActive == true && (entries.isEmpty() || downloaded < total)) ||
                    _status.value.values.any { it.isRunning },
                totalBytes = sizeOf(server, songs).bytes,
            )
        } else null
        _collections.value = DownloadedCollections(
            artistIds = _artistStatus.value.filterValues { it.isComplete && it.totalSongs > 0 }.keys,
            albumIds = _albumStatus.value.filterValues { it.isComplete && it.totalSongs > 0 }.keys,
            albumSongCounts = content.songs.filter { it.albumId.isNotBlank() }.groupingBy { it.albumId }.eachCount(),
        )
    }

    private suspend fun entry(server: String, playlistId: String): DownloadedPlaylist? =
        load().firstOrNull { it.server == server && it.playlist.id == playlistId }

    private suspend fun load(): List<DownloadedPlaylist> = entries ?: (
        readAppFile(FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<DownloadedPlaylist>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { entries = it }

    private suspend fun save(new: List<DownloadedPlaylist>) {
        entries = new
        writeAppFile(FILE_NAME, offlineJson.encodeToString(new))
    }

    private suspend fun loadSongs(): List<DownloadedSong> = songEntries ?: (
        readAppFile(SONGS_FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<DownloadedSong>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { songEntries = it }

    private suspend fun saveSongs(new: List<DownloadedSong>) {
        songEntries = new
        writeAppFile(SONGS_FILE_NAME, offlineJson.encodeToString(new))
    }

    private suspend fun albumEntry(server: String, albumId: String): DownloadedAlbum? =
        loadAlbums().firstOrNull { it.server == server && it.albumId == albumId }

    private suspend fun loadAlbums(): List<DownloadedAlbum> = albumEntries ?: (
        readAppFile(ALBUMS_FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<DownloadedAlbum>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { albumEntries = it }

    private suspend fun saveAlbums(new: List<DownloadedAlbum>) {
        albumEntries = new
        writeAppFile(ALBUMS_FILE_NAME, offlineJson.encodeToString(new))
    }

    private suspend fun artistEntry(server: String, artistId: String): DownloadedArtist? =
        loadArtists().firstOrNull { it.server == server && it.artistId == artistId }

    private suspend fun loadArtists(): List<DownloadedArtist> = artistEntries ?: (
        readAppFile(ARTISTS_FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<DownloadedArtist>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { artistEntries = it }

    private suspend fun saveArtists(new: List<DownloadedArtist>) {
        artistEntries = new
        writeAppFile(ARTISTS_FILE_NAME, offlineJson.encodeToString(new))
    }

    private suspend fun libraryEntry(server: String): DownloadedLibrary? = loadLibraries().firstOrNull { it.server == server }

    private suspend fun loadLibraries(): List<DownloadedLibrary> = libraryEntries ?: (
        readAppFile(LIBRARY_FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<DownloadedLibrary>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { libraryEntries = it }

    private suspend fun saveLibraries(new: List<DownloadedLibrary>) {
        libraryEntries = new
        writeAppFile(LIBRARY_FILE_NAME, offlineJson.encodeToString(new))
    }

    private suspend fun loadAllPlaylists(): List<String> = allPlaylistsServers ?: (
        readAppFile(ALL_PLAYLISTS_FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<List<String>>(it) }.getOrNull()
        } ?: emptyList()
    ).also { allPlaylistsServers = it }

    private suspend fun saveAllPlaylists(new: List<String>) {
        allPlaylistsServers = new
        writeAppFile(ALL_PLAYLISTS_FILE_NAME, offlineJson.encodeToString(new))
    }

    private fun key(server: String, playlistId: String) = "$server\n$playlistId"

    /** Key of the job syncing [albumId]; the prefix keeps it apart from playlists with the same id. */
    private fun albumKey(server: String, albumId: String) = key(server, "album:$albumId")

    private fun artistKey(server: String, artistId: String) = key(server, "artist:$artistId")

    private fun libraryKey(server: String) = key(server, "library:")

    private fun allPlaylistsKey(server: String) = key(server, "playlists:")

    /** Key of the job downloading the single songs; playlist ids aren't empty, so it can't collide with [key]. */
    private fun songsKey(server: String) = key(server, "")

    private companion object {
        const val FILE_NAME = "downloaded-playlists.json"
        const val SONGS_FILE_NAME = "downloaded-songs.json"
        const val ALBUMS_FILE_NAME = "downloaded-albums.json"
        const val ARTISTS_FILE_NAME = "downloaded-artists.json"
        const val LIBRARY_FILE_NAME = "downloaded-library.json"
        const val ALL_PLAYLISTS_FILE_NAME = "downloaded-all-playlists.json"
        const val SYNC_INTERVAL = 15 * 60 * 1000L
        /** How often a running download publishes everything at most, see [publishTransfer]. */
        val PUBLISH_INTERVAL = 1.seconds
        /** Of the downloaded covers; large enough for the media notification, see AppSession. */
        const val COVER_SIZE = 512
        /** How many playlists [loadSizes] fetches at once. */
        const val PLAYLIST_FETCHES = 4
    }
}
