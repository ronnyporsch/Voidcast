package de.ronnyporsch.voidcast.ui.screen.settings

import de.ronnyporsch.voidcast.ui.components.textFieldFocus
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ronnyporsch.voidcast.AppVersion
import de.ronnyporsch.voidcast.domain.model.STANDARD_VIDEO_QUALITIES
import de.ronnyporsch.voidcast.getPlatform
import de.ronnyporsch.voidcast.platform.rememberDownloadNotifications
import de.ronnyporsch.voidcast.ui.components.PluginMissingWarning
import de.ronnyporsch.voidcast.ui.components.RememberScrollPosition
import de.ronnyporsch.voidcast.ui.components.VerticalScrollbar
import de.ronnyporsch.voidcast.ui.components.ServerTypeSelector
import de.ronnyporsch.voidcast.ui.components.UnencryptedConnectionWarning
import de.ronnyporsch.voidcast.ui.components.urlPlaceholder
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.SpotifySurface
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenWrapped: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    var showLogoutDialog by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    RememberScrollPosition(scrollState)

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Log out?") },
            text = { Text("You will need to enter your password again to log back in.") },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        viewModel.onEvent(SettingsEvent.Logout)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Log out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Server Section
                SectionHeader("Server Connection")

                ServerTypeSelector(
                    selected = state.serverType,
                    onSelected = { viewModel.onEvent(SettingsEvent.ServerTypeChanged(it)) },
                )

                OutlinedTextField(
                    value = state.serverUrl,
                    onValueChange = { viewModel.onEvent(SettingsEvent.ServerUrlChanged(it)) },
                    label = { Text("Server URL", color = SpotifyLightGray) },
                    placeholder = { Text(state.serverType.urlPlaceholder, color = SpotifyLightGray) },
                    modifier = Modifier.fillMaxWidth().textFieldFocus(),
                    singleLine = true,
                    colors = settingsTextFieldColors(),
                    shape = RoundedCornerShape(0.dp),
                )

                UnencryptedConnectionWarning(state.serverUrl)

                OutlinedTextField(
                    value = state.username,
                    onValueChange = { viewModel.onEvent(SettingsEvent.UsernameChanged(it)) },
                    label = { Text("Username", color = SpotifyLightGray) },
                    modifier = Modifier.fillMaxWidth().textFieldFocus(),
                    singleLine = true,
                    colors = settingsTextFieldColors(),
                    shape = RoundedCornerShape(0.dp),
                )

                OutlinedTextField(
                    value = state.password,
                    onValueChange = { viewModel.onEvent(SettingsEvent.PasswordChanged(it)) },
                    label = { Text("Password", color = SpotifyLightGray) },
                    // It isn't kept, so there is none to show
                    placeholder = { Text("Only needed to change the login", color = SpotifyLightGray) },
                    modifier = Modifier.fillMaxWidth().textFieldFocus(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = settingsTextFieldColors(),
                    shape = RoundedCornerShape(0.dp),
                )

                if (state.error != null) {
                    Text(
                        text = state.error!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (state.reconnectSuccess) {
                    Text(
                        text = "Connected successfully",
                        color = AccentColor,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                OutlinedButton(
                    onClick = { viewModel.onEvent(SettingsEvent.Reconnect) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentColor),
                    enabled = !state.isReconnecting,
                ) {
                    if (state.isReconnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = AccentColor,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Reconnect", fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = { showLogoutDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    enabled = !state.isLoggingOut && !state.isReconnecting,
                ) {
                    Text("Log out", fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.height(16.dp))

                // Playback Section
                SectionHeader("Playback")

                SettingsSwitch(
                    title = "Volume Normalization",
                    subtitle = "Play songs equally loud, albums keep their loud and quiet songs",
                    checked = state.normalizationEnabled,
                    onCheckedChange = { viewModel.onEvent(SettingsEvent.NormalizationToggled(it)) },
                )

                val maxVolumeBoostDb = remember { getPlatform().maxVolumeBoostDb }
                if (maxVolumeBoostDb > 0) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(
                            text = if (state.volumeBoostDb > 0) "Volume Boost: +${state.volumeBoostDb} dB" else "Volume Boost: off",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = "Play louder than the full volume of the device; loud songs may sound distorted",
                            style = MaterialTheme.typography.bodySmall,
                            color = SpotifyLightGray,
                        )
                        Slider(
                            value = state.volumeBoostDb.toFloat(),
                            onValueChange = { viewModel.onEvent(SettingsEvent.VolumeBoostChanged(it.roundToInt())) },
                            valueRange = 0f..maxVolumeBoostDb.toFloat(),
                            steps = maxVolumeBoostDb - 1,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentColor,
                                activeTrackColor = AccentColor,
                                inactiveTrackColor = SpotifySurface,
                            ),
                        )
                    }
                }

                SettingsSwitch(
                    title = "Gapless Playback",
                    subtitle = "Pre-buffer the next track for seamless transitions",
                    checked = state.gaplessEnabled,
                    onCheckedChange = { viewModel.onEvent(SettingsEvent.GaplessToggled(it)) },
                )

                SettingsSwitch(
                    title = "Crossfade",
                    subtitle = "Smoothly fade between tracks",
                    checked = state.crossfadeEnabled,
                    onCheckedChange = { viewModel.onEvent(SettingsEvent.CrossfadeToggled(it)) },
                )

                if (state.crossfadeEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp),
                    ) {
                        Text(
                            text = "Crossfade duration: ${state.crossfadeDurationSeconds}s",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = state.crossfadeDurationSeconds.toFloat(),
                            onValueChange = {
                                viewModel.onEvent(SettingsEvent.CrossfadeDurationChanged(it.roundToInt()))
                            },
                            valueRange = 1f..12f,
                            steps = 10,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentColor,
                                activeTrackColor = AccentColor,
                                inactiveTrackColor = SpotifySurface,
                            ),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("1s", style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                            Text("12s", style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                        }
                    }
                }

                // Offline mode and mobile data are a phone thing
                if (remember { getPlatform().isMobile }) {
                    Spacer(Modifier.height(16.dp))

                    SectionHeader("Network")

                    SettingsSwitch(
                        title = "Offline Mode",
                        subtitle = "Don't use the network, as if in airplane mode; only downloaded songs play",
                        checked = state.offlineMode,
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.OfflineModeToggled(it)) },
                    )

                    SettingsSwitch(
                        title = "Download Only on Wifi",
                        subtitle = "Wait for wifi to download songs for offline playback, don't use mobile data",
                        checked = state.downloadOnlyOnWifi,
                        onCheckedChange = { viewModel.onEvent(SettingsEvent.DownloadOnlyOnWifiToggled(it)) },
                    )

                    rememberDownloadNotifications()?.let { notifications ->
                        SettingsSwitch(
                            title = "Download Notifications",
                            subtitle = "Show the progress of downloads in a notification",
                            checked = notifications.enabled,
                            onCheckedChange = { notifications.change() },
                        )
                    }
                }

                state.serverYouTubeInfo?.let { info ->
                    Spacer(Modifier.height(16.dp))

                    SectionHeader("YouTube Music")

                    Text(info, style = MaterialTheme.typography.bodyMedium, color = SpotifyLightGray)

                    if (state.canDownloadVideos) {
                        Spacer(Modifier.height(12.dp))

                        SettingsChoice(
                            title = "Music video downloads",
                            subtitle = "Maximum resolution for video downloads",
                            value = state.musicVideoMaxHeight,
                            options = STANDARD_VIDEO_QUALITIES,
                            label = ::resolutionLabel,
                            onSelect = { viewModel.onEvent(SettingsEvent.MusicVideoMaxHeightChanged(it)) },
                        )
                    }

                    if (state.canConfigureNewReleases) {
                        Spacer(Modifier.height(12.dp))

                        SettingsSwitch(
                            title = "New releases: only favorite artists",
                            subtitle = "Scan the favorite artists of all users, however many of their songs the library has. Applies to the whole server from the next scan.",
                            checked = state.newReleasesFavoritesOnly,
                            onCheckedChange = { viewModel.onEvent(SettingsEvent.NewReleasesFavoritesOnlyToggled(it)) },
                        )

                        Spacer(Modifier.height(12.dp))

                        // Kept apart from the setting, which only takes valid numbers: the field may be empty while typing
                        var minSongs by remember(state.newReleasesMinSongs) { mutableStateOf(state.newReleasesMinSongs.toString()) }
                        val minSongsValid = (minSongs.toIntOrNull() ?: 0) >= 1
                        OutlinedTextField(
                            value = minSongs,
                            onValueChange = { text ->
                                minSongs = text.filter { it in '0'..'9' }.take(4)
                                minSongs.toIntOrNull()?.takeIf { it >= 1 }?.let {
                                    viewModel.onEvent(SettingsEvent.NewReleasesMinSongsChanged(it))
                                }
                            },
                            label = { Text("New releases: minimum songs per artist", color = SpotifyLightGray) },
                            supportingText = {
                                Text(
                                    if (minSongsValid) "Artists with fewer songs in the library are skipped. A lower number makes the scan take longer. Applies to the whole server from the next scan."
                                    else "Enter a number of at least 1"
                                )
                            },
                            isError = !minSongsValid,
                            enabled = !state.newReleasesFavoritesOnly,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = settingsTextFieldColors(),
                            modifier = Modifier.fillMaxWidth().textFieldFocus(),
                        )
                    }
                }

                if (state.pluginMissing) {
                    Spacer(Modifier.height(16.dp))

                    SectionHeader("YouTube Music")

                    PluginMissingWarning()
                }

                if (state.hasPlugin) {
                    Spacer(Modifier.height(16.dp))

                    SectionHeader("Wrapped")

                    if (state.wrappedAvailable) {
                        Text(
                            "Your most played songs, artists, albums and genres, when you listen and what you discovered, for the last days, a year or all time.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SpotifyLightGray,
                        )
                        OutlinedButton(
                            onClick = onOpenWrapped,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            shape = RoundedCornerShape(0.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentColor),
                        ) {
                            Text("Show my Wrapped", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Text(
                            "Wrapped is made from the listening history of the Playback Reporting plugin. It needs that plugin and version 1.13 or later of the Voidcast plugin on your Jellyfin server.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SpotifyLightGray,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                SectionHeader("About")

                Text("Voidcast $AppVersion", style = MaterialTheme.typography.bodyMedium, color = SpotifyLightGray)

                Spacer(Modifier.height(100.dp))
            }

            VerticalScrollbar(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), scrollState)
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = AccentColor,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingsSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentColor,
                checkedTrackColor = AccentColor.copy(alpha = 0.4f),
            ),
        )
    }
}

/** A setting with one of [options], picked from a menu. */
@Composable
private fun <T> SettingsChoice(
    title: String,
    subtitle: String,
    value: T,
    options: List<T>,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
        }
        Box {
            OutlinedButton(onClick = { expanded = true }, shape = RoundedCornerShape(0.dp)) {
                Text(label(value), color = AccentColor)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(label(option), color = if (option == value) AccentColor else MaterialTheme.colorScheme.onSurface) },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

private fun resolutionLabel(height: Int) = if (height >= 2160) "${height}p (4K)" else "${height}p"

@Composable
private fun settingsTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AccentColor,
    cursorColor = AccentColor,
)
