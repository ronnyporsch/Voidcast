package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownloadOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.data.jellyfin.PlaylistAdditionDto
import de.ronnyporsch.voidcast.data.offline.PlaylistDownloads
import de.ronnyporsch.voidcast.data.repository.MusicRepository
import de.ronnyporsch.voidcast.data.youtube.DownloadStatus
import de.ronnyporsch.voidcast.data.youtube.YouTubeDownloadRequest
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.Album
import de.ronnyporsch.voidcast.domain.model.FavoriteKind
import de.ronnyporsch.voidcast.domain.model.Playlist
import de.ronnyporsch.voidcast.domain.model.Song
import de.ronnyporsch.voidcast.domain.model.isYouTube
import de.ronnyporsch.voidcast.domain.model.youTubeUrl
import de.ronnyporsch.voidcast.ui.LocalMusicRepository
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Adds songs to playlists from the song context menu (and drag and drop), on any screen. Reports the outcome to
 * [onMessage]. YouTube Music songs get downloaded into the library by the server, see [YouTubeService.addToPlaylist];
 * [onPlaylistChanged] tells about the playlists it changed. [onOpenPlaylist] shows a playlist, e.g. one that
 * [playlistsContaining] found.
 */
class PlaylistEditor(
    private val repository: MusicRepository,
    private val scope: CoroutineScope,
    private val youTube: YouTubeService? = null,
    private val onPlaylistChanged: suspend (playlistId: String) -> Unit = {},
    val onOpenPlaylist: (playlistId: String) -> Unit = {},
    private val onMessage: suspend (String) -> Unit,
) {
    /** Whether YouTube Music songs can be added to playlists. */
    val canAddYouTube: Boolean get() = youTube?.currentCapabilities?.addToPlaylists == true

    /** YouTube Music songs aren't in the library; the server has to be able to download them. */
    fun canAdd(song: Song): Boolean = !song.isYouTube || canAddYouTube

    private val _pendingYouTube = MutableStateFlow<List<PendingYouTubeAddition>>(emptyList())
    /** YouTube Music songs to add to playlists once the user checked their tags, see [PendingYouTubeAdditionDialog]. */
    val pendingYouTube: StateFlow<List<PendingYouTubeAddition>> = _pendingYouTube.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    fun refreshPlaylists() {
        scope.launch { repository.getPlaylists().onSuccess { _playlists.value = it } }
    }

    /** The playlists [song] is in; the servers can't tell, so this loads every playlist. */
    suspend fun playlistsContaining(song: Song): Result<List<Playlist>> = runCatching {
        val playlists = repository.getPlaylists().getOrThrow()
        _playlists.value = playlists
        // Not all at once, with lots of playlists that would be a lot of requests in parallel
        val limit = Semaphore(8)
        coroutineScope {
            playlists.map { playlist ->
                async {
                    limit.withPermit {
                        playlist.takeIf { repository.getPlaylist(it.id).getOrNull()?.songs.orEmpty().any { it.id == song.id } }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** Adds [songs] that aren't in the playlist yet; a playlist never contains a song twice. */
    fun addToPlaylist(playlist: Playlist, songs: List<Song>) {
        val (youTubeSongs, songs) = songs.distinctBy { it.id }.partition { it.isYouTube }
        if (youTubeSongs.isNotEmpty()) addYouTube(playlist.id, playlist.name, youTubeSongs)
        if (songs.isEmpty()) return
        scope.launch {
            // If the playlist can't be loaded, add anyway rather than not at all
            val existingIds = repository.getPlaylist(playlist.id).getOrNull()?.songs.orEmpty().map { it.id }.toSet()
            val (duplicates, new) = songs.partition { it.id in existingIds }
            if (new.isEmpty()) {
                val what = duplicates.singleOrNull()?.let { "\"${it.title}\" is" } ?: "These songs are"
                onMessage("$what already in \"${playlist.name}\"")
                return@launch
            }
            repository.addSongsToPlaylist(playlist.id, new.map { it.id })
                .onSuccess {
                    val skipped = if (duplicates.isEmpty()) "" else " (${duplicates.describe()} already in it)"
                    onMessage("Added ${new.describe()} to \"${playlist.name}\"$skipped")
                }
                .onFailure { onMessage("Couldn't add to \"${playlist.name}\": ${it.message}") }
        }
    }

    fun createPlaylist(name: String, songs: List<Song>) {
        scope.launch {
            val (youTubeSongs, songs) = songs.distinctBy { it.id }.partition { it.isYouTube }
            repository.createPlaylist(name, songs.map { it.id })
                .onSuccess { playlist ->
                    if (youTubeSongs.isNotEmpty()) addYouTube(playlist.id, name, youTubeSongs)
                    onMessage(if (songs.isEmpty()) "Created \"$name\"" else "Created \"$name\" with ${songs.describe()}")
                }
                .onFailure { onMessage("Couldn't create \"$name\": ${it.message}") }
        }
    }

    /**
     * YouTube Music [songs] aren't in the library; the server downloads them and adds them once it has them. The user
     * gets to check the tags of those it has to download first.
     */
    private fun addYouTube(playlistId: String, playlistName: String, songs: List<Song>) {
        val youTube = youTube?.takeIf { canAddYouTube } ?: return
        val toTag = songs.filter { youTube.downloads.value[it.id].let { status -> status != DownloadStatus.InLibrary && status !is DownloadStatus.Done } }
        if (toTag.isEmpty()) {
            startYouTube(youTube, playlistId, playlistName, songs.map { YouTubeDownloadRequest(it) })
        } else {
            _pendingYouTube.value += PendingYouTubeAddition(playlistId, playlistName, songs, toTag.mapTo(mutableSetOf()) { it.id })
        }
    }

    /**
     * Adds the songs of [pending], with the tags the user chose for those in [requests] (the others keep YouTube
     * Music's); null cancels.
     */
    fun finishYouTube(pending: PendingYouTubeAddition, requests: List<YouTubeDownloadRequest>?) {
        _pendingYouTube.value -= pending
        val youTube = youTube ?: return
        if (requests == null) return
        val byId = requests.associateBy { it.song.id }
        startYouTube(youTube, pending.playlistId, pending.playlistName, pending.songs.map { byId[it.id] ?: YouTubeDownloadRequest(it) })
    }

    private fun startYouTube(youTube: YouTubeService, playlistId: String, playlistName: String, requests: List<YouTubeDownloadRequest>) {
        val songs = requests.map { it.song }
        scope.launch {
            try {
                val addition = youTube.addToPlaylist(
                    playlistId,
                    requests,
                    onStarted = { addition ->
                        // Don't hold up the polling while the message shows
                        if (addition.jobs.isNotEmpty()) {
                            val what = addition.jobs.singleOrNull()?.let { "\"${it.title}\"" } ?: "${addition.jobs.size} songs"
                            scope.launch { onMessage("Downloading $what to add to \"$playlistName\"") }
                        }
                    },
                    onProgress = { onPlaylistChanged(playlistId) },
                )
                onPlaylistChanged(playlistId)
                onMessage(addition.describe(songs, playlistName))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage("Couldn't add to \"$playlistName\": ${e.message}")
            }
        }
    }

    private fun PlaylistAdditionDto.describe(songs: List<Song>, playlistName: String): String {
        val single = songs.singleOrNull()
        return when {
            failures.isNotEmpty() && single != null -> "Couldn't add \"${single.title}\" to \"$playlistName\": ${failures.single().substringAfter(": ")}"
            failures.isNotEmpty() -> "Added $added of $total songs to \"$playlistName\", ${failures.size} failed: ${failures.first()}"
            added == 0 -> "${single?.let { "\"${it.title}\" is" } ?: "These songs are"} already in \"$playlistName\""
            alreadyInPlaylist > 0 -> "Added $added songs to \"$playlistName\" ($alreadyInPlaylist already in it)"
            else -> "Added ${songs.describe()} to \"$playlistName\""
        }
    }

    private fun List<Song>.describe() = singleOrNull()?.let { "\"${it.title}\"" } ?: "$size songs"
}

/** YouTube Music [songs] to add to a playlist; those in [songIdsToTag] the server has to download first. */
data class PendingYouTubeAddition(
    val playlistId: String,
    val playlistName: String,
    val songs: List<Song>,
    val songIdsToTag: Set<String>,
)

val LocalPlaylistEditor = staticCompositionLocalOf<PlaylistEditor?> { null }

/** Adds songs to the player's queue, from the song context menu. */
val LocalAddToQueue = staticCompositionLocalOf<((List<Song>) -> Unit)?> { null }

/** Shows an album (by its id), from the song context menu. */
val LocalOpenAlbum = staticCompositionLocalOf<((albumId: String) -> Unit)?> { null }

/** Plays songs right after the current one, from the song context menu. */
val LocalPlayNext = staticCompositionLocalOf<((List<Song>) -> Unit)?> { null }

/** Plays a radio of a song (it, then similar songs), from the song context menu; null where radios aren't available. */
val LocalStartRadio = staticCompositionLocalOf<((Song) -> Unit)?> { null }

/** Looks up codec and bitrate of YouTube Music songs' streams, from the song context menu. */
val LocalStreamFormatLookup = staticCompositionLocalOf<((List<Song>) -> Unit)?> { null }

/** Downloads single songs from the song context menu; null where songs can't be downloaded. */
val LocalSongDownloads = staticCompositionLocalOf<PlaylistDownloads?> { null }

fun Set<String>.toggled(songId: String): Set<String> = if (songId in this) this - songId else this + songId

/**
 * Shift-click on the item at [index]: adds the items from it to the nearest selected one to [selectedIds]. Without a
 * selection only the clicked item gets selected.
 */
fun <T> List<T>.selectedThrough(index: Int, selectedIds: Set<String>, id: (T) -> String): Set<String> {
    val nearest = indices.filter { id(this[it]) in selectedIds }.minByOrNull { abs(it - index) }
        ?: return setOf(id(this[index]))
    return selectedIds + subList(min(nearest, index), max(nearest, index) + 1).map(id)
}

/** See [selectedThrough]. */
fun List<Song>.selectedThrough(index: Int, selectedSongIds: Set<String>): Set<String> =
    selectedThrough(index, selectedSongIds) { it.id }

/** The songs a context menu on [song] acts on: the selection if [song] is part of it, otherwise only [song]. */
fun List<Song>.contextMenuSongs(song: Song, selectedSongIds: Set<String>): List<Song> =
    if (song.id in selectedSongIds) filter { it.id in selectedSongIds }.distinctBy { it.id } else listOf(song)

/** Playlist positions a context menu on the song at [index] acts on: those of the selection if the song is part of it, otherwise only [index]. */
fun List<Song>.contextMenuIndices(index: Int, selectedSongIds: Set<String>): List<Int> =
    if (this[index].id in selectedSongIds) indices.filter { this[it].id in selectedSongIds } else listOf(index)

/** Context menu of one or more songs, opened at [offset] relative to the bottom left of the element it belongs to. */
@Composable
fun SongContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    songs: List<Song>,
    offset: DpOffset,
    /** Shows "Remove from playlist", for songs listed in a playlist. */
    onRemoveFromPlaylist: (() -> Unit)? = null,
    /** What the songs are, e.g. the albums they are from; by default the number of songs if there are several. */
    title: String? = null,
    /** Offers to mark the songs as favorites. */
    showFavorites: Boolean = true,
    /** Opens with the playlists to add the songs to. */
    showPlaylistsFirst: Boolean = false,
    /** Called after an action got chosen (not when the menu is just closed), e.g. to end a selection. */
    onActionDone: () -> Unit = {},
    /** The YouTube Music album the songs are all of, if so: downloading them asks for its name and artists first. */
    youTubeAlbum: Album? = null,
    /**
     * The YouTube Music albums the songs are all of, if several: they get downloaded as albums, so the artist page
     * shows their progress.
     */
    youTubeAlbums: List<Album> = emptyList(),
    /** Leaves out what the selection bar it is opened from has buttons for: sharing, adding to the queue and to a playlist. */
    fromSelectionBar: Boolean = false,
) {
    val editor = LocalPlaylistEditor.current
    val addToQueue = LocalAddToQueue.current
    val playNext = LocalPlayNext.current
    val songDownloads = LocalSongDownloads.current
    if (editor == null && addToQueue == null && onRemoveFromPlaylist == null && songDownloads == null) return
    // YouTube Music results aren't in the library; the server downloads them first where it can
    val canAddToPlaylist = editor != null && (editor.canAddYouTube || songs.none { it.isYouTube })
    var showPlaylists by remember { mutableStateOf(showPlaylistsFirst) }
    // The playlists the song is in, see PlaylistEditor.playlistsContaining
    var showContainingPlaylists by remember { mutableStateOf(false) }
    // What the share item found to share, when it's both files and links: the user picks, as in the selection bar
    var shareMenu by remember { mutableStateOf<ShareOptions?>(null) }
    var isLoadingShare by remember { mutableStateOf(false) }
    var containingPlaylists by remember { mutableStateOf<Result<List<Playlist>>?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    // The menu forgets the songs when it closes, but the dialog outlives it
    var dialogSongs by remember { mutableStateOf(emptyList<Song>()) }
    // YouTube Music songs can be downloaded into the server's library
    val youTubeDownloads = LocalYouTubeDownloads.current
    val youTubeStatuses by (youTubeDownloads?.downloads ?: remember { MutableStateFlow(emptyMap<String, DownloadStatus>()) }).collectAsState()
    val youTubeVideoStatuses by (youTubeDownloads?.videoDownloads ?: remember { MutableStateFlow(emptyMap<String, DownloadStatus>()) }).collectAsState()
    var downloadDialogSong by remember { mutableStateOf<Song?>(null) }
    var downloadDialogAlbum by remember { mutableStateOf<Album?>(null) }
    val scope = rememberCoroutineScope()
    val playlists by (editor?.playlists ?: remember { MutableStateFlow(emptyList<Playlist>()) }).collectAsState()
    val favorites = LocalFavorites.current
    val streamFormatLookup = LocalStreamFormatLookup.current
    val startRadio = LocalStartRadio.current
    // Its replacement LocalClipboard has no way to create plain text entries in common code
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val favoriteIds by (favorites?.ids ?: remember { MutableStateFlow(emptySet<String>()) }).collectAsState()
    val downloadedSongIds = LocalDownloadedSongIds.current
    val pendingDownloads = LocalPendingSongDownloads.current
    val singleDownloadIds by (songDownloads?.singleSongIds ?: remember { MutableStateFlow(emptySet<String>()) }).collectAsState()

    LaunchedEffect(expanded) {
        if (!expanded) {
            showPlaylists = showPlaylistsFirst
            showContainingPlaylists = false
            shareMenu = null
        }
        else if (showPlaylistsFirst) editor?.refreshPlaylists()
    }
    val containingSong = songs.singleOrNull()?.takeIf { !it.isYouTube }
    // Where the song's file came from, e.g. its YouTube Music URL; the song lists don't carry it
    val repository = LocalMusicRepository.current
    val uriHandler = LocalUriHandler.current
    var sourceUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(expanded, containingSong) {
        sourceUrl = null
        if (expanded && containingSong != null) sourceUrl = repository.getSourceUrl(containingSong).getOrNull()
    }
    LaunchedEffect(showContainingPlaylists, containingSong) {
        containingPlaylists = null
        if (showContainingPlaylists && editor != null && containingSong != null) {
            containingPlaylists = editor.playlistsContaining(containingSong)
        }
    }
    fun finish() {
        onDismiss()
        onActionDone()
    }

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, offset = offset) {
        val header = title ?: if (songs.size > 1) "${songs.size} songs selected" else null
        if (header != null) {
            Text(
                header,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 280.dp),
            )
            HorizontalDivider()
        }
        val share = shareMenu
        if (share != null && songDownloads != null) {
            DropdownMenuItem(
                text = { Text("Back") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = { shareMenu = null },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (share.files.size > 1) "Share ${share.files.size} files" else "Share file") },
                leadingIcon = { Icon(Icons.Default.AudioFile, contentDescription = null) },
                onClick = {
                    songDownloads.shareSongs(share.files)
                    finish()
                },
            )
            DropdownMenuItem(
                text = { Text(if (share.links.size > 1) "Share ${share.links.size} YouTube links" else "Share YouTube link") },
                leadingIcon = { YouTubeIcon(size = 20.dp) },
                onClick = {
                    songDownloads.shareLinks(share.links)
                    finish()
                },
            )
        } else if (showContainingPlaylists && editor != null) {
            DropdownMenuItem(
                text = { Text("Back") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = { showContainingPlaylists = false },
            )
            HorizontalDivider()
            val result = containingPlaylists
            val found = result?.getOrNull()
            when {
                result == null -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = AccentColor, strokeWidth = 2.dp)
                }
                found == null || found.isEmpty() -> Text(
                    if (found == null) "Couldn't load the playlists" else "Not in any playlist",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                else -> found.forEach { playlist ->
                    DropdownMenuItem(
                        text = { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            editor.onOpenPlaylist(playlist.id)
                            onDismiss()
                        },
                    )
                }
            }
        } else if (!showPlaylists) {
            if (playNext != null) {
                DropdownMenuItem(
                    text = { Text("Play next") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null) },
                    onClick = {
                        playNext(songs)
                        finish()
                    },
                )
            }
            if (addToQueue != null && !fromSelectionBar) {
                DropdownMenuItem(
                    text = { Text("Add to queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                    onClick = {
                        addToQueue(songs)
                        finish()
                    },
                )
            }
            val radioSong = songs.singleOrNull()
            if (startRadio != null && radioSong != null) {
                DropdownMenuItem(
                    text = { Text("Start radio") },
                    leadingIcon = { Icon(Icons.Default.Radio, contentDescription = null) },
                    onClick = {
                        startRadio(radioSong)
                        finish()
                    },
                )
            }
            if (favorites != null && showFavorites) {
                val favoriteSongs = songs.filter { favorites.canBeFavorite(it.id) }
                if (favoriteSongs.isNotEmpty()) {
                    // Adds all unless all of them are favorites already
                    val add = favoriteSongs.any { it.id !in favoriteIds }
                    DropdownMenuItem(
                        text = { Text(if (add) "Add to favorites" else "Remove from favorites") },
                        leadingIcon = {
                            Icon(if (add) Icons.Default.FavoriteBorder else Icons.Default.Favorite, contentDescription = null)
                        },
                        onClick = {
                            favoriteSongs.forEach { favorites.set(FavoriteKind.Song, it.id, add) }
                            finish()
                        },
                    )
                }
            }
            if (canAddToPlaylist && !fromSelectionBar) {
                DropdownMenuItem(
                    text = { Text("Add to playlist") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                    onClick = {
                        editor?.refreshPlaylists()
                        showPlaylists = true
                    },
                )
            }
            if (editor != null && containingSong != null) {
                DropdownMenuItem(
                    text = { Text("Playlists with this song") },
                    leadingIcon = { Icon(Icons.Default.LibraryMusic, contentDescription = null) },
                    onClick = { showContainingPlaylists = true },
                )
            }
            val openAlbum = LocalOpenAlbum.current
            val albumId = songs.singleOrNull()?.albumId?.takeIf { it.isNotBlank() }
            if (openAlbum != null && albumId != null) {
                DropdownMenuItem(
                    text = { Text("Show album") },
                    leadingIcon = { Icon(Icons.Default.Album, contentDescription = null) },
                    onClick = {
                        openAlbum(albumId)
                        finish()
                    },
                )
            }
            if (songDownloads != null) {
                // YouTube Music results aren't in the library; they get downloaded to the server instead
                val downloadable = songs.filterNot { it.isYouTube }
                val missing = downloadable.filter {
                    it.id !in downloadedSongIds && it.id !in singleDownloadIds && it.id !in pendingDownloads
                }
                // Songs downloaded with a playlist stay as long as the playlist is downloaded
                val removable = downloadable.filter { it.id in singleDownloadIds }
                if (missing.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Download") },
                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                        onClick = {
                            songDownloads.downloadSongs(missing)
                            finish()
                        },
                    )
                } else if (removable.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Remove download") },
                        leadingIcon = { Icon(Icons.Default.FileDownloadOff, contentDescription = null) },
                        onClick = {
                            songDownloads.removeSongs(removable.map { it.id })
                            finish()
                        },
                    )
                }
                if (songDownloads.canShare && songs.isNotEmpty() && !fromSelectionBar) {
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        trailingIcon = if (isLoadingShare) {
                            { CircularProgressIndicator(Modifier.size(16.dp), color = AccentColor, strokeWidth = 2.dp) }
                        } else null,
                        onClick = {
                            if (isLoadingShare) return@DropdownMenuItem
                            isLoadingShare = true
                            scope.launch {
                                val options = try {
                                    shareOptions(songs, repository)
                                } finally {
                                    isLoadingShare = false
                                }
                                when {
                                    options.files.isEmpty() -> {}
                                    options.links.isEmpty() -> {
                                        songDownloads.shareSongs(options.files)
                                        finish()
                                    }
                                    else -> shareMenu = options
                                }
                            }
                        },
                    )
                }
            }
            if (youTubeDownloads != null) {
                fun DownloadStatus?.isMissing() = this == null || this is DownloadStatus.Failed
                // A single video may still be missing as music video; the dialog asks which to download
                val videoMissing = songs.singleOrNull()?.takeIf {
                    it.isYouTube && it.isVideo && youTubeDownloads.currentCapabilities.videoDownloads && youTubeVideoStatuses[it.id].isMissing()
                }
                val missing = songs.filter { song ->
                    song.isYouTube && (youTubeStatuses[song.id].isMissing() || song == videoMissing)
                }
                if (missing.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Download to library") },
                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                        onClick = {
                            val single = missing.singleOrNull()?.takeIf { songs.size == 1 }
                            when {
                                youTubeAlbum != null -> scope.launch {
                                    // The album as listed may lack its artists and songs
                                    downloadDialogAlbum = youTubeAlbum.takeIf { it.songs.isNotEmpty() }
                                        ?: runCatching { youTubeDownloads.getAlbum(youTubeAlbum.id) }
                                            .onFailure { if (it is CancellationException) throw it }
                                            .getOrElse { youTubeAlbum.copy(songs = songs) }
                                }
                                // Albums first: a song that is on an album and a single gets the album's tags
                                youTubeAlbums.size > 1 -> youTubeDownloads.downloadAlbums(
                                    youTubeAlbums.sortedBy { it.releaseType != null && it.releaseType != "Album" }
                                )
                                single != null -> downloadDialogSong = single
                                else -> youTubeDownloads.download(missing.map { YouTubeDownloadRequest(it) })
                            }
                            finish()
                        },
                    )
                }
            }
            sourceUrl?.let { url ->
                DropdownMenuItem(
                    text = { Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp)) },
                    leadingIcon = { YouTubeIcon(size = 20.dp) },
                    onClick = {
                        // E.g. no browser on the device
                        runCatching { uriHandler.openUri(url) }
                        onDismiss()
                    },
                )
            }
            val youTubeUrls = songs.mapNotNull { it.youTubeUrl }
            if (youTubeUrls.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text(if (youTubeUrls.size > 1) "Copy URLs" else "Copy URL") },
                    leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                    onClick = {
                        clipboard.setText(AnnotatedString(youTubeUrls.joinToString("\n")))
                        finish()
                    },
                )
            }
            if (streamFormatLookup != null && songs.any { it.isYouTube }) {
                DropdownMenuItem(
                    text = { Text("Show audio format") },
                    leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                    onClick = {
                        streamFormatLookup(songs.filter { it.isYouTube })
                        finish()
                    },
                )
            }
            if (onRemoveFromPlaylist != null) {
                DropdownMenuItem(
                    text = { Text("Remove from playlist") },
                    leadingIcon = { Icon(Icons.Default.PlaylistRemove, contentDescription = null) },
                    onClick = {
                        onRemoveFromPlaylist()
                        finish()
                    },
                )
            }
        } else if (editor != null) {
            DropdownMenuItem(
                text = { Text("Back") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = { showPlaylists = false },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("New playlist…", color = AccentColor) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, tint = AccentColor) },
                onClick = {
                    dialogSongs = songs
                    showCreateDialog = true
                    onDismiss()
                },
            )
            playlists.forEach { playlist ->
                DropdownMenuItem(
                    text = { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        editor.addToPlaylist(playlist, songs)
                        finish()
                    },
                )
            }
        }
    }

    downloadDialogSong?.let { song ->
        YouTubeDownloadDialog(
            song = song,
            onDownload = {
                downloadDialogSong = null
                youTubeDownloads?.download(it)
            },
            onDismiss = { downloadDialogSong = null },
        )
    }
    downloadDialogAlbum?.let { album ->
        YouTubeAlbumDownloadDialog(
            album = album,
            onDownload = { name, artists ->
                downloadDialogAlbum = null
                youTubeDownloads?.downloadAlbums(listOf(album), albumName = name, albumArtists = artists)
            },
            onDismiss = { downloadDialogAlbum = null },
        )
    }

    if (showCreateDialog && editor != null) {
        var name by remember { mutableStateOf("") }
        val create = {
            if (name.isNotBlank()) {
                editor.createPlaylist(name.trim(), dialogSongs)
                showCreateDialog = false
                onActionDone()
            }
        }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create New Playlist") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().textFieldFocus(),
                )
            },
            confirmButton = {
                Button(onClick = create, colors = ButtonDefaults.buttonColors(containerColor = AccentColor)) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }
}
