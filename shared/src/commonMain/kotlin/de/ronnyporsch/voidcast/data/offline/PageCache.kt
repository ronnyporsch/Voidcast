package de.ronnyporsch.voidcast.data.offline

import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.ArtistInfo
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.platform.readAppFile
import de.ronnyporsch.voidcast.platform.writeAppFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Each map holds its most recently put entries last. */
@Serializable
private data class PageCacheFile(
    val server: String,
    /** Albums with their songs, by id. */
    val albums: Map<String, Album> = emptyMap(),
    /** Ids of the artists found by name, by name in lowercase. */
    val artistIds: Map<String, String> = emptyMap(),
    /** The albums of artists, by artist id. */
    val artistAlbums: Map<String, List<Album>> = emptyMap(),
    val artistInfos: Map<String, ArtistInfo> = emptyMap(),
    /** The albums artists appear on, by artist name in lowercase. */
    val appearsOn: Map<String, List<Album>> = emptyMap(),
    /** The songs of artists, by artist name in lowercase. */
    val artistSongs: Map<String, List<Song>> = emptyMap(),
    /** The YouTube Music artists of library artists, by artist name in lowercase. */
    val youTubeArtists: Map<String, Artist> = emptyMap(),
    /** The music videos crediting artists, by artist name in lowercase. */
    val artistVideos: Map<String, List<Song>> = emptyMap(),
)

/**
 * The albums and artists last loaded from the server identified by [serverKey], so they can be shown right away the
 * next time they are opened (e.g. what is playing), also while the server takes long to answer. Keeps the most recent
 * [LIMIT] of each.
 */
class PageCache(private val serverKey: () -> String) {
    private val mutex = Mutex()
    private var cache: PageCacheFile? = null

    suspend fun album(id: String): Album? = read { albums[id] }
    suspend fun artistId(name: String): String? = read { artistIds[name.lowercase()] }
    suspend fun artistAlbums(artistId: String): List<Album>? = read { artistAlbums[artistId] }
    suspend fun artistInfo(artistId: String): ArtistInfo? = read { artistInfos[artistId] }
    suspend fun appearsOn(artistName: String): List<Album>? = read { appearsOn[artistName.lowercase()] }
    suspend fun artistSongs(artistName: String): List<Song>? = read { artistSongs[artistName.lowercase()] }
    suspend fun youTubeArtist(artistName: String): Artist? = read { youTubeArtists[artistName.lowercase()] }
    suspend fun artistVideos(artistName: String): List<Song>? = read { artistVideos[artistName.lowercase()] }

    suspend fun putAlbum(album: Album) = update { copy(albums = albums.putRecent(album.id, album)) }
    suspend fun putArtistId(name: String, id: String) = update { copy(artistIds = artistIds.putRecent(name.lowercase(), id)) }
    suspend fun putArtistAlbums(artistId: String, albums: List<Album>) =
        update { copy(artistAlbums = artistAlbums.putRecent(artistId, albums)) }
    suspend fun putArtistInfo(artistId: String, info: ArtistInfo) =
        update { copy(artistInfos = artistInfos.putRecent(artistId, info)) }
    suspend fun putAppearsOn(artistName: String, albums: List<Album>) =
        update { copy(appearsOn = appearsOn.putRecent(artistName.lowercase(), albums)) }
    suspend fun putArtistSongs(artistName: String, songs: List<Song>) =
        update { copy(artistSongs = artistSongs.putRecent(artistName.lowercase(), songs)) }
    suspend fun putArtistVideos(artistName: String, videos: List<Song>) =
        update { copy(artistVideos = artistVideos.putRecent(artistName.lowercase(), videos)) }

    /** Remembers the YouTube Music artist named like the library artist [artistName], or that there is none. */
    suspend fun putYouTubeArtist(artistName: String, artist: Artist?) = update {
        val key = artistName.lowercase()
        copy(youTubeArtists = if (artist != null) youTubeArtists.putRecent(key, artist) else youTubeArtists - key)
    }

    private fun <V> Map<String, V>.putRecent(key: String, value: V): Map<String, V> {
        if (keys.lastOrNull() == key && this[key] == value) return this
        val updated = LinkedHashMap(this)
        updated.remove(key)
        updated[key] = value
        while (updated.size > LIMIT) updated.remove(updated.keys.first())
        return updated
    }

    private suspend fun <T> read(get: PageCacheFile.() -> T): T = mutex.withLock { load().get() }

    private suspend fun load(): PageCacheFile {
        val server = serverKey()
        cache?.takeIf { it.server == server }?.let { return it }
        val stored = readAppFile(FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<PageCacheFile>(it) }.getOrNull()
        }
        // Only one server is cached, logging in to another one replaces it
        return (stored?.takeIf { it.server == server } ?: PageCacheFile(server)).also { cache = it }
    }

    private suspend fun update(transform: PageCacheFile.() -> PageCacheFile) = mutex.withLock {
        val old = load()
        val new = old.transform()
        if (new == old) return@withLock
        cache = new
        writeAppFile(FILE_NAME, offlineJson.encodeToString(new))
    }

    private companion object {
        const val FILE_NAME = "page-cache.json"
        const val LIMIT = 50
    }
}
