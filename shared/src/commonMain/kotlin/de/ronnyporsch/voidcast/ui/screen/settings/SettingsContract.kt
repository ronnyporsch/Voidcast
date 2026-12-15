package de.ronnyporsch.voidcast.ui.screen.settings

import de.ronnyporsch.voidcast.domain.model.DEFAULT_MUSIC_VIDEO_MAX_HEIGHT
import de.ronnyporsch.voidcast.domain.model.ServerType

data class SettingsState(
    val serverType: ServerType = ServerType.Subsonic,
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val gaplessEnabled: Boolean = false,
    val crossfadeEnabled: Boolean = false,
    val crossfadeDurationSeconds: Int = 5,
    val normalizationEnabled: Boolean = true,
    val volumeBoostDb: Int = 0,
    val offlineMode: Boolean = false,
    val downloadOnlyOnWifi: Boolean = false,
    /** The highest resolution music videos get downloaded in, see [de.ronnyporsch.voidcast.domain.model.AppSettings.musicVideoMaxHeight]. */
    val musicVideoMaxHeight: Int = DEFAULT_MUSIC_VIDEO_MAX_HEIGHT,
    /** Whether this user can download videos as music videos into the server's library. */
    val canDownloadVideos: Boolean = false,
    val newReleasesMinSongs: Int = 0,
    val newReleasesFavoritesOnly: Boolean = false,
    /** Whether this user may change the two settings above, which are stored by the plugin for the whole server. */
    val canConfigureNewReleases: Boolean = false,
    /** Describes the YouTube Music support of the connected Jellyfin server's Voidcast plugin, if any. */
    val serverYouTubeInfo: String? = null,
    /** Whether the connected Jellyfin server has the Voidcast plugin, which Wrapped needs. */
    val hasPlugin: Boolean = false,
    /** Whether the server has the Playback Reporting history Wrapped is made of. */
    val wrappedAvailable: Boolean = false,
    /** The connected Jellyfin server has no Voidcast plugin, so YouTube Music is unavailable. */
    val pluginMissing: Boolean = false,
    val isReconnecting: Boolean = false,
    val reconnectSuccess: Boolean = false,
    val isLoggingOut: Boolean = false,
    val error: String? = null,
)

sealed class SettingsEvent {
    data class ServerTypeChanged(val type: ServerType) : SettingsEvent()
    data class ServerUrlChanged(val url: String) : SettingsEvent()
    data class UsernameChanged(val username: String) : SettingsEvent()
    data class PasswordChanged(val password: String) : SettingsEvent()
    data class GaplessToggled(val enabled: Boolean) : SettingsEvent()
    data class CrossfadeToggled(val enabled: Boolean) : SettingsEvent()
    data class CrossfadeDurationChanged(val seconds: Int) : SettingsEvent()
    data class NormalizationToggled(val enabled: Boolean) : SettingsEvent()
    data class VolumeBoostChanged(val boostDb: Int) : SettingsEvent()
    data class OfflineModeToggled(val enabled: Boolean) : SettingsEvent()
    data class DownloadOnlyOnWifiToggled(val enabled: Boolean) : SettingsEvent()
    data class MusicVideoMaxHeightChanged(val height: Int) : SettingsEvent()
    data class NewReleasesMinSongsChanged(val minSongs: Int) : SettingsEvent()
    data class NewReleasesFavoritesOnlyToggled(val enabled: Boolean) : SettingsEvent()
    data object Reconnect : SettingsEvent()
    data object Logout : SettingsEvent()
}

sealed class SettingsEffect {
    data class ShowMessage(val message: String) : SettingsEffect()
    data object LoggedOut : SettingsEffect()
}
