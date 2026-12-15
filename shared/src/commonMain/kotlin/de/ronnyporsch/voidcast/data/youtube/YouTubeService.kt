package de.ronnyporsch.voidcast.data.youtube

import de.ronnyporsch.voidcast.data.jellyfin.DownloadedTrackDto
import de.ronnyporsch.voidcast.data.jellyfin.DownloadJobDto
import de.ronnyporsch.voidcast.data.jellyfin.NewReleaseDto
import de.ronnyporsch.voidcast.data.jellyfin.NewReleasesStatusDto
import de.ronnyporsch.voidcast.data.jellyfin.PlaylistAdditionDto
import de.ronnyporsch.voidcast.data.jellyfin.PluginInfoDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeAlbumDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeAlbumSummaryDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeArtistDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeArtistSummaryDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeRadioDto
import de.ronnyporsch.voidcast.data.jellyfin.YouTubeSongDto
import de.ronnyporsch.voidcast.data.repository.MusicServerConnection
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.AudioStreamInfo
import de.ronnyporsch.voidcast.domain.model.ArtistInfo
import de.ronnyporsch.voidcast.domain.model.AppSettings
import de.ronnyporsch.voidcast.domain.model.DEFAULT_MUSIC_VIDEO_MAX_HEIGHT
import de.ronnyporsch.voidcast.domain.model.SettingsHolder
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.domain.model.VideoLibrary
import de.ronnyporsch.voidcast.domain.model.YOUTUBE_SONG_ID_PREFIX
import de.ronnyporsch.voidcast.domain.model.isYouTubeId
import de.ronnyporsch.voidcast.domain.model.youTubeId
import de.ronnyporsch.voidcast.domain.model.youTubeVideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.launch

data class YouTubeCapabilities(
    /** Whether YouTube Music can be searched and played. */
    val available: Boolean = false,
    /** Whether tracks can be downloaded into the server's library. */
    val canDownload: Boolean = false,
    /** Whether search finds videos too, which can be played with picture. */
    val videos: Boolean = false,
    /** Whether songs can be added to playlists (the server downloads them into its library first). */
    val addToPlaylists: Boolean = false,
    /** Whether songs and videos can be looked up by id, see [YouTubeService.getSong]. */
    val songLookup: Boolean = false,
    /** Whether songs' radios can be loaded, see [YouTubeService.getRadio]. */
    val radio: Boolean = false,
    /** Whether downloads can be tagged with other album artists than YouTube Music's, see [YouTubeDownloadRequest.albumArtists]. */
    val albumArtists: Boolean = false,
    /** Whether videos can be downloaded as music videos (into one of [videoLibraries]), see [YouTubeDownloadRequest.asVideo]. */
    val videoDownloads: Boolean = false,
    /** The server's music video libraries videos can be downloaded into. */
    val videoLibraries: List<VideoLibrary> = emptyList(),
)

sealed class DownloadStatus {
    data object InProgress : DownloadStatus()
    data class Done(val message: String) : DownloadStatus()
    data class Failed(val message: String) : DownloadStatus()
    /** Downloaded before, e.g. in an earlier session or by another client. */
    data object InLibrary : DownloadStatus()
}

/**
 * How far downloading an album into the library got (see [YouTubeService.downloadAlbums]): [done] of its [total]
 * songs are in the library, [failed] couldn't be downloaded. [total] is 0 while the album waits for its turn.
 */
data class AlbumDownloadProgress(val done: Int, val failed: Int, val total: Int, val isRunning: Boolean) {
    val fraction: Float get() = if (total > 0) done.toFloat() / total else 0f
    val isComplete: Boolean get() = !isRunning && total > 0 && done >= total
}

/**
 * A YouTube Music [song] to download into the library, tagged with its (possibly edited) title, artists, album and
 * genre. Only the part from [startTime] to [endTime] (in seconds) gets downloaded, e.g. without a video's intro; null
 * keeps the start or end. [albumArtists] replace the album artists YouTube Music tells, if the server can do that
 * (see [YouTubeCapabilities.albumArtists]); null keeps them.
 *
 * With [asVideo] the whole video gets downloaded instead, as music video into the music video library with
 * [videoLibraryId] (null: the first), tagged with [year]; see [YouTubeCapabilities.videoDownloads].
 */
data class YouTubeDownloadRequest(
    val song: Song,
    val startTime: Int? = null,
    val endTime: Int? = null,
    val albumArtists: List<String>? = null,
    val asVideo: Boolean = false,
    val videoLibraryId: String? = null,
    val year: Int? = null,
)

/** A YouTube Music artist page; ids carry [YOUTUBE_SONG_ID_PREFIX]. */
data class YouTubeArtist(
    val artist: Artist,
    val info: ArtistInfo,
    /** Albums, singles and EPs. */
    val albums: List<Album>,
    /** The most popular songs. */
    val songs: List<Song>,
)

/** A finished scan for new releases, see [YouTubeService.getNewReleases]. */
data class NewReleasesScan(
    /** When it finished, in milliseconds since the epoch. */
    val scannedAt: Long,
    /** How many artists got looked at. */
    val artistCount: Int,
    val failedArtists: Int,
    /** The fewest songs in the library an artist needed; doesn't matter with [favoritesOnly]. */
    val minSongs: Int,
    val favoritesOnly: Boolean,
    /** Newest first. */
    val releases: List<Album>,
)

data class NewReleases(val status: NewReleasesStatusDto, val scan: NewReleasesScan?)

/**
 * YouTube Music support, provided by the Voidcast plugin of the connected Jellyfin server: it searches, streams
 * and downloads (into its library) on behalf of all platforms. Without the plugin, YouTube Music is unavailable.
 */
class YouTubeService(private val connection: MusicServerConnection, private val settingsHolder: SettingsHolder? = null) {

    val capabilities: Flow<YouTubeCapabilities> = connection.plugin.map(::capabilitiesFor)

    val currentCapabilities: YouTubeCapabilities get() = capabilitiesFor(connection.plugin.value)

    /** Whether the connected Jellyfin server lacks the Voidcast plugin, so YouTube Music is unavailable. */
    val pluginMissing: StateFlow<Boolean> = connection.pluginMissing

    // One thread, so the download bookkeeping below needs no locking
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    /** Song ids of running server download jobs and whether they download the video, by job id. */
    private val runningJobs = mutableMapOf<String, JobTarget>()
    private var pollJob: Job? = null

    private val _downloads = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    /** Downloads requested in this session, by song id; they keep running when the requesting screen is left. */
    val downloads: StateFlow<Map<String, DownloadStatus>> = _downloads.asStateFlow()

    private val _videoDownloads = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    /** Like [downloads], of the songs (videos) downloaded as music videos, see [YouTubeDownloadRequest.asVideo]. */
    val videoDownloads: StateFlow<Map<String, DownloadStatus>> = _videoDownloads.asStateFlow()

    /** The highest resolution (height in pixels) music videos get downloaded in, see [AppSettings.musicVideoMaxHeight]. */
    val musicVideoMaxHeight: Int
        get() = settingsHolder?.settings?.value?.musicVideoMaxHeight ?: DEFAULT_MUSIC_VIDEO_MAX_HEIGHT

    /**
     * The music video library videos were last downloaded into, or of [YouTubeCapabilities.videoLibraries] the first;
     * null if the server has none.
     */
    val lastVideoLibrary: VideoLibrary?
        get() {
            val libraries = currentCapabilities.videoLibraries
            val last = settingsHolder?.settings?.value?.musicVideoLibraryId
            return libraries.firstOrNull { it.id == last } ?: libraries.firstOrNull()
        }

    private val _requestedSongs = MutableStateFlow<List<Song>>(emptyList())
    /** The songs downloaded (or being downloaded) in this session, latest request first; [downloads] has their status. */
    val requestedSongs: StateFlow<List<Song>> = _requestedSongs.asStateFlow()

    private val _pendingAlbumDownloads = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of the albums [downloadAlbums] still has to request the songs of. */
    val pendingAlbumDownloads: StateFlow<Set<String>> = _pendingAlbumDownloads.asStateFlow()

    /** Song ids of the albums [downloadAlbums] requested the songs of in this session, by album id. */
    private val albumSongs = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    /** The progress of the albums [downloadAlbums] was asked for in this session, by album id. */
    val albumDownloads: Flow<Map<String, AlbumDownloadProgress>> =
        combine(albumSongs, _pendingAlbumDownloads, _downloads) { albums, pending, downloads ->
            val progress = albums.mapValues { (_, songIds) ->
                val statuses = songIds.map { downloads[it] }
                AlbumDownloadProgress(
                    done = statuses.count { it is DownloadStatus.Done || it == DownloadStatus.InLibrary },
                    failed = statuses.count { it is DownloadStatus.Failed },
                    total = songIds.size,
                    isRunning = statuses.any { it == null || it == DownloadStatus.InProgress },
                )
            }
            progress + pending.associateWith { AlbumDownloadProgress(done = 0, failed = 0, total = 0, isRunning = true) }
        }

    private val _albumDownloadFailures = MutableSharedFlow<List<Album>>(extraBufferCapacity = 16)
    /** The albums of a [downloadAlbums] call whose songs couldn't be looked up, so they didn't get downloaded. */
    val albumDownloadFailures: SharedFlow<List<Album>> = _albumDownloadFailures.asSharedFlow()

    private val _libraryFormats = MutableStateFlow<Map<String, AudioStreamInfo>>(emptyMap())
    /** Codec and bitrate of the downloaded files of songs in the library ([downloads] says which), by song id. */
    val libraryFormats: StateFlow<Map<String, AudioStreamInfo>> = _libraryFormats.asStateFlow()

    private val _streamFormats = MutableStateFlow<Map<String, AudioStreamInfo>>(emptyMap())
    /** Codec and bitrate of the streams of songs the user asked for, see [lookUpStreamFormat], by song id. */
    val streamFormats: StateFlow<Map<String, AudioStreamInfo>> = _streamFormats.asStateFlow()

    /** [libraryFormats], else [streamFormats]. */
    val knownFormats: Flow<Map<String, AudioStreamInfo>> = combine(_streamFormats, _libraryFormats) { stream, library -> stream + library }

    private fun capabilitiesFor(plugin: PluginInfoDto?): YouTubeCapabilities {
        val server = plugin?.takeIf { it.ytDlpAvailable }
        return YouTubeCapabilities(
            available = server != null,
            canDownload = server?.canDownload == true,
            videos = server?.videoAvailable == true,
            addToPlaylists = server?.playlistAdditionAvailable == true,
            songLookup = server?.songLookupAvailable == true,
            radio = server?.radioAvailable == true,
            albumArtists = server?.albumArtistsAvailable == true,
            videoDownloads = server?.canDownload == true && server.videoDownloadAvailable && server.musicVideoLibraries.isNotEmpty(),
            videoLibraries = server?.musicVideoLibraries.orEmpty().map { VideoLibrary(it.id, it.name) },
        )
    }

    suspend fun searchSongs(query: String): List<Song> =
        connection.jellyfinApi.searchYouTube(query, includeVideos = currentCapabilities.videos).map { it.toSong() }
            .also(::checkDownloaded)

    suspend fun searchArtists(query: String): List<Artist> = connection.jellyfinApi.searchYouTubeArtists(query).map { it.toArtist() }

    private fun YouTubeArtistSummaryDto.toArtist() = Artist(id = YOUTUBE_SONG_ID_PREFIX + id, name = name, coverArtId = thumbnailUrl)

    /** The song or video with [videoId], e.g. from a [YouTubeLink]. */
    suspend fun getSong(videoId: String): Song =
        connection.jellyfinApi.getYouTubeSong(videoId).toSong().also { checkDownloaded(listOf(it)) }

    /**
     * A radio of [song]: songs similar to it from YouTube Music (not the song itself), with more to load, see
     * [YouTubeRadio].
     * Library songs get matched with a YouTube Music song by searching for their artist and title first.
     */
    suspend fun getRadio(song: Song): YouTubeRadio {
        val videoId = song.youTubeVideoId
            ?: connection.jellyfinApi.searchYouTube("${song.artist} ${song.title}".trim(), includeVideos = false)
                .firstOrNull()?.videoId
            ?: throw NoSuchElementException("\"${song.title}\" isn't on YouTube Music")
        val page = connection.jellyfinApi.getYouTubeRadio(videoId)
        val radio = YouTubeRadio(videoId, page.continuation)
        // The song's own video id counts as seen already
        val songs = radio.newSongs(page)
        if (songs.isEmpty()) throw NoSuchElementException("No songs similar to \"${song.title}\" found")
        return radio.apply { this.songs = songs }
    }

    /**
     * A radio of a song, see [getRadio]: its first [songs], then [loadMore] for the next ones. Songs it played
     * already don't come again.
     */
    inner class YouTubeRadio internal constructor(private val videoId: String, private var continuation: String?) {
        var songs: List<Song> = emptyList()
            internal set

        private val seenVideoIds = mutableSetOf(videoId)

        /** The next songs of the radio; empty once it has no more. Not to be called again before it returns. */
        suspend fun loadMore(): List<Song> {
            // A page may only repeat songs of earlier ones
            repeat(MAX_RADIO_PAGES_PER_LOAD) {
                val token = continuation ?: return emptyList()
                val page = connection.jellyfinApi.getYouTubeRadio(videoId, token)
                continuation = page.continuation
                newSongs(page).takeIf { it.isNotEmpty() }?.let { return it }
            }
            return emptyList()
        }

        internal fun newSongs(page: YouTubeRadioDto): List<Song> =
            page.songs.filter { seenVideoIds.add(it.videoId) }.map { it.toSong() }.also(::checkDownloaded)
    }

    private class ArtistPageEntry(val page: Deferred<YouTubeArtist>, val loaded: TimeMark)

    private val artistPagesMutex = Mutex()
    /** Artist pages loaded or loading, see [getArtist], by artist id; the most recently loaded last. */
    private val artistPages = LinkedHashMap<String, ArtistPageEntry>()

    /**
     * [artistId] is a YouTube Music artist id, i.e. with [YOUTUBE_SONG_ID_PREFIX]. A page loaded (or loading) in the
     * last [ARTIST_PAGE_MAX_AGE] is used rather than loading it again, e.g. when switching back to it.
     */
    suspend fun getArtist(artistId: String): YouTubeArtist {
        val page = artistPage(artistId)
        return try {
            page.await()
        } catch (e: Exception) {
            // Loaded again the next time
            artistPagesMutex.withLock { if (artistPages[artistId]?.page === page) artistPages.remove(artistId) }
            throw e
        }
    }

    private suspend fun artistPage(artistId: String): Deferred<YouTubeArtist> = artistPagesMutex.withLock {
        artistPages[artistId]?.takeIf { it.loaded.elapsedNow() < ARTIST_PAGE_MAX_AGE }?.let { return@withLock it.page }
        val page = scope.async { loadArtist(artistId) }
        artistPages.remove(artistId)
        artistPages[artistId] = ArtistPageEntry(page, TimeSource.Monotonic.markNow())
        while (artistPages.size > MAX_ARTIST_PAGES) artistPages.remove(artistPages.keys.first())
        page
    }

    private suspend fun loadArtist(artistId: String): YouTubeArtist {
        val channelId = artistId.youTubeId ?: throw IllegalArgumentException("Not a YouTube Music artist: $artistId")
        val page = connection.jellyfinApi.getYouTubeArtist(channelId)
        val artist = Artist(id = artistId, name = page.name, albumCount = page.albums.size, coverArtId = page.thumbnailUrl)
        return YouTubeArtist(
            artist = artist,
            // The header image is a wide banner; a square crop of it fits the artist header
            info = ArtistInfo(
                biography = page.description,
                largeImageUrl = page.thumbnailUrl?.takeIf(::isYouTubeImageUrl)?.let { resizeYouTubeThumbnail(it, 544) },
                similarArtists = page.similarArtists.map { it.toArtist() },
            ),
            albums = page.albums.map { it.toAlbum(artist) },
            songs = page.songs.map { it.toSong() }.also(::checkDownloaded),
        )
    }

    /** [albumId] is a YouTube Music album id, i.e. with [YOUTUBE_SONG_ID_PREFIX]. */
    suspend fun getAlbum(albumId: String): Album {
        val browseId = albumId.youTubeId ?: throw IllegalArgumentException("Not a YouTube Music album: $albumId")
        return connection.jellyfinApi.getYouTubeAlbum(browseId).toAlbum().also { checkDownloaded(it.songs) }
    }

    /** Upload years of videos looked up by [uploadYear], by song id; null if unknown. */
    private val uploadYears = MutableStateFlow<Map<String, Int?>>(emptyMap())

    /** The year the video [song] got uploaded, e.g. to tag it as music video with; null if unknown. */
    suspend fun uploadYear(song: Song): Int? {
        val videoId = song.youTubeVideoId ?: return null
        uploadYears.value.let { if (song.id in it) return it[song.id] }
        val year = try {
            connection.jellyfinApi.getYouTubeUploadDate(videoId).uploadDate?.take(4)?.toIntOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Only a suggestion; asked again the next time
            return null
        }
        uploadYears.value += song.id to year
        return year
    }

    /** Release years of YouTube Music albums looked up by [albumYear], by album id; null if the album tells none. */
    private val albumYears = MutableStateFlow<Map<String, Int?>>(emptyMap())

    /**
     * The year [song]'s album came out, or null if unknown. Only songs of album pages carry their year; for the
     * others (from searches, radios, links etc.) this looks up their album.
     */
    suspend fun albumYear(song: Song): Int? {
        val albumId = song.albumId
        val browseId = albumId.youTubeId ?: return null
        albumYears.value.let { if (albumId in it) return it[albumId] }
        val year = try {
            connection.jellyfinApi.getYouTubeAlbum(browseId).year
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Only informational; the next song of the album tries again
            return null
        }
        albumYears.value += albumId to year
        return year
    }

    /** What the server's latest scan for new releases found, as far as it's still new to this user. */
    suspend fun getNewReleases(): NewReleases {
        val latest = connection.jellyfinApi.getNewReleases()
        return NewReleases(
            status = latest.status,
            scan = latest.scan?.let { scan ->
                NewReleasesScan(
                    scannedAt = scan.scannedAt,
                    artistCount = scan.artistCount,
                    failedArtists = scan.failedArtists,
                    minSongs = scan.minSongs,
                    favoritesOnly = scan.favoritesOnly,
                    releases = scan.releases.map { it.toAlbum() },
                )
            },
        )
    }

    /** What a running scan got to; cheaper than [getNewReleases]. */
    suspend fun getNewReleasesStatus(): NewReleasesStatusDto = connection.jellyfinApi.getNewReleasesStatus()

    /**
     * Has the server scan for new releases now, unless it already does. A [full] scan looks up again which channel each
     * artist has and when releases came out, rather than taking that over from earlier scans.
     */
    suspend fun startNewReleasesScan(full: Boolean = false) = connection.jellyfinApi.startNewReleasesScan(full)

    /**
     * Marks those of [songs] that are already in the server's library, so they show as downloaded. Songs from
     * searches, albums etc. are checked already; this is for those from elsewhere, e.g. a restored queue.
     */
    fun checkDownloaded(songs: List<Song>) {
        if (!currentCapabilities.canDownload) return
        val videos = currentCapabilities.videoDownloads
        val videoIds = songs.mapNotNull { song ->
            song.youTubeVideoId?.takeIf {
                _downloads.value[song.id] == null || (videos && song.isVideo && _videoDownloads.value[song.id] == null)
            }
        }
        if (videoIds.isEmpty()) return
        scope.launch { markDownloaded(videoIds) }
    }

    private suspend fun markDownloaded(videoIds: List<String>) {
        for (track in downloadedTracks(videoIds)) {
            val songId = YOUTUBE_SONG_ID_PREFIX + track.videoId
            if (statuses(track.isVideo).value[songId] == null) setStatus(songId, DownloadStatus.InLibrary, track.isVideo)
        }
    }

    /**
     * Looks up those of [videoIds] that are in the library (as tracks and, if the server can tell, as music videos)
     * and records the [libraryFormats] of the tracks.
     */
    private suspend fun downloadedTracks(videoIds: List<String>): List<DownloadedTrackDto> = try {
        connection.jellyfinApi.getDownloadedYouTube(videoIds, includeVideos = currentCapabilities.videoDownloads).also { tracks ->
            val formats = tracks.filter { !it.isVideo && (it.codec != null || it.bitRate != null) }
                .associate { YOUTUBE_SONG_ID_PREFIX + it.videoId to AudioStreamInfo(it.codec, it.bitRate) }
            if (formats.isNotEmpty()) _libraryFormats.value += formats
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Only informational
        emptyList()
    }

    /** Ids of those of [albums] (YouTube Music ones) whose songs are all in the server's library. */
    suspend fun downloadedAlbumIds(albums: List<Album>): Set<String> {
        val browseIds = albums.mapNotNull { it.id.youTubeId }
        if (browseIds.isEmpty()) return emptySet()
        return connection.jellyfinApi.getDownloadedYouTubeAlbums(browseIds).mapTo(mutableSetOf()) { YOUTUBE_SONG_ID_PREFIX + it }
    }

    /**
     * Codec and bitrate of the stream a download of [song] would get, or null if unknown; also recorded in
     * [streamFormats]. Takes seconds (the server runs yt-dlp), so only on request.
     */
    suspend fun lookUpStreamFormat(song: Song): AudioStreamInfo? {
        val videoId = song.youTubeVideoId ?: return null
        return connection.jellyfinApi.getYouTubeStreamInfo(videoId)
            ?.let { AudioStreamInfo(it.codec, it.bitRate) }
            ?.also { _streamFormats.value += song.id to it }
    }

    /** Downloads the [requests]' songs into the server's library; [downloads] reports their progress. */
    fun download(requests: List<YouTubeDownloadRequest>) {
        if (!currentCapabilities.canDownload) return
        scope.launch { request(requests) }
    }

    fun download(request: YouTubeDownloadRequest) = download(listOf(request))

    /** Requests those of [requests] from the server that aren't downloaded or downloading yet. */
    private suspend fun request(requests: List<YouTubeDownloadRequest>) {
        for (request in requests) {
            val song = request.song
            val asVideo = request.asVideo
            val status = statuses(asVideo).value[song.id]
            if (status == DownloadStatus.InProgress || status is DownloadStatus.Done || status == DownloadStatus.InLibrary) continue
            if (asVideo && request.videoLibraryId != null) settingsHolder?.update { copy(musicVideoLibraryId = request.videoLibraryId) }
            addRequested(song)
            setStatus(song.id, DownloadStatus.InProgress, asVideo)
            val target = JobTarget(song.id, asVideo)
            try {
                val dto = request.toDto().let {
                    if (asVideo) it.copy(videoMaxHeight = settingsHolder?.settings?.value?.musicVideoMaxHeight) else it
                }
                val job = connection.jellyfinApi.requestDownload(dto)
                update(job.id, target, job.state, job.message, job.path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setStatus(song.id, DownloadStatus.Failed(e.message ?: "Download failed"), asVideo)
            }
        }
        startPolling()
    }

    /**
     * Downloads all songs of the YouTube Music [albums] (e.g. all of an artist) into the server's library, one album
     * after another; their songs get looked up where they aren't known yet. Songs on several of the albums are
     * downloaded for the first one. [albumName] and [albumArtists] replace YouTube Music's tags, see
     * [YouTubeDownloadRequest]. [albumDownloads] and [downloads] report the progress, [albumDownloadFailures]
     * the albums that couldn't be looked up.
     */
    fun downloadAlbums(albums: List<Album>, albumName: String? = null, albumArtists: List<String>? = null) {
        if (!currentCapabilities.canDownload) return
        val queued = albums.filter { it.id.isYouTubeId }.distinctBy { it.id }
        if (queued.isEmpty()) return
        scope.launch {
            // Albums that are waiting already get downloaded by the call that queued them
            val mine = queued.filter { it.id !in _pendingAlbumDownloads.value }
            _pendingAlbumDownloads.update { pending -> pending + mine.map { it.id } }
            val failed = mutableListOf<Album>()
            for (album in mine) {
                try {
                    val songs = album.songs.ifEmpty {
                        connection.jellyfinApi.getYouTubeAlbum(album.id.youTubeId.orEmpty()).toAlbum().songs
                    }
                    // Not to download again what is in the library already
                    markDownloaded(songs.mapNotNull { song -> song.youTubeVideoId?.takeIf { _downloads.value[song.id] == null } })
                    // Unavailable songs can't be downloaded, so they don't count
                    albumSongs.update { it + (album.id to songs.filter { song -> song.youTubeVideoId != null }.map { song -> song.id }) }
                    request(songs.map { YouTubeDownloadRequest(if (albumName != null) it.copy(album = albumName) else it, albumArtists = albumArtists) })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed += album
                } finally {
                    _pendingAlbumDownloads.update { it - album.id }
                }
            }
            if (failed.isNotEmpty()) _albumDownloadFailures.tryEmit(failed)
        }
    }

    /**
     * Adds the [requests]' songs to the playlist with [playlistId], in their order. The server downloads those that aren't in its
     * library first ([downloads] reports their progress) and adds them in the background, also if this client goes
     * away. Calls [onStarted] once the server accepted, [onProgress] whenever more songs got added, and returns the
     * outcome once all songs are added or failed.
     */
    suspend fun addToPlaylist(
        playlistId: String,
        requests: List<YouTubeDownloadRequest>,
        onStarted: suspend (PlaylistAdditionDto) -> Unit = {},
        onProgress: suspend (PlaylistAdditionDto) -> Unit = {},
    ): PlaylistAdditionDto {
        var addition = connection.jellyfinApi.addYouTubeToPlaylist(playlistId, requests.map { it.toDto() })
        track(addition.jobs, requests.map { it.song })
        onStarted(addition)
        var failures = 0
        while (!addition.finished) {
            delay(2000)
            val previous = addition
            addition = try {
                connection.jellyfinApi.getPlaylistAddition(addition.id).also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++failures >= 5) throw e
                continue
            }
            if (addition.added != previous.added) onProgress(addition)
        }
        return addition
    }

    /** Shows the progress of download [jobs] the server started on its own for some of [songs]. */
    private fun track(jobs: List<DownloadJobDto>, songs: List<Song>) {
        if (jobs.isEmpty()) return
        scope.launch {
            for (job in jobs) {
                songs.firstOrNull { it.youTubeVideoId == job.videoId }?.let(::addRequested)
                update(job.id, JobTarget(YOUTUBE_SONG_ID_PREFIX + job.videoId, job.asVideo), job.state, job.message, job.path)
            }
            startPolling()
        }
    }

    private fun startPolling() {
        if (runningJobs.isNotEmpty() && pollJob?.isActive != true) pollJob = scope.launch { poll() }
    }

    /** Polls all running jobs at once, so that downloading an album doesn't poll the server for every track. */
    private suspend fun poll() {
        var failures = 0
        while (runningJobs.isNotEmpty()) {
            delay(1500)
            try {
                val jobs = connection.jellyfinApi.getDownloads().associateBy { it.id }
                failures = 0
                for ((jobId, target) in runningJobs.toList()) {
                    // Jobs vanish if the server restarted or pruned them
                    val job = jobs[jobId]
                    if (job == null) update(jobId, target, "Failed", "The server lost the download", null)
                    else update(jobId, target, job.state, job.message, job.path)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++failures < 5) continue
                for ((jobId, target) in runningJobs.toList()) update(jobId, target, "Failed", e.message, null)
            }
        }
    }

    private fun update(jobId: String, target: JobTarget, state: String, message: String?, path: String?) {
        val (songId, asVideo) = target
        val statuses = statuses(asVideo)
        when (state) {
            // Done once the file is in the library folder; the server scans it in the background
            "Queued", "Downloading" -> {
                runningJobs[jobId] = target
                if (statuses.value[songId] != DownloadStatus.InProgress) setStatus(songId, DownloadStatus.InProgress, asVideo)
            }
            "Failed" -> {
                runningJobs.remove(jobId)
                // The file is saved already if it was importing; losing track of the scan doesn't undo that
                if (statuses.value[songId] !is DownloadStatus.Done) setStatus(songId, DownloadStatus.Failed(message ?: "Download failed"), asVideo)
            }
            else -> {
                // Still polled while importing, so the "scanning library" message gets replaced once the scan is done
                if (state == "Importing") runningJobs[jobId] = target else runningJobs.remove(jobId)
                val wasDone = statuses.value[songId] is DownloadStatus.Done
                setStatus(songId, DownloadStatus.Done(message ?: "Saved to $path on the server"), asVideo)
                // For the codec and bitrate of the track
                if (!wasDone && !asVideo) songId.youTubeId?.let { videoId -> scope.launch { downloadedTracks(listOf(videoId)) } }
            }
        }
    }

    private fun addRequested(song: Song) {
        _requestedSongs.value = listOf(song) + _requestedSongs.value.filterNot { it.id == song.id }
    }

    private fun statuses(asVideo: Boolean) = if (asVideo) _videoDownloads else _downloads

    private fun setStatus(songId: String, status: DownloadStatus, asVideo: Boolean = false) {
        statuses(asVideo).value += songId to status
    }

    /** What a download job downloads: the song with [songId], with [asVideo] its video. */
    private data class JobTarget(val songId: String, val asVideo: Boolean)
}

/** YouTube thumbnail URLs encode their size (e.g. `=w60-h60-l90-rj`); request a specific one instead. */
fun resizeYouTubeThumbnail(url: String, size: Int): String =
    url.replace(Regex("""=w\d+-h\d+"""), "=w$size-h$size")

// The host right after the scheme and then a path: nothing a URL parser could read as another host
private val youTubeImageUrlRegex =
    Regex("""^https://((lh|yt)\d+\.(googleusercontent|ggpht)\.com|i\d*\.ytimg\.com)(/[^\s\\]*)?$""", RegexOption.IGNORE_CASE)

/**
 * Whether [url] is on one of the hosts YouTube (Music) serves thumbnails from, e.g. lh3.googleusercontent.com,
 * yt3.ggpht.com or i.ytimg.com. Thumbnail URLs come from the server and from other devices (remote control) and get
 * loaded as they are, so anything else could make the app call any address.
 */
fun isYouTubeImageUrl(url: String): Boolean = youTubeImageUrlRegex.matches(url)

private fun prefixed(id: String) = if (id.isEmpty()) "" else YOUTUBE_SONG_ID_PREFIX + id

private fun YouTubeArtistDto.toArtist() = Artist(id = prefixed(id), name = name)

private const val MAX_RADIO_PAGES_PER_LOAD = 3

/** How long a loaded artist page is used rather than loading it again, see [YouTubeService.getArtist]. */
private val ARTIST_PAGE_MAX_AGE = 10.minutes
private const val MAX_ARTIST_PAGES = 20

private fun YouTubeSongDto.toSong() = Song(
    id = YOUTUBE_SONG_ID_PREFIX + videoId,
    title = title,
    artist = artist,
    artists = artists.map { it.toArtist() },
    album = album,
    albumId = prefixed(albumId),
    coverArtId = thumbnailUrl,
    duration = duration,
    isVideo = isVideo,
)

private fun YouTubeAlbumSummaryDto.toAlbum(artist: Artist) = Album(
    id = YOUTUBE_SONG_ID_PREFIX + id,
    name = title,
    artist = artist.name,
    artistId = artist.id,
    artists = listOf(artist),
    coverArtId = thumbnailUrl,
    year = year,
    releaseType = releaseType,
)

private fun NewReleaseDto.toAlbum() = Album(
    id = YOUTUBE_SONG_ID_PREFIX + id,
    name = title,
    artist = artist,
    artistId = prefixed(artistId),
    artists = listOf(Artist(id = prefixed(artistId), name = artist)),
    coverArtId = thumbnailUrl,
    year = year,
    releaseType = releaseType,
)

private fun YouTubeAlbumDto.toAlbum(): Album {
    val songs = songs.mapIndexed { index, song -> song.toSong().copy(track = index + 1, year = year) }
    val artists = artists.map { it.toArtist() }
    return Album(
        id = YOUTUBE_SONG_ID_PREFIX + id,
        name = title,
        artist = artist,
        artistId = artists.firstOrNull()?.id.orEmpty(),
        artists = artists,
        coverArtId = thumbnailUrl,
        songCount = songs.size,
        year = year,
        duration = songs.sumOf { it.duration },
        songs = songs,
        releaseType = releaseType,
    )
}

private fun YouTubeDownloadRequest.toDto() = YouTubeSongDto(
    videoId = song.youTubeVideoId ?: throw IllegalArgumentException("Not a YouTube Music song: ${song.id}"),
    title = song.title,
    artist = song.artist,
    artists = song.artists.map { YouTubeArtistDto(id = it.id.youTubeId ?: it.id, name = it.name) },
    album = song.album,
    albumId = song.albumId.youTubeId ?: song.albumId,
    thumbnailUrl = song.coverArtId,
    duration = song.duration,
    isVideo = song.isVideo,
    genre = song.genre?.takeIf { it.isNotBlank() },
    albumArtists = albumArtists?.takeIf { it.isNotEmpty() && !asVideo },
    // Videos are always downloaded whole
    startTime = startTime.takeUnless { asVideo },
    endTime = endTime.takeUnless { asVideo },
    asVideo = asVideo,
    videoLibraryId = videoLibraryId.takeIf { asVideo },
    year = year.takeIf { asVideo },
)
