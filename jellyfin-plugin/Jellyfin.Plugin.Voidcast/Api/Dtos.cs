using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Serialization;

namespace Jellyfin.Plugin.Voidcast.Api;

/// <summary>
/// Tags of a downloaded track, modelled after what MusicBrainz Picard writes: <see cref="Artist"/> and
/// <see cref="AlbumArtist"/> are the credits as displayed, <see cref="Artists"/> and <see cref="AlbumArtists"/>
/// the individual (multi-valued) artists.
/// </summary>
public class TrackTags
{
    public string Title { get; set; } = string.Empty;

    public string Artist { get; set; } = string.Empty;

    public List<string> Artists { get; set; } = [];

    public string? Album { get; set; }

    public string? Genre { get; set; }

    public string? AlbumArtist { get; set; }

    public List<string> AlbumArtists { get; set; } = [];

    public int? TrackNumber { get; set; }

    public int? TotalTracks { get; set; }

    public int? Year { get; set; }

    /// <summary>Gets or sets the MusicBrainz primary type, e.g. "album", "single" or "ep".</summary>
    public string? ReleaseType { get; set; }

    public string? Media { get; set; }

    public string Comment { get; set; } = string.Empty;
}

public class YouTubeArtistDto
{
    /// <summary>Gets or sets the YouTube Music channel id, empty for artists without an artist page.</summary>
    public string Id { get; set; } = string.Empty;

    public string Name { get; set; } = string.Empty;
}

/// <summary>A page of a song's radio, see <c>YouTube/Songs/{videoId}/Radio</c>.</summary>
public class YouTubeRadioDto
{
    /// <summary>Gets or sets the songs; the first page starts with the song the radio is of.</summary>
    public List<YouTubeSongDto> Songs { get; set; } = [];

    /// <summary>Gets or sets the token to load the next page with, null if the radio has no more.</summary>
    public string? Continuation { get; set; }
}

/// <summary>When a video got uploaded, see <c>YouTube/Songs/{videoId}/UploadDate</c>.</summary>
public class YouTubeUploadDateDto
{
    /// <summary>Gets or sets the day as yyyy-MM-dd, null if unknown.</summary>
    public string? UploadDate { get; set; }
}

/// <summary>Lyrics of a YouTube Music track, see <c>YouTube/Songs/{videoId}/Lyrics</c>.</summary>
public class YouTubeLyricsDto
{
    /// <summary>Gets or sets the lines; YouTube Music's lyrics aren't synced.</summary>
    public List<string> Lines { get; set; } = [];
}

/// <summary>A YouTube Music search result. Clients send it back as is to download the track.</summary>
public class YouTubeSongDto
{
    public string VideoId { get; set; } = string.Empty;

    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets the artist credit as displayed, e.g. "Daft Punk, Pharrell Williams &amp; Nile Rodgers".</summary>
    public string Artist { get; set; } = string.Empty;

    public List<YouTubeArtistDto> Artists { get; set; } = [];

    public string Album { get; set; } = string.Empty;

    /// <summary>Gets or sets the album's browse id, used to look up track numbers etc. for tagging.</summary>
    public string AlbumId { get; set; } = string.Empty;

    /// <summary>Gets or sets the URL of the square album cover thumbnail.</summary>
    public string? ThumbnailUrl { get; set; }

    /// <summary>Gets or sets the duration in seconds.</summary>
    public int Duration { get; set; }

    /// <summary>Gets or sets a value indicating whether this is a (music) video rather than a song with a still cover.</summary>
    public bool IsVideo { get; set; }

    /// <summary>Gets or sets the genre to tag a download with; YouTube Music doesn't tell one.</summary>
    public string? Genre { get; set; }

    /// <summary>
    /// Gets or sets the album artists to tag a download with instead of the ones of the album on YouTube Music (or,
    /// without one, the track's artists); null or empty keeps those.
    /// </summary>
    public List<string>? AlbumArtists { get; set; }

    /// <summary>Gets or sets where a download starts in seconds, to cut off an intro; null keeps the start.</summary>
    public int? StartTime { get; set; }

    /// <summary>Gets or sets where a download ends in seconds, to cut off an outro; null keeps the end.</summary>
    public int? EndTime { get; set; }

    /// <summary>
    /// Gets or sets a value indicating whether to download the video (with picture, the whole of it) into a music video
    /// library rather than the audio into the music library, see <see cref="PluginInfoDto.VideoDownloadAvailable"/>.
    /// </summary>
    public bool AsVideo { get; set; }

    /// <summary>
    /// Gets or sets the id of the music video library to download a video into, see
    /// <see cref="PluginInfoDto.MusicVideoLibraries"/>; null for the first one.
    /// </summary>
    public string? VideoLibraryId { get; set; }

    /// <summary>Gets or sets the year to tag a video download with; songs get their album's.</summary>
    public int? Year { get; set; }

    /// <summary>
    /// Gets or sets the highest resolution (height in pixels) to download a video in; null for
    /// <see cref="DownloadManager.DefaultVideoMaxHeight"/>.
    /// </summary>
    public int? VideoMaxHeight { get; set; }
}

/// <summary>A library of the server for music videos, see <see cref="PluginInfoDto.MusicVideoLibraries"/>.</summary>
public class MusicVideoLibraryDto
{
    public string Id { get; set; } = string.Empty;

    public string Name { get; set; } = string.Empty;
}

/// <summary>A YouTube Music artist search result.</summary>
public class YouTubeArtistSummaryDto
{
    /// <summary>Gets or sets the channel id of the artist page.</summary>
    public string Id { get; set; } = string.Empty;

    public string Name { get; set; } = string.Empty;

    public string? ThumbnailUrl { get; set; }
}

/// <summary>An album, single or EP on an artist page.</summary>
public class YouTubeAlbumSummaryDto
{
    /// <summary>Gets or sets the album's browse id, see <see cref="YouTubeSongDto.AlbumId"/>.</summary>
    public string Id { get; set; } = string.Empty;

    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets the release type as displayed by YouTube Music, e.g. "Album", "Single" or "EP".</summary>
    public string? ReleaseType { get; set; }

    public int? Year { get; set; }

    public string? ThumbnailUrl { get; set; }
}

/// <summary>A YouTube Music release the library doesn't have.</summary>
public class NewReleaseDto : YouTubeAlbumSummaryDto
{
    /// <summary>Gets or sets about when it came out, as yyyy-MM-dd; null if unknown.</summary>
    public string? ReleaseDate { get; set; }

    /// <summary>Gets or sets the artist's name as in the library.</summary>
    public string Artist { get; set; } = string.Empty;

    /// <summary>Gets or sets the channel id of the artist page.</summary>
    public string ArtistId { get; set; } = string.Empty;
}

/// <summary>The result of a scan for new releases.</summary>
public record NewReleasesScanDto
{
    /// <summary>Gets when it finished, in milliseconds since the epoch.</summary>
    public long ScannedAt { get; init; }

    /// <summary>Gets how many artists got looked at.</summary>
    public int ArtistCount { get; init; }

    /// <summary>Gets how many of them couldn't be looked up.</summary>
    public int FailedArtists { get; init; }

    /// <summary>Gets the setting it ran with, see <see cref="Configuration.PluginConfiguration.NewReleasesMinSongs"/>.</summary>
    public int MinSongs { get; init; }

    /// <summary>Gets the setting it ran with, see <see cref="Configuration.PluginConfiguration.NewReleasesFavoritesOnly"/>.</summary>
    public bool FavoritesOnly { get; init; }

    /// <summary>Gets the releases, newest first.</summary>
    public List<NewReleaseDto> Releases { get; init; } = [];
}

/// <summary>What a running scan for new releases got to, or how the latest one ended.</summary>
public record NewReleasesStatusDto
{
    public bool IsScanning { get; init; }

    public int CheckedArtists { get; init; }

    /// <summary>Gets how many artists the running scan looks at, null until that is known.</summary>
    public int? ArtistCount { get; init; }

    /// <summary>Gets why the latest scan failed, if it did.</summary>
    public string? Error { get; init; }
}

public class NewReleasesDto
{
    public NewReleasesStatusDto Status { get; set; } = new();

    /// <summary>Gets or sets the latest finished scan, null if none finished yet.</summary>
    public NewReleasesScanDto? Scan { get; set; }
}

public class NewReleasesSettingsDto
{
    public int MinSongs { get; set; }

    public bool FavoritesOnly { get; set; }
}

public class YouTubeArtistPageDto
{
    public string Id { get; set; } = string.Empty;

    public string Name { get; set; } = string.Empty;

    public string? ThumbnailUrl { get; set; }

    public string? Description { get; set; }

    /// <summary>Gets or sets the artist's albums, singles and EPs, newest first per release type.</summary>
    public List<YouTubeAlbumSummaryDto> Albums { get; set; } = [];

    /// <summary>Gets or sets the artist's most popular songs.</summary>
    public List<YouTubeSongDto> Songs { get; set; } = [];

    /// <summary>Gets or sets the artists whose fans also like this one.</summary>
    public List<YouTubeArtistSummaryDto> SimilarArtists { get; set; } = [];
}

public class YouTubeAlbumDto
{
    public string Id { get; set; } = string.Empty;

    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets the artist credit as displayed.</summary>
    public string Artist { get; set; } = string.Empty;

    public List<YouTubeArtistDto> Artists { get; set; } = [];

    public string? ReleaseType { get; set; }

    public int? Year { get; set; }

    public string? ThumbnailUrl { get; set; }

    /// <summary>Gets or sets the playable tracks; clients send them back as is to download them.</summary>
    public List<YouTubeSongDto> Songs { get; set; } = [];
}

public enum DownloadState
{
    Queued,
    Downloading,
    /// <summary>The file is in the library folder; waiting for the library scan to pick it up.</summary>
    Importing,
    Completed,
    Failed,
}

public class DownloadJobDto
{
    public Guid Id { get; set; }

    public string VideoId { get; set; } = string.Empty;

    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets a value indicating whether the video gets downloaded, see <see cref="YouTubeSongDto.AsVideo"/>.</summary>
    public bool AsVideo { get; set; }

    public DownloadState State { get; set; }

    /// <summary>Gets or sets what happened, with details of the server (e.g. paths) for administrators, see <see cref="PublicMessage"/>.</summary>
    public string? Message { get; set; }

    /// <summary>Gets or sets <see cref="Message"/> without details of the server, for the other users.</summary>
    [JsonIgnore]
    public string? PublicMessage { get; set; }

    /// <summary>Gets or sets the path of the written file on the server; only administrators get it.</summary>
    public string? Path { get; set; }

    /// <summary>Gets or sets the library item id of the imported track, once the library scan found it.</summary>
    public string? ItemId { get; set; }

    public DateTime CreatedAt { get; set; }

    /// <summary>A copy for users who may not see details of the server, such as paths.</summary>
    public DownloadJobDto WithoutServerDetails() => new()
    {
        Id = Id,
        VideoId = VideoId,
        Title = Title,
        AsVideo = AsVideo,
        State = State,
        Message = PublicMessage,
        ItemId = ItemId,
        CreatedAt = CreatedAt,
    };
}

/// <summary>Adds YouTube Music tracks to a playlist, downloading those that aren't in the library yet.</summary>
public class PlaylistAdditionDto
{
    public Guid Id { get; set; }

    public string PlaylistId { get; set; } = string.Empty;

    public string PlaylistName { get; set; } = string.Empty;

    /// <summary>Gets or sets the number of requested tracks.</summary>
    public int Total { get; set; }

    public int Added { get; set; }

    /// <summary>Gets or sets the number of tracks that were in the playlist already.</summary>
    public int AlreadyInPlaylist { get; set; }

    /// <summary>
    /// Gets or sets why tracks couldn't be added, one entry per track, with details of the server for administrators
    /// (see <see cref="PublicFailures"/>). Locked while changed.
    /// </summary>
    public List<string> Failures { get; set; } = [];

    /// <summary>Gets or sets <see cref="Failures"/> without details of the server, for the other users. Changed while <see cref="Failures"/> is locked.</summary>
    [JsonIgnore]
    public List<string> PublicFailures { get; set; } = [];

    public bool Finished { get; set; }

    /// <summary>Gets or sets the download jobs of the tracks that weren't in the library.</summary>
    public List<DownloadJobDto> Jobs { get; set; } = [];

    public DateTime CreatedAt { get; set; }

    /// <summary>A copy for users who may not see details of the server, such as paths.</summary>
    public PlaylistAdditionDto WithoutServerDetails()
    {
        List<string> failures;
        lock (Failures)
        {
            failures = [.. PublicFailures];
        }

        return new()
        {
            Id = Id,
            PlaylistId = PlaylistId,
            PlaylistName = PlaylistName,
            Total = Total,
            Added = Added,
            AlreadyInPlaylist = AlreadyInPlaylist,
            Failures = failures,
            Finished = Finished,
            Jobs = Jobs.Select(job => job.WithoutServerDetails()).ToList(),
            CreatedAt = CreatedAt,
        };
    }
}

public class PluginInfoDto
{
    public string Version { get; set; } = string.Empty;

    /// <summary>Gets or sets a value indicating whether yt-dlp is available.</summary>
    public bool YtDlpAvailable { get; set; }

    public string? YtDlpVersion { get; set; }

    /// <summary>Gets or sets a value indicating whether the requesting user may download tracks into the library.</summary>
    public bool CanDownload { get; set; }

    public string? DownloadDirectory { get; set; }

    public string? Warning { get; set; }

    /// <summary>Gets or sets a value indicating whether search includes videos and videos can be streamed with picture.</summary>
    public bool VideoAvailable { get; set; }

    /// <summary>Gets or sets a value indicating whether tracks can be added to playlists (downloading them first).</summary>
    public bool PlaylistAdditionAvailable { get; set; }

    /// <summary>Gets or sets a value indicating whether songs and videos can be looked up by id, see <c>YouTube/Songs/{videoId}</c>.</summary>
    public bool SongLookupAvailable { get; set; }

    /// <summary>Gets or sets a value indicating whether songs' radios can be loaded, see <c>YouTube/Songs/{videoId}/Radio</c>.</summary>
    public bool RadioAvailable { get; set; }

    /// <summary>Gets or sets a value indicating whether downloads take album artists, see <see cref="YouTubeSongDto.AlbumArtists"/>.</summary>
    public bool AlbumArtistsAvailable { get; set; }

    /// <summary>Gets or sets a value indicating whether lyrics of songs can be loaded, see <c>YouTube/Songs/{videoId}/Lyrics</c>.</summary>
    public bool LyricsAvailable { get; set; }

    /// <summary>
    /// Gets or sets a value indicating whether videos can be downloaded into music video libraries, see
    /// <see cref="YouTubeSongDto.AsVideo"/>; only if there is one of <see cref="MusicVideoLibraries"/>.
    /// </summary>
    public bool VideoDownloadAvailable { get; set; }

    /// <summary>Gets or sets the libraries videos can be downloaded into.</summary>
    public List<MusicVideoLibraryDto> MusicVideoLibraries { get; set; } = [];

    public int NewReleasesMinSongs { get; set; }

    public bool NewReleasesFavoritesOnly { get; set; }

    /// <summary>Gets or sets a value indicating whether the requesting user may change the new releases settings, which apply to the whole server.</summary>
    public bool CanConfigureNewReleases { get; set; }

    /// <summary>Gets or sets a value indicating whether the server has the Playback Reporting plugin's history, which <c>Wrapped</c> needs.</summary>
    public bool WrappedAvailable { get; set; }
}

/// <summary>A user's listening stats of a period ("Wrapped"), see <c>Wrapped</c>. Dates are days in the user's time zone, as yyyy-MM-dd.</summary>
public class WrappedDto
{
    /// <summary>Gets or sets the time listened, also plays too short to count.</summary>
    public long TotalSeconds { get; set; }

    /// <summary>Gets or sets the number of plays long enough to count, which all the rankings are of.</summary>
    public int PlayCount { get; set; }

    public int SongCount { get; set; }

    public int ArtistCount { get; set; }

    public int AlbumCount { get; set; }

    public List<WrappedSongDto> TopSongs { get; set; } = [];

    public List<WrappedArtistDto> TopArtists { get; set; } = [];

    public List<WrappedAlbumDto> TopAlbums { get; set; } = [];

    public List<WrappedGenreDto> TopGenres { get; set; } = [];

    /// <summary>Gets or sets the plays by hour of the day, 0 to 23.</summary>
    public int[] PlaysByHour { get; set; } = new int[24];

    /// <summary>Gets or sets the plays by day of the week, Monday first.</summary>
    public int[] PlaysByWeekday { get; set; } = new int[7];

    /// <summary>Gets or sets the day with the most time listened; null without plays.</summary>
    public WrappedDayDto? BusiestDay { get; set; }

    /// <summary>Gets or sets the most days in a row with plays; null without plays.</summary>
    public WrappedStreakDto? LongestStreak { get; set; }

    /// <summary>Gets or sets the number of songs played for the first time ever in the period.</summary>
    public int NewSongCount { get; set; }

    /// <summary>Gets or sets the number of artists played for the first time ever in the period.</summary>
    public int NewArtistCount { get; set; }

    /// <summary>Gets or sets the most played of the artists played for the first time in the period.</summary>
    public WrappedArtistDto? TopNewArtist { get; set; }

    /// <summary>Gets or sets the song played most often on a single day, if any song was played more than once on a day.</summary>
    public WrappedRepeatDto? OnRepeat { get; set; }

    /// <summary>Gets or sets the song stopped before half of it most often, if any was more than once.</summary>
    public WrappedSkipDto? MostSkipped { get; set; }
}

public class WrappedSongDto
{
    /// <summary>Gets or sets the item id; null if the song is no longer in the library.</summary>
    public string? Id { get; set; }

    public string Name { get; set; } = string.Empty;

    public string Artist { get; set; } = string.Empty;

    public string? Album { get; set; }

    public string? AlbumId { get; set; }

    public int Plays { get; set; }

    public long Seconds { get; set; }
}

public class WrappedArtistDto
{
    /// <summary>Gets or sets the item id of the artist; null if the library has no artist item of the name.</summary>
    public string? Id { get; set; }

    public string Name { get; set; } = string.Empty;

    public int Plays { get; set; }

    public long Seconds { get; set; }
}

public class WrappedAlbumDto
{
    public string Id { get; set; } = string.Empty;

    public string Name { get; set; } = string.Empty;

    public string Artist { get; set; } = string.Empty;

    public int Plays { get; set; }

    public long Seconds { get; set; }
}

public class WrappedGenreDto
{
    public string Name { get; set; } = string.Empty;

    public int Plays { get; set; }
}

public class WrappedDayDto
{
    public string Date { get; set; } = string.Empty;

    public long Seconds { get; set; }

    public int Plays { get; set; }
}

public class WrappedStreakDto
{
    public int Days { get; set; }

    public string Start { get; set; } = string.Empty;

    public string End { get; set; } = string.Empty;
}

public class WrappedRepeatDto
{
    public WrappedSongDto Song { get; set; } = new();

    public string Date { get; set; } = string.Empty;

    public int Plays { get; set; }
}

public class WrappedSkipDto
{
    public WrappedSongDto Song { get; set; } = new();

    public int Skips { get; set; }
}
