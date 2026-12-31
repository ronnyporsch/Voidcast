package de.ronnyporsch.voidcast

import de.ronnyporsch.voidcast.ui.components.clearOnEscape
import de.ronnyporsch.voidcast.ui.components.textFieldFocus
import de.ronnyporsch.voidcast.platform.KeyboardArea
import de.ronnyporsch.voidcast.ui.components.keyboardArea
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.domain.model.*
import de.ronnyporsch.voidcast.platform.GlobalShortcuts
import de.ronnyporsch.voidcast.platform.SharedText
import de.ronnyporsch.voidcast.platform.createHttpClient
import de.ronnyporsch.voidcast.platform.installGlobalShortcutListener
import de.ronnyporsch.voidcast.platform.rememberSystemFullscreen
import de.ronnyporsch.voidcast.ui.CoverArtUrlProvider
import de.ronnyporsch.voidcast.ui.LocalCoverArtUrlProvider
import de.ronnyporsch.voidcast.ui.LocalMusicRepository
import de.ronnyporsch.voidcast.ui.components.*
import de.ronnyporsch.voidcast.ui.navigation.DownloadsTab
import de.ronnyporsch.voidcast.ui.navigation.Navigator
import de.ronnyporsch.voidcast.ui.navigation.QueueTab
import de.ronnyporsch.voidcast.ui.navigation.Screen
import de.ronnyporsch.voidcast.ui.screen.albums.*
import de.ronnyporsch.voidcast.ui.screen.downloads.DownloadsButton
import de.ronnyporsch.voidcast.ui.screen.downloads.DownloadsScreen
import de.ronnyporsch.voidcast.ui.screen.favorites.FavoriteSongsScreen
import de.ronnyporsch.voidcast.ui.screen.library.*
import de.ronnyporsch.voidcast.ui.screen.login.LoginEffect
import de.ronnyporsch.voidcast.ui.screen.login.LoginScreen
import de.ronnyporsch.voidcast.ui.screen.login.LoginViewModel
import de.ronnyporsch.voidcast.ui.screen.newreleases.NewReleasesEvent
import de.ronnyporsch.voidcast.ui.screen.newreleases.NewReleasesScreen
import de.ronnyporsch.voidcast.ui.screen.newreleases.NewReleasesViewModel
import de.ronnyporsch.voidcast.ui.screen.player.*
import de.ronnyporsch.voidcast.ui.screen.playlist.PlaylistDetailEffect
import de.ronnyporsch.voidcast.ui.screen.playlist.PlaylistDetailScreen
import de.ronnyporsch.voidcast.ui.screen.playlist.PlaylistDetailViewModel
import de.ronnyporsch.voidcast.ui.screen.search.SearchEffect
import de.ronnyporsch.voidcast.ui.screen.search.SearchEvent
import de.ronnyporsch.voidcast.ui.screen.search.SearchScreen
import de.ronnyporsch.voidcast.ui.screen.search.SearchViewModel
import de.ronnyporsch.voidcast.ui.screen.settings.SettingsEffect
import de.ronnyporsch.voidcast.ui.screen.settings.SettingsScreen
import de.ronnyporsch.voidcast.ui.screen.settings.SettingsViewModel
import de.ronnyporsch.voidcast.ui.screen.videos.MusicVideosScreen
import de.ronnyporsch.voidcast.ui.screen.wrapped.WrappedScreen
import de.ronnyporsch.voidcast.ui.screen.wrapped.WrappedViewModel
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SearchPlaceholderGray
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.VoidcastTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun App() {
    // Cover art is loaded from the music server, whose certificate may only be accepted by our HTTP client
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .components { add(KtorNetworkFetcherFactory(httpClient = { createHttpClient() })) }
            .build()
    }
    // The connection and the player outlive the UI, e.g. an Android activity that gets closed while playing
    val session = remember { AppSession.get() }
    val settingsHolder = session.settingsHolder
    val connection = session.connection
    val repository = connection.repository
    val youTube = remember { YouTubeService(connection, settingsHolder) }
    val youTubeCapabilities by youTube.capabilities.collectAsState(youTube.currentCapabilities)
    // With saved login info, start directly on the library while auto-login is still connecting in the background
    val loggedIn = remember { session.autoLoginStatus.value.let { it != AutoLoginStatus.None && it !is AutoLoginStatus.Rejected } }
    val navigator = remember { Navigator(if (loggedIn) Screen.Library(LibrarySelection.PlaylistOverview) else Screen.Login) }
    val playerViewModel = session.playerViewModel
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val playlistEditor = remember {
        PlaylistEditor(
            repository,
            scope,
            youTube,
            onPlaylistChanged = repository::changed,
            onOpenPlaylist = { navigator.push(Screen.PlaylistSongs(it)) },
        ) { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }
    val addToQueue: (List<Song>) -> Unit = remember {
        { songs ->
            playerViewModel.onEvent(PlayerEvent.AddToQueue(songs))
            val what = songs.singleOrNull()?.let { "\"${it.title}\"" } ?: "${songs.size} songs"
            scope.launch { snackbarHostState.showSnackbar("Added $what to the queue", duration = SnackbarDuration.Short) }
        }
    }
    val openAlbum: (String) -> Unit = remember { { navigator.push(Screen.AlbumSongs(it)) } }
    val playNext: (List<Song>) -> Unit = remember {
        { songs ->
            playerViewModel.onEvent(PlayerEvent.PlayNext(songs))
            val what = songs.singleOrNull()?.let { "\"${it.title}\"" } ?: "${songs.size} songs"
            scope.launch { snackbarHostState.showSnackbar("Playing $what next", duration = SnackbarDuration.Short) }
        }
    }
    // Only the latest radio started gets played
    var radioJob by remember { mutableStateOf<Job?>(null) }
    val startRadio: (Song) -> Unit = remember {
        { song ->
            radioJob?.cancel()
            radioJob = scope.launch {
                val loading = launch { snackbarHostState.showSnackbar("Starting the radio of \"${song.title}\"…", duration = SnackbarDuration.Short) }
                val songs = runCatching { youTube.getRadio(song) }.onFailure { if (it is CancellationException) throw it }
                loading.cancel()
                songs.onSuccess { radio -> playerViewModel.onEvent(PlayerEvent.PlayRadio(song, radio.songs, radio::loadMore)) }
                    .onFailure { snackbarHostState.showSnackbar("Couldn't start the radio: ${it.message}", duration = SnackbarDuration.Short) }
            }
        }
    }
    val lookUpStreamFormat: (List<Song>) -> Unit = remember {
        { songs ->
            scope.launch {
                // Each lookup runs yt-dlp on the server; the rows show the formats as they arrive
                val formats = songs.map { song ->
                    async { runCatching { youTube.lookUpStreamFormat(song) }.onFailure { if (it is CancellationException) throw it } }
                }.awaitAll()
                val single = songs.singleOrNull()
                val message = when {
                    single != null -> formats.single().fold(
                        onSuccess = { format -> format?.description()?.let { "\"${single.title}\": $it" } ?: "No audio format known for \"${single.title}\"" },
                        onFailure = { "Couldn't look up the audio format: ${it.message}" },
                    )
                    formats.any { it.isFailure } -> "Couldn't look up the audio format of ${formats.count { it.isFailure }} of ${songs.size} songs"
                    else -> "Looked up the audio format of ${songs.size} songs"
                }
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
        }
    }
    val loadAlbumSongs: suspend (List<Album>) -> List<Song> = remember {
        { albums ->
            val loaded = coroutineScope {
                albums.map { album ->
                    async {
                        when {
                            album.songs.isNotEmpty() -> Result.success(album.songs)
                            album.id.isYouTubeId -> runCatching { youTube.getAlbum(album.id).songs }
                                .onFailure { if (it is CancellationException) throw it }
                            else -> repository.getAlbum(album.id).map { it.songs }
                        }
                    }
                }.awaitAll()
            }
            val failed = loaded.count { it.isFailure }
            if (failed > 0) {
                val what = albums.singleOrNull()?.let { "\"${it.name}\"" } ?: "$failed of ${albums.size} albums"
                scope.launch { snackbarHostState.showSnackbar("Couldn't load the songs of $what", duration = SnackbarDuration.Short) }
            }
            loaded.flatMap { it.getOrDefault(emptyList()) }
        }
    }
    LaunchedEffect(youTube) {
        youTube.albumDownloadFailures.collect { albums ->
            val what = albums.singleOrNull()?.let { "\"${it.name}\"" } ?: "${albums.size} albums"
            snackbarHostState.showSnackbar("Couldn't load the songs of $what to download them", duration = SnackbarDuration.Short)
        }
    }
    val libraryViewModel = remember {
        LibraryViewModel(
            repository,
            awaitingConnection = loggedIn,
            cachedPlaylists = repository::cachedPlaylists,
            storedPlaylist = repository::storedPlaylist,
            playlistChanges = repository.playlistChanges,
            downloads = connection.downloads,
            favorites = connection.favorites,
            // The orders and open folders are kept, but the app always starts on the playlists
            initialView = settingsHolder.settings.value.libraryView.copy(category = LibraryCategory.Playlists),
            onViewChanged = { view -> settingsHolder.update { copy(libraryView = view) } },
        )
    }
    val searchViewModel = remember { SearchViewModel(repository, youTube) }
    val newReleasesViewModel = remember {
        NewReleasesViewModel(youTube)
    }
    val coverArtUrlProvider = remember { CoverArtUrlProvider(repository) }
    // Touch drags scroll, so songs can only be dragged with a mouse
    val songDragAndDrop = remember { if (getPlatform().isMobile) null else SongDragAndDrop() }

    // (Re)load the library whenever a server got connected, it may be a different one
    LaunchedEffect(connection) {
        connection.connections.collect { count ->
            if (count > 0) {
                libraryViewModel.onEvent(LibraryEvent.Refresh)
                newReleasesViewModel.onEvent(NewReleasesEvent.Connected)
            }
        }
    }

    LaunchedEffect(session) {
        session.autoLoginStatus.collect { status ->
            when (status) {
                is AutoLoginStatus.Rejected -> if (navigator.currentScreen.value !is Screen.Login) {
                    navigator.replaceAll(Screen.Login)
                    snackbarHostState.showSnackbar("Login failed: ${status.message}", withDismissAction = true)
                }
                // Meanwhile show the playlists stored on the device; the top bar tells why
                is AutoLoginStatus.Retrying -> libraryViewModel.onEvent(LibraryEvent.ConnectionFailed)
                AutoLoginStatus.None, AutoLoginStatus.Connecting, AutoLoginStatus.Connected -> {}
            }
        }
    }

    LaunchedEffect(libraryViewModel) {
        libraryViewModel.effects.collectLatest { effect ->
            when (effect) {
                is LibraryEffect.NavigateToArtist ->
                    navigator.push(Screen.ArtistAlbums(effect.artistId, effect.artistName))
                is LibraryEffect.NavigateToAlbum ->
                    navigator.push(Screen.AlbumSongs(effect.albumId))
                is LibraryEffect.NavigateToPlaylist ->
                    navigator.push(Screen.PlaylistSongs(effect.playlistId))
                LibraryEffect.NavigateToFavoriteSongs ->
                    navigator.push(Screen.FavoriteSongs)
                is LibraryEffect.NavigateToGenre ->
                    navigator.push(Screen.GenreSongs(effect.genre))
                is LibraryEffect.PlaySongs ->
                    playSongs(playerViewModel, effect.songs, effect.startIndex, effect.shuffle, effect.source)
            }
        }
    }

    LaunchedEffect(connection) {
        connection.favorites.errors.collect { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(connection) {
        connection.downloads.deferred.collect {
            snackbarHostState.showSnackbar("Not on wifi: the download starts once you are", duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(connection) {
        connection.downloads.shareErrors.collect { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(playerViewModel) {
        playerViewModel.effects.collect { effect ->
            when (effect) {
                is PlayerEffect.PlaybackError ->
                    snackbarHostState.showSnackbar("Playback failed: ${effect.message}", withDismissAction = true)
                is PlayerEffect.Message ->
                    snackbarHostState.showSnackbar(effect.message, duration = SnackbarDuration.Short)
            }
        }
    }

    LaunchedEffect(playerViewModel) {
        installGlobalShortcutListener()
        GlobalShortcuts.skip.collect { next -> playerViewModel.onEvent(if (next) PlayerEvent.Next else PlayerEvent.Previous) }
    }
    LaunchedEffect(playerViewModel) {
        GlobalShortcuts.playPause.collect { playerViewModel.onEvent(PlayerEvent.PlayPause) }
    }
    LaunchedEffect(playerViewModel) {
        GlobalShortcuts.seek.collect { forward -> playerViewModel.onEvent(seekStep(forward)) }
    }

    LaunchedEffect(searchViewModel) {
        searchViewModel.effects.collectLatest { effect ->
            when (effect) {
                is SearchEffect.NavigateToArtist ->
                    navigator.push(Screen.ArtistAlbums(effect.artistId, effect.artistName))
                is SearchEffect.NavigateToAlbum ->
                    navigator.push(Screen.AlbumSongs(effect.albumId))
                is SearchEffect.NavigateToPlaylist ->
                    navigator.push(Screen.PlaylistSongs(effect.playlistId))
                is SearchEffect.PlaySongs ->
                    playSongs(playerViewModel, effect.songs, effect.startIndex, null)
            }
        }
    }

    val downloadedSongIds by connection.downloads.downloadedSongIds.collectAsState()
    val queuedSongIds by connection.downloads.queuedSongIds.collectAsState()
    val downloadingSongIds by connection.downloads.downloadingSongIds.collectAsState()
    val downloadedCollections by connection.downloads.collections.collectAsState()
    val pendingSongDownloads = remember(queuedSongIds, downloadingSongIds) {
        PendingSongDownloads(queuedSongIds, downloadingSongIds)
    }

    val selectionBarHost = remember { SelectionBarHost() }
    val autoLoginStatus by session.autoLoginStatus.collectAsState()

    // Pulling down a screen (mobile) or the refresh button (desktop) tries to reach the server again, or once
    // connected reloads what the screen shows
    var screenGeneration by remember { mutableIntStateOf(0) }
    val refresh: suspend () -> Unit = {
        val status = session.autoLoginStatus.value
        val screen = navigator.currentScreen.value
        // Desktop: the sidebar next to the screen shows the library as well
        if (screen !is Screen.Library && !getPlatform().isMobile && status is AutoLoginStatus.Connected) {
            libraryViewModel.onEvent(LibraryEvent.Refresh)
        }
        when {
            status is AutoLoginStatus.Retrying -> {
                session.retryConnection()
                session.autoLoginStatus.first { it != status }
            }
            status == AutoLoginStatus.Connecting -> session.autoLoginStatus.first { it != status }
            else -> when (screen) {
                is Screen.Library -> coroutineScope {
                    launch { connection.favorites.reload() }
                    libraryViewModel.onEvent(LibraryEvent.Refresh)
                    libraryViewModel.state.first { !it.isLoading }
                }
                Screen.FavoriteSongs -> connection.favorites.reload()
                Screen.Search -> searchViewModel.onEvent(SearchEvent.Search)
                Screen.NewReleases -> newReleasesViewModel.onEvent(NewReleasesEvent.Load)
                // Their view models load everything again when created
                else -> screenGeneration++
            }
        }
    }

    var refreshing by remember { mutableStateOf(false) }
    val startRefresh = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                try {
                    refresh()
                } finally {
                    refreshing = false
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        GlobalShortcuts.refresh.collect {
            val screen = navigator.currentScreen.value
            if (screen !is Screen.Login && screen !is Screen.Player) startRefresh()
        }
    }

    val autoScroll = remember { AutoScroll() }
    VoidcastTheme {
        CompositionLocalProvider(
            LocalAutoScroll provides autoScroll,
            LocalSelectionBarHost provides selectionBarHost,
            LocalCoverArtUrlProvider provides coverArtUrlProvider,
            LocalMusicRepository provides repository,
            LocalPlaylistEditor provides playlistEditor,
            LocalAddToQueue provides addToQueue,
            LocalPlayNext provides playNext,
            LocalOpenAlbum provides openAlbum,
            LocalAlbumSongs provides loadAlbumSongs,
            LocalStreamFormatLookup provides lookUpStreamFormat.takeIf { youTubeCapabilities.available },
            LocalStartRadio provides startRadio.takeIf { youTubeCapabilities.radio },
            LocalYouTubeAlbumArtistsEditable provides youTubeCapabilities.albumArtists,
            LocalYouTubeDownloads provides youTube.takeIf { youTubeCapabilities.canDownload },
            LocalFavorites provides connection.favorites,
            LocalSongDragAndDrop provides songDragAndDrop,
            LocalDownloadedSongIds provides downloadedSongIds,
            LocalPendingSongDownloads provides pendingSongDownloads,
            LocalDownloadedCollections provides downloadedCollections,
            LocalSongDownloads provides connection.downloads.takeIf { it.isSupported },
        ) {
        Box(Modifier.fillMaxSize()) {
        PendingYouTubeAdditionDialog(playlistEditor)
        val currentEntry by navigator.currentEntry.collectAsState()
        val currentScreen = currentEntry.screen
        // Text shared from another app, e.g. a song from Shazam, is searched for once logged in
        val sharedText by SharedText.pending.collectAsState()
        val loggedOut = currentScreen is Screen.Login
        LaunchedEffect(sharedText, loggedOut) {
            if (sharedText == null || loggedOut) return@LaunchedEffect
            val text = SharedText.take() ?: return@LaunchedEffect
            searchViewModel.onEvent(SearchEvent.QueryChanged(text))
            if (navigator.currentScreen.value !is Screen.Search) navigator.push(Screen.Search)
        }
        // The visit of the library the sidebar opened with the keyboard: Up/Down replace it rather than each adding one
        // to the history
        var keyOpenedEntryId by remember { mutableStateOf<Long?>(null) }
        // The pane starts loading right away, not only once the library screen got composed and shows it as well
        val openInLibrary: (LibrarySelection) -> Unit = { selection ->
            libraryViewModel.onEvent(LibraryEvent.Show(selection))
            navigator.push(Screen.Library(selection))
        }
        val openFromSidebarByKey: (LibrarySelection) -> Unit = { selection ->
            libraryViewModel.onEvent(LibraryEvent.Show(selection))
            if (navigator.currentEntry.value.id == keyOpenedEntryId) {
                navigator.replace(Screen.Library(selection))
            } else {
                navigator.push(Screen.Library(selection))
                keyOpenedEntryId = navigator.currentEntry.value.id
            }
        }
        val playerState by playerViewModel.stateWithoutPosition.collectAsState()
        val hasSong = playerState.playback.currentSong != null
        // What another device plays isn't known to be of a playlist, album or artist
        val playbackSource = playerState.source.takeIf { hasSong && playerState.remoteDevice == null }
        // Marked in the playlists sidebar
        val playingPlaylistId = (playbackSource as? PlaybackSource.Playlist)?.id
        val isMobile = remember { getPlatform().isMobile }

        // System back (Android back button/gesture) navigates within the app while there is a previous screen.
        // Keyed on currentScreen so this scope recomposes on navigation (the back stack itself isn't observable).
        // Desktop and web get it from Escape, which only leaves the search there, clearing it
        val canGoBack = remember(currentScreen) { navigator.canGoBack() }
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = if (isMobile) canGoBack else currentScreen is Screen.Search && canGoBack,
            onBackCompleted = {
                if (!isMobile) searchViewModel.onEvent(SearchEvent.QueryChanged(""))
                navigator.pop()
            },
        )

        // The video of the current song, over the whole app (and screen)
        var videoFullscreen by remember { mutableStateOf(false) }
        // Entered by turning the phone sideways; turning it back leaves it again
        var fullscreenByRotation by remember { mutableStateOf(false) }
        val systemFullscreen = rememberSystemFullscreen(onExited = { videoFullscreen = false })
        val setVideoFullscreen: (Boolean) -> Unit = { enabled ->
            videoFullscreen = enabled
            fullscreenByRotation = false
            // Right away: browsers only allow fullscreen while handling the click
            systemFullscreen.set(enabled, landscape = (playerState.videoAspectRatio ?: (16f / 9f)) >= 1f)
        }
        val showVideoFullscreen = videoFullscreen && playerState.isVideo && hasSong
        LaunchedEffect(showVideoFullscreen) {
            if (!showVideoFullscreen && videoFullscreen) setVideoFullscreen(false)
        }
        // F toggles it, but only while a video is playing
        val videoPlaying = playerState.isVideo && hasSong
        LaunchedEffect(videoPlaying) {
            if (videoPlaying) GlobalShortcuts.toggleVideoFullscreen.collect { setVideoFullscreen(!videoFullscreen) }
        }
        // The visit of the player that was opened for its lyrics: hiding them with Ctrl+L goes back to the screen before
        var lyricsVisitId by remember { mutableStateOf<Long?>(null) }
        val openPlayerForLyrics = {
            navigator.push(Screen.Player)
            lyricsVisitId = navigator.currentEntry.value.id
        }
        // On the player screen: hides the lyrics if shown (leaving the player if it was opened for them), else shows them
        val toggleLyricsOnPlayer = {
            val leavePlayer = playerState.showLyrics && navigator.currentEntry.value.id == lyricsVisitId
            playerViewModel.onEvent(PlayerEvent.ToggleLyrics)
            lyricsVisitId = null
            if (leavePlayer) navigator.pop()
        }
        // Ctrl+L: elsewhere opens the player with the lyrics shown, like the mini player's lyrics button
        val canToggleLyrics = hasSong && playerState.lyrics is LyricsState.Loaded && currentScreen !is Screen.Login
        LaunchedEffect(canToggleLyrics) {
            if (canToggleLyrics) GlobalShortcuts.toggleLyrics.collect {
                if (navigator.currentScreen.value is Screen.Player) {
                    toggleLyricsOnPlayer()
                } else {
                    playerViewModel.onEvent(PlayerEvent.ShowLyrics)
                    openPlayerForLyrics()
                }
            }
        }
        // Ctrl+Q shows the queue, or leaves it if it's shown already, like the mini player's queue button
        val canToggleQueue = hasSong && currentScreen !is Screen.Login
        LaunchedEffect(canToggleQueue) {
            if (canToggleQueue) GlobalShortcuts.toggleQueue.collect {
                if (navigator.currentScreen.value is Screen.Queue) navigator.pop()
                else navigator.push(Screen.Queue(QueueTab.Queue))
            }
        }
        // Desktop and web: Escape (their back) hides the lyrics, like Ctrl+L, and leaves the queue, like Ctrl+Q
        val lyricsShown = currentScreen is Screen.Player && playerState.showLyrics &&
            (playerState.lyrics is LyricsState.Loaded || playerState.lyrics == LyricsState.Loading)
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = !isMobile && (lyricsShown || (currentScreen is Screen.Queue && canGoBack)),
            onBackCompleted = {
                if (navigator.currentScreen.value is Screen.Queue) navigator.pop() else toggleLyricsOnPlayer()
            },
        )
        // Ctrl+H opens the start page, like the Home button
        val goHome = {
            val home = Screen.Library(LibrarySelection.PlaylistOverview)
            if (navigator.currentScreen.value != home) navigator.push(home)
        }
        val loggedInScreen = currentScreen !is Screen.Login
        LaunchedEffect(loggedInScreen) {
            if (loggedInScreen) GlobalShortcuts.goHome.collect { goHome() }
        }
        // Phones: a video on the player screen goes fullscreen in landscape orientation, like in YouTube's app
        val windowSize = LocalWindowInfo.current.containerSize
        val isLandscape = windowSize.width > windowSize.height
        val videoOnPlayerScreen = currentScreen is Screen.Player && playerState.isVideo
        LaunchedEffect(isLandscape, videoOnPlayerScreen) {
            if (!isMobile) return@LaunchedEffect
            if (isLandscape && videoOnPlayerScreen && !videoFullscreen) {
                videoFullscreen = true
                fullscreenByRotation = true
                // Without locking the orientation, so turning the phone back works
                systemFullscreen.set(true, landscape = false)
            } else if (!isLandscape && fullscreenByRotation) {
                setVideoFullscreen(false)
            }
        }
        // Back leaves fullscreen first
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = showVideoFullscreen,
            onBackCompleted = { setVideoFullscreen(false) },
        )
        // Back while the keyboard is open (e.g. its hide button) only closes it. The keyboard should get it before
        // the app, but a handler that got enabled after the keyboard opened (typing opens the search screen) wins
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = imeVisible,
            onBackCompleted = {
                keyboard?.hide()
                focusManager.clearFocus()
            },
        )

        // Back ends a selection (mobile) first
        val selectionBar = selectionBarHost.current
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = selectionBar != null,
            onBackCompleted = { selectionBarHost.current?.onClear() },
        )

        Scaffold(
            // Mouse back/forward buttons work anywhere in the window, including the top/bottom bars
            modifier = Modifier.onMouseNavigation(
                onBack = { if (navigator.canGoBack()) navigator.pop() },
                onForward = { if (navigator.canGoForward()) navigator.forward() }
            ).autoScrollHost(autoScroll, MaterialTheme.colorScheme.onSurface),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { AppSnackbarHost(snackbarHostState) },
            topBar = {
                if (currentScreen !is Screen.Login && currentScreen !is Screen.Player) {
                    val searchState by searchViewModel.state.collectAsState()
                    val searchFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        installGlobalShortcutListener()
                        GlobalShortcuts.focusSearch.collect { searchFocusRequester.requestFocus() }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val onSearchQueryChange = { query: String ->
                            searchViewModel.onEvent(SearchEvent.QueryChanged(query))
                            // Results only show while there is a query; clearing it goes back
                            if (query.isEmpty()) {
                                if (currentScreen is Screen.Search) navigator.pop()
                            } else if (currentScreen !is Screen.Search) {
                                navigator.push(Screen.Search)
                            }
                        }
                        // Touch screens have the Library tab of the bottom bar instead
                        if (!isMobile) {
                            TooltipIconButton(
                                onClick = goHome,
                                icon = Icons.Default.Home,
                                contentDescription = "Home (Ctrl+H)",
                                tint = SpotifyLightGray,
                            )
                        }
                        OutlinedTextField(
                            value = searchState.query,
                            onValueChange = onSearchQueryChange,
                            // Explicit color: the theme's text styles hardcode white, which overrides the placeholder color
                            placeholder = { Text("Search artists, albums, songs...", color = SearchPlaceholderGray) },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocusRequester)
                                .textFieldFocus()
                                .clearOnEscape(searchState.query) { onSearchQueryChange("") },
                            singleLine = true,
                            // Enter searches again, e.g. to get back to the results after opening one
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                if (searchState.query.isNotBlank()) {
                                    searchViewModel.onEvent(SearchEvent.Search)
                                    if (currentScreen !is Screen.Search) navigator.push(Screen.Search)
                                }
                            }),
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = if (searchState.query.isEmpty()) null else {
                                { ClearSearchButton(onClick = { onSearchQueryChange("") }) }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentColor,
                                cursorColor = AccentColor,
                            ),
                            shape = RoundedCornerShape(8.dp),
                        )
                        // Touch screens pull the screen down instead
                        if (!isMobile) {
                            TooltipIconButton(
                                onClick = startRefresh,
                                icon = Icons.Default.Refresh,
                                contentDescription = "Refresh (F5)",
                                tint = SpotifyLightGray,
                                enabled = !refreshing,
                            )
                        }
                        val deviceDownloads = connection.downloads.takeIf { it.isSupported }
                        DownloadsButton(youTube, deviceDownloads, isOpen = currentScreen is Screen.Downloads) {
                            if (currentScreen is Screen.Downloads) {
                                navigator.pop()
                            } else {
                                val youTubeDownloads = youTube.requestedSongs.value.isNotEmpty() || deviceDownloads == null
                                navigator.push(Screen.Downloads(if (youTubeDownloads) DownloadsTab.YouTube else DownloadsTab.Device))
                            }
                        }
                        // While something plays, the mini player has it
                        if (!hasSong) DevicesButton(playerState, playerViewModel::onEvent)
                        (autoLoginStatus as? AutoLoginStatus.Retrying)?.let { status ->
                            ServerUnreachableButton(status.message, onRetry = session::retryConnection)
                        }
                    }
                }
            },
            bottomBar = {
                if (currentScreen !is Screen.Login && currentScreen !is Screen.Player) {
                    Column {
                        if (hasSong) {
                            MiniPlayer(
                                viewModel = playerViewModel,
                                onArtistClick = { name ->
                                    navigator.push(Screen.ArtistAlbums(playerState.playback.currentSong?.youTubeArtistId(name), name))
                                },
                                onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                                onClick = { navigator.push(Screen.Player) },
                                onLyricsClick = openPlayerForLyrics,
                                onQueueClick = { tab -> toggleQueue(navigator, tab) },
                                openQueueTab = (currentScreen as? Screen.Queue)?.tab,
                            )
                        } else {
                            Box(Modifier.height(66.dp))
                        }
                        if (selectionBar != null) {
                            SelectionActionBar(selectionBar)
                        } else {
                            // Only Jellyfin libraries have music videos
                            val serverType by connection.serverType.collectAsState()
                            val savedServerType = settingsHolder.settings.collectAsState().value.serverType
                            BottomNavigationBar(
                                currentScreen,
                                navigator,
                                showVideos = (serverType ?: savedServerType) == ServerType.Jellyfin,
                                playingScreen = when {
                                    !hasSong -> null
                                    playbackSource != null -> playbackSource.toScreen()
                                    // Songs from elsewhere, e.g. a search or a radio: the queue shows what plays
                                    else -> Screen.Queue(QueueTab.Queue)
                                },
                                playbackSource = playbackSource,
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .onKeyEvent { event ->
                        if (isMobile && (onSeekKey(event, playerViewModel) || onFullscreenKey(event))) return@onKeyEvent true
                        if (event.type == KeyEventType.KeyUp) {
                            when (event.key) {
                                Key.MediaPlayPause -> {
                                    playerViewModel.onEvent(PlayerEvent.PlayPause)
                                    true
                                }
                                Key.MediaNext -> {
                                    playerViewModel.onEvent(PlayerEvent.Next)
                                    true
                                }
                                Key.MediaPrevious -> {
                                    playerViewModel.onEvent(PlayerEvent.Previous)
                                    true
                                }
                                else -> false
                            }
                        } else false
                    },
            ) {
            Row(Modifier.fillMaxSize()) {
                // Desktop: the library has the sidebar built in; every other screen gets it next to it
                val showSidebar = !isMobile && currentScreen !is Screen.Login &&
                    currentScreen !is Screen.Library && currentScreen !is Screen.Player
                if (showSidebar) {
                    DesktopLibrarySidebar(
                        viewModel = libraryViewModel,
                        playingPlaylistId = playingPlaylistId,
                        onOpen = openInLibrary,
                        onKeyOpen = openFromSidebarByKey,
                        modifier = Modifier
                            .padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
                            .width(280.dp)
                            .fillMaxHeight(),
                    )
                }
            // Only touch screens: a mouse wheel scrolled up at the top would pull too
            val canRefresh = isMobile && currentScreen !is Screen.Login && currentScreen !is Screen.Player &&
                currentScreen !is Screen.Queue
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = startRefresh,
                enabled = canRefresh,
                modifier = Modifier.weight(1f).fillMaxHeight().keyboardArea(KeyboardArea.Main),
            ) {
                // Each visit of a screen starts afresh, apart from how far it was scrolled when going back or forward to it
                CompositionLocalProvider(LocalScrollPositions provides currentEntry.scrollPositions) {
                key(currentEntry.id, screenGeneration) {
                when (val screen = currentScreen) {
                    is Screen.Login -> {
                        val vm = remember { LoginViewModel(connection, settingsHolder.settings.value) }
                        LaunchedEffect(vm) {
                            vm.effects.collectLatest { effect ->
                                when (effect) {
                                    LoginEffect.NavigateToLibrary -> navigator.replaceAll(Screen.Library(LibrarySelection.PlaylistOverview))
                                }
                            }
                        }
                        LoginScreen(vm)
                    }

                    is Screen.Library -> {
                        LaunchedEffect(screen) {
                            val selection = screen.selection
                            if (selection != null) {
                                libraryViewModel.onEvent(LibraryEvent.Show(selection))
                            } else {
                                // Remember what the pane shows, so going back to this screen shows it again
                                val shown = libraryViewModel.state.mapNotNull { it.selection }.first()
                                navigator.replace(Screen.Library(shown))
                            }
                        }
                        LibraryScreen(
                            viewModel = libraryViewModel,
                            currentSongId = playerState.playback.currentSong?.id,
                            playingPlaylistId = playingPlaylistId,
                            onOpen = openInLibrary,
                            onKeyOpen = openFromSidebarByKey,
                        )
                    }

                    is Screen.ArtistAlbums -> {
                        val vm = remember(screen.artistId, screen.artistName) {
                            ArtistAlbumsViewModel(screen.artistId, screen.artistName, repository, youTube)
                        }
                        LaunchedEffect(vm) {
                            vm.effects.collectLatest { effect ->
                                when (effect) {
                                    is ArtistAlbumsEffect.NavigateToAlbum ->
                                        navigator.push(Screen.AlbumSongs(effect.albumId))
                                    is ArtistAlbumsEffect.NavigateToArtist ->
                                        navigator.push(Screen.ArtistAlbums(effect.artistId, effect.artistName))
                                    is ArtistAlbumsEffect.SwitchToArtist -> navigator.replace(
                                        Screen.ArtistAlbums(effect.artistId, effect.artistName),
                                        keepScrollPositions = false,
                                    )
                                    is ArtistAlbumsEffect.PlaySongs -> playSongs(
                                        playerViewModel, effect.songs, effect.startIndex, effect.shuffle,
                                        PlaybackSource.Artist(screen.artistId, screen.artistName),
                                    )
                                    is ArtistAlbumsEffect.PlayVideos -> {
                                        playSongs(playerViewModel, effect.videos, effect.startIndex, null)
                                        // Where the picture shows
                                        navigator.push(Screen.Player)
                                    }
                                }
                            }
                        }
                        ArtistAlbumsScreen(
                            viewModel = vm,
                            currentSongId = playerState.playback.currentSong?.id
                        )
                    }

                    is Screen.AlbumSongs -> {
                        val vm = remember(screen.albumId) {
                            AlbumDetailViewModel(screen.albumId, repository, youTube)
                        }
                        LaunchedEffect(vm) {
                            vm.effects.collectLatest { effect ->
                                when (effect) {
                                    is AlbumDetailEffect.PlaySongs ->
                                        playSongs(playerViewModel, effect.songs, effect.startIndex, effect.shuffle, PlaybackSource.Album(screen.albumId))
                                    is AlbumDetailEffect.NavigateToArtist ->
                                        navigator.push(Screen.ArtistAlbums(effect.artistId, effect.artistName))
                                }
                            }
                        }
                        AlbumDetailScreen(
                            viewModel = vm,
                            currentSongId = playerState.playback.currentSong?.id
                        )
                    }

                    is Screen.PlaylistSongs -> {
                        val vm = remember(screen.playlistId) {
                            PlaylistDetailViewModel(screen.playlistId, repository, repository.playlistChanges)
                        }
                        LaunchedEffect(vm) {
                            vm.effects.collectLatest { effect ->
                                when (effect) {
                                    is PlaylistDetailEffect.PlaySongs ->
                                        playSongs(playerViewModel, effect.songs, effect.startIndex, effect.shuffle, PlaybackSource.Playlist(screen.playlistId))
                                    is PlaylistDetailEffect.NavigateToArtist ->
                                        navigator.push(Screen.ArtistAlbums(null, effect.artistName))
                                    is PlaylistDetailEffect.NavigateToAlbum ->
                                        navigator.push(Screen.AlbumSongs(effect.albumId))
                                }
                            }
                        }
                        PlaylistDetailScreen(
                            viewModel = vm,
                            currentSongId = playerState.playback.currentSong?.id
                        )
                    }

                    is Screen.FavoriteSongs -> {
                        val libraryState by libraryViewModel.state.collectAsState()
                        FavoriteSongsScreen(
                            songs = libraryState.favoriteSongs,
                            onPlay = { songs, startIndex, shuffle -> playSongs(playerViewModel, songs, startIndex, shuffle) },
                            onArtistClick = { name -> navigator.push(Screen.ArtistAlbums(null, name)) },
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                            currentSongId = playerState.playback.currentSong?.id,
                        )
                    }

                    is Screen.GenreSongs -> {
                        GenreSongsScreen(
                            genre = screen.genre,
                            repository = repository,
                            onPlay = { songs, startIndex, shuffle -> playSongs(playerViewModel, songs, startIndex, shuffle) },
                            onArtistClick = { name -> navigator.push(Screen.ArtistAlbums(null, name)) },
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                            onGenreArtistClick = { navigator.push(Screen.ArtistAlbums(it.id.ifEmpty { null }, it.name)) },
                            currentSongId = playerState.playback.currentSong?.id,
                        )
                    }

                    is Screen.Player -> {
                        PlayerScreen(
                            viewModel = playerViewModel,
                            youTube = youTube,
                            isVideoFullscreen = showVideoFullscreen,
                            onToggleVideoFullscreen = { setVideoFullscreen(!videoFullscreen) },
                            onArtistClick = { name ->
                                navigator.push(Screen.ArtistAlbums(playerState.playback.currentSong?.youTubeArtistId(name), name))
                            },
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                            onBack = { navigator.pop() },
                            onQueueClick = { tab -> navigator.push(Screen.Queue(tab)) },
                        )
                    }

                    is Screen.Queue -> {
                        QueueScreen(
                            viewModel = playerViewModel,
                            tab = screen.tab,
                            onTabSelected = { navigator.replace(Screen.Queue(it)) },
                            onArtistClick = { name -> navigator.push(Screen.ArtistAlbums(null, name)) },
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                        )
                    }

                    is Screen.Search -> {
                        SearchScreen(
                            viewModel = searchViewModel,
                            currentSongId = playerState.playback.currentSong?.id
                        )
                    }

                    is Screen.NewReleases -> {
                        LaunchedEffect(Unit) { newReleasesViewModel.onEvent(NewReleasesEvent.Load) }
                        NewReleasesScreen(
                            viewModel = newReleasesViewModel,
                            canScan = connection.plugin.collectAsState().value?.canConfigureNewReleases == true,
                            isOffline = autoLoginStatus is AutoLoginStatus.Retrying,
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                        )
                    }

                    is Screen.Downloads -> {
                        DownloadsScreen(
                            youTube = youTube,
                            deviceDownloads = connection.downloads.takeIf { it.isSupported },
                            tab = screen.tab,
                            onTabSelected = { navigator.replace(Screen.Downloads(it)) },
                            onPlay = { songs, startIndex -> playSongs(playerViewModel, songs, startIndex, null) },
                            onArtistClick = { id, name -> navigator.push(Screen.ArtistAlbums(id, name)) },
                            onAlbumClick = { navigator.push(Screen.AlbumSongs(it)) },
                            onPlaylistClick = { navigator.push(Screen.PlaylistSongs(it)) },
                            currentSongId = playerState.playback.currentSong?.id,
                        )
                    }

                    is Screen.MusicVideos -> {
                        val isConnected = autoLoginStatus == AutoLoginStatus.Connected
                        // Loads again once connected
                        key(isConnected) { MusicVideosScreen(
                            repository = repository,
                            libraryId = screen.libraryId,
                            onLibrarySelected = { navigator.replace(Screen.MusicVideos(it)) },
                            onPlay = { videos, startIndex, shuffle ->
                                playSongs(playerViewModel, videos, startIndex, shuffle)
                                // Where the picture shows
                                navigator.push(Screen.Player)
                            },
                            onArtistClick = { name -> navigator.push(Screen.ArtistAlbums(null, name)) },
                            isConnected = isConnected,
                            isOffline = autoLoginStatus is AutoLoginStatus.Retrying,
                            currentSongId = playerState.playback.currentSong?.id,
                        ) }
                    }

                    is Screen.Settings -> {
                        val vm = remember { SettingsViewModel(connection, settingsHolder) }
                        LaunchedEffect(vm) {
                            vm.effects.collectLatest { effect ->
                                when (effect) {
                                    SettingsEffect.LoggedOut -> {
                                        playerViewModel.onEvent(PlayerEvent.Pause)
                                        navigator.replaceAll(Screen.Login)
                                    }
                                    is SettingsEffect.ShowMessage -> {}
                                }
                            }
                        }
                        SettingsScreen(vm, onOpenWrapped = { navigator.push(Screen.Wrapped) })
                    }

                    is Screen.Wrapped -> {
                        val vm = remember { WrappedViewModel(connection.jellyfinApi, repository, connection.jellyfinLibrary) }
                        // Wrapped plays songs of its own instead of the queue, which carries on afterwards
                        DisposableEffect(Unit) {
                            val status = playerViewModel.currentState.playback.status
                            val wasPlaying = status == PlaybackStatus.Playing || status == PlaybackStatus.Buffering
                            if (wasPlaying) playerViewModel.onEvent(PlayerEvent.Pause)
                            onDispose { if (wasPlaying) playerViewModel.onEvent(PlayerEvent.Play) }
                        }
                        WrappedScreen(
                            viewModel = vm,
                            streamUrl = repository::getStreamUrl,
                            queuePlaying = playerState.playback.status == PlaybackStatus.Playing,
                            playback = settingsHolder.settings.collectAsState().value.playback,
                        )
                    }
                }
                }
                }
            }
            }
            }
        }
        songDragAndDrop?.let { SongDragOverlay(it) }
        if (showVideoFullscreen) {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            VideoPlayerView(
                player = playerViewModel.player,
                aspectRatio = playerState.videoAspectRatio,
                thumbnailUrl = coverArtUrlProvider.getUrl(playerState.playback.currentSong?.coverArtId),
                isBuffering = playerState.playback.status == PlaybackStatus.Buffering,
                isFullscreen = true,
                onToggleFullscreen = { setVideoFullscreen(false) },
                controls = { FullscreenVideoControls(playerViewModel) },
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(focusRequester)
                    .focusable()
                    .onKeyEvent { event ->
                        if (isMobile && (onSeekKey(event, playerViewModel) || onFullscreenKey(event))) return@onKeyEvent true
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            setVideoFullscreen(false)
                            true
                        } else false
                    },
            )
        }
        }
        }
    }
}

/** Shows [tab] of the queue screen, or leaves it if it's shown already. */
private fun toggleQueue(navigator: Navigator, tab: QueueTab) {
    val screen = navigator.currentScreen.value
    when {
        screen is Screen.Queue && screen.tab == tab -> navigator.pop()
        screen is Screen.Queue -> navigator.replace(Screen.Queue(tab))
        else -> navigator.push(Screen.Queue(tab))
    }
}

private fun seekStep(forward: Boolean) =
    PlayerEvent.SeekBy(if (forward) GlobalShortcuts.SEEK_STEP_MS else -GlobalShortcuts.SEEK_STEP_MS)

/**
 * Android (e.g. a keyboard or remote): Right/Left seek, see [GlobalShortcuts.onUnhandledKeyEvent], which desktop and
 * web route their key events through instead.
 */
private fun onSeekKey(event: KeyEvent, playerViewModel: PlayerViewModel): Boolean {
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isShiftPressed || event.isAltPressed) return false
    val forward = when (event.key) {
        Key.DirectionRight -> true
        Key.DirectionLeft -> false
        else -> return false
    }
    playerViewModel.onEvent(seekStep(forward))
    return true
}

/** Android (e.g. a keyboard or remote): F enters or leaves fullscreen for a video, see [onSeekKey]. */
private fun onFullscreenKey(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return false
    return event.key == Key.F && GlobalShortcuts.requestToggleVideoFullscreen()
}

private fun playSongs(
    playerViewModel: PlayerViewModel,
    songs: List<Song>,
    startIndex: Int,
    shuffle: Boolean?,
    source: PlaybackSource? = null,
) {
    playerViewModel.onEvent(PlayerEvent.PlaySongs(songs, startIndex, shuffle, source))
}

/** The screen of what the songs got started from. */
private fun PlaybackSource.toScreen(): Screen = when (this) {
    is PlaybackSource.Playlist -> Screen.PlaylistSongs(id)
    is PlaybackSource.Album -> Screen.AlbumSongs(id)
    is PlaybackSource.Artist -> Screen.ArtistAlbums(id, name)
}

/** Whether [screen] shows [source], also in the library's detail pane (desktop). */
private fun showsSource(screen: Screen, source: PlaybackSource?): Boolean {
    if (source == null) return false
    if (screen == source.toScreen()) return true
    val selection = (screen as? Screen.Library)?.selection ?: return false
    return when (source) {
        is PlaybackSource.Playlist -> selection is LibrarySelection.Playlist && selection.playlistId == source.id
        is PlaybackSource.Album -> selection is LibrarySelection.Album && selection.album.id == source.id
        is PlaybackSource.Artist -> selection is LibrarySelection.Artist &&
            (if (source.id != null) selection.artist.id == source.id else selection.artist.name == source.name)
    }
}

/**
 * [playingScreen] is the screen of what is playing (the playlist, album or artist the songs got started from, else
 * the queue), null while nothing is.
 */
@Composable
private fun BottomNavigationBar(
    currentScreen: Screen,
    navigator: Navigator,
    showVideos: Boolean,
    playingScreen: Screen?,
    playbackSource: PlaybackSource?,
) {
    // Desktop: the library's detail pane can show what is playing; then that is the tab highlighted, not the library
    val playingSelected = playingScreen != null && (currentScreen == playingScreen || showsSource(currentScreen, playbackSource))
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // Shows the overview of the playlists, also from another item of the library
        BottomNavItem(
            selected = currentScreen is Screen.Library && !playingSelected,
            onClick = { navigator.replaceAll(Screen.Library(LibrarySelection.PlaylistOverview)) },
            clickableWhenSelected = (currentScreen as? Screen.Library)?.selection.let {
                it != null && it != LibrarySelection.PlaylistOverview
            },
            icon = Icons.Default.LibraryMusic,
            label = "Library",
        )
        BottomNavItem(
            selected = playingSelected,
            onClick = { playingScreen?.let(navigator::push) },
            icon = Icons.Default.PlayCircle,
            label = "Playing",
            enabled = playingScreen != null,
        )
        BottomNavItem(
            selected = currentScreen is Screen.NewReleases,
            onClick = { navigator.push(Screen.NewReleases) },
            icon = Icons.Default.NewReleases,
            label = "Releases",
        )
        if (showVideos) {
            BottomNavItem(
                selected = currentScreen is Screen.MusicVideos,
                onClick = { navigator.push(Screen.MusicVideos()) },
                icon = Icons.Default.VideoLibrary,
                label = "Videos",
            )
        }
        BottomNavItem(
            selected = currentScreen is Screen.Settings,
            onClick = { navigator.push(Screen.Settings) },
            icon = Icons.Default.Settings,
            label = "Settings",
        )
    }
}

/**
 * Bottom bar entry whose hover/press highlight covers the entire clickable cell,
 * unlike Material's NavigationBarItem which confines it to the small pill around the icon.
 * [onClick] is only invoked when the item is not already selected, unless [clickableWhenSelected]. A disabled item is
 * grayed out.
 */
@Composable
private fun RowScope.BottomNavItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    clickableWhenSelected: Boolean = false,
    enabled: Boolean = true,
) {
    val color = when {
        selected -> AccentColor
        enabled -> SpotifyLightGray
        else -> SpotifyLightGray.copy(alpha = 0.38f)
    }
    Column(
        modifier = Modifier
            .weight(1f)
            .height(80.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                onClick = { if (!selected || clickableWhenSelected) onClick() },
                role = Role.Tab,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
