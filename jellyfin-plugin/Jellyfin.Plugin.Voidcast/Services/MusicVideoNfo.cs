using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Xml;
using System.Xml.Linq;
using Jellyfin.Plugin.Voidcast.Api;
using TagLib;

namespace Jellyfin.Plugin.Voidcast.Services;

/// <summary>Details of a downloaded music video, for its NFO file and the tags of the video file.</summary>
public class MusicVideoTags
{
    public string VideoId { get; set; } = string.Empty;

    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets the artist credit as displayed, e.g. "Daft Punk feat. Pharrell Williams".</summary>
    public string Artist { get; set; } = string.Empty;

    public List<string> Artists { get; set; } = [];

    public string? Album { get; set; }

    public int? Year { get; set; }

    public string? Genre { get; set; }

    /// <summary>Gets or sets the duration in seconds, 0 if unknown.</summary>
    public int Duration { get; set; }
}

/// <summary>
/// Writes the NFO file (Kodi's <c>&lt;musicvideo&gt;</c> format, which Jellyfin reads) and the tags of a downloaded
/// music video.
/// </summary>
public static class MusicVideoNfo
{
    /// <summary>Builds the details of <paramref name="song"/> as the client asked for them.</summary>
    public static MusicVideoTags BuildTags(YouTubeSongDto song)
    {
        var artists = (song.Artists ?? [])
            .Select(artist => artist?.Name?.Trim())
            .Where(name => !string.IsNullOrEmpty(name))
            .Select(name => name!)
            .Distinct()
            .ToList();
        var credit = song.Artist?.Trim() ?? string.Empty;
        if (artists.Count == 0 && credit.Length > 0)
        {
            artists.Add(credit);
        }

        return new MusicVideoTags
        {
            VideoId = song.VideoId,
            Title = song.Title.Trim(),
            Artist = credit.Length > 0 ? credit : string.Join(", ", artists),
            Artists = artists,
            Album = string.IsNullOrWhiteSpace(song.Album) ? null : song.Album.Trim(),
            Year = song.Year is > 0 and < 10000 ? song.Year : null,
            Genre = string.IsNullOrWhiteSpace(song.Genre) ? null : song.Genre.Trim(),
            Duration = Math.Max(song.Duration, 0),
        };
    }

    /// <summary>Returns the NFO document of a music video.</summary>
    public static string Write(MusicVideoTags tags)
    {
        var root = new XElement(
            "musicvideo",
            new XElement("title", tags.Title),
            tags.Artists.Select(artist => new XElement("artist", artist)),
            tags.Album != null ? new XElement("album", tags.Album) : null,
            tags.Year != null ? new XElement("year", tags.Year.Value.ToString(CultureInfo.InvariantCulture)) : null,
            tags.Genre != null ? new XElement("genre", tags.Genre) : null,
            // In minutes
            tags.Duration > 0 ? new XElement("runtime", Math.Max(1, (int)Math.Round(tags.Duration / 60.0)).ToString(CultureInfo.InvariantCulture)) : null,
            new XElement(
                "uniqueid",
                new XAttribute("type", YouTubeMusicId.Key),
                new XAttribute("default", "true"),
                tags.VideoId));
        var settings = new XmlWriterSettings
        {
            Indent = true,
            Encoding = new UTF8Encoding(false),
            // Tag values come from the client: characters XML can't hold must not make the file unreadable
            CheckCharacters = false,
        };
        using var stream = new MemoryStream();
        using (var writer = XmlWriter.Create(stream, settings))
        {
            new XDocument(new XDeclaration("1.0", "utf-8", "yes"), Sanitize(root)).Save(writer);
        }

        return Encoding.UTF8.GetString(stream.ToArray());
    }

    /// <summary>Writes the details into the video file itself, with <paramref name="cover"/> as its embedded cover.</summary>
    public static void WriteTags(string path, MusicVideoTags tags, byte[]? cover, string? coverMimeType)
    {
        using var file = TagLib.File.Create(path, "video/mp4", ReadStyle.Average);
        var tag = file.Tag;
        tag.Title = tags.Title;
        // Each artist, as in the NFO file: Jellyfin adds the artists of the file's tags to those, so the credit
        // ("A & B") would show up as one more artist
        tag.Performers = tags.Artists.ToArray();
        tag.Album = tags.Album;
        tag.Genres = tags.Genre != null ? [tags.Genre] : [];
        tag.Year = (uint)(tags.Year ?? 0);
        // Where YouTubeMusicId reads the video id from; not in the comment, which Jellyfin shows as description
        if (file.GetTag(TagTypes.Apple, true) is TagLib.Mpeg4.AppleTag apple)
        {
            apple.SetDashBox("com.apple.iTunes", YouTubeMusicId.Mp4UrlTag, YouTubeMusicClient.YouTubeWatchUrl(tags.VideoId));
        }
        if (cover != null)
        {
            tag.Pictures =
            [
                new Picture(new ByteVector(cover))
                {
                    Type = PictureType.FrontCover,
                    MimeType = coverMimeType ?? "image/jpeg",
                    Description = "Thumbnail",
                },
            ];
        }

        file.Save();
    }

    /// <summary>Drops the characters XML 1.0 can't hold (control characters) from the text of <paramref name="element"/>.</summary>
    private static XElement Sanitize(XElement element)
    {
        foreach (var text in element.DescendantNodes().OfType<XText>())
        {
            var value = text.Value;
            var kept = new StringBuilder(value.Length);
            for (var i = 0; i < value.Length; i++)
            {
                if (i + 1 < value.Length && XmlConvert.IsXmlSurrogatePair(value[i + 1], value[i]))
                {
                    // E.g. emoji
                    kept.Append(value, i, 2);
                    i++;
                }
                else if (XmlConvert.IsXmlChar(value[i]))
                {
                    kept.Append(value[i]);
                }
            }

            text.Value = kept.ToString();
        }

        return element;
    }
}
