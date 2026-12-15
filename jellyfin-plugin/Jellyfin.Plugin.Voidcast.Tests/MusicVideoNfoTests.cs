using System.Linq;
using System.Xml.Linq;
using Jellyfin.Plugin.Voidcast.Api;
using Jellyfin.Plugin.Voidcast.Services;
using Xunit;

namespace Jellyfin.Plugin.Voidcast.Tests;

public class MusicVideoNfoTests
{
    private static YouTubeSongDto Video() => new()
    {
        VideoId = "abcdefghijk",
        Title = " Song ",
        Artist = "Main & Guest",
        Artists = [new YouTubeArtistDto { Name = "Main" }, new YouTubeArtistDto { Name = "Guest" }],
        Album = "Album",
        Year = 2026,
        Genre = "Pop",
        Duration = 215,
        AsVideo = true,
    };

    private static XElement Parse(YouTubeSongDto song) => XDocument.Parse(MusicVideoNfo.Write(MusicVideoNfo.BuildTags(song))).Root!;

    [Fact]
    public void WritesAllDetails()
    {
        var root = Parse(Video());

        Assert.Equal("musicvideo", root.Name.LocalName);
        Assert.Equal("Song", root.Element("title")!.Value);
        Assert.Equal(["Main", "Guest"], root.Elements("artist").Select(artist => artist.Value));
        Assert.Equal("Album", root.Element("album")!.Value);
        Assert.Equal("2026", root.Element("year")!.Value);
        Assert.Equal("Pop", root.Element("genre")!.Value);
        // 3:35 in minutes
        Assert.Equal("4", root.Element("runtime")!.Value);
        var id = root.Element("uniqueid")!;
        Assert.Equal(YouTubeMusicId.Key, id.Attribute("type")!.Value);
        Assert.Equal("abcdefghijk", id.Value);
    }

    [Fact]
    public void LeavesOutWhatIsUnknown()
    {
        var song = Video();
        song.Album = " ";
        song.Year = null;
        song.Genre = null;
        song.Duration = 0;

        var root = Parse(song);

        Assert.Null(root.Element("album"));
        Assert.Null(root.Element("year"));
        Assert.Null(root.Element("genre"));
        Assert.Null(root.Element("runtime"));
    }

    [Fact]
    public void FallsBackToTheCreditWithoutArtists()
    {
        var song = Video();
        song.Artists = [];

        Assert.Equal(["Main & Guest"], Parse(song).Elements("artist").Select(artist => artist.Value));
    }

    [Fact]
    public void KeepsSpecialCharactersAndDropsControlCharacters()
    {
        var song = Video();
        song.Title = "<Rock> & \"Roll\" 🎸\u0001";

        Assert.Equal("<Rock> & \"Roll\" 🎸", Parse(song).Element("title")!.Value);
    }
}
