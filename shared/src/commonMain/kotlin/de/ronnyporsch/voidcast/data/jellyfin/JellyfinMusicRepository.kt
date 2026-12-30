package de.ronnyporsch.voidcast.data.jellyfin

import de.ronnyporsch.voidcast.data.repository.MusicRepository
import de.ronnyporsch.voidcast.data.repository.singleMovesTo
import de.ronnyporsch.voidcast.data.repository.SearchResults
import de.ronnyporsch.voidcast.domain.model.*
import de.ronnyporsch.voidcast.getPlatform
import io.ktor.http.HttpStatusCode
import de.ronnyporsch.voidcast.ui.components.matchingSongs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class JellyfinMusicRepository(
    private val api: JellyfinApiService,
) : MusicRepository {

    override val isConfigured: Boolean get() = api.isConfigured

    override suspend fun ping(): Boolean = api.ping()

    override suspend fun getArtists(): Result<List<Artist>> = runCatching {
        api.getAlbumArtists(mapOf("sortBy" to "SortName", "fields" to "ItemCounts,DateCreated", "enableUserData" to false))
            .items.map { it.toArtist() }
    }

    override suspend fun getArtistAlbums(artistId: String): Result<List<Album>> = runCatching {
        albums("albumArtistIds" to artistId)
    }

    override suspend fun getAppearsOnAlbums(artistName: String, ownAlbumIds: List<String>): Result<List<Album>> = runCatching {
        val artist = findArtistByName(artistName).getOrNull() ?: return@runCatching emptyList()
        // Albums with tracks credited to the artist where they aren't an album artist
        albums("contributingArtistIds" to artist.id)
            .filterNot { album -> album.id in ownAlbumIds || album.artist.equals(artistName, ignoreCase = true) }
    }

    override suspend fun getArtistInfo(artistId: String): Result<ArtistInfo> = runCatching {
        coroutineScope {
            // The artist's info is worth showing without them
            val similar = async { runCatching { api.getSimilarItems(artistId, SIMILAR_ARTISTS_LIMIT).items.map { it.toArtist() } }.getOrDefault(emptyList()) }
            val artist = api.getItem(artistId)
            val image = artist.imageTags["Primary"]?.let { "Primary" to it }
                ?: artist.backdropImageTags.firstOrNull()?.let { "Backdrop" to it }
            ArtistInfo(
                biography = artist.overview?.takeIf { it.isNotBlank() },
                largeImageUrl = image?.let { (type, tag) -> api.getImageUrl(artistId, null, type, tag) },
                similarArtists = similar.await(),
                genres = artist.genres,
            )
        }
    }

    override suspend fun getAlbum(albumId: String): Result<Album> = runCatching {
        coroutineScope {
            val songs = async { songs("parentId" to albumId, "sortBy" to "ParentIndexNumber,IndexNumber,SortName", WITH_FORMAT_AND_SIZE) }
            api.getItem(albumId).toAlbum().copy(songs = songs.await())
        }
    }

    override suspend fun getAlbums(): Result<List<Album>> = runCatching { albums("sortBy" to "SortName") }

    override suspend fun getAllSongs(): Result<List<Song>> = runCatching { songs("sortBy" to "SortName") }

    // Without the MediaStreams field, which the media sources have as well: that would make the response a lot bigger
    override suspend fun getAllSongsWithSize(): Result<List<Song>> =
        runCatching { songs("sortBy" to "SortName", "fields" to "Genres,DateCreated,MediaSources") }

    override suspend fun getSongSizes(): Result<Map<String, Long?>> = runCatching {
        // Only what the sizes need, also no image data
        api.getItems(
            mapOf(
                "includeItemTypes" to "Audio",
                "recursive" to true,
                "fields" to "MediaSources",
                "enableUserData" to false,
                "enableImages" to false,
            )
        ).items.associate { it.id to it.mediaSources.firstOrNull()?.size }
    }

    override suspend fun getRandomSongs(count: Int): Result<List<Song>> = runCatching {
        api.getItems(
            mapOf(
                "includeItemTypes" to "Audio",
                "recursive" to true,
                "sortBy" to "Random",
                "limit" to count,
                "enableUserData" to false,
                "enableImages" to false,
                "enableTotalRecordCount" to false,
            )
        ).items.map { it.toSong() }
    }

    override suspend fun getGenres(): Result<List<Genre>> = runCatching {
        api.getMusicGenres(mapOf("sortBy" to "SortName", "fields" to "ItemCounts", "enableUserData" to false))
            .items.map { Genre(id = it.id, name = it.name, albumCount = it.albumCount ?: 0, songCount = it.songCount ?: 0) }
    }

    override suspend fun getGenreSongs(genre: Genre): Result<List<Song>> = runCatching {
        songs("genreIds" to genre.id, "sortBy" to "SortName")
    }

    override suspend fun getGenreAlbums(genre: Genre): Result<List<Album>> = runCatching {
        albums("genreIds" to genre.id, "sortBy" to "SortName")
    }

    override suspend fun getGenreArtists(genre: Genre): Result<List<Artist>> = runCatching {
        api.getItems(
            mapOf(
                "includeItemTypes" to "MusicArtist",
                "recursive" to true,
                "genreIds" to genre.id,
                "sortBy" to "SortName",
                "fields" to "ItemCounts,DateCreated",
                "enableUserData" to false,
            )
        ).items.map { it.toArtist() }
    }

    override suspend fun getPlaylists(): Result<List<Playlist>> = runCatching {
        api.getItems(
            mapOf(
                "includeItemTypes" to "Playlist",
                "recursive" to true,
                "sortBy" to "SortName",
                "fields" to "ChildCount,DateCreated",
                "enableUserData" to false,
            )
        ).items
            .filter { it.mediaType == null || it.mediaType == "Audio" || it.mediaType == "Unknown" }
            .map { it.toPlaylist() }
    }

    override suspend fun getPlaylist(playlistId: String): Result<Playlist> = runCatching {
        coroutineScope {
            val songs = async { api.getPlaylistItems(playlistId).items.map { it.toSong() } }
            val playlist = api.getItem(playlistId).toPlaylist()
            val loaded = songs.await()
            playlist.copy(songs = loaded, songCount = loaded.size, duration = loaded.sumOf { it.duration })
        }
    }

    override suspend fun createPlaylist(name: String, songIds: List<String>): Result<Playlist> = runCatching {
        val created = api.createPlaylist(name, songIds)
        getPlaylist(created.id).getOrThrow()
    }

    override suspend fun addSongsToPlaylist(playlistId: String, songIds: List<String>): Result<Unit> = runCatching {
        api.addToPlaylist(playlistId, songIds)
    }

    override suspend fun removeSongsFromPlaylist(playlistId: String, songIndices: List<Int>): Result<Unit> = runCatching {
        // Jellyfin removes entries by their playlist entry id, not their position
        val items = api.getPlaylistItems(playlistId).items
        val entries = songIndices.map {
            items.getOrNull(it)?.playlistItemId ?: throw IllegalStateException("Song not found in playlist")
        }
        api.removeFromPlaylist(playlistId, entries)
    }

    override suspend fun moveSongsInPlaylist(playlistId: String, songIndices: List<Int>, to: Int): Result<Unit> = runCatching {
        // Jellyfin moves one entry at a time, by its playlist entry id
        val entries = api.getPlaylistItems(playlistId).items.map {
            it.playlistItemId ?: throw IllegalStateException("Playlist entry without id")
        }.toMutableList()
        for (move in entries.singleMovesTo(songIndices, to)) {
            val entry = entries.removeAt(move.from)
            entries.add(move.to, entry)
            api.movePlaylistItem(playlistId, entry, move.to)
        }
    }

    override suspend fun findArtistByName(name: String): Result<Artist?> = runCatching {
        if (name.isBlank()) return@runCatching null
        api.getArtists(mapOf("searchTerm" to name, "limit" to 20, "fields" to "ItemCounts", "enableUserData" to false))
            .items.firstOrNull { it.name.equals(name, ignoreCase = true) }?.toArtist()
    }

    override suspend fun findSongsByArtistName(name: String): Result<List<Song>> = runCatching {
        val artist = findArtistByName(name).getOrNull() ?: return@runCatching emptyList()
        songs("artistIds" to artist.id, "sortBy" to "Album,ParentIndexNumber,IndexNumber", WITH_FORMAT_AND_SIZE)
    }

    override suspend fun getSongsForArtist(artistName: String, albumIds: List<String>): Result<List<Song>> = runCatching {
        coroutineScope {
            val albumSongs = async {
                if (albumIds.isEmpty()) emptyList()
                else songs("albumIds" to albumIds.joinToString(","), "sortBy" to "ProductionYear,Album,ParentIndexNumber,IndexNumber", WITH_FORMAT_AND_SIZE)
            }
            val creditedSongs = async { findSongsByArtistName(artistName).getOrDefault(emptyList()) }
            val fromAlbums = albumSongs.await()
            val knownIds = fromAlbums.mapTo(mutableSetOf()) { it.id }
            fromAlbums + creditedSongs.await().filterNot { it.id in knownIds }
        }
    }

    override suspend fun search(query: String): Result<SearchResults> = runCatching {
        coroutineScope {
            val artists = async {
                api.getArtists(mapOf("searchTerm" to query, "limit" to 10, "fields" to "ItemCounts", "enableUserData" to false))
                    .items.map { it.toArtist() }
            }
            val albums = async { albums("searchTerm" to query, "limit" to 10, "sortBy" to "SortName") }
            val songs = async { songs("searchTerm" to query, "limit" to 20, "sortBy" to "SortName") }
            val wordSongs = async { searchSongsByWords(query) }
            val exact = songs.await()
            val exactIds = exact.mapTo(mutableSetOf()) { it.id }
            SearchResults(
                artists = artists.await(),
                albums = albums.await(),
                songs = exact + wordSongs.await().filterNot { it.id in exactIds },
            )
        }
    }

    /**
     * Songs matching every word of a [query] like "artist title" somewhere in their title, artist or album (see
     * [matches]); Jellyfin's search term only matches the whole query against the title.
     */
    private suspend fun searchSongsByWords(query: String): List<Song> = coroutineScope {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        if (words.size < 2) return@coroutineScope emptyList()
        // Each matching song has the longest word in its title or an artist that any word finds
        val longest = words.maxBy { it.length }
        val byTitle = async { songs("searchTerm" to longest, "limit" to 200, "sortBy" to "SortName") }
        val artists = words.map { word ->
            async {
                api.getArtists(mapOf("searchTerm" to word, "limit" to 5, "enableUserData" to false)).items
            }
        }.awaitAll().flatten().distinctBy { it.id }.take(5)
        val byArtist = artists.map { artist ->
            async {
                // The search term narrows the artist's songs down by the longest word not in the artist's name
                val term = words.filterNot { artist.name.contains(it, ignoreCase = true) }.maxByOrNull { it.length }
                if (term == null) emptyList()
                else songs("artistIds" to artist.id, "searchTerm" to term, "limit" to 200, "sortBy" to "SortName")
            }
        }
        (byTitle.await() + byArtist.awaitAll().flatten())
            .distinctBy { it.id }
            .matchingSongs(query)
            .take(50)
    }

    override suspend fun startScan(): Result<Boolean> = runCatching { api.refreshLibrary() }

    override suspend fun getLyrics(song: Song): Result<Lyrics?> = runCatching {
        api.getLyrics(song.id)?.toLyrics()?.let { return@runCatching it }
        // Not fetched yet (lyrics providers normally run during library scans): search them now, which
        // fails without the lyric management permission
        val results = try {
            api.searchRemoteLyrics(song.id).filter { it.lyrics.lyrics.isNotEmpty() }
        } catch (e: JellyfinApiException) {
            if (e.status == HttpStatusCode.Forbidden || e.status == HttpStatusCode.Unauthorized) return@runCatching null
            throw e
        }
        val best = results.firstOrNull { it.lyrics.toLyrics()?.isSynced == true } ?: results.firstOrNull()
            ?: return@runCatching null
        val saved = runCatching { api.downloadRemoteLyrics(song.id, best.id) }.getOrNull()
        saved?.toLyrics() ?: best.lyrics.toLyrics()
    }

    // Single items come with their media streams
    override suspend fun getAudioFormat(song: Song): Result<AudioStreamInfo?> = runCatching {
        song.audioFormat ?: api.getItem(song.id).toSong().audioFormat
    }

    // Single items come with their provider ids; the plugin keeps the video id of downloads
    override suspend fun getSourceUrl(song: Song): Result<String?> = runCatching {
        if (song.isYouTube) return@runCatching null
        api.getItem(song.id).sourceUrl
    }

    override suspend fun getSourceUrls(songs: List<Song>): Result<Map<String, String?>> = runCatching {
        // YouTube Music songs aren't library items
        val (youTube, library) = songs.distinctBy { it.id }.partition { it.isYouTube }
        youTube.associate { it.id to null } + library.chunked(100).flatMap { chunk ->
            api.getItems(
                mapOf(
                    "ids" to chunk.joinToString(",") { it.id },
                    "fields" to "ProviderIds",
                    "enableUserData" to false,
                    "enableImages" to false,
                )
            ).items.map { it.id to it.sourceUrl }
        }
    }

    private val BaseItemDto.sourceUrl: String?
        get() = providerIds["YouTubeMusic"]?.takeIf(YOUTUBE_VIDEO_ID::matches)?.let(::youTubeWatchUrl)

    override suspend fun getFavorites(): Result<SearchResults> = runCatching {
        // One query returns all three kinds, artists included
        val items = api.getItems(
            mapOf(
                "includeItemTypes" to "Audio,MusicAlbum,MusicArtist",
                "recursive" to true,
                "isFavorite" to true,
                "sortBy" to "SortName",
                "fields" to "Genres,ChildCount,ItemCounts,DateCreated",
                "enableUserData" to false,
            )
        ).items
        SearchResults(
            artists = items.filter { it.type == "MusicArtist" }.map { it.toArtist() },
            albums = items.filter { it.type == "MusicAlbum" }.map { it.toAlbum() },
            songs = items.filter { it.type == "Audio" }.map { it.toSong() },
        )
    }

    override suspend fun setFavorite(kind: FavoriteKind, id: String, favorite: Boolean): Result<Unit> = runCatching {
        // Jellyfin marks every kind of item the same way
        api.setFavorite(id, favorite)
    }

    override suspend fun getMusicVideoLibraries(): Result<List<VideoLibrary>> = runCatching {
        api.getUserViews().items
            .filter { it.collectionType == "musicvideos" }
            .map { VideoLibrary(id = it.id, name = it.name) }
    }

    override suspend fun getMusicVideos(libraryId: String?): Result<List<Song>> = runCatching {
        api.getItems(
            mapOf(
                "includeItemTypes" to "MusicVideo",
                "recursive" to true,
                "parentId" to libraryId,
                "sortBy" to "SortName",
                "fields" to "Genres,DateCreated",
                "enableUserData" to false,
            )
        ).items.map { it.toSong() }
    }

    override suspend fun getArtistMusicVideos(artistName: String): Result<List<Song>> = runCatching {
        if (artistName.isBlank()) return@runCatching emptyList()
        api.getItems(
            mapOf(
                "includeItemTypes" to "MusicVideo",
                "recursive" to true,
                // By name: videos credit artists by name, also those without albums in the music library
                "artists" to artistName,
                "sortBy" to "SortName",
                "fields" to "Genres,DateCreated",
                "enableUserData" to false,
            )
        ).items.map { it.toSong() }
    }

    // The original file: unlike a transcode it can be seeked in, and the players decode the usual video formats
    override fun getVideoUrl(song: Song, maxHeight: Int): String? =
        if (song.isVideo) api.getVideoStreamUrl(song.id) else null

    // Single items come with their media streams
    override suspend fun getVideoFormat(song: Song, maxHeight: Int): Result<VideoFormat?> = runCatching {
        if (!song.isVideo) return@runCatching null
        val streams = api.getItem(song.id).mediaStreams
        val video = streams.firstOrNull { it.type == "Video" } ?: return@runCatching null
        val audio = streams.firstOrNull { it.type == "Audio" }
        VideoFormat(
            VideoStreamInfo(
                codec = video.codec?.let(::videoCodecDisplayName),
                bitRate = video.bitRate?.let { (it + 500) / 1000 },
                width = video.width,
                height = video.height,
                frameRate = video.realFrameRate?.let { (it + 0.5f).toInt() },
            ),
            AudioStreamInfo(audio?.codec?.let(::codecDisplayName), audio?.bitRate?.let { (it + 500) / 1000 }),
        )
    }

    override fun getStreamUrl(songId: String): String = api.getStreamUrl(songId, getPlatform().audioContainers)

    override fun getDownloadUrl(songId: String): String = api.getOriginalAudioUrl(songId)

    override fun getCoverArtUrl(coverArtId: String, size: Int): String {
        // Cover art ids saved before they carried the image tag have none
        val (itemId, tag) = coverArtId.split(COVER_ART_TAG_SEPARATOR, limit = 2).let { it[0] to it.getOrNull(1) }
        return api.getImageUrl(itemId, size, tag = tag)
    }

    /** The songs with these ids, in that order; ids of songs that don't exist (anymore) are left out. */
    suspend fun getSongs(ids: List<String>): Result<List<Song>> = runCatching {
        if (ids.isEmpty()) return@runCatching emptyList()
        val byId = ids.distinct().chunked(100).flatMap { chunk -> songs("ids" to chunk.joinToString(",")) }.associateBy { it.id }
        ids.mapNotNull { byId[it] }
    }

    private suspend fun albums(vararg params: Pair<String, Any>): List<Album> =
        api.getItems(
            mapOf(
                "includeItemTypes" to "MusicAlbum",
                "recursive" to true,
                "sortBy" to "ProductionYear,SortName",
                "fields" to "ChildCount,DateCreated",
                "enableUserData" to false,
            ) + params
        ).items.map { it.toAlbum() }

    private suspend fun songs(vararg params: Pair<String, Any>): List<Song> =
        api.getItems(
            mapOf(
                "includeItemTypes" to "Audio",
                "recursive" to true,
                "fields" to "Genres,DateCreated",
                "enableUserData" to false,
            ) + params
        ).items.map { it.toSong() }
}

/** Song query parameter for codec, bitrate and file size; only where shown, they make responses a lot bigger. */
private const val SIMILAR_ARTISTS_LIMIT = 20

// It comes from the server and ends up in a URL that gets opened
private val YOUTUBE_VIDEO_ID = Regex("""[\w-]{11}""")

private val WITH_FORMAT_AND_SIZE = "fields" to "Genres,DateCreated,MediaStreams,MediaSources"

/** Like the plugin names the codecs of YouTube videos, e.g. "h264" -> "H.264". */
private fun videoCodecDisplayName(codec: String): String = when (val lower = codec.lowercase()) {
    "h264", "avc" -> "H.264"
    "hevc", "h265" -> "H.265"
    else -> lower.uppercase()
}

private fun LyricDto.toLyrics(): Lyrics? =
    lyrics.takeIf { it.isNotEmpty() }?.let { lines ->
        Lyrics(lines.map { LyricLine(it.text, it.start?.let { ticks -> ticks / 10_000L }) })
    }

/**
 * Separates the item id from the image tag in a cover art id. The tag changes with the image, so its URL changes
 * too and the image loader doesn't keep showing a replaced image from its cache.
 */
private const val COVER_ART_TAG_SEPARATOR = ":"

private fun coverArtId(itemId: String, imageTag: String) = itemId + COVER_ART_TAG_SEPARATOR + imageTag

private fun BaseItemDto.primaryCoverArtId(): String? = imageTags["Primary"]?.let { coverArtId(id, it) }

private fun BaseItemDto.ticksToSeconds(): Int = ((runTimeTicks ?: 0L) / 10_000_000L).toInt()

private fun NameIdPairDto.toArtist() = Artist(id = id, name = name)

private fun BaseItemDto.toArtist() = Artist(
    id = id,
    name = name,
    // Needs the ItemCounts field; an artist's ChildCount counts the entries of its folder, not its albums
    albumCount = albumCount ?: 0,
    coverArtId = primaryCoverArtId(),
    dateAdded = dateCreated,
)

private fun BaseItemDto.toAlbum() = Album(
    id = id,
    name = name,
    artist = albumArtist ?: albumArtists.joinToString(", ") { it.name },
    artistId = albumArtists.firstOrNull()?.id.orEmpty(),
    artists = albumArtists.map { it.toArtist() },
    coverArtId = primaryCoverArtId(),
    songCount = childCount ?: 0,
    year = productionYear,
    duration = ticksToSeconds(),
    dateAdded = dateCreated,
)

internal fun BaseItemDto.toSong(): Song {
    // Requests with just the MediaSources field have the streams only in there
    val audioStream = mediaStreams.ifEmpty { mediaSources.firstOrNull()?.mediaStreams.orEmpty() }.firstOrNull { it.type == "Audio" }
    return Song(
        id = id,
        title = name,
        artist = artistItems.joinToString(", ") { it.name }.ifBlank { albumArtist.orEmpty() },
        artistId = artistItems.firstOrNull()?.id.orEmpty(),
        artists = artistItems.map { it.toArtist() },
        album = album.orEmpty(),
        albumId = albumId.orEmpty(),
        // Songs usually only have the album's cover
        coverArtId = when {
            "Primary" in imageTags -> primaryCoverArtId()
            albumPrimaryImageTag != null && albumId != null -> coverArtId(albumId, albumPrimaryImageTag)
            else -> null
        },
        duration = ticksToSeconds(),
        track = indexNumber,
        discNumber = parentIndexNumber,
        year = productionYear,
        genre = genres.firstOrNull(),
        bitRate = audioStream?.bitRate?.let { (it + 500) / 1000 },
        codec = audioStream?.codec?.let(::codecDisplayName),
        size = mediaSources.firstOrNull()?.size,
        isVideo = type == "MusicVideo",
        dateAdded = dateCreated,
        trackGain = normalizationGain,
        albumGain = albumNormalizationGain,
    )
}

private fun BaseItemDto.toPlaylist() = Playlist(
    id = id,
    name = name,
    songCount = childCount ?: 0,
    duration = ticksToSeconds(),
    coverArtId = primaryCoverArtId(),
    dateAdded = dateCreated,
)
