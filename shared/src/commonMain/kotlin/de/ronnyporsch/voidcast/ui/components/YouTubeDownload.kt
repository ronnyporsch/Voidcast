package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import de.ronnyporsch.voidcast.domain.model.VideoLibrary
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SearchPlaceholderGray
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.SpotifyWhite

/** Downloads YouTube Music songs and albums into the server's library, e.g. from context menus; null where that isn't possible. */
val LocalYouTubeDownloads = staticCompositionLocalOf<YouTubeService?> { null }

/** Whether the server tags downloads with the album artists the user asks for, see YouTubeCapabilities.albumArtists. */
val LocalYouTubeAlbumArtistsEditable = compositionLocalOf { false }

/**
 * The status of downloading [song] as music video ([YouTubeDownloadRequest.asVideo]), null if it isn't being or
 * wasn't downloaded as one.
 */
@Composable
fun videoDownloadStatus(song: Song): DownloadStatus? {
    val youTube = LocalYouTubeDownloads.current ?: return null
    val statuses by youTube.videoDownloads.collectAsState()
    return statuses[song.id]
}

/** Whether [song] can be downloaded as music video: it is a video, and the server can download those. */
@Composable
fun canDownloadAsVideo(song: Song): Boolean {
    val youTube = LocalYouTubeDownloads.current ?: return false
    val capabilities by youTube.capabilities.collectAsState(youTube.currentCapabilities)
    return song.isVideo && capabilities.videoDownloads
}

/** Whether the song is in the library (or got added in this session). */
val DownloadStatus?.isInLibrary: Boolean get() = this is DownloadStatus.Done || this == DownloadStatus.InLibrary

/**
 * Downloads a YouTube Music song into the server's library and shows the progress. Asks for the tags and the part to
 * download first, prefilled with YouTube Music's, see [YouTubeDownloadDialog], and passes them to [onDownload].
 * [albumArtists] are the ones of the song's album, if known. Videos can also be downloaded as music videos (the
 * dialog asks which), so for them [status] (as song) and their status as music video both count: in the library as
 * one of them, the button shows that and still opens the dialog for the other.
 */
@Composable
fun YouTubeDownloadButton(
    song: Song,
    status: DownloadStatus?,
    albumArtists: List<String> = emptyList(),
    onDownload: (YouTubeDownloadRequest) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    val asVideo = canDownloadAsVideo(song)
    val videoStatus = if (asVideo) videoDownloadStatus(song) else null
    val statuses = if (asVideo) listOf(status, videoStatus) else listOf(status)
    // As wide as the button showing both icons, so that the buttons of songs and videos in a list line up
    Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
        when {
            statuses.any { it == DownloadStatus.InProgress } -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = AccentColor, strokeWidth = 2.dp)
            }
            statuses.any { it is DownloadStatus.Failed } -> TooltipIconButton(
                onClick = { showDialog = true },
                icon = Icons.Default.ErrorOutline,
                contentDescription = "Download failed, click to retry",
                tint = MaterialTheme.colorScheme.error,
            )
            statuses.all { it.isInLibrary } -> TooltipIconButton(
                onClick = {},
                icon = if (asVideo) Icons.Default.OndemandVideo else Icons.Default.CheckCircle,
                secondIcon = if (asVideo) Icons.Default.CheckCircle else null,
                contentDescription = when {
                    asVideo -> "In library as song and music video"
                    status is DownloadStatus.Done -> "Added to library"
                    else -> "Already in library"
                },
                tint = AccentColor,
            )
            // A video in the library as one of song and music video: still downloadable as the other
            statuses.any { it.isInLibrary } -> TooltipIconButton(
                onClick = { showDialog = true },
                icon = if (status.isInLibrary) Icons.Default.CheckCircle else Icons.Default.OndemandVideo,
                contentDescription = if (status.isInLibrary) "In library as song, click to download it as music video too"
                else "In library as music video, click to download it as song too",
                tint = AccentColor,
            )
            else -> TooltipIconButton(
                onClick = { showDialog = true },
                icon = Icons.Default.Download,
                contentDescription = "Download to library",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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
 *
 * Videos can be saved as song or as music video, if the server can (see YouTubeCapabilities.videoDownloads) and
 * [allowVideo]; the dialog asks which. Music videos are downloaded whole, into the music video library the user picks
 * if the server has several, tagged with a year instead of album artists.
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
    allowVideo: Boolean = true,
) {
    val youTube = LocalYouTubeDownloads.current
    val offerVideo = allowVideo && canDownloadAsVideo(song)
    val audioStatus = youTube?.downloads?.collectAsState()?.value?.get(song.id)
    val videoStatus = videoDownloadStatus(song)
    val videoLibraries = youTube?.currentCapabilities?.videoLibraries.orEmpty()
    // A video is downloaded as music video, unless it is in the library as one already
    var asVideo by remember(song, offerVideo) { mutableStateOf(offerVideo && !videoStatus.isInLibrary) }
    var videoLibraryId by remember(song) { mutableStateOf(youTube?.lastVideoLibrary?.id) }
    var songTitle by remember(song) { mutableStateOf(song.title) }
    var artist by remember(song) { mutableStateOf(song.artist) }
    // One per line, as names may contain commas ("Tyler, The Creator")
    var artists by remember(song) { mutableStateOf(song.artists.joinToString("\n") { it.name }) }
    var album by remember(song) { mutableStateOf(song.album) }
    val albumArtistsEditable = LocalYouTubeAlbumArtistsEditable.current
    var albumArtistsText by remember(song, albumArtists) { mutableStateOf(albumArtists.joinToString("\n")) }
    var genre by remember(song) { mutableStateOf(song.genre.orEmpty()) }
    // The upload year, once looked up (unless the user typed one already)
    var year by remember(song) { mutableStateOf("") }
    if (offerVideo && youTube != null) {
        LaunchedEffect(song) {
            val uploaded = youTube.uploadYear(song) ?: song.year
            if (year.isBlank() && uploaded != null) year = uploaded.toString()
        }
    }
    var start by remember(song) { mutableStateOf(formatCutTime(0)) }
    var end by remember(song) { mutableStateOf(if (song.duration > 0) formatCutTime(song.duration) else "") }
    val startSeconds = parseCutTime(start)
    // Empty: up to the end
    val endSeconds = if (end.isBlank()) null else parseCutTime(end)
    val startValid = startSeconds != null && (song.duration <= 0 || startSeconds < song.duration)
    val endValid = end.isBlank() || (endSeconds != null && endSeconds > (startSeconds ?: 0) &&
        (song.duration <= 0 || endSeconds <= song.duration))
    val yearNumber = year.trim().toIntOrNull()
    val yearValid = year.isBlank() || (yearNumber != null && yearNumber in 1..9999)
    val valid = songTitle.isNotBlank() && if (asVideo) yearValid else startValid && endValid
    val download = {
        if (valid) {
            val names = parseNames(artists)
            val albumName = album.trim()
            val edited = song.copy(
                title = songTitle.trim(),
                // Music videos have no credit, only their artists
                artist = if (asVideo) names.joinToString(", ") else artist.trim(),
                // Keep the artist pages of unchanged artists
                artists = names.map { name -> song.artists.firstOrNull { it.name == name } ?: Artist(id = "", name = name) },
                album = albumName,
                // Without an album the server must not tag it with the one from YouTube Music
                albumId = if (albumName.isEmpty()) "" else song.albumId,
                genre = genre.trim().ifEmpty { null },
            )
            onDownload(
                if (asVideo) {
                    YouTubeDownloadRequest(
                        song = edited,
                        asVideo = true,
                        videoLibraryId = videoLibraryId ?: videoLibraries.firstOrNull()?.id,
                        year = yearNumber.takeIf { year.isNotBlank() },
                    )
                } else {
                    YouTubeDownloadRequest(
                        song = edited,
                        startTime = startSeconds?.takeIf { it > 0 },
                        endTime = endSeconds?.takeIf { song.duration <= 0 || it < song.duration },
                        // Unchanged or empty: the server tags the album's (or, without an album, none)
                        albumArtists = parseNames(albumArtistsText)
                            .takeIf { albumArtistsEditable && albumName.isNotEmpty() && it.isNotEmpty() && it != albumArtists },
                    )
                }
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
                if (offerVideo) {
                    SaveAsSelector(asVideo = asVideo, onChange = { asVideo = it })
                    val inLibrary = if (asVideo) videoStatus.isInLibrary else audioStatus.isInLibrary
                    val notes = listOfNotNull(
                        if (inLibrary) (if (asVideo) "Already in the library as music video" else "Already in the library as song") else null,
                        // The whole video, in the resolution set in the settings
                        if (asVideo) "In up to ${youTube?.musicVideoMaxHeight}p, see Settings" else null,
                    )
                    notes.forEach { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                    }
                }
                TagField(
                    value = songTitle,
                    onValueChange = { songTitle = it },
                    label = "Title",
                    singleLine = true,
                    isError = songTitle.isBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                // Music videos only have their artists (Jellyfin shows each of them)
                if (!asVideo) {
                    TagField(
                        value = artist,
                        onValueChange = { artist = it },
                        label = "Artist",
                        supportingText = { Text("The credit as displayed, e.g. \"Daft Punk feat. Pharrell Williams\"") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
                    supportingText = if (asVideo) ({ Text("Optional, the album the song is on") }) else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (albumArtistsEditable && !asVideo) {
                    AlbumArtistsField(
                        value = albumArtistsText,
                        onValueChange = { albumArtistsText = it },
                        enabled = album.isNotBlank(),
                    )
                }
                if (asVideo) {
                    TagField(
                        value = year,
                        onValueChange = { year = it },
                        label = "Year",
                        supportingText = { Text("When the video got uploaded, if not changed") },
                        singleLine = true,
                        isError = !yearValid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TagField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = "Genre",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (asVideo) {
                    if (videoLibraries.size > 1) {
                        VideoLibraryField(
                            libraries = videoLibraries,
                            selectedId = videoLibraryId,
                            onSelect = { videoLibraryId = it },
                        )
                    }
                } else {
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
            }
        },
        confirmButton = {
            OutlinedButton(onClick = download, enabled = valid, shape = RoundedCornerShape(0.dp)) {
                Text(if (asVideo) "Download video" else confirmLabel, color = if (valid) AccentColor else Color.Unspecified)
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

/** Asks whether to save a video as song (its audio, into the music library) or as music video. */
@Composable
private fun SaveAsSelector(asVideo: Boolean, onChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Save as", style = MaterialTheme.typography.labelLarge, color = SearchPlaceholderGray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(false to "Song", true to "Music video").forEach { (video, label) ->
                val selected = video == asVideo
                OutlinedButton(
                    onClick = { onChange(video) },
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, if (selected) AccentColor else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(label, color = if (selected) AccentColor else SpotifyLightGray)
                }
            }
        }
    }
}

/** Picks the music video library of [libraries] to download into. */
@Composable
private fun VideoLibraryField(libraries: List<VideoLibrary>, selectedId: String?, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = libraries.firstOrNull { it.id == selectedId } ?: libraries.first()
    Box {
        TagField(
            value = selected.name,
            onValueChange = {},
            label = "Library",
            readOnly = true,
            singleLine = true,
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        // The text field would take the clicks
        Box(Modifier.matchParentSize().clickable { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            libraries.forEach { library ->
                DropdownMenuItem(
                    text = { Text(library.name, color = if (library == selected) AccentColor else Color.Unspecified) },
                    onClick = {
                        onSelect(library.id)
                        expanded = false
                    },
                )
            }
        }
    }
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
        // Playlists get songs
        allowVideo = false,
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
    readOnly: Boolean = false,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        readOnly = readOnly,
        trailingIcon = trailingIcon,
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

/**
 * Where a finished download went or why it failed; shown below the song's row. [videoStatus] is that of its download
 * as music video, if any.
 */
@Composable
fun YouTubeDownloadMessage(status: DownloadStatus?, videoStatus: DownloadStatus? = null) {
    for (shown in listOf(status, videoStatus)) {
        val message = when (shown) {
            is DownloadStatus.Done -> shown.message
            is DownloadStatus.Failed -> shown.message
            else -> continue
        }
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (shown is DownloadStatus.Failed) MaterialTheme.colorScheme.error else SpotifyLightGray,
            modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp),
        )
    }
}
