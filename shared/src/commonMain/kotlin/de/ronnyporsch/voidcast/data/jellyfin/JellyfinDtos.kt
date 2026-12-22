package de.ronnyporsch.voidcast.data.jellyfin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AuthenticateByNameRequest(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val password: String,
)

@Serializable
data class AuthenticationResultDto(
    @SerialName("AccessToken") val accessToken: String,
    @SerialName("User") val user: UserDto,
)

@Serializable
data class UserDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
)

@Serializable
data class ItemsResultDto(
    @SerialName("Items") val items: List<BaseItemDto> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
)

@Serializable
data class NameIdPairDto(
    @SerialName("Name") val name: String = "",
    @SerialName("Id") val id: String = "",
)

/** The subset of Jellyfin's BaseItemDto used for artists, albums, songs and playlists. */
@Serializable
data class BaseItemDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "",
    @SerialName("MediaType") val mediaType: String? = null,
    /** Of libraries, e.g. "music" or "musicvideos". */
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("AlbumArtists") val albumArtists: List<NameIdPairDto> = emptyList(),
    @SerialName("ArtistItems") val artistItems: List<NameIdPairDto> = emptyList(),
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    /** In units of 100 ns. */
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("ChildCount") val childCount: Int? = null,
    @SerialName("AlbumCount") val albumCount: Int? = null,
    @SerialName("SongCount") val songCount: Int? = null,
    /** When it got added to the library, ISO 8601; only with the DateCreated field. */
    @SerialName("DateCreated") val dateCreated: String? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    /** Only with the MediaStreams field. */
    @SerialName("MediaStreams") val mediaStreams: List<MediaStreamDto> = emptyList(),
    /** Only with the MediaSources field. */
    @SerialName("MediaSources") val mediaSources: List<MediaSourceDto> = emptyList(),
    /** Identifies the entry within a playlist (the same song can be in it more than once). */
    @SerialName("PlaylistItemId") val playlistItemId: String? = null,
    /** In dB, what makes the song (or album) as loud as the others; only if the server worked it out. */
    @SerialName("NormalizationGain") val normalizationGain: Float? = null,
    /** Of songs: the [normalizationGain] of their album. */
    @SerialName("AlbumNormalizationGain") val albumNormalizationGain: Float? = null,
    /** Ids of the item in other databases, e.g. the Voidcast plugin's "YouTubeMusic"; only with the ProviderIds field. */
    @SerialName("ProviderIds") val providerIds: Map<String, String?> = emptyMap(),
)

@Serializable
data class MediaSourceDto(
    /** In bytes. */
    @SerialName("Size") val size: Long? = null,
    /** The same as [BaseItemDto]'s, which only come with the MediaStreams field. */
    @SerialName("MediaStreams") val mediaStreams: List<MediaStreamDto> = emptyList(),
)

@Serializable
data class MediaStreamDto(
    @SerialName("Type") val type: String = "",
    @SerialName("Codec") val codec: String? = null,
    /** In bit/s. */
    @SerialName("BitRate") val bitRate: Int? = null,
    /** Of video streams, in pixels. */
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    /** Frames per second of video streams. */
    @SerialName("RealFrameRate") val realFrameRate: Float? = null,
)

@Serializable
data class CreatePlaylistDto(
    @SerialName("Name") val name: String,
    @SerialName("Ids") val ids: List<String>,
    @SerialName("UserId") val userId: String,
    @SerialName("MediaType") val mediaType: String = "Audio",
)

@Serializable
data class PlaylistCreationResultDto(
    @SerialName("Id") val id: String,
)

@Serializable
data class LyricDto(
    @SerialName("Lyrics") val lyrics: List<LyricLineDto> = emptyList(),
)

@Serializable
data class LyricLineDto(
    @SerialName("Text") val text: String = "",
    /** In units of 100 ns, null for unsynced lyrics. */
    @SerialName("Start") val start: Long? = null,
)

/** A lyrics search result of a lyrics provider plugin such as LrcLib. */
@Serializable
data class RemoteLyricInfoDto(
    @SerialName("Id") val id: String,
    @SerialName("ProviderName") val providerName: String = "",
    @SerialName("Lyrics") val lyrics: LyricDto = LyricDto(),
)

// Voidcast Jellyfin plugin (see jellyfin-plugin/)

@Serializable
data class PluginInfoDto(
    @SerialName("Version") val version: String = "",
    @SerialName("YtDlpAvailable") val ytDlpAvailable: Boolean = false,
    @SerialName("YtDlpVersion") val ytDlpVersion: String? = null,
    @SerialName("CanDownload") val canDownload: Boolean = false,
    @SerialName("DownloadDirectory") val downloadDirectory: String? = null,
    @SerialName("Warning") val warning: String? = null,
    /** Whether search includes videos and videos can be streamed with picture (plugin 1.8.0.0 and later). */
    @SerialName("VideoAvailable") val videoAvailable: Boolean = false,
    /** Whether YouTube Music tracks can be added to playlists, see [PlaylistAdditionDto] (plugin 1.9.0.0 and later). */
    @SerialName("PlaylistAdditionAvailable") val playlistAdditionAvailable: Boolean = false,
    /** Whether songs and videos can be looked up by id, e.g. from a link, see [JellyfinApiService.getYouTubeSong]. */
    @SerialName("SongLookupAvailable") val songLookupAvailable: Boolean = false,
    /** Whether songs' radios can be loaded, see [JellyfinApiService.getYouTubeRadio]. */
    @SerialName("RadioAvailable") val radioAvailable: Boolean = false,
    /** Whether downloads take album artists, see [YouTubeSongDto.albumArtists]. */
    @SerialName("AlbumArtistsAvailable") val albumArtistsAvailable: Boolean = false,
    /** Whether lyrics of songs can be loaded, see [JellyfinApiService.getYouTubeLyrics]. */
    @SerialName("LyricsAvailable") val lyricsAvailable: Boolean = false,
    @SerialName("NewReleasesMinSongs") val newReleasesMinSongs: Int = 0,
    @SerialName("NewReleasesFavoritesOnly") val newReleasesFavoritesOnly: Boolean = false,
    /** Whether this user may change the new releases settings, which apply to the whole server. */
    @SerialName("CanConfigureNewReleases") val canConfigureNewReleases: Boolean = false,
    /** Whether the server has the Playback Reporting history [JellyfinApiService.getWrapped] needs (plugin 1.13.0 and later). */
    @SerialName("WrappedAvailable") val wrappedAvailable: Boolean = false,
    /** Whether videos can be downloaded into [musicVideoLibraries], see [YouTubeSongDto.asVideo]. */
    @SerialName("VideoDownloadAvailable") val videoDownloadAvailable: Boolean = false,
    @SerialName("MusicVideoLibraries") val musicVideoLibraries: List<MusicVideoLibraryDto> = emptyList(),
)

/** A library of the server videos can be downloaded into, see [PluginInfoDto.musicVideoLibraries]. */
@Serializable
data class MusicVideoLibraryDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
)

/** When a video got uploaded, see [JellyfinApiService.getYouTubeUploadDate]. */
@Serializable
data class YouTubeUploadDateDto(
    /** yyyy-MM-dd, null if unknown. */
    @SerialName("UploadDate") val uploadDate: String? = null,
)

@Serializable
data class YouTubeLyricsDto(
    /** Unsynced, as YouTube Music shows them. */
    @SerialName("Lines") val lines: List<String> = emptyList(),
)

@Serializable
data class YouTubeArtistDto(
    /** YouTube Music channel id, empty for artists without an artist page. */
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
)

/** A YouTube Music search result of the plugin; sent back as is to download the track. */
/** A page of a song's radio, see [JellyfinApiService.getYouTubeRadio]. */
@Serializable
data class NewReleaseDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Title") val title: String = "",
    @SerialName("ReleaseType") val releaseType: String? = null,
    @SerialName("Year") val year: Int? = null,
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
    @SerialName("Artist") val artist: String = "",
    @SerialName("ArtistId") val artistId: String = "",
)

@Serializable
data class NewReleasesScanDto(
    @SerialName("ScannedAt") val scannedAt: Long = 0,
    @SerialName("ArtistCount") val artistCount: Int = 0,
    @SerialName("FailedArtists") val failedArtists: Int = 0,
    @SerialName("MinSongs") val minSongs: Int = 0,
    @SerialName("FavoritesOnly") val favoritesOnly: Boolean = false,
    @SerialName("Releases") val releases: List<NewReleaseDto> = emptyList(),
)

@Serializable
data class NewReleasesStatusDto(
    @SerialName("IsScanning") val isScanning: Boolean = false,
    @SerialName("CheckedArtists") val checkedArtists: Int = 0,
    /** How many artists the running scan looks at; null until that is known. */
    @SerialName("ArtistCount") val artistCount: Int? = null,
    /** Why the latest scan failed, if it did. */
    @SerialName("Error") val error: String? = null,
)

@Serializable
data class NewReleasesDto(
    @SerialName("Status") val status: NewReleasesStatusDto = NewReleasesStatusDto(),
    /** The latest finished scan; null if none finished yet. */
    @SerialName("Scan") val scan: NewReleasesScanDto? = null,
)

@Serializable
data class NewReleasesSettingsDto(
    @SerialName("MinSongs") val minSongs: Int,
    @SerialName("FavoritesOnly") val favoritesOnly: Boolean,
)

@Serializable
data class YouTubeRadioDto(
    /** The first page starts with the song the radio is of. */
    @SerialName("Songs") val songs: List<YouTubeSongDto> = emptyList(),
    /** Loads the next page; null if the radio has no more. */
    @SerialName("Continuation") val continuation: String? = null,
)

@Serializable
data class YouTubeSongDto(
    @SerialName("VideoId") val videoId: String,
    @SerialName("Title") val title: String = "",
    @SerialName("Artist") val artist: String = "",
    @SerialName("Artists") val artists: List<YouTubeArtistDto> = emptyList(),
    @SerialName("Album") val album: String = "",
    @SerialName("AlbumId") val albumId: String = "",
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
    /** In seconds. */
    @SerialName("Duration") val duration: Int = 0,
    /** A (music) video rather than a song with a still cover. */
    @SerialName("IsVideo") val isVideo: Boolean = false,
    /** Tags a download with it; YouTube Music doesn't tell one. */
    @SerialName("Genre") val genre: String? = null,
    /** Tags a download with them instead of the album artists YouTube Music tells; null keeps those. */
    @SerialName("AlbumArtists") val albumArtists: List<String>? = null,
    /** Where a download starts and ends, in seconds, to cut off an intro or outro; null keeps it. */
    @SerialName("StartTime") val startTime: Int? = null,
    @SerialName("EndTime") val endTime: Int? = null,
    /**
     * Downloads the whole video into a music video library (the one with [videoLibraryId], or the first) rather than
     * the audio into the music library; needs [PluginInfoDto.videoDownloadAvailable].
     */
    @SerialName("AsVideo") val asVideo: Boolean = false,
    @SerialName("VideoLibraryId") val videoLibraryId: String? = null,
    /** Tags a video download with it; songs get their album's. */
    @SerialName("Year") val year: Int? = null,
    /** The highest resolution (height in pixels) to download a video in; null for the server's default (1080). */
    @SerialName("VideoMaxHeight") val videoMaxHeight: Int? = null,
)

@Serializable
data class YouTubeArtistSummaryDto(
    /** Channel id of the artist page. */
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
)

@Serializable
data class YouTubeAlbumSummaryDto(
    @SerialName("Id") val id: String,
    @SerialName("Title") val title: String = "",
    /** As displayed by YouTube Music, e.g. "Album", "Single" or "EP". */
    @SerialName("ReleaseType") val releaseType: String? = null,
    @SerialName("Year") val year: Int? = null,
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
)

@Serializable
data class YouTubeArtistPageDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
    @SerialName("Description") val description: String? = null,
    @SerialName("Albums") val albums: List<YouTubeAlbumSummaryDto> = emptyList(),
    /** The artist's most popular songs. */
    @SerialName("Songs") val songs: List<YouTubeSongDto> = emptyList(),
    /** Artists whose fans also like this one; needs a plugin that tells them. */
    @SerialName("SimilarArtists") val similarArtists: List<YouTubeArtistSummaryDto> = emptyList(),
)

@Serializable
data class YouTubeAlbumDto(
    @SerialName("Id") val id: String,
    @SerialName("Title") val title: String = "",
    @SerialName("Artist") val artist: String = "",
    @SerialName("Artists") val artists: List<YouTubeArtistDto> = emptyList(),
    @SerialName("ReleaseType") val releaseType: String? = null,
    @SerialName("Year") val year: Int? = null,
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
    @SerialName("Songs") val songs: List<YouTubeSongDto> = emptyList(),
)

@Serializable
data class DownloadJobDto(
    @SerialName("Id") val id: String,
    @SerialName("VideoId") val videoId: String = "",
    @SerialName("Title") val title: String = "",
    /** Whether the video gets downloaded as music video, see [YouTubeSongDto.asVideo]. */
    @SerialName("AsVideo") val asVideo: Boolean = false,
    /** Queued, Downloading, Importing, Completed or Failed. */
    @SerialName("State") val state: String = "",
    @SerialName("Message") val message: String? = null,
    @SerialName("Path") val path: String? = null,
    @SerialName("ItemId") val itemId: String? = null,
) {
    val isFinished: Boolean get() = state == "Completed" || state == "Failed"
}

/** YouTube Music tracks the plugin adds to a playlist, downloading those that aren't in the library first. */
@Serializable
data class PlaylistAdditionDto(
    @SerialName("Id") val id: String,
    @SerialName("PlaylistName") val playlistName: String = "",
    @SerialName("Total") val total: Int = 0,
    @SerialName("Added") val added: Int = 0,
    @SerialName("AlreadyInPlaylist") val alreadyInPlaylist: Int = 0,
    /** Why tracks couldn't be added, one entry per track. */
    @SerialName("Failures") val failures: List<String> = emptyList(),
    @SerialName("Finished") val finished: Boolean = false,
    /** Downloads of the tracks that weren't in the library. */
    @SerialName("Jobs") val jobs: List<DownloadJobDto> = emptyList(),
)

/** A downloaded YouTube Music track, or with [isVideo] music video; [codec] is a display name, [bitRate] in kbps. */
@Serializable
data class DownloadedTrackDto(
    @SerialName("VideoId") val videoId: String,
    @SerialName("Codec") val codec: String? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
    @SerialName("IsVideo") val isVideo: Boolean = false,
)

@Serializable
data class VideoStreamInfoDto(
    @SerialName("VideoCodec") val videoCodec: String? = null,
    @SerialName("VideoBitRate") val videoBitRate: Int? = null,
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    @SerialName("FrameRate") val frameRate: Int? = null,
    @SerialName("AudioCodec") val audioCodec: String? = null,
    @SerialName("AudioBitRate") val audioBitRate: Int? = null,
)

@Serializable
data class AudioStreamInfoDto(
    @SerialName("Codec") val codec: String? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
)

/** A user's listening stats of a period, see [JellyfinApiService.getWrapped]. Dates are days of the user's time zone, as yyyy-MM-dd. */
@Serializable
data class WrappedDto(
    /** The time listened, also plays too short to count. */
    @SerialName("TotalSeconds") val totalSeconds: Long = 0,
    /** Plays long enough to count, which all the rankings are of. */
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("SongCount") val songCount: Int = 0,
    @SerialName("ArtistCount") val artistCount: Int = 0,
    @SerialName("AlbumCount") val albumCount: Int = 0,
    @SerialName("TopSongs") val topSongs: List<WrappedSongDto> = emptyList(),
    @SerialName("TopArtists") val topArtists: List<WrappedArtistDto> = emptyList(),
    @SerialName("TopAlbums") val topAlbums: List<WrappedAlbumDto> = emptyList(),
    @SerialName("TopGenres") val topGenres: List<WrappedGenreDto> = emptyList(),
    /** Plays by hour of the day, 0 to 23. */
    @SerialName("PlaysByHour") val playsByHour: List<Int> = emptyList(),
    /** Plays by day of the week, Monday first. */
    @SerialName("PlaysByWeekday") val playsByWeekday: List<Int> = emptyList(),
    @SerialName("BusiestDay") val busiestDay: WrappedDayDto? = null,
    @SerialName("LongestStreak") val longestStreak: WrappedStreakDto? = null,
    /** Songs played for the first time ever in the period. */
    @SerialName("NewSongCount") val newSongCount: Int = 0,
    /** Artists played for the first time ever in the period. */
    @SerialName("NewArtistCount") val newArtistCount: Int = 0,
    @SerialName("TopNewArtist") val topNewArtist: WrappedArtistDto? = null,
    /** The song played most often on a single day, if one was played more than once on a day. */
    @SerialName("OnRepeat") val onRepeat: WrappedRepeatDto? = null,
    /** The song stopped before half of it most often, if one was more than once. */
    @SerialName("MostSkipped") val mostSkipped: WrappedSkipDto? = null,
)

@Serializable
data class WrappedSongDto(
    /** Null if the song is no longer in the library. */
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String = "",
    @SerialName("Artist") val artist: String = "",
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("Plays") val plays: Int = 0,
    @SerialName("Seconds") val seconds: Long = 0,
)

@Serializable
data class WrappedArtistDto(
    /** Null if the library has no artist of the name. */
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String = "",
    @SerialName("Plays") val plays: Int = 0,
    @SerialName("Seconds") val seconds: Long = 0,
)

@Serializable
data class WrappedAlbumDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Artist") val artist: String = "",
    @SerialName("Plays") val plays: Int = 0,
    @SerialName("Seconds") val seconds: Long = 0,
)

@Serializable
data class WrappedGenreDto(
    @SerialName("Name") val name: String = "",
    @SerialName("Plays") val plays: Int = 0,
)

@Serializable
data class WrappedDayDto(
    @SerialName("Date") val date: String = "",
    @SerialName("Seconds") val seconds: Long = 0,
    @SerialName("Plays") val plays: Int = 0,
)

@Serializable
data class WrappedStreakDto(
    @SerialName("Days") val days: Int = 0,
    @SerialName("Start") val start: String = "",
    @SerialName("End") val end: String = "",
)

@Serializable
data class WrappedRepeatDto(
    @SerialName("Song") val song: WrappedSongDto = WrappedSongDto(),
    @SerialName("Date") val date: String = "",
    @SerialName("Plays") val plays: Int = 0,
)

@Serializable
data class WrappedSkipDto(
    @SerialName("Song") val song: WrappedSongDto = WrappedSongDto(),
    @SerialName("Skips") val skips: Int = 0,
)
