using System;

namespace Jellyfin.Plugin.Voidcast.Services;

/// <summary>
/// Error messages may tell details of the server (paths, what yt-dlp printed, database errors), which only
/// administrators get to see. Others get the messages marked here as telling none, or a general one.
/// </summary>
public static class PublicErrors
{
    private const string Key = "Voidcast.PublicMessage";

    /// <summary>Marks the message of <paramref name="exception"/> (or <paramref name="publicMessage"/> instead) as fit for every user.</summary>
    public static T Public<T>(this T exception, string? publicMessage = null)
        where T : Exception
    {
        exception.Data[Key] = publicMessage ?? exception.Message;
        return exception;
    }

    /// <summary>The message of <paramref name="exception"/> every user may see, or <paramref name="fallback"/> if it has none.</summary>
    public static string PublicMessage(this Exception exception, string fallback) =>
        exception.Data[Key] as string ?? fallback;
}
