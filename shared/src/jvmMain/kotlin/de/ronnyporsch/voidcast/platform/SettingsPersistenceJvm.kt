package de.ronnyporsch.voidcast.platform

import de.ronnyporsch.voidcast.domain.model.AppSettings
import de.ronnyporsch.voidcast.domain.model.DEFAULT_MUSIC_VIDEO_MAX_HEIGHT
import de.ronnyporsch.voidcast.domain.model.PlaybackSettings
import de.ronnyporsch.voidcast.domain.model.RepeatMode
import de.ronnyporsch.voidcast.domain.model.ServerType
import java.util.prefs.Preferences

private val prefs = Preferences.userNodeForPackage(AppSettings::class.java)

/**
 * The access token is kept by the operating system instead of in the settings, see [SecretStore]. Where that doesn't
 * work (no keyring, or the user doesn't unlock it) it isn't kept at all.
 */
private object AccessToken {
    private val store by lazy { secretStore("accessToken", prefs) }

    /** What the store holds, as far as known, so saving unchanged settings doesn't ask it again. */
    private var stored: String? = null

    /** What the store didn't take, so it isn't asked (and the user to unlock the keyring) with every change. */
    private var refused: String? = null

    @Synchronized
    fun load(): String = (store.load() ?: "").also { stored = it }

    @Synchronized
    fun save(token: String) {
        if (token == stored || token == refused) return
        if (store.store(token)) stored = token else refused = token
    }
}

actual fun saveSettings(settings: AppSettings) {
    prefs.put("serverType", settings.serverType.name)
    prefs.put("serverUrl", settings.serverUrl)
    prefs.put("username", settings.username)
    AccessToken.save(settings.accessToken)
    prefs.put("jellyfinUserId", settings.jellyfinUserId)
    prefs.put("subsonicSalt", settings.subsonicSalt)
    prefs.putBoolean("gaplessEnabled", settings.playback.gaplessEnabled)
    prefs.putBoolean("crossfadeEnabled", settings.playback.crossfadeEnabled)
    prefs.putInt("crossfadeDurationSeconds", settings.playback.crossfadeDurationSeconds)
    prefs.putBoolean("normalizationEnabled", settings.playback.normalizationEnabled)
    settings.playback.typicalGainDb?.let { prefs.putFloat("typicalGainDb", it) } ?: prefs.remove("typicalGainDb")
    prefs.putBoolean("shuffle", settings.playback.shuffle)
    prefs.put("repeatMode", settings.playback.repeatMode.name)
    prefs.put("jellyfinDeviceId", settings.jellyfinDeviceId)
    prefs.put("libraryView", settings.libraryView.encode())
    prefs.put("musicVideoLibraryId", settings.musicVideoLibraryId)
    prefs.putInt("musicVideoMaxHeight", settings.musicVideoMaxHeight)
    prefs.flush()
}

actual fun loadSettings(): AppSettings? {
    val serverUrl = prefs.get("serverUrl", "") ?: ""
    if (serverUrl.isBlank()) return null
    return AppSettings(
        serverType = ServerType.entries.firstOrNull { it.name == prefs.get("serverType", "") } ?: ServerType.Subsonic,
        serverUrl = serverUrl,
        username = prefs.get("username", "") ?: "",
        accessToken = AccessToken.load(),
        jellyfinUserId = prefs.get("jellyfinUserId", "") ?: "",
        subsonicSalt = prefs.get("subsonicSalt", "") ?: "",
        playback = PlaybackSettings(
            gaplessEnabled = prefs.getBoolean("gaplessEnabled", false),
            crossfadeEnabled = prefs.getBoolean("crossfadeEnabled", false),
            crossfadeDurationSeconds = prefs.getInt("crossfadeDurationSeconds", 5),
            normalizationEnabled = prefs.getBoolean("normalizationEnabled", true),
            typicalGainDb = prefs.get("typicalGainDb", null)?.toFloatOrNull(),
            shuffle = prefs.getBoolean("shuffle", false),
            repeatMode = RepeatMode.entries.firstOrNull { it.name == prefs.get("repeatMode", "") } ?: RepeatMode.Off,
        ),
        jellyfinDeviceId = prefs.get("jellyfinDeviceId", "") ?: "",
        libraryView = decodeLibraryView(prefs.get("libraryView", null)),
        musicVideoLibraryId = prefs.get("musicVideoLibraryId", "") ?: "",
        musicVideoMaxHeight = prefs.getInt("musicVideoMaxHeight", DEFAULT_MUSIC_VIDEO_MAX_HEIGHT),
    )
}
