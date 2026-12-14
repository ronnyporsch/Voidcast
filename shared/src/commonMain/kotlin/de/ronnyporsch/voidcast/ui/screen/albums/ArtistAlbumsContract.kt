package de.ronnyporsch.voidcast.ui.screen.albums

import de.ronnyporsch.voidcast.domain.model.AudioStreamInfo
import de.ronnyporsch.voidcast.data.youtube.YouTubeDownloadRequest
import de.ronnyporsch.voidcast.data.youtube.DownloadStatus
import de.ronnyporsch.voidcast.data.youtube.AlbumDownloadProgress
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Song

data class ArtistAlbumsState(
    /** Null while the artist is only known by name (and if it isn't in the library). */
    val artistId: String? = null,
    val artistName: String = "",
    val coverArtId: String? = null,
    val biography: String? = null,
    val largeImageUrl: String? = null,
    val albums: List<Album> = emptyList(),
    val appearsOnAlbums: List<Album> = emptyList(),
    val songs: List<Song> = emptyList(),
    /** The artist's music videos in the server's libraries (as songs with [Song.isVideo]). */
    val musicVideos: List<Song> = emptyList(),
    val similarArtists: List<Artist> = emptyList(),
    /** The artist's own genres, as the server tells. */
    val artistGenres: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val isSongsLoading: Boolean = false,
    /** What is shown is stored on the device, while the server's version is still loading. */
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val selectedSongIds: Set<String> = emptySet(),
    /** Whether this is a YouTube Music artist, whose songs can be downloaded into the library if [canDownload]. */
    val isYouTube: Boolean = false,
    val canDownload: Boolean = false,
    /** YouTube Music downloads by song id. */
    val downloads: Map<String, DownloadStatus> = emptyMap(),
    /** Codec and bitrate of downloaded YouTube Music songs, by song id. */
    val libraryFormats: Map<String, AudioStreamInfo> = emptyMap(),
    /** YouTube Music albums whose songs are all in the library. */
    val downloadedAlbumIds: Set<String> = emptySet(),
    /** YouTube Music albums downloaded into the library in this session, by album id, see [ArtistAlbumsEvent.DownloadArtist]. */
    val albumDownloads: Map<String, AlbumDownloadProgress> = emptyMap(),
    /**
     * The same artist from the other source: the YouTube Music artist of a library artist, or the library artist of a
     * YouTube Music artist. Null while unknown or if there is none.
     */
    val otherSourceArtist: Artist? = null,
)

/** Whether this goes under "Albums" rather than "Singles & EPs". Only YouTube Music knows release types. */
val Album.isFullAlbum: Boolean
    get() = releaseType == null || releaseType == "Album"

sealed class ArtistAlbumsEvent {
    data class AlbumClicked(val album: Album) : ArtistAlbumsEvent()
    data class SimilarArtistClicked(val artist: Artist) : ArtistAlbumsEvent()
    data class SongClicked(val song: Song, val index: Int) : ArtistAlbumsEvent()
    data class SongDoubleClicked(val song: Song, val index: Int) : ArtistAlbumsEvent()
    /** Ctrl-click: adds the song to or removes it from the selection. */
    /** Mobile: the songs selected by touch, see TouchSelection. */
    data class SongsSelected(val ids: Set<String>) : ArtistAlbumsEvent()
    data class SongSelectionToggled(val song: Song) : ArtistAlbumsEvent()
    /** Shift-click: adds the songs from the one at [index] to the nearest selected one to the selection. */
    data class SongRangeSelected(val index: Int) : ArtistAlbumsEvent()
    data object PlayAllSongs : ArtistAlbumsEvent()
    /** Plays [videos] (the music videos shown) from the one at [index]. */
    data class MusicVideoClicked(val videos: List<Song>, val index: Int) : ArtistAlbumsEvent()
    /** One of the artists a music video credits, by name. */
    data class ArtistNameClicked(val name: String) : ArtistAlbumsEvent()
    data object ShuffleAllSongs : ArtistAlbumsEvent()
    /** Downloads a YouTube Music song into the library. */
    data class DownloadSong(val request: YouTubeDownloadRequest) : ArtistAlbumsEvent()
    /** Downloads all albums of a YouTube Music artist into the library, and its singles and EPs if [includeSingles]. */
    data class DownloadArtist(val includeSingles: Boolean) : ArtistAlbumsEvent()
    /** Shows [ArtistAlbumsState.otherSourceArtist] instead of this artist. */
    data object SwitchSource : ArtistAlbumsEvent()
}

sealed class ArtistAlbumsEffect {
    data class NavigateToAlbum(val albumId: String) : ArtistAlbumsEffect()
    /** [artistId] is null for an artist only known by name. */
    data class NavigateToArtist(val artistId: String?, val artistName: String) : ArtistAlbumsEffect()
    /** Shows the artist from the other source in place of this one, see [ArtistAlbumsEvent.SwitchSource]. */
    data class SwitchToArtist(val artistId: String, val artistName: String) : ArtistAlbumsEffect()
    data class PlaySongs(val songs: List<Song>, val startIndex: Int, val shuffle: Boolean? = null) : ArtistAlbumsEffect()
    /** Plays music videos, which show on the player screen. */
    data class PlayVideos(val videos: List<Song>, val startIndex: Int) : ArtistAlbumsEffect()
}
