using Jellyfin.Plugin.Voidcast.Services;
using Xunit;

namespace Jellyfin.Plugin.Voidcast.Tests;

public class VideoNotDownloadedReasonTests
{
    [Fact]
    public void LiveStream() =>
        Assert.Equal("Live streams can't be downloaded", YtDlpService.VideoNotDownloadedReason("video-details:True|NA\n"));

    [Fact]
    public void TooLong() =>
        Assert.Equal(
            "The video is 3:25:00 long, videos can be at most 3 hours",
            YtDlpService.VideoNotDownloadedReason("video-details:False|12300.0\n"));

    [Fact]
    public void TooBig() =>
        Assert.Equal(
            "The video would be 6.5 GB, videos can be at most 4 GB: choose a lower resolution in Settings",
            YtDlpService.VideoNotDownloadedReason("video-details:False|3000\nvideo-size:6979321856\n"));

    [Fact]
    public void UnknownSizeStoppedWhileDownloading() =>
        Assert.StartsWith(
            "The download stopped, the video is probably bigger than 4 GB",
            YtDlpService.VideoNotDownloadedReason("video-details:False|3000\nvideo-size:NA\n"));

    [Theory]
    [InlineData("")]
    [InlineData("video-details:False|300\nvideo-size:9214335\n")]
    public void OtherwiseUnknown(string output) =>
        Assert.Equal("yt-dlp did not download the video", YtDlpService.VideoNotDownloadedReason(output));
}
