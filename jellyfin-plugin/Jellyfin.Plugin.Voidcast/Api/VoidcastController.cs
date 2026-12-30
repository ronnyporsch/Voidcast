using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Net.Mime;
using System.Security.Claims;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Plugin.Voidcast.Services;
using MediaBrowser.Controller.Playlists;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Voidcast.Api;

/// <summary>
/// Endpoints used by Voidcast clients: the server searches YouTube Music for them, downloads the tracks
/// they pick into the library and streams tracks for playback. Only administrators get details of the server, such as
/// paths and what yt-dlp printed, see <see cref="PublicErrors"/>.
/// </summary>
[ApiController]
[Authorize]
[Route("Voidcast")]
[Produces(MediaTypeNames.Application.Json)]
public class VoidcastController : ControllerBase
{
    private readonly YtDlpService _ytDlp;
    private readonly YouTubeMusicClient _youTubeMusic;
    private readonly DownloadManager _downloads;
    private readonly IPlaylistManager _playlistManager;
    private readonly NewReleasesService _newReleases;
    private readonly WrappedService _wrapped;
    private readonly ILogger<VoidcastController> _logger;

    public VoidcastController(
        YtDlpService ytDlp,
        YouTubeMusicClient youTubeMusic,
        DownloadManager downloads,
        IPlaylistManager playlistManager,
        NewReleasesService newReleases,
        WrappedService wrapped,
        ILogger<VoidcastController> logger)
    {
        _logger = logger;
        _ytDlp = ytDlp;
        _youTubeMusic = youTubeMusic;
        _downloads = downloads;
        _playlistManager = playlistManager;
        _newReleases = newReleases;
        _wrapped = wrapped;
    }

    /// <summary>Tells clients the plugin is installed and whether the user may download.</summary>
    [HttpGet("Info")]
    public async Task<ActionResult<PluginInfoDto>> GetInfo(CancellationToken cancellationToken)
    {
        var videoLibraries = _downloads.GetMusicVideoLibraries();
        return new PluginInfoDto
        {
            Version = Plugin.Instance!.Version.ToString(),
            YtDlpAvailable = YtDlpService.IsAvailable,
            YtDlpVersion = await _ytDlp.GetVersionAsync(cancellationToken).ConfigureAwait(false),
            CanDownload = MayDownload(),
            DownloadDirectory = IsAdmin ? _downloads.GetDownloadDirectory() : null,
            // About the cookies configured in the plugin's settings, which only administrators can change
            Warning = IsAdmin ? _ytDlp.CookiesWarning : null,
            VideoAvailable = true,
            PlaylistAdditionAvailable = true,
            SongLookupAvailable = true,
            RadioAvailable = true,
            AlbumArtistsAvailable = true,
            LyricsAvailable = true,
            VideoDownloadAvailable = videoLibraries.Count > 0,
            MusicVideoLibraries = videoLibraries.ToList(),
            NewReleasesMinSongs = Plugin.Instance.Configuration.NewReleasesMinSongs,
            NewReleasesFavoritesOnly = Plugin.Instance.Configuration.NewReleasesFavoritesOnly,
            CanConfigureNewReleases = IsAdmin,
            WrappedAvailable = _wrapped.IsAvailable,
        };
    }

    /// <summary>Searches YouTube Music for songs, with <paramref name="includeVideos"/> also for (music) videos.</summary>
    [HttpGet("YouTube/Search")]
    public async Task<ActionResult<List<YouTubeSongDto>>> Search([FromQuery] string query, [FromQuery] bool includeVideos, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return new List<YouTubeSongDto>();
        }

        try
        {
            return includeVideos
                ? await _youTubeMusic.SearchSongsAndVideosAsync(query, cancellationToken).ConfigureAwait(false)
                : await _youTubeMusic.SearchSongsAsync(query, cancellationToken).ConfigureAwait(false);
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>Searches YouTube Music for artists.</summary>
    [HttpGet("YouTube/Artists/Search")]
    public async Task<ActionResult<List<YouTubeArtistSummaryDto>>> SearchArtists([FromQuery] string query, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return new List<YouTubeArtistSummaryDto>();
        }

        try
        {
            return await _youTubeMusic.SearchArtistsAsync(query, cancellationToken).ConfigureAwait(false);
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>A song or video by its id, e.g. from a link pasted into the search.</summary>
    [HttpGet("YouTube/Songs/{videoId}")]
    public async Task<ActionResult<YouTubeSongDto>> GetSong([FromRoute] string videoId, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var song = await _youTubeMusic.GetSongAsync(videoId, cancellationToken).ConfigureAwait(false);
            return song != null ? song : NotFound();
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>
    /// When the song or video got uploaded, e.g. to tag a music video with its year (see
    /// <see cref="PluginInfoDto.VideoDownloadAvailable"/>, which comes with it).
    /// </summary>
    [HttpGet("YouTube/Songs/{videoId}/UploadDate")]
    public async Task<ActionResult<YouTubeUploadDateDto>> GetUploadDate([FromRoute] string videoId, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            return new YouTubeUploadDateDto { UploadDate = await _youTubeMusic.GetUploadDateAsync(videoId, cancellationToken).ConfigureAwait(false) };
        }
        catch (Exception e) when (e is HttpRequestException or System.Text.Json.JsonException)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>
    /// A page of the radio of a song or video: it and similar songs; <paramref name="continuation"/> (of the previous
    /// page) loads the next one. See <see cref="YouTubeMusicClient.GetRadioAsync"/>.
    /// </summary>
    [HttpGet("YouTube/Songs/{videoId}/Radio")]
    public async Task<ActionResult<YouTubeRadioDto>> GetRadio([FromRoute] string videoId, [FromQuery] string? continuation, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId) || continuation is { Length: 0 or > 1000 })
        {
            return BadRequest();
        }

        try
        {
            return await _youTubeMusic.GetRadioAsync(videoId, continuation, cancellationToken).ConfigureAwait(false);
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>The (unsynced) lyrics YouTube Music shows for a song.</summary>
    [HttpGet("YouTube/Songs/{videoId}/Lyrics")]
    public async Task<ActionResult<YouTubeLyricsDto>> GetLyrics([FromRoute] string videoId, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var lyrics = await _youTubeMusic.GetLyricsAsync(videoId, cancellationToken).ConfigureAwait(false);
            return lyrics != null ? new YouTubeLyricsDto { Lines = lyrics.Split('\n').Select(line => line.Trim()).ToList() } : NotFound();
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>A YouTube Music artist with their albums, singles and EPs and their most popular songs.</summary>
    [HttpGet("YouTube/Artists/{channelId}")]
    public async Task<ActionResult<YouTubeArtistPageDto>> GetArtist([FromRoute] string channelId, CancellationToken cancellationToken)
    {
        if (!YouTubeMusicClient.IsValidChannelId(channelId))
        {
            return BadRequest();
        }

        try
        {
            var artist = await _youTubeMusic.GetArtistAsync(channelId, cancellationToken).ConfigureAwait(false);
            return artist != null ? artist : NotFound();
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>A YouTube Music album with its tracks, which can be streamed and downloaded like search results.</summary>
    [HttpGet("YouTube/Albums/{albumId}")]
    public async Task<ActionResult<YouTubeAlbumDto>> GetAlbum([FromRoute] string albumId, CancellationToken cancellationToken)
    {
        if (!YouTubeMusicClient.IsValidAlbumId(albumId))
        {
            return BadRequest();
        }

        try
        {
            var album = await _youTubeMusic.GetAlbumDetailsAsync(albumId, cancellationToken).ConfigureAwait(false);
            return album != null ? album : NotFound();
        }
        catch (HttpRequestException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>The latest scan for new releases as the requesting user gets to see it.</summary>
    [HttpGet("NewReleases")]
    public ActionResult<NewReleasesDto> GetNewReleases() => _newReleases.GetReleases(UserId);

    /// <summary>What a running scan for new releases got to; cheap, unlike <see cref="GetNewReleases"/>.</summary>
    [HttpGet("NewReleases/Status")]
    public ActionResult<NewReleasesStatusDto> GetNewReleasesStatus() => _newReleases.Status;

    /// <summary>
    /// Starts a scan for new releases, unless one is running; a <paramref name="full"/> one doesn't take over what earlier
    /// scans looked up.
    /// </summary>
    [HttpPost("NewReleases/Scan")]
    [ProducesResponseType(StatusCodes.Status202Accepted)]
    public ActionResult StartNewReleasesScan([FromQuery] bool full)
    {
        // A scan asks YouTube about every artist, from the IP that also streams and downloads
        if (!IsAdmin)
        {
            return Problem("Only administrators may start a scan", statusCode: StatusCodes.Status403Forbidden);
        }

        _newReleases.RequestScan(full);
        return Accepted();
    }

    /// <summary>Changes which artists the next scans look at.</summary>
    [HttpPost("NewReleases/Settings")]
    [ProducesResponseType(StatusCodes.Status204NoContent)]
    public ActionResult SetNewReleasesSettings([FromBody] NewReleasesSettingsDto settings)
    {
        if (!IsAdmin)
        {
            return Problem("Only administrators may change this", statusCode: StatusCodes.Status403Forbidden);
        }

        if (settings.MinSongs < 1)
        {
            return Problem("At least one song is needed", statusCode: StatusCodes.Status400BadRequest);
        }

        var plugin = Plugin.Instance!;
        plugin.Configuration.NewReleasesMinSongs = settings.MinSongs;
        plugin.Configuration.NewReleasesFavoritesOnly = settings.FavoritesOnly;
        plugin.SaveConfiguration();
        return NoContent();
    }

    /// <summary>
    /// The requesting user's listening stats ("Wrapped") of the plays from <paramref name="from"/> (inclusive, the
    /// whole history if left out) to <paramref name="to"/> (exclusive, now if left out), from the Playback Reporting
    /// plugin's history. Days and hours are counted in the user's time zone, <paramref name="utcOffsetMinutes"/> ahead of UTC.
    /// </summary>
    [HttpGet("Wrapped")]
    public ActionResult<WrappedDto> GetWrapped([FromQuery] DateTimeOffset? from, [FromQuery] DateTimeOffset? to, [FromQuery] int utcOffsetMinutes)
    {
        if (UserId == Guid.Empty)
        {
            return Problem("Only users have a listening history", statusCode: StatusCodes.Status400BadRequest);
        }

        if (Math.Abs(utcOffsetMinutes) > 14 * 60 || (from != null && to != null && from >= to))
        {
            return Problem("Invalid period", statusCode: StatusCodes.Status400BadRequest);
        }

        try
        {
            return _wrapped.Compute(
                UserId,
                from?.UtcDateTime ?? DateTime.MinValue,
                to?.UtcDateTime ?? DateTime.UtcNow,
                TimeSpan.FromMinutes(utcOffsetMinutes));
        }
        catch (InvalidOperationException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status404NotFound);
        }
        catch (Microsoft.Data.Sqlite.SqliteException e)
        {
            _logger.LogError(e, "Couldn't read the Playback Reporting history");
            return Problem("Couldn't read the Playback Reporting history" + (IsAdmin ? ": " + e.Message : string.Empty), statusCode: StatusCodes.Status500InternalServerError);
        }
    }

    /// <summary>
    /// Queues a download of a YouTube Music track (a result of <see cref="Search"/>) into the music library, or with
    /// <see cref="YouTubeSongDto.AsVideo"/> of the video into a music video library.
    /// </summary>
    [HttpPost("Downloads")]
    [ProducesResponseType(StatusCodes.Status202Accepted)]
    public ActionResult<DownloadJobDto> RequestDownload([FromBody] YouTubeSongDto song)
    {
        if (!MayDownload())
        {
            return Problem("Only administrators may download into the library (see the Voidcast plugin settings)", statusCode: StatusCodes.Status403Forbidden);
        }

        try
        {
            var job = _downloads.Enqueue(song, UserId);
            return AcceptedAtAction(nameof(GetDownload), new { id = job.Id }, Visible(job));
        }
        catch (ArgumentException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status400BadRequest);
        }
        catch (InvalidOperationException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status503ServiceUnavailable);
        }
    }

    /// <summary>
    /// Returns those of the given video ids that are already in the library as tracks (Jellyfin keeps their YouTube
    /// Music id, see <see cref="YouTubeMusicId"/>), or just got downloaded and aren't scanned yet.
    /// </summary>
    [HttpPost("YouTube/Downloaded")]
    public ActionResult<IReadOnlyList<string>> GetDownloaded([FromBody] List<string> videoIds) =>
        Ok(_downloads.FindDownloaded(videoIds.Where(YtDlpService.IsValidVideoId).Take(500), UserId).Select(track => track.VideoId).ToList());

    /// <summary>
    /// Like <see cref="GetDownloaded"/>, with codec and bitrate of the downloaded files; with
    /// <paramref name="includeVideos"/> also those in the library as music videos (see <see cref="DownloadedTrack.IsVideo"/>).
    /// </summary>
    [HttpPost("YouTube/Downloaded/Details")]
    public ActionResult<IReadOnlyList<DownloadedTrack>> GetDownloadedDetails([FromBody] List<string> videoIds, [FromQuery] bool includeVideos) =>
        Ok(_downloads.FindDownloaded(videoIds.Where(YtDlpService.IsValidVideoId).Take(500), UserId, includeVideos));

    /// <summary>Returns those of the given album ids whose tracks are all in the library.</summary>
    [HttpPost("YouTube/Albums/Downloaded")]
    public async Task<ActionResult<IReadOnlyList<string>>> GetDownloadedAlbums([FromBody] List<string> albumIds, CancellationToken cancellationToken) =>
        Ok(await _downloads.FindDownloadedAlbumsAsync(albumIds.Where(YouTubeMusicClient.IsValidAlbumId).Take(200), UserId, cancellationToken).ConfigureAwait(false));

    /// <summary>
    /// Adds YouTube Music tracks to a playlist of the user, in the given order. Tracks that aren't in the library are
    /// downloaded first; they are added once the library scan found them, in the background. Returns the progress.
    /// </summary>
    [HttpPost("YouTube/Playlists/{playlistId}/Items")]
    [ProducesResponseType(StatusCodes.Status202Accepted)]
    public ActionResult<PlaylistAdditionDto> AddToPlaylist([FromRoute] Guid playlistId, [FromBody] List<YouTubeSongDto> songs)
    {
        if (songs.Count is 0 or > 500)
        {
            return Problem("Between 1 and 500 tracks can be added at once", statusCode: StatusCodes.Status400BadRequest);
        }

        var playlist = _playlistManager.GetPlaylistForUser(playlistId, UserId);
        if (playlist == null)
        {
            return NotFound();
        }

        if (playlist.OwnerUserId != UserId && !playlist.Shares.Any(share => share.UserId == UserId && share.CanEdit))
        {
            return Problem("You may not edit this playlist", statusCode: StatusCodes.Status403Forbidden);
        }

        try
        {
            var addition = _downloads.AddToPlaylist(playlist, songs, UserId, MayDownload());
            return AcceptedAtAction(nameof(GetPlaylistAddition), new { id = addition.Id }, Visible(addition));
        }
        catch (UnauthorizedAccessException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status403Forbidden);
        }
        catch (ArgumentException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status400BadRequest);
        }
        catch (InvalidOperationException e)
        {
            return Problem(e.Message, statusCode: StatusCodes.Status503ServiceUnavailable);
        }
    }

    [HttpGet("YouTube/Playlists/Additions")]
    public ActionResult<IReadOnlyList<PlaylistAdditionDto>> GetPlaylistAdditions() => Ok(_downloads.GetAdditions(UserId).Select(Visible).ToList());

    [HttpGet("YouTube/Playlists/Additions/{id}")]
    public ActionResult<PlaylistAdditionDto> GetPlaylistAddition([FromRoute] Guid id) =>
        _downloads.GetAddition(id, UserId) is { } addition ? Visible(addition) : NotFound();

    [HttpGet("Downloads")]
    public ActionResult<IReadOnlyList<DownloadJobDto>> GetDownloads() => Ok(_downloads.GetJobs(UserId).Select(Visible).ToList());

    [HttpGet("Downloads/{id}")]
    public ActionResult<DownloadJobDto> GetDownload([FromRoute] Guid id) =>
        _downloads.GetJob(id, UserId) is { } job ? Visible(job) : NotFound();

    /// <summary>Codec and bitrate of the stream a download would get (YouTube's search results don't say).</summary>
    [HttpGet("YouTube/{videoId}/StreamInfo")]
    [ProducesResponseType(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status204NoContent)]
    public async Task<ActionResult<AudioStreamInfo>> GetStreamInfo([FromRoute] string videoId, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var info = await _ytDlp.GetAudioStreamInfoAsync(videoId, cancellationToken).ConfigureAwait(false);
            return info != null ? info : NoContent();
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            // The client lost interest, e.g. the search results scrolled out of view
            return NoContent();
        }
        catch (IOException e)
        {
            // Only informational, clients just don't show codec and bitrate
            _logger.LogWarning("No stream info for {VideoId}: {Message}", videoId, e.Message);
            return NoContent();
        }
    }

    /// <summary>
    /// Audio of a YouTube Music track for clients that can't run yt-dlp themselves. <paramref name="format"/>
    /// "mp3" converts it for players without Opus/AAC support; otherwise the original stream is served.
    /// </summary>
    [HttpGet("YouTube/{videoId}/Audio")]
    public async Task<ActionResult> GetAudio([FromRoute] string videoId, [FromQuery] string? format, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var path = await _ytDlp.GetPlaybackFileAsync(videoId, format == "mp3", UserId, cancellationToken).ConfigureAwait(false);
            return PhysicalFile(path, ContentTypeOf(path), enableRangeProcessing: true);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            // The client skipped the track before it was ready
            return new EmptyResult();
        }
        catch (IOException e)
        {
            _logger.LogWarning(e, "Could not get the audio of {VideoId}", videoId);
            return Problem(ErrorMessage(e), statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>
    /// A YouTube video with picture and sound (MP4) in the highest resolution up to <paramref name="maxHeight"/>
    /// (default 1080), see <see cref="GetVideoHeights"/>.
    /// </summary>
    [HttpGet("YouTube/{videoId}/Video")]
    public async Task<ActionResult> GetVideo([FromRoute] string videoId, [FromQuery] int? maxHeight, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var path = await _ytDlp.GetVideoFileAsync(videoId, maxHeight ?? 1080, UserId, cancellationToken).ConfigureAwait(false);
            return PhysicalFile(path, Path.GetExtension(path) == ".webm" ? "video/webm" : "video/mp4", enableRangeProcessing: true);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            return new EmptyResult();
        }
        catch (IOException e)
        {
            _logger.LogWarning(e, "Could not get the video {VideoId}", videoId);
            return Problem(ErrorMessage(e), statusCode: StatusCodes.Status502BadGateway);
        }
    }

    /// <summary>Codecs and bitrates of the video and audio streams <see cref="GetVideo"/> serves for these arguments.</summary>
    [HttpGet("YouTube/{videoId}/VideoInfo")]
    [ProducesResponseType(StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status204NoContent)]
    public async Task<ActionResult<VideoStreamInfo>> GetVideoInfo([FromRoute] string videoId, [FromQuery] int? maxHeight, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            var info = await _ytDlp.GetVideoStreamInfoAsync(videoId, maxHeight ?? 1080, cancellationToken).ConfigureAwait(false);
            return info != null ? info : NoContent();
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            return NoContent();
        }
        catch (IOException e)
        {
            // Only informational
            _logger.LogWarning("No video info for {VideoId}: {Message}", videoId, e.Message);
            return NoContent();
        }
    }

    /// <summary>The video heights (e.g. 1080) a YouTube video is available in, highest first.</summary>
    [HttpGet("YouTube/{videoId}/VideoHeights")]
    public async Task<ActionResult<IReadOnlyList<int>>> GetVideoHeights([FromRoute] string videoId, CancellationToken cancellationToken)
    {
        if (!YtDlpService.IsValidVideoId(videoId))
        {
            return BadRequest();
        }

        try
        {
            return Ok(await _ytDlp.GetVideoHeightsAsync(videoId, cancellationToken).ConfigureAwait(false));
        }
        catch (IOException e)
        {
            _logger.LogWarning(e, "Could not get the video heights of {VideoId}", videoId);
            return Problem(ErrorMessage(e), statusCode: StatusCodes.Status502BadGateway);
        }
    }

    private Guid UserId =>
        Guid.TryParse(User.FindFirstValue("Jellyfin-UserId"), out var id) ? id : Guid.Empty;

    private bool IsAdmin => User.IsInRole("Administrator");

    private bool MayDownload() => IsAdmin || Plugin.Instance!.Configuration.AllowNonAdminDownloads;

    /// <summary>The message of <paramref name="e"/>, without details of the server unless the user is an administrator.</summary>
    private string ErrorMessage(Exception e) =>
        IsAdmin ? e.Message : e.PublicMessage("That didn't work, an administrator finds why in the server's log");

    private DownloadJobDto Visible(DownloadJobDto job) => IsAdmin ? job : job.WithoutServerDetails();

    private PlaylistAdditionDto Visible(PlaylistAdditionDto addition) => IsAdmin ? addition : addition.WithoutServerDetails();

    private static string ContentTypeOf(string path) => Path.GetExtension(path).ToLowerInvariant() switch
    {
        ".opus" or ".ogg" or ".oga" => "audio/ogg",
        ".m4a" or ".mp4" => "audio/mp4",
        ".webm" => "audio/webm",
        ".mp3" => "audio/mpeg",
        _ => "application/octet-stream",
    };
}
