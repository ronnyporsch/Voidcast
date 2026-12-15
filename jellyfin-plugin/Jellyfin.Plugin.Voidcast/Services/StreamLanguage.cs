using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;

namespace Jellyfin.Plugin.Voidcast.Services;

/// <summary>
/// Sets the language of the audio in downloaded files, which Jellyfin shows for the audio stream. YouTube's streams
/// all claim English, whatever is sung.
/// </summary>
public static class StreamLanguage
{
    /// <summary>ISO 639-2 for "undetermined".</summary>
    public const string Undetermined = "und";

    /// <summary>
    /// The ISO 639-2 code of <paramref name="youTubeLanguage"/> (what yt-dlp reports, e.g. <c>de</c> or <c>de-DE</c>;
    /// <c>NA</c> if YouTube doesn't know it), looked up with <paramref name="threeLetterCode"/>, which takes an
    /// ISO 639-1 code; <see cref="Undetermined"/> if unknown.
    /// </summary>
    public static string ToIso6392(string? youTubeLanguage, Func<string, string?> threeLetterCode)
    {
        var primary = youTubeLanguage?.Trim().Split('-', '_')[0].ToLowerInvariant();
        if (string.IsNullOrEmpty(primary) || primary == "na")
        {
            return Undetermined;
        }

        // Codes of three letters already are ISO 639-2 (or 639-3, which media containers take as well)
        var code = (primary.Length == 3 ? primary : threeLetterCode(primary))?.ToLowerInvariant();
        return code is { Length: 3 } && code.All(c => c is >= 'a' and <= 'z') ? code : Undetermined;
    }

    /// <summary>
    /// Sets the language of the audio of the file at <paramref name="path"/> to <paramref name="code"/> (ISO 639-2):
    /// as LANGUAGE comment of Ogg (Opus, Vorbis) files, in the track header of MP4 (M4A) files. Leaves other files
    /// alone. Returns whether it set it.
    /// </summary>
    public static bool Write(string path, string code)
    {
        switch (Path.GetExtension(path).ToLowerInvariant())
        {
            case ".opus" or ".ogg" or ".oga":
                using (var file = TagLib.File.Create(path))
                {
                    if (file.GetTag(TagLib.TagTypes.Xiph, true) is not TagLib.Ogg.XiphComment comment)
                    {
                        return false;
                    }

                    comment.SetField("LANGUAGE", code);
                    file.Save();
                    return true;
                }

            case ".mp4" or ".m4a" or ".m4v":
                using (var stream = new FileStream(path, FileMode.Open, FileAccess.ReadWrite))
                {
                    return SetMp4AudioLanguage(stream, code);
                }

            default:
                return false;
        }
    }

    /// <summary>
    /// Sets the language in the media header box (<c>moov/trak/mdia/mdhd</c>) of each sound track of the MP4 data in
    /// <paramref name="stream"/>, in place. Returns whether there was one.
    /// </summary>
    public static bool SetMp4AudioLanguage(Stream stream, string code)
    {
        if (code.Length != 3 || !code.All(c => c is >= 'a' and <= 'z'))
        {
            throw new ArgumentException("Not an ISO 639-2 code", nameof(code));
        }

        // Three letters of five bits each, as their offset from 0x60
        var packed = (ushort)(((code[0] - 0x60) << 10) | ((code[1] - 0x60) << 5) | (code[2] - 0x60));
        var found = false;
        foreach (var moov in Boxes(stream, 0, stream.Length).Where(b => b.Type == "moov"))
        {
            foreach (var trak in Boxes(stream, moov.ContentStart, moov.End).Where(b => b.Type == "trak"))
            {
                foreach (var mdia in Boxes(stream, trak.ContentStart, trak.End).Where(b => b.Type == "mdia"))
                {
                    var children = Boxes(stream, mdia.ContentStart, mdia.End).ToList();
                    var hdlr = children.FirstOrDefault(b => b.Type == "hdlr");
                    var mdhd = children.FirstOrDefault(b => b.Type == "mdhd");
                    // hdlr: version and flags, pre_defined, then the handler type
                    if (hdlr == null || mdhd == null || ReadType(stream, hdlr.ContentStart + 8) != "soun")
                    {
                        continue;
                    }

                    // mdhd: version and flags, then creation and modification time, time scale and duration (64 bits
                    // each but the time scale in version 1, 32 bits in version 0), then the language
                    stream.Position = mdhd.ContentStart;
                    var version = stream.ReadByte();
                    var offset = mdhd.ContentStart + 4 + (version == 1 ? 28 : 16);
                    if (offset + 2 > mdhd.End)
                    {
                        continue;
                    }

                    stream.Position = offset;
                    stream.Write([(byte)(packed >> 8), (byte)packed]);
                    found = true;
                }
            }
        }

        return found;
    }

    private sealed record Box(string Type, long ContentStart, long End);

    /// <summary>The boxes from <paramref name="start"/> to <paramref name="end"/> of <paramref name="stream"/>.</summary>
    private static IEnumerable<Box> Boxes(Stream stream, long start, long end)
    {
        var header = new byte[16];
        var position = start;
        while (position + 8 <= end)
        {
            stream.Position = position;
            stream.ReadExactly(header, 0, 8);
            long size = (uint)((header[0] << 24) | (header[1] << 16) | (header[2] << 8) | header[3]);
            var type = Encoding.ASCII.GetString(header, 4, 4);
            var headerSize = 8;
            if (size == 1)
            {
                // A 64-bit size follows
                if (position + 16 > end)
                {
                    yield break;
                }

                stream.ReadExactly(header, 8, 8);
                size = 0;
                for (var i = 8; i < 16; i++)
                {
                    size = (size << 8) | header[i];
                }

                headerSize = 16;
            }
            else if (size == 0)
            {
                // Up to the end
                size = end - position;
            }

            if (size < headerSize || position + size > end)
            {
                yield break;
            }

            yield return new Box(type, position + headerSize, position + size);
            position += size;
        }
    }

    private static string ReadType(Stream stream, long position)
    {
        var bytes = new byte[4];
        stream.Position = position;
        return stream.Read(bytes, 0, 4) == 4 ? Encoding.ASCII.GetString(bytes) : string.Empty;
    }
}
