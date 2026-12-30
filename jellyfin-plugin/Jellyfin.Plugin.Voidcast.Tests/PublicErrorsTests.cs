using System;
using System.IO;
using Jellyfin.Plugin.Voidcast.Api;
using Jellyfin.Plugin.Voidcast.Services;
using Xunit;

namespace Jellyfin.Plugin.Voidcast.Tests;

public class PublicErrorsTests
{
    private const string Fallback = "fallback";

    [Fact]
    public void UnmarkedMessagesAreHidden() =>
        Assert.Equal(Fallback, new IOException("Could not find file '/srv/music/a.opus'").PublicMessage(Fallback));

    [Fact]
    public void MarkedMessagesAreShown() =>
        Assert.Equal("The playlist was deleted", new InvalidOperationException("The playlist was deleted").Public().PublicMessage(Fallback));

    [Fact]
    public void MarkedWithOtherMessage()
    {
        var e = new IOException("yt-dlp not found at /opt/yt-dlp").Public("yt-dlp is not installed on the server");
        Assert.Equal("yt-dlp not found at /opt/yt-dlp", e.Message);
        Assert.Equal("yt-dlp is not installed on the server", e.PublicMessage(Fallback));
    }

    [Fact]
    public void YouTubesReasonsAreShown()
    {
        var e = YtDlpService.Failure("WARNING: x\nERROR: [youtube] dQw4w9WgXcQ: Video unavailable\n", 1);
        Assert.Equal("yt-dlp failed: ERROR: [youtube] dQw4w9WgXcQ: Video unavailable", e.Message);
        Assert.Equal(e.Message, e.PublicMessage(Fallback));
    }

    [Fact]
    public void OtherYtDlpErrorsAreHidden()
    {
        var e = YtDlpService.Failure("ERROR: unable to open for writing: [Errno 13] Permission denied: '/var/cache/x'\n", 1);
        Assert.Contains("/var/cache/x", e.Message);
        Assert.DoesNotContain("/var/cache", e.PublicMessage(Fallback));
    }

    [Fact]
    public void JobsWithoutServerDetails()
    {
        var job = new DownloadJobDto { Title = "Song", Message = "Saved to /srv/music/Song.opus", PublicMessage = "Saved", Path = "/srv/music/Song.opus" };
        var addition = new PlaylistAdditionDto { Failures = ["Song: /srv"], PublicFailures = ["Song: failed"], Jobs = [job] };

        var visible = addition.WithoutServerDetails();

        Assert.Equal(["Song: failed"], visible.Failures);
        Assert.Equal("Song", visible.Jobs[0].Title);
        Assert.Equal("Saved", visible.Jobs[0].Message);
        Assert.Null(visible.Jobs[0].Path);
        // The originals stay as they are, for administrators
        Assert.Equal("/srv/music/Song.opus", job.Path);
    }
}
