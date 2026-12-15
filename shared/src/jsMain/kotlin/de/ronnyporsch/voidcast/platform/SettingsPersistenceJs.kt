package de.ronnyporsch.voidcast.platform

import de.ronnyporsch.voidcast.domain.model.AppSettings
import de.ronnyporsch.voidcast.domain.model.DEFAULT_MUSIC_VIDEO_MAX_HEIGHT
import de.ronnyporsch.voidcast.domain.model.PlaybackSettings
import de.ronnyporsch.voidcast.domain.model.RepeatMode
import de.ronnyporsch.voidcast.domain.model.ServerType
import kotlinx.browser.window

actual fun saveSettings(settings: AppSettings) {
    val storage = window.localStorage
    storage.setItem("serverType", settings.serverType.name)
    storage.setItem("serverUrl", settings.serverUrl)
    storage.setItem("username", settings.username)
    storage.setItem("accessToken", settings.accessToken)
    storage.setItem("jellyfinUserId", settings.jellyfinUserId)
    storage.setItem("subsonicSalt", settings.subsonicSalt)
    storage.setItem("gaplessEnabled", settings.playback.gaplessEnabled.toString())
    storage.setItem("crossfadeEnabled", settings.playback.crossfadeEnabled.toString())
    storage.setItem("crossfadeDurationSeconds", settings.playback.crossfadeDurationSeconds.toString())
    storage.setItem("normalizationEnabled", settings.playback.normalizationEnabled.toString())
    settings.playback.typicalGainDb?.let { storage.setItem("typicalGainDb", it.toString()) } ?: storage.removeItem("typicalGainDb")
    storage.setItem("shuffle", settings.playback.shuffle.toString())
    storage.setItem("repeatMode", settings.playback.repeatMode.name)
    storage.setItem("jellyfinDeviceId", settings.jellyfinDeviceId)
    storage.setItem("libraryView", settings.libraryView.encode())
    storage.setItem("musicVideoLibraryId", settings.musicVideoLibraryId)
    storage.setItem("musicVideoMaxHeight", settings.musicVideoMaxHeight.toString())
}

actual fun loadSettings(): AppSettings? {
    val storage = window.localStorage
    val serverUrl = storage.getItem("serverUrl") ?: return null
    if (serverUrl.isBlank()) return null
    return AppSettings(
        serverType = ServerType.entries.firstOrNull { it.name == storage.getItem("serverType") } ?: ServerType.Subsonic,
        serverUrl = serverUrl,
        username = storage.getItem("username") ?: "",
        accessToken = storage.getItem("accessToken") ?: "",
        jellyfinUserId = storage.getItem("jellyfinUserId") ?: "",
        subsonicSalt = storage.getItem("subsonicSalt") ?: "",
        playback = PlaybackSettings(
            gaplessEnabled = storage.getItem("gaplessEnabled")?.toBooleanStrictOrNull() ?: false,
            crossfadeEnabled = storage.getItem("crossfadeEnabled")?.toBooleanStrictOrNull() ?: false,
            crossfadeDurationSeconds = storage.getItem("crossfadeDurationSeconds")?.toIntOrNull() ?: 5,
            normalizationEnabled = storage.getItem("normalizationEnabled")?.toBooleanStrictOrNull() ?: true,
            typicalGainDb = storage.getItem("typicalGainDb")?.toFloatOrNull(),
            shuffle = storage.getItem("shuffle")?.toBooleanStrictOrNull() ?: false,
            repeatMode = RepeatMode.entries.firstOrNull { it.name == storage.getItem("repeatMode") } ?: RepeatMode.Off,
        ),
        jellyfinDeviceId = storage.getItem("jellyfinDeviceId") ?: "",
        libraryView = decodeLibraryView(storage.getItem("libraryView")),
        musicVideoLibraryId = storage.getItem("musicVideoLibraryId") ?: "",
        musicVideoMaxHeight = storage.getItem("musicVideoMaxHeight")?.toIntOrNull() ?: DEFAULT_MUSIC_VIDEO_MAX_HEIGHT,
    )
}
