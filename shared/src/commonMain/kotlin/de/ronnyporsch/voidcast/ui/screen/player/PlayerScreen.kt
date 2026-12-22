package de.ronnyporsch.voidcast.ui.screen.player

import de.ronnyporsch.voidcast.data.youtube.YouTubeService
import de.ronnyporsch.voidcast.ui.components.YouTubeDownloadButton
import de.ronnyporsch.voidcast.ui.components.YouTubeIcon
import de.ronnyporsch.voidcast.ui.components.FavoriteButton
import de.ronnyporsch.voidcast.domain.model.FavoriteKind
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Speed
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import kotlin.math.roundToInt
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.delay
import de.ronnyporsch.voidcast.domain.model.STANDARD_VIDEO_QUALITIES
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ronnyporsch.voidcast.getPlatform
import de.ronnyporsch.voidcast.domain.model.PlaybackStatus
import de.ronnyporsch.voidcast.domain.model.RepeatMode
import de.ronnyporsch.voidcast.ui.navigation.QueueTab
import de.ronnyporsch.voidcast.domain.model.formatDurationMs
import de.ronnyporsch.voidcast.domain.model.isYouTube
import de.ronnyporsch.voidcast.ui.components.AudioFormatText
import de.ronnyporsch.voidcast.ui.components.VideoFormatText
import de.ronnyporsch.voidcast.ui.LocalCoverArtUrlProvider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.GraphicEq
import de.ronnyporsch.voidcast.ui.components.LyricsIcons
import de.ronnyporsch.voidcast.ui.components.ClickableArtistText
import de.ronnyporsch.voidcast.ui.components.CoverArtImage
import de.ronnyporsch.voidcast.ui.components.HoverLinkText
import de.ronnyporsch.voidcast.ui.components.SongContextMenu
import de.ronnyporsch.voidcast.ui.components.TooltipIconButton
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.SpotifySurface
import kotlinx.coroutines.launch

@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    youTube: YouTubeService,
    onArtistClick: (artistName: String) -> Unit,
    onAlbumClick: (albumId: String) -> Unit,
    onBack: () -> Unit,
    onQueueClick: (QueueTab) -> Unit,
    /** Whether the video is shown fullscreen instead, see [VideoPlayerView]. */
    isVideoFullscreen: Boolean = false,
    onToggleVideoFullscreen: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val playback = state.playback
    val song = playback.currentSong
    // YouTube Music songs only know their year when they come from an album page
    var year by remember(song?.id) { mutableStateOf(song?.year) }
    LaunchedEffect(song?.id) {
        if (song != null && song.year == null && song.isYouTube) year = youTube.albumYear(song)
    }
    val coverArt = LocalCoverArtUrlProvider.current
    val downloads by youTube.downloads.collectAsState()
    val canDownload = youTube.capabilities.collectAsState(youTube.currentCapabilities).value.canDownload
    // Songs of e.g. a restored queue or another device haven't been looked up yet
    LaunchedEffect(song?.id, canDownload) {
        if (song?.isYouTube == true) youTube.checkDownloaded(listOf(song))
    }
    val isMobile = remember { getPlatform().isMobile }
    // 6 buttons + play/pause must fit a 360dp-wide phone
    val controlSlotSize = if (isMobile) 42.dp else 48.dp
    val controlModifier = Modifier.size(controlSlotSize)
    val toggleIconSize = 32.dp
    val skipIconSize = 40.dp

    // Mobile: swipe left/right anywhere to skip to the next/previous song, like in the mini player.
    // The seek bar consumes its own drags, so it still seeks.
    val scope = rememberCoroutineScope()
    val swipeOffset = remember { Animatable(0f) }
    val swipeModifier = if (isMobile) Modifier.graphicsLayer { translationX = swipeOffset.value } else Modifier

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .then(
                if (isMobile) Modifier.pointerInput(Unit) {
                    val threshold = size.width / 4f
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val offset = swipeOffset.value
                            when {
                                offset <= -threshold -> viewModel.onEvent(PlayerEvent.Next)
                                offset >= threshold -> viewModel.onEvent(PlayerEvent.Previous)
                            }
                            scope.launch { swipeOffset.animateTo(0f) }
                        },
                        onDragCancel = { scope.launch { swipeOffset.animateTo(0f) } },
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch { swipeOffset.snapTo(swipeOffset.value + dragAmount) }
                    }
                }
                else Modifier
            )
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Videos of the library play their original file
                if (state.isVideo && song?.isYouTube == true) {
                    VideoQualityButton(
                        quality = state.videoQuality,
                        heights = state.videoHeights,
                        onSelect = { viewModel.onEvent(PlayerEvent.SetVideoQuality(it)) },
                    )
                }
                // Only this device's playback speed can be changed
                if (state.remoteDevice == null) {
                    PlaybackSpeedButton(
                        speed = state.playbackSpeed,
                        onChange = { viewModel.onEvent(PlayerEvent.SetPlaybackSpeed(it)) },
                    )
                }
                DevicesButton(state, viewModel::onEvent, tint = MaterialTheme.colorScheme.onBackground)
                QueueButtons(openTab = null, onClick = onQueueClick)
            }
        }
        PlayingOnText(state)

        // Songs without lyrics show their cover, as do songs whose lyrics are still loading; the lyrics
        // come back for the next song that has some
        val lyricsShown = state.showLyrics && song != null && state.lyrics is LyricsState.Loaded
        if (lyricsShown) {
            LyricsView(
                state = state.lyrics,
                positionMs = playback.positionMs,
                onSeek = {
                    viewModel.onEvent(PlayerEvent.SeekTo(it))
                    viewModel.onEvent(PlayerEvent.Play)
                },
                modifier = Modifier.weight(1f).fillMaxWidth().then(swipeModifier).padding(vertical = 16.dp),
            )
        } else if (state.isVideo && song != null) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().then(swipeModifier).padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                // The fullscreen view shows the picture meanwhile; a player has only one
                if (!isVideoFullscreen) {
                    VideoPlayerView(
                        player = viewModel.player,
                        aspectRatio = state.videoAspectRatio,
                        thumbnailUrl = coverArt.getUrl(song.coverArtId),
                        isBuffering = playback.status == PlaybackStatus.Buffering,
                        isFullscreen = false,
                        onToggleFullscreen = onToggleVideoFullscreen,
                        // It's in the controls below
                        showFullscreenButton = false,
                        modifier = Modifier.aspectRatio(state.videoAspectRatio ?: (16f / 9f)),
                    )
                }
            }
        } else {
            Spacer(Modifier.weight(0.5f))

            CoverArtImage(
                url = coverArt.getUrl(song?.coverArtId),
                modifier = swipeModifier.size(280.dp),
                cornerRadius = 0.dp,
                placeholderFontSize = 80.sp,
            )

            Spacer(Modifier.weight(0.5f))
        }

        Row(Modifier.fillMaxWidth().then(swipeModifier), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth()) {
                    HoverLinkText(
                        text = song?.title ?: "Not Playing",
                        onClick = song?.albumId?.takeIf { it.isNotBlank() }?.let { { onAlbumClick(it) } },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                    )
                }

                if (song != null) {
                    Box(Modifier.fillMaxWidth()) {
                        ClickableArtistText(
                            artists = song.artists,
                            fallback = song.artist,
                            onArtistClick = onArtistClick,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    if (song.album.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Box(Modifier.fillMaxWidth()) {
                            HoverLinkText(
                                text = song.album,
                                onClick = song.albumId.takeIf { it.isNotBlank() }?.let { { onAlbumClick(it) } },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    year?.takeIf { it > 0 }?.let { year ->
                        Spacer(Modifier.height(2.dp))
                        Text(year.toString(), style = MaterialTheme.typography.bodyMedium, color = SpotifyLightGray)
                    }
                } else {
                    Text(
                        text = "",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (song?.isYouTube == true) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    YouTubeIcon(size = 24.dp)
                    // Whether it's in the library already, else the button to download it
                    if (canDownload) {
                        YouTubeDownloadButton(song, downloads[song.id]) { youTube.download(it) }
                    }
                }
            }
            FavoriteButton(FavoriteKind.Song, song?.id, iconSize = 28.dp)
            if (song != null) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    TooltipIconButton(
                        onClick = { menuOpen = true },
                        icon = Icons.Default.MoreVert,
                        contentDescription = "More",
                        tint = SpotifyLightGray,
                        iconSize = 28.dp,
                    )
                    SongContextMenu(
                        expanded = menuOpen,
                        onDismiss = { menuOpen = false },
                        songs = listOf(song),
                        offset = DpOffset.Zero,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        Column(modifier = Modifier.fillMaxWidth()) {
            Slider(
                value = if (playback.durationMs > 0) {
                    (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f,
                onValueChange = { fraction ->
                    val pos = (fraction * playback.durationMs).toLong()
                    viewModel.onEvent(PlayerEvent.SeekTo(pos))
                },
                colors = SliderDefaults.colors(thumbColor = AccentColor),
                track = { PlainSliderTrack(it, SpotifySurface) },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(playback.positionMs.formatDurationMs(), style = MaterialTheme.typography.bodySmall)
                if (state.isVideo) {
                    // Video and audio are separate streams with their own codecs
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        state.videoFormat?.let { VideoFormatText(it) }
                        state.audioFormat?.let { AudioFormatText(it) }
                    }
                } else {
                    AudioFormatText(state.audioFormat)
                }
                Text(playback.durationMs.formatDurationMs(), style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TooltipIconButton(
                onClick = { viewModel.onEvent(PlayerEvent.ToggleShuffle) },
                icon = Icons.Default.Shuffle,
                contentDescription = "Shuffle",
                tint = if (playback.shuffle) AccentColor else SpotifyLightGray,
                modifier = controlModifier,
                iconSize = toggleIconSize,
            )

            TooltipIconButton(
                onClick = { viewModel.onEvent(PlayerEvent.ToggleCrossfade) },
                icon = Icons.Default.GraphicEq,
                contentDescription = "Crossfade",
                tint = if (playback.crossfadeEnabled) AccentColor else SpotifyLightGray,
                modifier = controlModifier,
                iconSize = toggleIconSize,
            )

            TooltipIconButton(
                onClick = { viewModel.onEvent(PlayerEvent.Previous) },
                icon = Icons.Default.SkipPrevious,
                contentDescription = "Previous song",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = controlModifier,
                iconSize = skipIconSize,
            )

            Box(
                modifier = Modifier.size(64.dp).clip(CircleShape).background(AccentColor),
                contentAlignment = Alignment.Center,
            ) {
                TooltipIconButton(
                    onClick = { viewModel.onEvent(PlayerEvent.PlayPause) },
                    icon = when (playback.status) {
                        PlaybackStatus.Playing, PlaybackStatus.Buffering -> Icons.Default.Pause
                        PlaybackStatus.Paused, PlaybackStatus.Idle -> Icons.Default.PlayArrow
                    },
                    contentDescription = "Play or pause",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            TooltipIconButton(
                onClick = { viewModel.onEvent(PlayerEvent.Next) },
                icon = Icons.Default.SkipNext,
                contentDescription = "Next song",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = controlModifier,
                iconSize = skipIconSize,
            )

            TooltipIconButton(
                onClick = { viewModel.onEvent(PlayerEvent.ToggleRepeat) },
                icon = when (playback.repeatMode) {
                    RepeatMode.Off -> Icons.Default.Repeat
                    RepeatMode.All -> Icons.Default.Repeat
                    RepeatMode.One -> Icons.Default.RepeatOne
                },
                contentDescription = "Repeat",
                tint = if (playback.repeatMode != RepeatMode.Off) AccentColor else SpotifyLightGray,
                modifier = controlModifier,
                iconSize = toggleIconSize,
            )

            if (state.isVideo) {
                // In the lyrics' slot: videos have none
                TooltipIconButton(
                    onClick = onToggleVideoFullscreen,
                    icon = Icons.Default.Fullscreen,
                    contentDescription = "Fullscreen",
                    tint = SpotifyLightGray,
                    modifier = controlModifier,
                    iconSize = toggleIconSize,
                )
            } else if (state.lyrics is LyricsState.Loaded) {
                TooltipIconButton(
                    onClick = { viewModel.onEvent(PlayerEvent.ToggleLyrics) },
                    icon = LyricsIcons.Lyrics,
                    contentDescription = if (state.showLyrics) "Hide lyrics" else "Show lyrics",
                    tint = if (state.showLyrics) AccentColor else SpotifyLightGray,
                    modifier = controlModifier,
                    iconSize = toggleIconSize,
                )
            } else {
                // Keep the slot so the other controls don't shift between songs
                Spacer(Modifier.size(controlSlotSize))
            }
        }

        Spacer(Modifier.height(32.dp))
    }
}

/** Picks the highest resolution videos get streamed in, like YouTube's quality setting. */
@Composable
private fun VideoQualityButton(quality: Int, heights: List<Int>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = heights.ifEmpty { STANDARD_VIDEO_QUALITIES }
    // The video plays in the highest resolution up to the chosen one
    val effective = options.filter { it <= quality }.maxOrNull() ?: options.minOrNull()
    Box {
        TooltipIconButton(
            onClick = { expanded = true },
            icon = Icons.Default.HighQuality,
            contentDescription = "Video quality (${effective?.let { "${it}p" } ?: "${quality}p"})",
            tint = MaterialTheme.colorScheme.onBackground,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Text(
                "Video quality",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            options.forEach { height ->
                DropdownMenuItem(
                    text = { Text(videoQualityLabel(height)) },
                    leadingIcon = {
                        if (height == effective) Icon(Icons.Default.Check, contentDescription = null, tint = AccentColor)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = {
                        expanded = false
                        if (height != effective) onSelect(height)
                    },
                )
            }
        }
    }
}

/** Opens a panel to play slower or faster, in steps of 0.01. */
@Composable
private fun PlaybackSpeedButton(speed: Float, onChange: (Float) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val isNormal = speed == 1f
    Box {
        TooltipIconButton(
            onClick = { expanded = true },
            icon = Icons.Default.Speed,
            contentDescription = "Playback speed (${playbackSpeedLabel(speed)})",
            tint = if (isNormal) MaterialTheme.colorScheme.onBackground else AccentColor,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Column(Modifier.width(300.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Playback speed",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        playbackSpeedLabel(speed),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isNormal) MaterialTheme.colorScheme.onSurface else AccentColor,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RepeatingIconButton(
                        onStep = { onChange(speed - PLAYBACK_SPEED_STEP) },
                        icon = Icons.Default.Remove,
                        contentDescription = "Slower",
                        enabled = speed > MIN_PLAYBACK_SPEED,
                    )
                    Slider(
                        value = speed,
                        onValueChange = onChange,
                        valueRange = MIN_PLAYBACK_SPEED..MAX_PLAYBACK_SPEED,
                        colors = SliderDefaults.colors(thumbColor = AccentColor),
                        track = { PlainSliderTrack(it, SpotifySurface) },
                        modifier = Modifier.weight(1f),
                    )
                    RepeatingIconButton(
                        onStep = { onChange(speed + PLAYBACK_SPEED_STEP) },
                        icon = Icons.Default.Add,
                        contentDescription = "Faster",
                        enabled = speed < MAX_PLAYBACK_SPEED,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(playbackSpeedLabel(MIN_PLAYBACK_SPEED), style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                    Text(playbackSpeedLabel(MAX_PLAYBACK_SPEED), style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onChange(1f) },
                    enabled = !isNormal,
                    shape = RoundedCornerShape(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Normal speed")
                }
            }
        }
    }
}

private const val PLAYBACK_SPEED_STEP = 0.01f

/** Steps once when clicked; held down, it keeps stepping, faster and faster. */
@Composable
private fun RepeatingIconButton(onStep: () -> Unit, icon: ImageVector, contentDescription: String, enabled: Boolean) {
    // The step is of the value after the previous one
    val currentOnStep by rememberUpdatedState(onStep)
    val currentEnabled by rememberUpdatedState(enabled)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // Set while held down long enough to repeat, so letting go doesn't step once more
    var repeated by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        // Not reset by the click if it reached the end while held down: it gets disabled and isn't clicked
        repeated = false
        delay(400)
        var intervalMs = 150L
        while (currentEnabled) {
            repeated = true
            currentOnStep()
            delay(intervalMs)
            intervalMs = (intervalMs * 0.85).toLong().coerceAtLeast(25)
        }
    }
    TooltipIconButton(
        onClick = {
            if (repeated) repeated = false else currentOnStep()
        },
        icon = icon,
        contentDescription = contentDescription,
        enabled = enabled,
        interactionSource = interactionSource,
    )
}

/** E.g. "1.05×". */
private fun playbackSpeedLabel(speed: Float): String {
    val hundredths = (speed * 100).roundToInt()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}×"
}

private fun videoQualityLabel(height: Int) = if (height >= 2160) "${height}p 4K" else "${height}p"
