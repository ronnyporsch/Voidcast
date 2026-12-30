using Jellyfin.Plugin.Voidcast.Services;
using Xunit;

namespace Jellyfin.Plugin.Voidcast.Tests;

public class IdValidationTests
{
    [Theory]
    [InlineData("dQw4w9WgXcQ", true)]
    [InlineData("a-b_c", true)]
    [InlineData("", false)]
    [InlineData("dQw4w9WgXcQ\n", false)]
    [InlineData("dQw4w9WgXcQ\r\n", false)]
    [InlineData("../etc", false)]
    [InlineData("dQw4w9WgXcQ&list=x", false)]
    public void VideoId(string id, bool valid) => Assert.Equal(valid, YtDlpService.IsValidVideoId(id));

    [Theory]
    [InlineData("UCuAXFkgsw1L7xaCfnd5JJOw", true)]
    [InlineData("UCuAXFkgsw1L7xaCfnd5JJOw\n", false)]
    [InlineData("UCuAXFkgsw1L7xaCfnd5JJOé", false)]
    [InlineData("UCshort", false)]
    public void ChannelId(string id, bool valid) => Assert.Equal(valid, YouTubeMusicClient.IsValidChannelId(id));

    [Theory]
    [InlineData("MPREb_BqWdFNp7NC5", true)]
    [InlineData("MPREb_BqWdFNp7NC5\n", false)]
    [InlineData("MPREb_", false)]
    [InlineData("MPREb_é", false)]
    public void AlbumId(string id, bool valid) => Assert.Equal(valid, YouTubeMusicClient.IsValidAlbumId(id));
}
