package de.ronnyporsch.voidcast.ui.screen.downloads

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ronnyporsch.voidcast.data.offline.DownloadSize
import de.ronnyporsch.voidcast.data.offline.PlaylistDownloadStatus
import de.ronnyporsch.voidcast.data.offline.PlaylistDownloads
import de.ronnyporsch.voidcast.data.youtube.DownloadStatus
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.domain.model.formatFileSize
import de.ronnyporsch.voidcast.domain.model.youTubeArtistId
import de.ronnyporsch.voidcast.ui.LocalCoverArtUrlProvider
import de.ronnyporsch.voidcast.ui.components.rememberInWindowTooltipPositionProvider
import de.ronnyporsch.voidcast.ui.components.ArtistImage
import de.ronnyporsch.voidcast.ui.components.CoverArtImage
import de.ronnyporsch.voidcast.ui.components.PlaylistDownloadButton
import de.ronnyporsch.voidcast.ui.components.RememberScrollPosition
import de.ronnyporsch.voidcast.ui.components.SongRow
import de.ronnyporsch.voidcast.ui.components.TooltipIconButton
import de.ronnyporsch.voidcast.ui.components.VerticalScrollbar
import de.ronnyporsch.voidcast.ui.components.YouTubeDownloadButton
import de.ronnyporsch.voidcast.ui.components.YouTubeDownloadMessage
import de.ronnyporsch.voidcast.ui.navigation.DownloadsTab
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The YouTube Music songs downloaded into the server's library in this session, with their progress, and (Android)
 * the playlists, artists, albums and songs downloaded for offline playback.
 */
@Composable
fun DownloadsScreen(
    youTube: YouTubeService,
    /** Null where nothing can be downloaded for offline playback. */
    deviceDownloads: PlaylistDownloads?,
    tab: DownloadsTab,
    onTabSelected: (DownloadsTab) -> Unit,
    onPlay: (songs: List<Song>, startIndex: Int) -> Unit,
    /** [artistId] is only known for YouTube Music artists. */
    onArtistClick: (artistId: String?, artistName: String) -> Unit,
    onAlbumClick: (String) -> Unit,
    onPlaylistClick: (String) -> Unit,
    currentSongId: String? = null,
) {
    val requestedSongs by youTube.requestedSongs.collectAsState()
    val capabilities by youTube.capabilities.collectAsState(youTube.currentCapabilities)
    val tabs = listOfNotNull(
        DownloadsTab.YouTube.takeIf { capabilities.canDownload || requestedSongs.isNotEmpty() },
        DownloadsTab.Device.takeIf { deviceDownloads != null },
    ).ifEmpty { listOf(DownloadsTab.YouTube) }
    val shownTab = tab.takeIf { it in tabs } ?: tabs.first()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (tabs.size > 1) {
            TabRow(
                selectedTabIndex = tabs.indexOf(shownTab),
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) {
                tabs.forEach {
                    Tab(
                        selected = it == shownTab,
                        onClick = { onTabSelected(it) },
                        text = { Text(it.title, fontWeight = if (it == shownTab) FontWeight.Bold else FontWeight.Normal) },
                    )
                }
            }
        }
        when (shownTab) {
            DownloadsTab.YouTube -> YouTubeDownloadsList(youTube, onPlay, onArtistClick, onAlbumClick, currentSongId)
            DownloadsTab.Device -> deviceDownloads?.let {
                DeviceDownloadsList(it, onPlay, onArtistClick, onAlbumClick, onPlaylistClick, currentSongId)
            }
        }
    }
}

@Composable
private fun YouTubeDownloadsList(
    youTube: YouTubeService,
    onPlay: (songs: List<Song>, startIndex: Int) -> Unit,
    onArtistClick: (artistId: String?, artistName: String) -> Unit,
    onAlbumClick: (String) -> Unit,
    currentSongId: String?,
) {
    val songs by youTube.requestedSongs.collectAsState()
    val downloads by youTube.downloads.collectAsState()
    val videoDownloads by youTube.videoDownloads.collectAsState()
    val listState = rememberLazyListState()
    RememberScrollPosition(listState, "youTubeDownloads")

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 100.dp)) {
            item(key = "header") {
                Header(
                    title = "YouTube Music downloads",
                    subtitle = if (songs.isEmpty()) "Songs downloaded into the library in this session show up here"
                    else downloadSummary(songs.flatMap { listOfNotNull(downloads[it.id], videoDownloads[it.id]) }),
                )
            }
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                Column {
                    SongRow(
                        song = song,
                        onSongClick = { onPlay(songs, index) },
                        onArtistClick = { name -> onArtistClick(song.youTubeArtistId(name), name) },
                        onAlbumClick = onAlbumClick,
                        showAlbum = true,
                        isPlaying = song.id == currentSongId,
                        trailingContent = {
                            // Retries failed downloads
                            YouTubeDownloadButton(song, downloads[song.id]) { youTube.download(it) }
                        },
                    )
                    YouTubeDownloadMessage(downloads[song.id], videoDownloads[song.id])
                }
            }
        }
        VerticalScrollbar(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), listState)
    }
}

@Composable
private fun DeviceDownloadsList(
    downloads: PlaylistDownloads,
    onPlay: (songs: List<Song>, startIndex: Int) -> Unit,
    onArtistClick: (artistId: String?, artistName: String) -> Unit,
    onAlbumClick: (String) -> Unit,
    onPlaylistClick: (String) -> Unit,
    currentSongId: String?,
) {
    val content by downloads.content.collectAsState()
    val playlistStatus by downloads.status.collectAsState()
    val albumStatus by downloads.albumStatus.collectAsState()
    val artistStatus by downloads.artistStatus.collectAsState()
    val libraryStatus by downloads.libraryStatus.collectAsState()
    val allPlaylistsStatus by downloads.allPlaylistsStatus.collectAsState()
    val librarySize by downloads.librarySize.collectAsState()
    val allPlaylistsSize by downloads.allPlaylistsSize.collectAsState()
    LaunchedEffect(downloads) { downloads.loadSizes() }
    val listState = rememberLazyListState()
    RememberScrollPosition(listState, "deviceDownloads")
    val songs = content.songs

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 100.dp)) {
            item(key = "header") {
                val size = songs.sumOf { it.size ?: 0L }
                Header(
                    title = "On this device",
                    subtitle = if (songs.isEmpty() && content.playlists.isEmpty() && content.albums.isEmpty() && content.artists.isEmpty()) {
                        "Download playlists, artists, albums, songs or the entire library to listen to them offline"
                    } else {
                        listOfNotNull(
                            "${songs.size} song${if (songs.size != 1) "s" else ""}",
                            size.takeIf { it > 0 }?.formatFileSize(),
                        ).joinToString(" • ")
                    },
                )
            }

            item(key = "library") {
                LibraryDownloadRow(libraryStatus, librarySize, onDownload = downloads::downloadLibrary, onRemove = downloads::removeLibrary)
            }

            item(key = "allPlaylists") {
                AllPlaylistsDownloadRow(
                    allPlaylistsStatus,
                    allPlaylistsSize,
                    onDownload = downloads::downloadAllPlaylists,
                    onRemove = downloads::removeAllPlaylists,
                )
            }

            if (content.playlists.isNotEmpty()) {
                item(key = "playlistsHeader") { SectionHeader("Playlists") }
                items(content.playlists, key = { "playlist:${it.id}" }) { playlist ->
                    DownloadedCollectionRow(
                        name = playlist.name,
                        coverArtId = playlist.coverArtId,
                        status = playlistStatus[playlist.id],
                        kind = "playlist",
                        onClick = { onPlaylistClick(playlist.id) },
                        onDownload = { downloads.download(playlist) },
                        onRemove = { downloads.remove(playlist.id) },
                    )
                }
            }

            if (content.artists.isNotEmpty()) {
                item(key = "artistsHeader") { SectionHeader("Artists") }
                items(content.artists, key = { "artist:${it.id}" }) { artist ->
                    DownloadedCollectionRow(
                        name = artist.name,
                        coverArtId = artist.coverArtId,
                        status = artistStatus[artist.id],
                        kind = "artist",
                        onClick = { onArtistClick(artist.id, artist.name) },
                        onDownload = { downloads.downloadArtist(artist.id, artist.name) },
                        onRemove = { downloads.removeArtist(artist.id) },
                        isArtist = true,
                    )
                }
            }

            if (content.albums.isNotEmpty()) {
                item(key = "albumsHeader") { SectionHeader("Albums") }
                items(content.albums, key = { "album:${it.id}" }) { album ->
                    DownloadedCollectionRow(
                        name = album.name,
                        coverArtId = album.coverArtId,
                        status = albumStatus[album.id],
                        kind = "album",
                        detail = album.artist,
                        onClick = { onAlbumClick(album.id) },
                        onDownload = { downloads.downloadAlbum(album) },
                        onRemove = { downloads.removeAlbum(album.id) },
                    )
                }
            }

            if (songs.isNotEmpty()) {
                item(key = "songsHeader") { SectionHeader("Songs") }
                itemsIndexed(songs, key = { _, song -> "song:${song.id}" }) { index, song ->
                    SongRow(
                        song = song,
                        onSongClick = { onPlay(songs, index) },
                        onArtistClick = { name -> onArtistClick(null, name) },
                        onAlbumClick = onAlbumClick,
                        showAlbum = true,
                        isPlaying = song.id == currentSongId,
                    )
                }
            }
        }
        VerticalScrollbar(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), listState)
    }
}

/** Downloads the whole library and keeps it downloaded, also songs added later, or shows how far it got. */
@Composable
private fun LibraryDownloadRow(status: PlaylistDownloadStatus?, size: DownloadSize?, onDownload: () -> Unit, onRemove: () -> Unit) {
    WholeDownloadRow(
        title = "Entire library",
        icon = Icons.Default.LibraryMusic,
        size = size,
        fetchingText = "Fetching the songs of the library",
        status = status,
        removeName = "Library",
        kind = "library",
        stayNote = "The library stays on the server.",
        confirmTitle = "Download entire library?",
        onDownload = onDownload,
        onRemove = onRemove,
    )
}

/** Downloads all playlists and keeps them downloaded, also those created later, or shows how far it got. */
@Composable
private fun AllPlaylistsDownloadRow(status: PlaylistDownloadStatus?, size: DownloadSize?, onDownload: () -> Unit, onRemove: () -> Unit) {
    WholeDownloadRow(
        title = "All playlists",
        icon = Icons.AutoMirrored.Filled.QueueMusic,
        size = size,
        fetchingText = "Fetching the playlists",
        status = status,
        removeName = "All playlists",
        kind = "playlists",
        stayNote = "The playlists stay on the server.",
        confirmTitle = "Download all playlists?",
        onDownload = onDownload,
        onRemove = onRemove,
    )
}

private fun songCount(count: Int) = "$count song${if (count != 1) "s" else ""}"

/** E.g. "12 songs • 84.3 MB", without the size if the server doesn't tell it. */
private fun DownloadSize.format() =
    listOfNotNull(songCount(songCount), bytes.takeIf { it > 0 }?.formatFileSize()).joinToString(" • ")

/** Something downloaded as a whole, such as the library, with how far it got; asks before downloading it. */
@Composable
private fun WholeDownloadRow(
    title: String,
    icon: ImageVector,
    /** How big it is, shown before downloading it; null while unknown. */
    size: DownloadSize?,
    /** Shown while what to download isn't known yet. */
    fetchingText: String,
    status: PlaylistDownloadStatus?,
    removeName: String,
    kind: String,
    stayNote: String,
    confirmTitle: String,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmDownload by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = SpotifyLightGray)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = when {
                status == null -> size?.format()
                status.isRunning && status.totalSongs == 0 -> fetchingText
                else -> listOfNotNull(
                    "${status.downloadedSongs} of ${songCount(status.totalSongs)}",
                    status.totalBytes.takeIf { it > 0 }?.formatFileSize(),
                ).joinToString(" • ")
            }
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PlaylistDownloadButton(
            playlistName = removeName,
            status = status,
            // Retrying needs no confirmation, that was given when it started
            onDownload = { if (status == null) confirmDownload = true else onDownload() },
            onRemove = onRemove,
            kind = kind,
            stayNote = stayNote,
        )
    }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text(confirmTitle) },
            text = size?.let { { Text(it.format()) } },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        confirmDownload = false
                        onDownload()
                    },
                    shape = RoundedCornerShape(0.dp),
                ) {
                    Text("Download", color = AccentColor)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDownload = false }) { Text("Cancel") }
            },
        )
    }
}

/** A downloaded playlist or album, with how far its songs are downloaded. */
@Composable
private fun DownloadedCollectionRow(
    name: String,
    coverArtId: String?,
    status: PlaylistDownloadStatus?,
    kind: String,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
    detail: String = "",
    isArtist: Boolean = false,
) {
    val coverArt = LocalCoverArtUrlProvider.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isArtist) {
            ArtistImage(url = coverArt.getUrl(coverArtId), artistName = name, modifier = Modifier.size(44.dp))
        } else {
            CoverArtImage(
                url = coverArt.getUrl(coverArtId),
                modifier = Modifier.size(44.dp),
                cornerRadius = 0.dp,
                placeholderFontSize = 18.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = listOfNotNull(
                    detail.ifBlank { null },
                    status?.let { "${it.downloadedSongs} of ${it.totalSongs} songs" },
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PlaylistDownloadButton(
            playlistName = name,
            status = status,
            onDownload = onDownload,
            onRemove = onRemove,
            kind = kind,
        )
    }
}

@Composable
private fun Header(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/**
 * Opens the [DownloadsScreen], green while it is shown or something is downloading. While something downloads, a ring
 * around the icon shows how many of the songs downloading since the last idle moment are done. Shown where songs can
 * be downloaded for offline playback, otherwise once something got downloaded from YouTube Music.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsButton(youTube: YouTubeService, deviceDownloads: PlaylistDownloads?, isOpen: Boolean, onClick: () -> Unit) {
    val songs by youTube.requestedSongs.collectAsState()
    val downloads by youTube.downloads.collectAsState()
    // YouTube Music albums whose songs are still being looked up
    val pendingAlbums by youTube.pendingAlbumDownloads.collectAsState()
    val transferring by (deviceDownloads?.downloadingSongIds ?: remember { MutableStateFlow(emptySet<String>()) })
        .collectAsState()
    // Between two songs none is transferring, but the next one is queued
    val queued by (deviceDownloads?.queuedSongIds ?: remember { MutableStateFlow(emptySet<String>()) })
        .collectAsState()
    if (songs.isEmpty() && deviceDownloads == null) return

    // Prefixed, as a song can be downloaded from YouTube Music and to the device at once
    val active = buildSet {
        songs.forEach { if (downloads[it.id] == DownloadStatus.InProgress) add("yt:${it.id}") }
        transferring.forEach { add("device:$it") }
        queued.forEach { add("device:$it") }
    }
    val running = active.isNotEmpty() || pendingAlbums.isNotEmpty()
    // All songs that were downloading since nothing was, to tell how far the downloads got
    // (Not state: it only changes along with the flows above, which recompose this anyway)
    val batch = remember { mutableSetOf<String>() }
    if (running) batch += active else batch.clear()
    val done = (batch - active).size

    val tint = if (isOpen || running) AccentColor else SpotifyLightGray
    if (!running) {
        TooltipIconButton(onClick = onClick, icon = Icons.Default.Download, contentDescription = "Downloads", tint = tint)
        return
    }
    val description = if (batch.isEmpty()) "Downloads: preparing" else "Downloads: $done of ${batch.size} songs"
    TooltipBox(
        positionProvider = rememberInWindowTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(description) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick) {
            Box(contentAlignment = Alignment.Center) {
                if (batch.isEmpty()) {
                    // Nothing to count yet
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = AccentColor, strokeWidth = 2.dp)
                } else {
                    val progress by animateFloatAsState(done.toFloat() / batch.size)
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(28.dp),
                        color = AccentColor,
                        trackColor = SpotifyLightGray.copy(alpha = 0.3f),
                        strokeWidth = 2.dp,
                    )
                }
                Icon(Icons.Default.Download, contentDescription = description, modifier = Modifier.size(16.dp), tint = tint)
            }
        }
    }
}

/** E.g. "2 downloading • 5 done • 1 failed". */
private fun downloadSummary(statuses: List<DownloadStatus?>): String = listOfNotNull(
    statuses.count { it == DownloadStatus.InProgress }.takeIf { it > 0 }?.let { "$it downloading" },
    statuses.count { it is DownloadStatus.Done || it == DownloadStatus.InLibrary }.takeIf { it > 0 }?.let { "$it done" },
    statuses.count { it is DownloadStatus.Failed }.takeIf { it > 0 }?.let { "$it failed" },
).joinToString(" • ")
