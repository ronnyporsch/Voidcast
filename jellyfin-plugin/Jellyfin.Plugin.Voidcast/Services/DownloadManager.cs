using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Plugin.Voidcast.Api;
using MediaBrowser.Common.Net;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Playlists;
using MediaBrowser.Controller.Providers;
using MediaBrowser.Model.Globalization;
using MediaBrowser.Model.IO;
using MediaBrowser.Model.Tasks;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Voidcast.Services;

/// <summary>
/// Queues downloads requested by clients, writes tagged files into the music library and has Jellyfin scan their folder.
/// Also adds tracks to playlists once they are in the library.
/// </summary>
public partial class DownloadManager
{
    private const int MaxRetainedJobs = 200;
    private const int MaxRetainedAdditions = 50;
    private const int MaxTextLength = 500;
    private const int MaxArtists = 50;
    /// <summary>Why a download failed, for users who may not see the details of the server.</summary>
    private const string FailedPublicMessage = "The download failed, an administrator finds why in the server's log";

    /// <summary>The highest resolution (height in pixels) videos get downloaded in if the client doesn't tell one.</summary>
    public const int DefaultVideoMaxHeight = 1080;
    /// <summary>Downloads a user can have waiting or running; more would only pile up in memory.</summary>
    private const int MaxPendingJobsPerUser = 1000;
    /// <summary>A download that takes longer hangs, and would keep others from starting forever.</summary>
    private static readonly TimeSpan DownloadTimeout = TimeSpan.FromMinutes(30);
    private static readonly TimeSpan ImportTimeout = TimeSpan.FromMinutes(3);
    /// <summary>How long a track to add to a playlist may take to show up in the library (large libraries scan slowly).</summary>
    private static readonly TimeSpan PlaylistImportTimeout = TimeSpan.FromMinutes(30);
    /// <summary>
    /// How often to look whether a file waited for is in the library, in case its item's path is written differently and
    /// the waiting misses it being added (see <see cref="WaitForItemAsync"/>).
    /// </summary>
    private static readonly TimeSpan ItemCheckInterval = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan AlbumTracksLifetime = TimeSpan.FromDays(1);
    /// <summary>Covers are a few hundred kilobytes; what's bigger isn't one.</summary>
    private const int MaxCoverBytes = 10 * 1024 * 1024;

    private readonly ILogger<DownloadManager> _logger;
    private readonly YtDlpService _ytDlp;
    private readonly YouTubeMusicClient _youTubeMusic;
    private readonly ILibraryManager _libraryManager;
    private readonly ITaskManager _taskManager;
    private readonly IPlaylistManager _playlistManager;
    private readonly IHttpClientFactory _httpClientFactory;
    private readonly DownloadedTracks _downloaded;
    private readonly ConcurrentDictionary<Guid, Job> _jobs = new();
    private readonly ConcurrentDictionary<Guid, Addition> _additions = new();
    private readonly SemaphoreSlim _slots;
    /// <summary>Video ids of album tracks, by album id; albums rarely change, so look each up at most daily.</summary>
    private readonly ConcurrentDictionary<string, (DateTime Fetched, IReadOnlyList<string> VideoIds)> _albumTracks = new();
    private readonly SemaphoreSlim _albumLookups = new(4, 4);
    /// <summary>Held while a download picks its file name and moves there, so two can't pick the same.</summary>
    private readonly object _targetLock = new();
    private readonly ILocalizationManager _localization;
    private readonly IProviderManager _providerManager;
    private readonly IFileSystem _fileSystem;
    /// <summary>Paths of files waited for to show up in the library, by waiter, see <see cref="WaitForItemAsync"/>.</summary>
    private readonly ConcurrentDictionary<Guid, (string Path, TaskCompletionSource<Guid> Added)> _itemWaiters = new();

    public DownloadManager(
        ILogger<DownloadManager> logger,
        YtDlpService ytDlp,
        YouTubeMusicClient youTubeMusic,
        ILibraryManager libraryManager,
        ITaskManager taskManager,
        IPlaylistManager playlistManager,
        IHttpClientFactory httpClientFactory,
        DownloadedTracks downloaded,
        ILocalizationManager localization,
        IProviderManager providerManager,
        IFileSystem fileSystem)
    {
        _providerManager = providerManager;
        _fileSystem = fileSystem;
        _localization = localization;
        _logger = logger;
        _ytDlp = ytDlp;
        _youTubeMusic = youTubeMusic;
        _libraryManager = libraryManager;
        _taskManager = taskManager;
        _playlistManager = playlistManager;
        _httpClientFactory = httpClientFactory;
        _downloaded = downloaded;
        _libraryManager.ItemAdded += OnItemAdded;
        var slots = Math.Clamp(Plugin.Instance?.Configuration.MaxConcurrentDownloads ?? 2, 1, 8);
        _slots = new SemaphoreSlim(slots, slots);
    }

    /// <summary>Returns the folder downloads go to: the configured one or the first folder of the first music library.</summary>
    public string? GetDownloadDirectory()
    {
        var configured = Plugin.Instance?.Configuration.DownloadDirectory.Trim();
        if (!string.IsNullOrEmpty(configured))
        {
            return configured;
        }

        return _libraryManager.GetVirtualFolders()
            .Where(folder => folder.CollectionType?.ToString() == "music")
            .SelectMany(folder => folder.Locations)
            .FirstOrDefault();
    }

    /// <summary>Returns the libraries music videos can be downloaded into: those of type music videos with a folder.</summary>
    public IReadOnlyList<MusicVideoLibraryDto> GetMusicVideoLibraries() =>
        MusicVideoFolders().Select(folder => new MusicVideoLibraryDto { Id = folder.Id, Name = folder.Name }).ToList();

    private IEnumerable<(string Id, string Name, string Location)> MusicVideoFolders() =>
        _libraryManager.GetVirtualFolders()
            .Where(folder => folder.CollectionType?.ToString() == "musicvideos" && folder.Locations.Length > 0 && !string.IsNullOrEmpty(folder.ItemId))
            .Select(folder => (Id: folder.ItemId, folder.Name, Location: folder.Locations[0]));

    /// <summary>
    /// Returns the folder to download a music video into: the first folder of the music video library
    /// <paramref name="libraryId"/>, or of the first one if null.
    /// </summary>
    private string GetVideoDirectory(string? libraryId)
    {
        var folders = MusicVideoFolders().ToList();
        if (string.IsNullOrEmpty(libraryId))
        {
            return folders.Count > 0 ? folders[0].Location : throw new InvalidOperationException("The server has no music video library");
        }

        var match = folders.FirstOrDefault(folder => string.Equals(folder.Id, libraryId, StringComparison.OrdinalIgnoreCase));
        return match.Location ?? throw new ArgumentException("No music video library with that id");
    }

    public DownloadJobDto Enqueue(YouTubeSongDto song, Guid userId) => EnqueueJob(song, userId).Dto;

    private Job EnqueueJob(YouTubeSongDto song, Guid userId)
    {
        ValidateSong(song);
        var targetDir = song.AsVideo
            ? GetVideoDirectory(song.VideoLibraryId)
            : GetDownloadDirectory() ?? throw new InvalidOperationException("No download folder configured and no music library found");

        // Requesting the same track again while it's being downloaded just returns the running job
        var running = _jobs.Values.FirstOrDefault(job =>
            job.UserId == userId && job.Dto.VideoId == song.VideoId && job.Dto.AsVideo == song.AsVideo
            && job.Dto.State is DownloadState.Queued or DownloadState.Downloading or DownloadState.Importing);
        if (running != null)
        {
            return running;
        }

        if (_jobs.Values.Count(job => job.UserId == userId && job.Dto.State is DownloadState.Queued or DownloadState.Downloading) >= MaxPendingJobsPerUser)
        {
            throw new InvalidOperationException("Too many downloads are waiting, try again once some have finished");
        }

        var dto = new DownloadJobDto
        {
            Id = Guid.NewGuid(),
            VideoId = song.VideoId,
            Title = song.Title,
            AsVideo = song.AsVideo,
            State = DownloadState.Queued,
            CreatedAt = DateTime.UtcNow,
        };
        var newJob = new Job(dto, userId, new TaskCompletionSource<Guid?>(TaskCreationOptions.RunContinuationsAsynchronously));
        _jobs[dto.Id] = newJob;
        PruneJobs();
        _ = Task.Run(() => ProcessAsync(newJob, song, targetDir));
        return newJob;
    }

    private static void ValidateSong(YouTubeSongDto song)
    {
        if (!YtDlpService.IsValidVideoId(song.VideoId))
        {
            throw new ArgumentException("Invalid YouTube video id");
        }

        if (string.IsNullOrWhiteSpace(song.Title))
        {
            throw new ArgumentException("A title is required");
        }

        if (song.AsVideo)
        {
            // Videos are always downloaded whole
            song.StartTime = null;
            song.EndTime = null;
        }

        if (song.StartTime < 0 || song.EndTime <= (song.StartTime ?? 0))
        {
            throw new ArgumentException("The end must be after the start");
        }

        if (song.Year is < 1 or > 9999)
        {
            throw new ArgumentException("Invalid year");
        }

        if (song.VideoMaxHeight is < 144 or > 4320)
        {
            throw new ArgumentException("The resolution must be between 144 and 4320");
        }

        if (song.VideoLibraryId is { Length: > MaxTextLength })
        {
            throw new ArgumentException("Invalid library id");
        }

        // They end up in tags and file names
        var texts = new[] { song.Title, song.Artist, song.Album, song.Genre }
            .Concat((song.Artists ?? []).Select(artist => artist?.Name))
            .Concat(song.AlbumArtists ?? []);
        if (song.Artists is { Count: > MaxArtists } || song.AlbumArtists is { Count: > MaxArtists }
            || texts.Any(text => text is { Length: > MaxTextLength }))
        {
            throw new ArgumentException("The track's details are too long");
        }
    }

    /// <summary>
    /// Adds <paramref name="songs"/> to <paramref name="playlist"/> in the given order, downloading those that aren't
    /// in the library yet; tracks already in the playlist are skipped. Runs in the background, also if the client goes
    /// away. <paramref name="mayDownload"/> tells whether the user may download tracks that aren't in the library.
    /// </summary>
    public PlaylistAdditionDto AddToPlaylist(Playlist playlist, IReadOnlyList<YouTubeSongDto> songs, Guid userId, bool mayDownload)
    {
        foreach (var song in songs)
        {
            // Playlists get tracks
            song.AsVideo = false;
            ValidateSong(song);
        }

        var paths = songs.Select(song => _downloaded.FindPath(song.VideoId, userId)).ToList();
        if (!mayDownload && paths.Any(path => path == null))
        {
            throw new UnauthorizedAccessException("Only administrators may download into the library (see the Voidcast plugin settings)");
        }

        var entries = songs.Select((song, i) => new AdditionEntry(song, paths[i], paths[i] == null ? EnqueueJob(song, userId) : null)).ToList();
        var dto = new PlaylistAdditionDto
        {
            Id = Guid.NewGuid(),
            PlaylistId = playlist.Id.ToString("N"),
            PlaylistName = playlist.Name,
            Total = songs.Count,
            Jobs = entries.Select(entry => entry.Job?.Dto).OfType<DownloadJobDto>().ToList(),
            CreatedAt = DateTime.UtcNow,
        };
        var addition = new Addition(dto, userId);
        _additions[dto.Id] = addition;
        PruneAdditions();
        _ = Task.Run(() => ProcessAdditionAsync(addition, playlist.Id, entries));
        return dto;
    }

    public PlaylistAdditionDto? GetAddition(Guid id, Guid userId) =>
        _additions.TryGetValue(id, out var addition) && addition.UserId == userId ? addition.Dto : null;

    public IReadOnlyList<PlaylistAdditionDto> GetAdditions(Guid userId) =>
        _additions.Values.Where(addition => addition.UserId == userId).Select(addition => addition.Dto).OrderByDescending(dto => dto.CreatedAt).ToList();

    /// <summary>Adds the tracks one after another, so the playlist gets them in the requested order however downloads finish.</summary>
    private async Task ProcessAdditionAsync(Addition addition, Guid playlistId, IReadOnlyList<AdditionEntry> entries)
    {
        var dto = addition.Dto;
        foreach (var entry in entries)
        {
            try
            {
                var itemId = await GetLibraryItemAsync(entry).ConfigureAwait(false)
                    ?? throw new InvalidOperationException("It didn't show up in the library, the library scan may still be running").Public();
                // Re-read every time: the playlist may have been edited while the downloads ran
                var playlist = _libraryManager.GetItemById(playlistId) as Playlist
                    ?? throw new InvalidOperationException("The playlist was deleted").Public();
                if (playlist.GetManageableItems().Any(item => item.Item2?.Id == itemId))
                {
                    dto.AlreadyInPlaylist++;
                    continue;
                }

                await _playlistManager.AddItemToPlaylistAsync(playlistId, [itemId], null, addition.UserId).ConfigureAwait(false);
                dto.Added++;
            }
            catch (Exception e)
            {
                _logger.LogWarning(e, "Could not add {VideoId} to playlist {PlaylistId}", entry.Song.VideoId, playlistId);
                lock (dto.Failures)
                {
                    dto.Failures.Add(entry.Song.Title + ": " + e.Message);
                    dto.PublicFailures.Add(entry.Song.Title + ": " + e.PublicMessage(FailedPublicMessage));
                }
            }
        }

        dto.Finished = true;
    }

    /// <summary>Returns the library item of the entry's track, waiting for its download and the library scan.</summary>
    private async Task<Guid?> GetLibraryItemAsync(AdditionEntry entry)
    {
        var path = entry.Path;
        if (entry.Job != null)
        {
            var imported = await entry.Job.Imported.Task.ConfigureAwait(false);
            if (imported != null)
            {
                return imported;
            }

            path = entry.Job.Dto.Path;
        }
        else if (_libraryManager.FindByPath(path!, false) is { } item)
        {
            return item.Id;
        }
        else
        {
            // Downloaded, but not scanned yet
            QueueScanOf(path!);
        }

        return path != null ? await WaitForItemAsync(path, PlaylistImportTimeout).ConfigureAwait(false) : null;
    }

    /// <summary>
    /// Returns those of <paramref name="videoIds"/> that are already in the libraries <paramref name="userId"/> can access
    /// (or just got downloaded).
    /// </summary>
    public IReadOnlyList<DownloadedTrack> FindDownloaded(IEnumerable<string> videoIds, Guid userId, bool includeVideos = false) =>
        _downloaded.FindDownloaded(videoIds, userId, includeVideos);

    /// <summary>Returns those of <paramref name="albumIds"/> whose tracks are all in the libraries <paramref name="userId"/> can access.</summary>
    public async Task<IReadOnlyList<string>> FindDownloadedAlbumsAsync(IEnumerable<string> albumIds, Guid userId, CancellationToken cancellationToken)
    {
        var albums = await Task.WhenAll(albumIds.Distinct().Select(async albumId =>
            (Id: albumId, VideoIds: await GetAlbumTracksAsync(albumId, cancellationToken).ConfigureAwait(false)))).ConfigureAwait(false);
        var downloaded = FindDownloaded(albums.SelectMany(album => album.VideoIds), userId).Select(track => track.VideoId).ToHashSet();
        return albums
            .Where(album => album.VideoIds.Count > 0 && album.VideoIds.All(downloaded.Contains))
            .Select(album => album.Id)
            .ToList();
    }

    private async Task<IReadOnlyList<string>> GetAlbumTracksAsync(string albumId, CancellationToken cancellationToken)
    {
        if (_albumTracks.TryGetValue(albumId, out var cached) && DateTime.UtcNow - cached.Fetched < AlbumTracksLifetime)
        {
            return cached.VideoIds;
        }

        // Don't hit YouTube Music with dozens of requests at once when a client opens an artist
        await _albumLookups.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            var album = await GetAlbumAsync(albumId, cancellationToken).ConfigureAwait(false);
            if (album == null)
            {
                return [];
            }

            // Unavailable tracks can't be downloaded, so they don't count
            var videoIds = album.Tracks.Select(track => track.VideoId).OfType<string>().ToList();
            _albumTracks[albumId] = (DateTime.UtcNow, videoIds);
            return videoIds;
        }
        finally
        {
            _albumLookups.Release();
        }
    }

    public DownloadJobDto? GetJob(Guid id, Guid userId) =>
        _jobs.TryGetValue(id, out var job) && job.UserId == userId ? job.Dto : null;

    public IReadOnlyList<DownloadJobDto> GetJobs(Guid userId) =>
        _jobs.Values.Where(job => job.UserId == userId).Select(job => job.Dto).OrderByDescending(dto => dto.CreatedAt).ToList();

    private async Task ProcessAsync(Job job, YouTubeSongDto song, string targetDir)
    {
        try
        {
            await _slots.WaitAsync().ConfigureAwait(false);
            string target;
            try
            {
                job.Dto.State = DownloadState.Downloading;
                using var timeout = new CancellationTokenSource(DownloadTimeout);
                try
                {
                    target = song.AsVideo
                        ? await DownloadVideoAsync(song, targetDir, timeout.Token).ConfigureAwait(false)
                        : await DownloadAsync(song, targetDir, timeout.Token).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    throw new TimeoutException($"The download took longer than {DownloadTimeout.TotalMinutes:0} minutes").Public();
                }
            }
            finally
            {
                _slots.Release();
            }

            job.Dto.Path = target;
            _downloaded.Add(song.VideoId, target, song.AsVideo);
            job.Dto.State = DownloadState.Importing;
            job.Dto.Message = "Saved to " + target + ", scanning library";
            job.Dto.PublicMessage = "Saved, scanning library";
            _logger.LogInformation("Downloaded {VideoId} to {Path}", song.VideoId, target);

            var itemId = await ImportAsync(target).ConfigureAwait(false);
            job.Dto.ItemId = itemId?.ToString("N");
            job.Dto.Message = itemId != null
                ? "Saved to " + target + " and added to the library"
                : "Saved to " + target + ", it will appear once the library scan finishes";
            job.Dto.PublicMessage = itemId != null
                ? "Saved and added to the library"
                : "Saved, it will appear once the library scan finishes";
            if (_ytDlp.CookiesWarning != null)
            {
                job.Dto.Message += ". " + _ytDlp.CookiesWarning;
            }

            job.Dto.State = DownloadState.Completed;
            job.Imported.TrySetResult(itemId);
        }
        catch (Exception e)
        {
            _logger.LogError(e, "Downloading {VideoId} failed", song.VideoId);
            job.Dto.Message = e.Message;
            job.Dto.PublicMessage = e.PublicMessage(FailedPublicMessage);
            job.Dto.State = DownloadState.Failed;
            job.Imported.TrySetException(e);
        }
    }

    /// <summary>
    /// Downloads the track (or the part of it the client asked for) in its original codec (no re-encoding), tags it (with details of its album if it can
    /// be looked up) and moves it to
    /// <c>targetDir/Album Artist/YYYY - Album/NN Title.ext</c> (see <see cref="GetRelativePath"/>). Returns the file path.
    /// </summary>
    private async Task<string> DownloadAsync(YouTubeSongDto song, string targetDir, CancellationToken cancellationToken)
    {
        var workDir = Directory.CreateTempSubdirectory("voidcast-dl").FullName;
        try
        {
            var (audio, language) = await _ytDlp.DownloadAudioAsync(song.VideoId, workDir, null, cancellationToken, song.StartTime, song.EndTime)
                .ConfigureAwait(false);
            var album = await GetAlbumAsync(song.AlbumId, cancellationToken).ConfigureAwait(false);
            var tags = TrackTagsBuilder.Build(song, album);
            // The YouTube Music search thumbnail is the square album cover; the video thumbnail often isn't
            var cover = await DownloadCoverAsync(
                song.ThumbnailUrl != null ? YouTubeMusicClient.ResizeThumbnail(song.ThumbnailUrl, 544) : null,
                cancellationToken).ConfigureAwait(false);

            AudioTagger.Write(audio, tags, cover?.Data, cover?.MimeType);
            WriteLanguage(audio, language);

            var path = Path.Combine(targetDir, GetRelativePath(tags));
            var extension = Path.GetExtension(audio).ToLowerInvariant();
            var directory = Path.GetDirectoryName(path)!;
            // The names are sanitized, but they come from the client's request
            var root = Path.GetFullPath(targetDir).TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
            if (!Path.GetFullPath(path).StartsWith(root, StringComparison.Ordinal))
            {
                throw new ArgumentException("The track's details don't make a path inside the download folder").Public();
            }

            Directory.CreateDirectory(directory);
            // Copy under a non-audio extension first so the library scan never picks up a half-written file
            var partial = Path.Combine(directory, Guid.NewGuid().ToString("N") + ".part");
            try
            {
                File.Copy(audio, partial, true);
                lock (_targetLock)
                {
                    var target = FreeTarget(path, extension, song.VideoId);
                    File.Move(partial, target, true);
                    return target;
                }
            }
            finally
            {
                File.Delete(partial);
            }
        }
        finally
        {
            try
            {
                Directory.Delete(workDir, true);
            }
            catch (IOException e)
            {
                _logger.LogDebug(e, "Could not delete {Dir}", workDir);
            }
        }
    }

    /// <summary>
    /// Sets the language of the audio of <paramref name="path"/> to <paramref name="youTubeLanguage"/> (what YouTube
    /// has for the video), or to undetermined if unknown: YouTube's streams all claim English. Not worth failing the
    /// download for.
    /// </summary>
    private void WriteLanguage(string path, string? youTubeLanguage)
    {
        var code = StreamLanguage.ToIso6392(youTubeLanguage, twoLetter => _localization.FindLanguageInfo(twoLetter)?.ThreeLetterISOLanguageName);
        try
        {
            StreamLanguage.Write(path, code);
        }
        catch (Exception e) when (e is IOException or TagLib.CorruptFileException or TagLib.UnsupportedFormatException)
        {
            _logger.LogWarning(e, "Could not set the audio language of {Path}", path);
        }
    }

    /// <summary>
    /// Downloads the whole video, tags it (with its thumbnail as embedded cover) and moves it to
    /// <c>targetDir/Artist/Title.mp4</c>, next to an NFO file <c>Title.nfo</c> with its details. Returns the video's path.
    /// </summary>
    private async Task<string> DownloadVideoAsync(YouTubeSongDto song, string targetDir, CancellationToken cancellationToken)
    {
        var workDir = Directory.CreateTempSubdirectory("voidcast-dl").FullName;
        try
        {
            var (video, language) = await _ytDlp.DownloadVideoAsync(song.VideoId, workDir, song.VideoMaxHeight ?? DefaultVideoMaxHeight, cancellationToken)
                .ConfigureAwait(false);
            var tags = MusicVideoNfo.BuildTags(song);
            var thumbnail = await DownloadVideoThumbnailAsync(song.VideoId, cancellationToken).ConfigureAwait(false);
            MusicVideoNfo.WriteTags(video, tags, thumbnail?.Data, thumbnail?.MimeType);
            WriteLanguage(video, language);

            var artist = new[] { tags.Artists.FirstOrDefault(), tags.Artist }
                .FirstOrDefault(name => !string.IsNullOrWhiteSpace(name)) ?? "Unknown Artist";
            var path = Path.Combine(targetDir, SanitizeFileName(artist), SanitizeFileName(tags.Title));
            var directory = Path.GetDirectoryName(path)!;
            // The names are sanitized, but they come from the client's request
            var root = Path.GetFullPath(targetDir).TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
            if (!Path.GetFullPath(path).StartsWith(root, StringComparison.Ordinal))
            {
                throw new ArgumentException("The video's details don't make a path inside the library folder").Public();
            }

            Directory.CreateDirectory(directory);
            // Copy under a non-video extension first so the library scan never picks up a half-written file
            var partial = Path.Combine(directory, Guid.NewGuid().ToString("N") + ".part");
            try
            {
                File.Copy(video, partial, true);
                lock (_targetLock)
                {
                    var target = FreeVideoTarget(path, song.VideoId);
                    // Before the video, so the scan that finds the video finds its details too
                    File.WriteAllText(Path.ChangeExtension(target, ".nfo"), MusicVideoNfo.Write(tags));
                    File.Move(partial, target, true);
                    return target;
                }
            }
            finally
            {
                File.Delete(partial);
            }
        }
        finally
        {
            try
            {
                Directory.Delete(workDir, true);
            }
            catch (IOException e)
            {
                _logger.LogDebug(e, "Could not delete {Dir}", workDir);
            }
        }
    }

    /// <summary>Returns the largest 16:9 thumbnail of the video that there is, or null if none could be loaded.</summary>
    private async Task<(byte[] Data, string MimeType)?> DownloadVideoThumbnailAsync(string videoId, CancellationToken cancellationToken)
    {
        // maxresdefault (1280x720) only exists for HD videos; hqdefault (480x360) always, letterboxed to 4:3
        foreach (var name in new[] { "maxresdefault", "sddefault", "hqdefault" })
        {
            var thumbnail = await DownloadCoverAsync($"https://i.ytimg.com/vi/{videoId}/{name}.jpg", cancellationToken, logMissing: false).ConfigureAwait(false);
            // MP4 can only embed JPEG and PNG
            if (thumbnail?.MimeType is "image/jpeg" or "image/png")
            {
                return thumbnail;
            }
        }

        _logger.LogWarning("Found no thumbnail of {VideoId}", videoId);
        return null;
    }

    /// <summary>
    /// Returns the path of the file without extension, following the Picard naming script
    /// <code>
    /// $if2($getmulti(%albumartists%,0),$getmulti(%artists%,0),%artist%)/
    /// $if(%album%,$if(%date%,$left(%date%,4) - ,)%album%/,)
    /// $if($gt(%totaldiscs%,1),CD %discnumber%/,)
    /// $if($and(%album%,%tracknumber%),$num(%tracknumber%,2) ,)
    /// %title%
    /// </code>
    /// The disc folder never applies: YouTube Music albums have no discs.
    /// </summary>
    private static string GetRelativePath(TrackTags tags)
    {
        var artist = new[] { tags.AlbumArtists.FirstOrDefault(), tags.Artists.FirstOrDefault(), tags.Artist }
            .FirstOrDefault(name => !string.IsNullOrWhiteSpace(name)) ?? "Unknown Artist";
        var parts = new List<string> { artist };

        var hasAlbum = !string.IsNullOrWhiteSpace(tags.Album);
        if (hasAlbum)
        {
            parts.Add(tags.Year != null ? $"{tags.Year.Value:0000} - {tags.Album}" : tags.Album!);
        }

        var trackPrefix = hasAlbum && tags.TrackNumber != null
            ? tags.TrackNumber.Value.ToString("00", System.Globalization.CultureInfo.InvariantCulture) + " "
            : string.Empty;
        parts.Add(trackPrefix + tags.Title);

        return Path.Combine(parts.Select(SanitizeFileName).ToArray());
    }

    /// <summary>
    /// Returns <paramref name="path"/> with <paramref name="extension"/>, or with a number before it if that file exists
    /// and isn't an earlier download of <paramref name="videoId"/>: title, artist and album come from the client's
    /// request, which must not replace another track of the library that way.
    /// </summary>
    private string FreeTarget(string path, string extension, string videoId)
    {
        for (var number = 1; ; number++)
        {
            var target = (number == 1 ? path : $"{path} ({number.ToString(System.Globalization.CultureInfo.InvariantCulture)})") + extension;
            if (!File.Exists(target) || _downloaded.IsDownloadOf(target, videoId))
            {
                return target;
            }
        }
    }

    /// <summary>
    /// Returns <paramref name="path"/> with ".mp4", or with a number before it if any file of that name exists (e.g. a
    /// video in another format with its own NFO file) that isn't an earlier download of <paramref name="videoId"/>.
    /// </summary>
    private string FreeVideoTarget(string path, string videoId)
    {
        var directory = Path.GetDirectoryName(path)!;
        for (var number = 1; ; number++)
        {
            var stem = Path.GetFileName(path) + (number == 1 ? string.Empty : $" ({number.ToString(System.Globalization.CultureInfo.InvariantCulture)})");
            var target = Path.Combine(directory, stem + ".mp4");
            var others = Directory.EnumerateFiles(directory)
                .Where(file => string.Equals(Path.GetFileNameWithoutExtension(file), stem, StringComparison.OrdinalIgnoreCase))
                .Where(file => !string.Equals(Path.GetExtension(file), ".nfo", StringComparison.OrdinalIgnoreCase))
                .ToList();
            var free = others.Count == 0
                ? !File.Exists(Path.Combine(directory, stem + ".nfo"))
                // Downloaded before: replaced, NFO file and all
                : others.Count == 1 && others[0] == target && _downloaded.IsDownloadOf(target, videoId);
            if (free)
            {
                return target;
            }
        }
    }

    private async Task<YouTubeAlbum?> GetAlbumAsync(string albumId, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(albumId))
        {
            return null;
        }

        try
        {
            return await _youTubeMusic.GetAlbumAsync(albumId, cancellationToken).ConfigureAwait(false);
        }
        catch (Exception e) when (e is HttpRequestException or System.Text.Json.JsonException)
        {
            // Tag what the search result provides
            _logger.LogWarning(e, "Could not look up album {AlbumId}", albumId);
            return null;
        }
    }

    /// <summary>Returns the image at <paramref name="url"/> and its MIME type, or null if it can't be used as cover.</summary>
    private async Task<(byte[] Data, string MimeType)?> DownloadCoverAsync(string? url, CancellationToken cancellationToken, bool logMissing = true)
    {
        // Only fetch from YouTube's image hosts: the URL is part of the client's request
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)
            || uri.Scheme != Uri.UriSchemeHttps
            || !uri.IsDefaultPort
            || !CoverHostRegex().IsMatch(uri.Host))
        {
            return null;
        }

        try
        {
            var client = _httpClientFactory.CreateClient(NamedClient.Default);
            using var response = await client.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, cancellationToken).ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
            if (response.Content.Headers.ContentLength > MaxCoverBytes)
            {
                _logger.LogWarning("Cover {Url} is too big", url);
                return null;
            }

            // The length isn't always announced
            await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
            using var buffer = new MemoryStream();
            var chunk = new byte[81920];
            int read;
            while ((read = await stream.ReadAsync(chunk, cancellationToken).ConfigureAwait(false)) > 0)
            {
                if (buffer.Length + read > MaxCoverBytes)
                {
                    _logger.LogWarning("Cover {Url} is too big", url);
                    return null;
                }

                buffer.Write(chunk, 0, read);
            }

            var data = buffer.ToArray();
            var mimeType = ImageMimeType(data);
            if (mimeType == null)
            {
                _logger.LogWarning("Cover {Url} is not an image", url);
                return null;
            }

            return (data, mimeType);
        }
        catch (Exception e) when (e is HttpRequestException or IOException)
        {
            if (logMissing || e is not HttpRequestException { StatusCode: System.Net.HttpStatusCode.NotFound })
            {
                _logger.LogWarning(e, "Could not download cover {Url}", url);
            }

            return null;
        }
    }

    /// <summary>The MIME type of an image going by its first bytes, or null if it is none that tags can hold.</summary>
    internal static string? ImageMimeType(ReadOnlySpan<byte> data)
    {
        if (data.StartsWith<byte>([0xFF, 0xD8, 0xFF]))
        {
            return "image/jpeg";
        }

        if (data.StartsWith<byte>([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]))
        {
            return "image/png";
        }

        return data.Length >= 12 && data[..4].SequenceEqual("RIFF"u8) && data[8..12].SequenceEqual("WEBP"u8) ? "image/webp" : null;
    }

    /// <summary>Has Jellyfin scan the track's folder and waits (bounded) for the track to show up. Returns its item id if it did.</summary>
    private Task<Guid?> ImportAsync(string path)
    {
        QueueScanOf(path);
        return WaitForItemAsync(path, ImportTimeout);
    }

    /// <summary>
    /// Has Jellyfin scan the closest folder of the new file at <paramref name="path"/> that is in the library (a new
    /// album's or artist's folder isn't yet), rather than all libraries, which takes long in big ones. Scans all if
    /// the library has none of the folders.
    /// </summary>
    private void QueueScanOf(string path)
    {
        for (var directory = Path.GetDirectoryName(path); !string.IsNullOrEmpty(directory); directory = Path.GetDirectoryName(directory))
        {
            if (_libraryManager.FindByPath(directory, true) is Folder folder)
            {
                // Refreshing a folder looks for new files in it, like "Scan for new and updated files" in the dashboard
                _providerManager.QueueRefresh(folder.Id, new MetadataRefreshOptions(new DirectoryService(_fileSystem)), RefreshPriority.High);
                return;
            }
        }

        QueueLibraryScan();
    }

    private void QueueLibraryScan()
    {
        var scan = _taskManager.ScheduledTasks.FirstOrDefault(task => task.ScheduledTask.Key == "RefreshLibrary");
        if (scan != null)
        {
            // Runs again after the current scan if one is in progress, which may have passed the folder already
            _taskManager.QueueScheduledTask(scan.ScheduledTask, new TaskOptions());
        }
        else
        {
            _ = _libraryManager.ValidateMediaLibrary(new Progress<double>(), CancellationToken.None);
        }
    }

    /// <summary>
    /// Returns the id of the library item of the file at <paramref name="path"/> once the library scan added it, or null
    /// if it didn't within <paramref name="timeout"/>. Waits for Jellyfin to tell it added the item rather than asking
    /// the database over and over; asks every <see cref="ItemCheckInterval"/> only in case that gets missed.
    /// </summary>
    private async Task<Guid?> WaitForItemAsync(string path, TimeSpan timeout)
    {
        var waiter = Guid.NewGuid();
        var added = new TaskCompletionSource<Guid>(TaskCreationOptions.RunContinuationsAsynchronously);
        // Before looking, so it can't get added unnoticed in between
        _itemWaiters[waiter] = (path, added);
        try
        {
            var deadline = DateTime.UtcNow + timeout;
            while (true)
            {
                if (_libraryManager.FindByPath(path, false) is { } item)
                {
                    return item.Id;
                }

                var left = deadline - DateTime.UtcNow;
                if (left <= TimeSpan.Zero)
                {
                    return null;
                }

                try
                {
                    return await added.Task.WaitAsync(left < ItemCheckInterval ? left : ItemCheckInterval).ConfigureAwait(false);
                }
                catch (TimeoutException)
                {
                    // Look again
                }
            }
        }
        finally
        {
            _itemWaiters.TryRemove(waiter, out _);
        }
    }

    /// <summary>Tells those waiting for the item's file that it is in the library now. Runs in the library scan, so it stays quick.</summary>
    private void OnItemAdded(object? sender, ItemChangeEventArgs e)
    {
        if (_itemWaiters.IsEmpty || e.Item?.Path is not { } path)
        {
            return;
        }

        foreach (var (_, waiting) in _itemWaiters)
        {
            if (string.Equals(waiting.Path, path, StringComparison.Ordinal))
            {
                waiting.Added.TrySetResult(e.Item.Id);
            }
        }
    }

    private void PruneJobs()
    {
        foreach (var old in _jobs.Values
                     .Where(job => job.Dto.State is DownloadState.Completed or DownloadState.Failed)
                     .OrderByDescending(job => job.Dto.CreatedAt)
                     .Skip(MaxRetainedJobs))
        {
            _jobs.TryRemove(old.Dto.Id, out _);
        }
    }

    private void PruneAdditions()
    {
        foreach (var old in _additions.Values
                     .Where(addition => addition.Dto.Finished)
                     .OrderByDescending(addition => addition.Dto.CreatedAt)
                     .Skip(MaxRetainedAdditions))
        {
            _additions.TryRemove(old.Dto.Id, out _);
        }
    }

    private static string SanitizeFileName(string name)
    {
        var sanitized = InvalidFileNameChars().Replace(name, "_").Trim().Trim('.');
        if (sanitized.Length > 120)
        {
            sanitized = sanitized[..120];
        }

        return sanitized.Length == 0 ? "Unknown" : sanitized;
    }

    [GeneratedRegex(@"[\\/:*?""<>|\p{Cc}]")]
    private static partial Regex InvalidFileNameChars();

    /// <summary>
    /// The hosts YouTube (Music) serves thumbnails from, e.g. lh3.googleusercontent.com, yt3.ggpht.com and i.ytimg.com.
    /// Not all of googleusercontent.com: other subdomains serve what Google's users uploaded.
    /// </summary>
    [GeneratedRegex(@"^((lh|yt)\d+\.(googleusercontent|ggpht)\.com|i\d*\.ytimg\.com)\z", RegexOptions.IgnoreCase)]
    private static partial Regex CoverHostRegex();

    /// <summary><paramref name="Imported"/> completes with the library item id (null if the scan didn't find it in time).</summary>
    private sealed record Job(DownloadJobDto Dto, Guid UserId, TaskCompletionSource<Guid?> Imported);

    private sealed record Addition(PlaylistAdditionDto Dto, Guid UserId);

    /// <summary>A track to add to a playlist: <paramref name="Path"/> if downloaded before, else its download <paramref name="Job"/>.</summary>
    private sealed record AdditionEntry(YouTubeSongDto Song, string? Path, Job? Job);
}
