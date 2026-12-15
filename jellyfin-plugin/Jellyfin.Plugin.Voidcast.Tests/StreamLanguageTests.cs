using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using Jellyfin.Plugin.Voidcast.Services;
using Xunit;

namespace Jellyfin.Plugin.Voidcast.Tests;

public class StreamLanguageTests
{
    private static string? Lookup(string twoLetter) => twoLetter switch
    {
        "de" => "ger",
        "en" => "eng",
        "ro" => "rum",
        _ => null,
    };

    [Theory]
    [InlineData("de", "ger")]
    [InlineData("de-DE", "ger")]
    [InlineData("en-US", "eng")]
    [InlineData("RO", "rum")]
    [InlineData("deu", "deu")]
    [InlineData(null, "und")]
    [InlineData("", "und")]
    [InlineData("NA", "und")]
    [InlineData("xx", "und")]
    [InlineData("toolong", "und")]
    public void MapsYouTubeLanguages(string? youTube, string expected) =>
        Assert.Equal(expected, StreamLanguage.ToIso6392(youTube, Lookup));

    [Fact]
    public void RejectsLookupResultsThatAreNoCode() =>
        Assert.Equal("und", StreamLanguage.ToIso6392("de", _ => "Ger man"));

    private static byte[] Box(string type, params byte[][] content)
    {
        var body = content.SelectMany(b => b).ToArray();
        var size = 8 + body.Length;
        return [(byte)(size >> 24), (byte)(size >> 16), (byte)(size >> 8), (byte)size, .. Encoding.ASCII.GetBytes(type), .. body];
    }

    private static byte[] LargeBox(string type, params byte[][] content)
    {
        var body = content.SelectMany(b => b).ToArray();
        long size = 16 + body.Length;
        var largeSize = Enumerable.Range(0, 8).Select(i => (byte)(size >> (56 - (8 * i)))).ToArray();
        return [0, 0, 0, 1, .. Encoding.ASCII.GetBytes(type), .. largeSize, .. body];
    }

    private static byte[] Hdlr(string handler) => Box("hdlr", [0, 0, 0, 0, 0, 0, 0, 0, .. Encoding.ASCII.GetBytes(handler), .. new byte[12], 0]);

    /// <summary>An mdhd box with the language "eng" (0x15C7).</summary>
    private static byte[] Mdhd(int version) => Box(
        "mdhd",
        [(byte)version, 0, 0, 0, .. new byte[version == 1 ? 28 : 16], 0x15, 0xC7, 0, 0]);

    private static byte[] Track(string handler, int version) =>
        Box("trak", Box("tkhd", new byte[84]), Box("mdia", Mdhd(version), Hdlr(handler)));

    private static string LanguageOf(byte[] file, int track)
    {
        // Finds the n-th mdhd box and decodes its language
        var index = -1;
        for (var i = 0; i <= track; i++)
        {
            index = file.AsSpan(index + 1).IndexOf("mdhd"u8) + index + 1;
        }

        var version = file[index + 4];
        var at = index + 4 + 4 + (version == 1 ? 28 : 16);
        var packed = (file[at] << 8) | file[at + 1];
        return new string([(char)(((packed >> 10) & 31) + 0x60), (char)(((packed >> 5) & 31) + 0x60), (char)((packed & 31) + 0x60)]);
    }

    [Fact]
    public void SetsTheLanguageOfSoundTracksOnly()
    {
        byte[] file = [.. Box("ftyp", "isom"u8.ToArray()), .. Box("moov", Track("vide", 0), Track("soun", 0), Track("soun", 1)), .. Box("mdat", new byte[32])];
        var length = file.Length;
        using var stream = new MemoryStream();
        stream.Write(file);

        Assert.True(StreamLanguage.SetMp4AudioLanguage(stream, "ger"));

        var result = stream.ToArray();
        Assert.Equal(length, result.Length);
        Assert.Equal("eng", LanguageOf(result, 0));
        Assert.Equal("ger", LanguageOf(result, 1));
        Assert.Equal("ger", LanguageOf(result, 2));
    }

    [Fact]
    public void FollowsBoxesWith64BitSizes()
    {
        byte[] file = [.. LargeBox("moov", Track("soun", 0)), .. LargeBox("mdat", new byte[8])];
        using var stream = new MemoryStream();
        stream.Write(file);

        Assert.True(StreamLanguage.SetMp4AudioLanguage(stream, "und"));
        Assert.Equal("und", LanguageOf(stream.ToArray(), 0));
    }

    [Fact]
    public void LeavesFilesWithoutSoundAlone()
    {
        byte[] file = [.. Box("moov", Track("vide", 0))];
        using var stream = new MemoryStream();
        stream.Write(file);

        Assert.False(StreamLanguage.SetMp4AudioLanguage(stream, "ger"));
        Assert.Equal(file, stream.ToArray());
    }

    [Fact]
    public void StopsAtTruncatedBoxes()
    {
        byte[] whole = [.. Box("moov", Track("soun", 0))];
        using var stream = new MemoryStream();
        stream.Write(whole.AsSpan(0, whole.Length - 10));

        Assert.False(StreamLanguage.SetMp4AudioLanguage(stream, "ger"));
    }

    [Fact]
    public void RejectsInvalidCodes() =>
        Assert.Throws<ArgumentException>(() => StreamLanguage.SetMp4AudioLanguage(new MemoryStream(), "GER"));
}
