using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Audio;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Providers;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Providers;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Voidcast.Services;

/// <summary>
/// The YouTube Music video id of library tracks, kept by Jellyfin as provider id <see cref="Key"/>. Downloads carry
/// their watch URL in the comment tag, which Jellyfin doesn't store; <see cref="YouTubeMusicIdProvider"/> reads it
/// when Jellyfin scans a file.
/// </summary>
public static partial class YouTubeMusicId
{
    /// <summary>The provider id key, also what clients read from an item's <c>ProviderIds</c>.</summary>
    public const string Key = "YouTubeMusic";

    /// <summary>
    /// The freeform MP4 tag (iTunes "----" atom) music videos carry their YouTube watch URL in: Jellyfin shows the
    /// comment of videos as their description.
    /// </summary>
    internal const string Mp4UrlTag = "YOUTUBE URL";

    /// <summary>What <see cref="Mp4UrlTag"/> was named in test builds, with a YouTube Music URL; still read.</summary>
    private const string LegacyMp4UrlTag = "YOUTUBE MUSIC URL";

    /// <summary>
    /// Returns the video id in the comment tag (or, of an MP4 file, the <see cref="Mp4UrlTag"/> tag) of the file at
    /// <paramref name="path"/>, or null if it has none.
    /// </summary>
    public static string? Read(string path)
    {
        using var file = TagLib.File.Create(path, TagLib.ReadStyle.None);
        var apple = file.GetTag(TagLib.TagTypes.Apple) as TagLib.Mpeg4.AppleTag;
        return VideoIdIn(apple?.GetDashBox("com.apple.iTunes", Mp4UrlTag))
            ?? VideoIdIn(apple?.GetDashBox("com.apple.iTunes", LegacyMp4UrlTag))
            ?? VideoIdIn(file.Tag.Comment);
    }

    private static string? VideoIdIn(string? text) =>
        text != null && WatchUrlRegex().Match(text) is { Success: true } match ? match.Groups[1].Value : null;

    /// <summary>
    /// Sets the provider id of <paramref name="item"/> from the comment tag of its file; with
    /// <paramref name="removeIfMissing"/> removes it if the comment has none.
    /// </summary>
    internal static ItemUpdateType Apply(BaseItem item, ILogger logger, bool removeIfMissing)
    {
        string? videoId;
        try
        {
            videoId = Read(item.Path);
        }
        catch (Exception e)
        {
            logger.LogDebug(e, "Could not read the tags of {Path}", item.Path);
            return ItemUpdateType.None;
        }

        var current = item.GetProviderId(Key);
        if (videoId == current || (videoId == null && !removeIfMissing))
        {
            return ItemUpdateType.None;
        }

        if (videoId == null)
        {
            // The comment got edited
            item.RemoveProviderId(Key);
        }
        else
        {
            item.SetProviderId(Key, videoId);
        }

        return ItemUpdateType.MetadataImport;
    }

    [GeneratedRegex(@"youtube\.com/watch\?(?:.*&)?v=([\w-]{11})")]
    private static partial Regex WatchUrlRegex();
}

/// <summary>
/// Sets <see cref="YouTubeMusicId.Key"/> from the comment tag whenever Jellyfin refreshes a track's metadata (new and
/// changed files on library scans). Forced, so it runs whatever the library's metadata settings.
/// </summary>
public class YouTubeMusicIdProvider : ICustomMetadataProvider<Audio>, IForcedProvider
{
    private readonly ILogger<YouTubeMusicIdProvider> _logger;

    public YouTubeMusicIdProvider(ILogger<YouTubeMusicIdProvider> logger)
    {
        _logger = logger;
    }

    public string Name => "Voidcast YouTube Music id";

    public Task<ItemUpdateType> FetchAsync(Audio item, MetadataRefreshOptions options, CancellationToken cancellationToken) =>
        Task.FromResult(YouTubeMusicId.Apply(item, _logger, true));
}

/// <summary>
/// Sets <see cref="YouTubeMusicId.Key"/> of downloaded music videos from the comment tag of their file, like
/// <see cref="YouTubeMusicIdProvider"/> for tracks. Their NFO file names the id too; this also covers libraries that
/// don't read NFO files.
/// </summary>
public class YouTubeMusicVideoIdProvider : ICustomMetadataProvider<MusicVideo>, IForcedProvider
{
    private readonly ILogger<YouTubeMusicVideoIdProvider> _logger;

    public YouTubeMusicVideoIdProvider(ILogger<YouTubeMusicVideoIdProvider> logger)
    {
        _logger = logger;
    }

    public string Name => "Voidcast YouTube Music video id";

    // Not removed without one: music videos that weren't downloaded may have one from their NFO file
    public Task<ItemUpdateType> FetchAsync(MusicVideo item, MetadataRefreshOptions options, CancellationToken cancellationToken) =>
        Task.FromResult(YouTubeMusicId.Apply(item, _logger, false));
}

/// <summary>Lists the id among a track's external ids in Jellyfin's metadata editor.</summary>
public class YouTubeMusicExternalId : IExternalId
{
    public string ProviderName => "YouTube Music";

    public string Key => YouTubeMusicId.Key;

    public ExternalIdMediaType? Type => ExternalIdMediaType.Track;

    public bool Supports(IHasProviderIds item) => item is Audio or MusicVideo;
}

/// <summary>Links tracks with the id to YouTube Music, e.g. in Jellyfin's web client.</summary>
public class YouTubeMusicExternalUrlProvider : IExternalUrlProvider
{
    public string Name => "YouTube Music";

    public IEnumerable<string> GetExternalUrls(BaseItem item)
    {
        if (item is Audio && item.GetProviderId(YouTubeMusicId.Key) is { } videoId && YtDlpService.IsValidVideoId(videoId))
        {
            yield return YouTubeMusicClient.WatchUrl(videoId);
        }
    }
}

/// <summary>
/// Links music videos with the id to YouTube rather than YouTube Music, which is made for listening. Jellyfin labels
/// a link with the name of its provider, hence one of its own.
/// </summary>
public class YouTubeExternalUrlProvider : IExternalUrlProvider
{
    public string Name => "YouTube";

    public IEnumerable<string> GetExternalUrls(BaseItem item)
    {
        if (item is MusicVideo && item.GetProviderId(YouTubeMusicId.Key) is { } videoId && YtDlpService.IsValidVideoId(videoId))
        {
            yield return YouTubeMusicClient.YouTubeWatchUrl(videoId);
        }
    }
}
