package de.ronnyporsch.voidcast.data.repository

import de.ronnyporsch.voidcast.data.api.SubsonicApiService
import de.ronnyporsch.voidcast.data.jellyfin.JellyfinApiException
import de.ronnyporsch.voidcast.data.jellyfin.JellyfinApiService
import de.ronnyporsch.voidcast.data.jellyfin.JellyfinMusicRepository
import de.ronnyporsch.voidcast.data.jellyfin.JellyfinSession
import de.ronnyporsch.voidcast.data.jellyfin.PluginInfoDto
import de.ronnyporsch.voidcast.data.offline.OfflineMusicRepository
import de.ronnyporsch.voidcast.data.offline.PlaylistCache
import de.ronnyporsch.voidcast.data.offline.PageCache
import de.ronnyporsch.voidcast.data.offline.PlaylistDownloads
import de.ronnyporsch.voidcast.data.youtube.isYouTubeImageUrl
import de.ronnyporsch.voidcast.data.youtube.resizeYouTubeThumbnail
import de.ronnyporsch.voidcast.domain.model.*
import de.ronnyporsch.voidcast.getPlatform
import de.ronnyporsch.voidcast.platform.createSongFileSharer
import de.ronnyporsch.voidcast.platform.createSongFileStore
import de.ronnyporsch.voidcast.platform.isOnWifi
import de.ronnyporsch.voidcast.platform.UntrustedCertificate
import de.ronnyporsch.voidcast.platform.untrustedCertificate
import de.ronnyporsch.voidcast.util.generateSalt
import de.ronnyporsch.voidcast.util.md5
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Of how many songs [MusicServerConnection.refreshTypicalGain] takes the median; what Subsonic servers give at most. */
private const val TYPICAL_GAIN_SAMPLE_SIZE = 500

/** The server rejected the username or password, as opposed to e.g. not being reachable. */
class InvalidCredentialsException(message: String) : Exception(message.ifBlank { "Wrong username or password" })

/**
 * The music server the app is connected to (Navidrome/Subsonic or Jellyfin). [repository] always talks to the
 * current one, so view models can keep it across reconnects.
 */
class MusicServerConnection(private val settingsHolder: SettingsHolder) {
    private val subsonicApi = SubsonicApiService()
    val jellyfinApi = JellyfinApiService()
    private val subsonic = MusicRepositoryImpl(subsonicApi)
    private val jellyfin = JellyfinMusicRepository(jellyfinApi)
    private var active: MusicRepository = subsonic

    /** The Jellyfin library, also while connected to a Subsonic server (then it can't be used). */
    val jellyfinLibrary: JellyfinMusicRepository get() = jellyfin

    private val _serverType = MutableStateFlow<ServerType?>(null)
    /** The type of the connected server, or null while not connected. */
    val serverType: StateFlow<ServerType?> = _serverType.asStateFlow()

    private val _plugin = MutableStateFlow<PluginInfoDto?>(null)
    /** The Voidcast plugin of the connected Jellyfin server, or null if there is none. */
    val plugin: StateFlow<PluginInfoDto?> = _plugin.asStateFlow()

    private val _pluginMissing = MutableStateFlow(false)
    /** Whether the connected server is a Jellyfin server known not to have the Voidcast plugin installed. */
    val pluginMissing: StateFlow<Boolean> = _pluginMissing.asStateFlow()

    private val _connections = MutableStateFlow(0)
    /** Counts successful [connect]s. */
    val connections: StateFlow<Int> = _connections.asStateFlow()

    private val online: MusicRepository = ActiveRepository()
    private val songFiles = createSongFileStore()

    /** Playlists downloaded for offline playback. */
    val downloads = PlaylistDownloads(online, songFiles, ::serverKey, createSongFileSharer()) {
        !settingsHolder.settings.value.downloadOnlyOnWifi || isOnWifi.value
    }

    val repository = OfflineMusicRepository(online, PlaylistCache(::serverKey), PageCache(::serverKey), downloads, songFiles)

    /** The user's favorite songs, albums and artists on the connected server. */
    val favorites = Favorites(online)

    /** Identifies the saved server for the offline data. */
    private fun serverKey(): String = settingsHolder.settings.value.serverKey

    /**
     * Logs in to the server and remembers the connection: not the password, but the token the app signs in with from
     * then on, see [resume]. Throws with a user-facing message on failure, an [InvalidCredentialsException] if the
     * server rejected the login.
     */
    suspend fun connect(
        type: ServerType,
        serverUrl: String,
        username: String,
        password: String,
        allowUntrustedCertificate: Boolean,
    ) {
        val url = serverUrl.trim().trimEnd('/')
        trustCertificate(url, allowUntrustedCertificate)
        // Only the login: other settings may change while the server is being asked
        fun AppSettings.withLogin(accessToken: String, jellyfinUserId: String = "", subsonicSalt: String = "") = copy(
            serverType = type,
            serverUrl = url,
            username = username,
            accessToken = accessToken,
            jellyfinUserId = jellyfinUserId,
            subsonicSalt = subsonicSalt,
            allowUntrustedCertificate = allowUntrustedCertificate,
        )
        when (type) {
            ServerType.Subsonic -> {
                val salt = generateSalt()
                val token = md5(password + salt)
                connectSubsonic(ServerConfig(url, username, token, salt))
                settingsHolder.update { withLogin(token, subsonicSalt = salt) }
            }
            ServerType.Jellyfin -> {
                val deviceId = settingsHolder.settings.value.jellyfinDeviceId.ifBlank { "voidcast-" + generateSalt(24) }
                val session = try {
                    jellyfinApi.authenticate(url, username, password, deviceId)
                } catch (e: JellyfinApiException) {
                    if (e.status == HttpStatusCode.Unauthorized) throw InvalidCredentialsException(e.message ?: "")
                    throw e
                }
                settingsHolder.update { withLogin(session.accessToken, jellyfinUserId = session.userId).copy(jellyfinDeviceId = deviceId) }
                active = jellyfin
                refreshPlugin()
            }
        }
        connected(type)
    }

    /**
     * Connects with what [connect] remembered, e.g. when the app starts. Throws like [connect]; an
     * [InvalidCredentialsException] means the server doesn't accept the saved token any more, e.g. because the
     * session was ended there or the password changed.
     */
    suspend fun resume() {
        val saved = settingsHolder.settings.value
        if (!saved.hasSavedToken) throw InvalidCredentialsException("Please log in again")
        trustCertificate(saved.serverUrl, saved.allowUntrustedCertificate)
        when (saved.serverType) {
            ServerType.Subsonic -> connectSubsonic(ServerConfig(saved.serverUrl, saved.username, saved.accessToken, saved.subsonicSalt))
            ServerType.Jellyfin -> {
                try {
                    jellyfinApi.resume(JellyfinSession(saved.serverUrl, saved.jellyfinUserId, saved.accessToken, saved.jellyfinDeviceId))
                } catch (e: JellyfinApiException) {
                    if (e.status == HttpStatusCode.Unauthorized) throw InvalidCredentialsException("Your login has expired, please log in again")
                    throw e
                }
                active = jellyfin
                refreshPlugin()
            }
        }
        connected(saved.serverType)
    }

    private suspend fun connectSubsonic(config: ServerConfig) {
        subsonicApi.configure(config)
        val error = subsonicApi.checkCredentials()
        // 40: wrong username or password, 41: token authentication not supported for this user
        if (error != null && error.code in 40..41) throw InvalidCredentialsException(error.message)
        if (error != null) throw IllegalStateException(error.message.ifBlank { "Connection failed" })
        active = subsonic
        _plugin.value = null
        _pluginMissing.value = false
    }

    /**
     * If [allow], the server at [url] is trusted with the certificate remembered for it; without one, with the
     * certificate it shows next, which [connected] then remembers.
     */
    private fun trustCertificate(url: String, allow: Boolean) {
        val host = parseUrl(url)?.host?.takeIf { allow }
        val saved = settingsHolder.settings.value
        val fingerprint = saved.certificateFingerprint.takeIf { it.isNotBlank() && parseUrl(saved.serverUrl)?.host == host }
        untrustedCertificate = host?.let { UntrustedCertificate(it, fingerprint) }
    }

    /**
     * Forgets the certificate the server is trusted with, so the next connection trusts the one it shows then, e.g.
     * after the server got a new one.
     */
    fun forgetCertificate() {
        if (settingsHolder.settings.value.certificateFingerprint.isNotEmpty()) settingsHolder.update { copy(certificateFingerprint = "") }
    }

    private suspend fun connected(type: ServerType) {
        val fingerprint = untrustedCertificate?.fingerprint.orEmpty()
        if (fingerprint != settingsHolder.settings.value.certificateFingerprint) settingsHolder.update { copy(certificateFingerprint = fingerprint) }
        _serverType.value = type
        _connections.value++
        favorites.reload()
        downloads.syncAll()
    }

    /** Ends the session with the server and forgets the saved token, so the next start asks for the login. */
    suspend fun logout() {
        if (jellyfinApi.isConfigured) {
            // Still log out locally if the server can't be reached
            try {
                jellyfinApi.logout()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        subsonicApi.reset()
        _serverType.value = null
        _plugin.value = null
        _pluginMissing.value = false
        settingsHolder.update { copy(accessToken = "", jellyfinUserId = "", subsonicSalt = "") }
    }

    /** Re-reads what the Voidcast Jellyfin plugin offers, e.g. after an admin changed its settings. */
    suspend fun refreshPlugin() {
        if (active !== jellyfin) {
            _plugin.value = null
            _pluginMissing.value = false
            return
        }
        try {
            val plugin = jellyfinApi.getPluginInfo()
            _plugin.value = plugin
            _pluginMissing.value = plugin == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // E.g. not reachable; that doesn't tell whether the plugin is installed
            _plugin.value = null
        }
    }

    /**
     * Finds out what gain the songs of the library usually have, for those without one (see [typicalGain]), from a
     * random sample of them: cheap enough for every connect, and as good as asking for all. Keeps what is known if
     * the server can't be asked.
     */
    suspend fun refreshTypicalGain() {
        val key = serverKey()
        val songs = online.getRandomSongs(TYPICAL_GAIN_SAMPLE_SIZE).getOrNull() ?: return
        val gain = typicalGain(songs)
        // Not another server's, if the user logged in elsewhere meanwhile
        if (key != serverKey() || gain == settingsHolder.settings.value.playback.typicalGainDb) return
        settingsHolder.update { copy(playback = playback.copy(typicalGainDb = gain)) }
    }

    private inner class ActiveRepository : MusicRepository {
        override val isConfigured: Boolean get() = active.isConfigured
        override suspend fun ping() = active.ping()
        override suspend fun getArtists() = active.getArtists()
        override suspend fun getArtistAlbums(artistId: String) = active.getArtistAlbums(artistId)
        override suspend fun getAppearsOnAlbums(artistName: String, ownAlbumIds: List<String>) =
            active.getAppearsOnAlbums(artistName, ownAlbumIds)
        override suspend fun getArtistInfo(artistId: String) = active.getArtistInfo(artistId)
        override suspend fun getAlbum(albumId: String) = active.getAlbum(albumId)
        override suspend fun getAlbums() = active.getAlbums()
        override suspend fun getAllSongs() = active.getAllSongs()
        override suspend fun getRandomSongs(count: Int) = active.getRandomSongs(count)
        override suspend fun getGenres() = active.getGenres()
        override suspend fun getGenreSongs(genre: Genre) = active.getGenreSongs(genre)
        override suspend fun getGenreAlbums(genre: Genre) = active.getGenreAlbums(genre)
        override suspend fun getGenreArtists(genre: Genre) = active.getGenreArtists(genre)
        override suspend fun getPlaylists() = active.getPlaylists()
        override suspend fun getPlaylist(playlistId: String) = active.getPlaylist(playlistId)
        override suspend fun createPlaylist(name: String, songIds: List<String>) = active.createPlaylist(name, songIds)
        override suspend fun addSongsToPlaylist(playlistId: String, songIds: List<String>) =
            active.addSongsToPlaylist(playlistId, songIds)
        override suspend fun removeSongsFromPlaylist(playlistId: String, songIndices: List<Int>) =
            active.removeSongsFromPlaylist(playlistId, songIndices)
        override suspend fun moveSongsInPlaylist(playlistId: String, songIndices: List<Int>, to: Int) =
            active.moveSongsInPlaylist(playlistId, songIndices, to)
        override suspend fun findArtistByName(name: String) = active.findArtistByName(name)
        override suspend fun findSongsByArtistName(name: String) = active.findSongsByArtistName(name)
        override suspend fun getSongsForArtist(artistName: String, albumIds: List<String>) =
            active.getSongsForArtist(artistName, albumIds)
        override suspend fun search(query: String) = active.search(query)
        override suspend fun startScan() = active.startScan()

        override suspend fun getMusicVideoLibraries() = active.getMusicVideoLibraries()
        override suspend fun getSourceUrl(song: Song) = active.getSourceUrl(song)
        override suspend fun getMusicVideos(libraryId: String?) = active.getMusicVideos(libraryId)

        // Videos have no lyrics. YouTube Music tracks aren't library items, so the server has none for them either:
        // the plugin gets YouTube Music's
        override suspend fun getLyrics(song: Song): Result<Lyrics?> {
            if (song.isVideo) return Result.success(null)
            val videoId = song.youTubeVideoId ?: return active.getLyrics(song)
            // Asked without knowing the plugin too: that's still being found out when the app starts with a song
            val plugin = plugin.value
            if (plugin?.lyricsAvailable == false) return Result.success(null)
            return runCatching {
                jellyfinApi.getYouTubeLyrics(videoId)?.lines?.takeIf { it.isNotEmpty() }?.let { lines -> Lyrics(lines.map(::LyricLine)) }
            }.recoverCatching { if (plugin == null) null else throw it }
        }

        override suspend fun getAudioFormat(song: Song): Result<AudioStreamInfo?> {
            val videoId = song.youTubeVideoId ?: return active.getAudioFormat(song)
            // The downloaded file if there is one (cheap), else the stream yt-dlp picks (served the same way)
            return runCatching {
                jellyfinApi.getDownloadedYouTube(listOf(videoId)).firstOrNull()
                    ?.takeIf { it.codec != null || it.bitRate != null }
                    ?.let { AudioStreamInfo(it.codec, it.bitRate) }
                    ?: jellyfinApi.getYouTubeStreamInfo(videoId)?.let { AudioStreamInfo(it.codec, it.bitRate) }
            }
        }

        override suspend fun getFavorites() = active.getFavorites()

        override suspend fun setFavorite(kind: FavoriteKind, id: String, favorite: Boolean): Result<Unit> =
            if (id.isYouTubeId) {
                Result.failure(IllegalArgumentException("Only library items can be favorites"))
            } else {
                active.setFavorite(kind, id, favorite)
            }

        override fun getStreamUrl(songId: String): String {
            val videoId = songId.takeIf { it.startsWith(YOUTUBE_SONG_ID_PREFIX) }?.removePrefix(YOUTUBE_SONG_ID_PREFIX)
                ?: return active.getStreamUrl(songId)
            // YouTube Music tracks are only streamed by the Voidcast Jellyfin plugin; the original stream is Opus or AAC
            return jellyfinApi.getYouTubeAudioUrl(videoId, mp3 = "opus" !in getPlatform().audioContainers)
        }

        override fun getVideoUrl(song: Song, maxHeight: Int): String? {
            if (!song.isYouTube) return active.getVideoUrl(song, maxHeight)
            val videoId = song.youTubeVideoId?.takeIf { song.isVideo && plugin.value?.videoAvailable == true } ?: return null
            return jellyfinApi.getYouTubeVideoUrl(videoId, maxHeight)
        }

        override suspend fun getVideoFormat(song: Song, maxHeight: Int): Result<VideoFormat?> {
            if (!song.isYouTube) return active.getVideoFormat(song, maxHeight)
            val videoId = song.youTubeVideoId?.takeIf { song.isVideo && plugin.value?.videoAvailable == true }
                ?: return Result.success(null)
            return runCatching {
                jellyfinApi.getYouTubeVideoInfo(videoId, maxHeight)?.let {
                    VideoFormat(
                        VideoStreamInfo(it.videoCodec, it.videoBitRate, it.width, it.height, it.frameRate),
                        AudioStreamInfo(it.audioCodec, it.audioBitRate),
                    )
                }
            }
        }

        override suspend fun getVideoHeights(song: Song): Result<List<Int>> {
            if (!song.isYouTube) return active.getVideoHeights(song)
            val videoId = song.youTubeVideoId?.takeIf { song.isVideo && plugin.value?.videoAvailable == true }
                ?: return Result.success(emptyList())
            return runCatching { jellyfinApi.getYouTubeVideoHeights(videoId) }
        }

        override fun getDownloadUrl(songId: String): String {
            val videoId = songId.takeIf { it.startsWith(YOUTUBE_SONG_ID_PREFIX) }?.removePrefix(YOUTUBE_SONG_ID_PREFIX)
                ?: return active.getDownloadUrl(songId)
            return jellyfinApi.getYouTubeAudioUrl(videoId, mp3 = false)
        }

        // YouTube Music songs carry their thumbnail URL as cover art id
        override fun getCoverArtUrl(coverArtId: String, size: Int): String =
            if (coverArtId.startsWith("https://")) {
                require(isYouTubeImageUrl(coverArtId)) { "Not a YouTube image: $coverArtId" }
                resizeYouTubeThumbnail(coverArtId, size)
            } else {
                active.getCoverArtUrl(coverArtId, size)
            }
    }
}
