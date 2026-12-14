package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.data.youtube.DownloadStatus
import de.ronnyporsch.voidcast.data.youtube.YouTubeDownloadRequest
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SearchPlaceholderGray
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.SpotifyWhite

/** Downloads YouTube Music songs and albums into the server's library, e.g. from context menus; null where that isn't possible. */
val LocalYouTubeDownloads = staticCompositionLocalOf<YouTubeService?> { null }

/** Whether the server tags downloads with the album artists the user asks for, see YouTubeCapabilities.albumArtists. */
val LocalYouTubeAlbumArtistsEditable = compositionLocalOf { false }

/**
 * Downloads a YouTube Music song into the server's library and shows the progress. Asks for the tags and the part to
 * download first, prefilled with YouTube Music's, see [YouTubeDownloadDialog], and passes them to [onDownload].
 * [albumArtists] are the ones of the song's album, if known.
 */
@Composable
fun YouTubeDownloadButton(
    song: Song,
    status: DownloadStatus?,
    albumArtists: List<String> = emptyList(),
    onDownload: (YouTubeDownloadRequest) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    when (status) {
        DownloadStatus.InProgress -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = AccentColor, strokeWidth = 2.dp)
        }
        is DownloadStatus.Done, DownloadStatus.InLibrary -> TooltipIconButton(
            onClick = {},
            icon = Icons.Default.CheckCircle,
            contentDescription = if (status is DownloadStatus.Done) "Added to library" else "Already in library",
            tint = AccentColor,
        )
        is DownloadStatus.Failed -> TooltipIconButton(
            onClick = { showDialog = true },
            icon = Icons.Default.ErrorOutline,
            contentDescription = "Download failed, click to retry",
            tint = MaterialTheme.colorScheme.error,
        )
        null -> TooltipIconButton(
            onClick = { showDialog = true },
            icon = Icons.Default.Download,
            contentDescription = "Download to library",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showDialog) {
        YouTubeDownloadDialog(
            song = song,
            albumArtists = albumArtists,
            onDownload = {
                showDialog = false
                onDownload(it)
            },
            onDismiss = { showDialog = false },
        )
    }
}

/**
 * Lets the user correct the tags of [song] (title, artists, album, album artists, genre) and cut off an intro or outro
 * before it gets downloaded. [albumArtists] are the ones of its album, if known; the server looks them up otherwise.
 * [progress] tells e.g. which of several songs this is; [onKeepRest] offers to download the remaining ones of them
 * with YouTube Music's tags.
 */
@Composable
fun YouTubeDownloadDialog(
    song: Song,
    onDownload: (YouTubeDownloadRequest) -> Unit,
    onDismiss: () -> Unit,
    albumArtists: List<String> = emptyList(),
    title: String = "Download to library",
    confirmLabel: String = "Download",
    progress: String? = null,
    onKeepRest: (() -> Unit)? = null,
) {
    var songTitle by remember(song) { mutableStateOf(song.title) }
    var artist by remember(song) { mutableStateOf(song.artist) }
    // One per line, as names may contain commas ("Tyler, The Creator")
    var artists by remember(song) { mutableStateOf(song.artists.joinToString("\n") { it.name }) }
    var album by remember(song) { mutableStateOf(song.album) }
    val albumArtistsEditable = LocalYouTubeAlbumArtistsEditable.current
    var albumArtistsText by remember(song, albumArtists) { mutableStateOf(albumArtists.joinToString("\n")) }
    var genre by remember(song) { mutableStateOf(song.genre.orEmpty()) }
    var start by remember(song) { mutableStateOf(formatCutTime(0)) }
    var end by remember(song) { mutableStateOf(if (song.duration > 0) formatCutTime(song.duration) else "") }
    val startSeconds = parseCutTime(start)
    // Empty: up to the end
    val endSeconds = if (end.isBlank()) null else parseCutTime(end)
    val startValid = startSeconds != null && (song.duration <= 0 || startSeconds < song.duration)
    val endValid = end.isBlank() || (endSeconds != null && endSeconds > (startSeconds ?: 0) &&
        (song.duration <= 0 || endSeconds <= song.duration))
    val valid = songTitle.isNotBlank() && startValid && endValid
    val download = {
        if (valid) {
            val names = parseNames(artists)
            val albumName = album.trim()
            onDownload(
                YouTubeDownloadRequest(
                    song = song.copy(
                        title = songTitle.trim(),
                        artist = artist.trim(),
                        // Keep the artist pages of unchanged artists
                        artists = names.map { name -> song.artists.firstOrNull { it.name == name } ?: Artist(id = "", name = name) },
                        album = albumName,
                        // Without an album the server must not tag it with the one from YouTube Music
                        albumId = if (albumName.isEmpty()) "" else song.albumId,
                        genre = genre.trim().ifEmpty { null },
                    ),
                    startTime = startSeconds?.takeIf { it > 0 },
                    endTime = endSeconds?.takeIf { song.duration <= 0 || it < song.duration },
                    // Unchanged or empty: the server tags the album's (or, without an album, none)
                    albumArtists = parseNames(albumArtistsText)
                        .takeIf { albumArtistsEditable && albumName.isNotEmpty() && it.isNotEmpty() && it != albumArtists },
                )
            )
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title)
                if (progress != null) {
                    Text(progress, style = MaterialTheme.typography.bodyMedium, color = SpotifyLightGray)
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                TagField(
                    value = songTitle,
                    onValueChange = { songTitle = it },
                    label = "Title",
                    singleLine = true,
                    isError = songTitle.isBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                TagField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = "Artist",
                    supportingText = { Text("The credit as displayed, e.g. \"Daft Punk feat. Pharrell Williams\"") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TagField(
                    value = artists,
                    onValueChange = { artists = it },
                    label = "Artists",
                    supportingText = { Text("Each artist on its own line") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                TagField(
                    value = album,
                    onValueChange = { album = it },
                    label = "Album",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (albumArtistsEditable) {
                    AlbumArtistsField(
                        value = albumArtistsText,
                        onValueChange = { albumArtistsText = it },
                        enabled = album.isNotBlank(),
                    )
                }
                TagField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = "Genre",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagField(
                        value = start,
                        onValueChange = { start = it },
                        label = "Start",
                        supportingText = { Text("Cuts off an intro") },
                        singleLine = true,
                        isError = !startValid,
                        modifier = Modifier.weight(1f),
                    )
                    TagField(
                        value = end,
                        onValueChange = { end = it },
                        label = "End",
                        supportingText = { Text("Cuts off an outro") },
                        singleLine = true,
                        isError = !endValid,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = download, enabled = valid, shape = RoundedCornerShape(0.dp)) {
                Text(confirmLabel, color = if (valid) AccentColor else Color.Unspecified)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onKeepRest != null) {
                    TextButton(onClick = onKeepRest) { Text("Keep the rest as is") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * Lets the user change the title and the album artists of the YouTube Music [album] before all its songs get
 * downloaded; [onDownload] gets the title and, if they were changed, the album artists (else null).
 */
@Composable
fun YouTubeAlbumDownloadDialog(album: Album, onDownload: (String, List<String>?) -> Unit, onDismiss: () -> Unit) {
    val albumArtistsEditable = LocalYouTubeAlbumArtistsEditable.current
    val knownArtists = remember(album) { album.artists.map { it.name } }
    var name by remember(album) { mutableStateOf(album.name) }
    var artists by remember(album) { mutableStateOf(knownArtists.joinToString("\n")) }
    val valid = name.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download album to library") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                TagField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Album",
                    singleLine = true,
                    isError = !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (albumArtistsEditable) {
                    AlbumArtistsField(value = artists, onValueChange = { artists = it })
                }
            }
        },
        confirmButton = {
            OutlinedButton(
                onClick = {
                    val names = parseNames(artists)
                    onDownload(name.trim(), names.takeIf { albumArtistsEditable && it.isNotEmpty() && it != knownArtists })
                },
                enabled = valid,
                shape = RoundedCornerShape(0.dp),
            ) {
                Text("Download", color = if (valid) AccentColor else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AlbumArtistsField(value: String, onValueChange: (String) -> Unit, enabled: Boolean = true) {
    TagField(
        value = value,
        onValueChange = onValueChange,
        label = "Album artists",
        supportingText = { Text("Each artist on its own line. Empty: the album's artists on YouTube Music") },
        minLines = 2,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The names in [text], one per line, as names may contain commas ("Tyler, The Creator"). */
private fun parseNames(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/**
 * Asks for the tags of the YouTube Music songs [editor] is about to add to a playlist, see
 * [PlaylistEditor.pendingYouTube]: one song after another, then adds them.
 */
@Composable
fun PendingYouTubeAdditionDialog(editor: PlaylistEditor) {
    val pending = editor.pendingYouTube.collectAsState().value.firstOrNull() ?: return
    val songs = remember(pending) { pending.songs.filter { it.id in pending.songIdsToTag } }
    var index by remember(pending) { mutableStateOf(0) }
    val requests = remember(pending) { mutableListOf<YouTubeDownloadRequest>() }
    val isLast = index >= songs.lastIndex
    YouTubeDownloadDialog(
        song = songs[index],
        title = "Add to \"${pending.playlistName}\"",
        confirmLabel = if (isLast) "Add" else "Next",
        progress = if (songs.size > 1) "Song ${index + 1} of ${songs.size}" else null,
        onDownload = { request ->
            requests += request
            if (isLast) editor.finishYouTube(pending, requests.toList()) else index++
        },
        onKeepRest = if (isLast) null else ({ editor.finishYouTube(pending, requests.toList()) }),
        onDismiss = { editor.finishYouTube(pending, null) },
    )
}

/**
 * Text field of [YouTubeDownloadDialog]. The dialog's text style is grey, which would color the input; the input is
 * white and the label, which stands in for a placeholder while the field is empty, grey.
 */
@Composable
private fun TagField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        label = { Text(label, color = SearchPlaceholderGray) },
        supportingText = supportingText,
        singleLine = singleLine,
        minLines = minLines,
        isError = isError,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = SpotifyWhite),
        modifier = modifier.textFieldFocus(),
    )
}

/** Seconds as "m:ss". */
private fun formatCutTime(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/** "m:ss", "h:mm:ss" or plain seconds; null if it's none of them. */
private fun parseCutTime(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size > 3 || parts.any { it.isEmpty() || it.any { c -> !c.isDigit() } }) return null
    return parts.fold(0) { total, part -> total * 60 + (part.toIntOrNull() ?: return null) }
}

/** Where a finished download went or why it failed; shown below the song's row. */
@Composable
fun YouTubeDownloadMessage(status: DownloadStatus?) {
    val message = when (status) {
        is DownloadStatus.Done -> status.message
        is DownloadStatus.Failed -> status.message
        else -> return
    }
    Text(
        message,
        style = MaterialTheme.typography.bodySmall,
        color = if (status is DownloadStatus.Failed) MaterialTheme.colorScheme.error else SpotifyLightGray,
        modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp),
    )
}
