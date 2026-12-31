package de.ronnyporsch.voidcast.ui.screen.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.ui.components.TooltipIconButton
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import de.ronnyporsch.voidcast.ui.theme.SpotifyLightGray
import de.ronnyporsch.voidcast.ui.theme.SpotifySurface
import kotlin.math.roundToInt

/** Turns crossfade on or off; right-clicked or long-pressed, it opens a panel to set how long songs fade into each other. */
@Composable
fun CrossfadeButton(
    enabled: Boolean,
    durationSeconds: Int,
    onToggle: () -> Unit,
    onDurationChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        expanded = true
                    }
                }
            }
        },
    ) {
        TooltipIconButton(
            onClick = onToggle,
            icon = Icons.Default.GraphicEq,
            contentDescription = "Crossfade (${durationSeconds}s)",
            tint = if (enabled) AccentColor else SpotifyLightGray,
            modifier = modifier,
            iconSize = iconSize,
            onLongClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Column(Modifier.width(300.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (enabled) "Crossfade" else "Crossfade (off)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${durationSeconds}s",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (enabled) AccentColor else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Slider(
                    value = durationSeconds.toFloat(),
                    onValueChange = { onDurationChange(it.roundToInt()) },
                    valueRange = MIN_CROSSFADE_SECONDS.toFloat()..MAX_CROSSFADE_SECONDS.toFloat(),
                    steps = MAX_CROSSFADE_SECONDS - MIN_CROSSFADE_SECONDS - 1,
                    colors = SliderDefaults.colors(thumbColor = AccentColor),
                    track = { PlainSliderTrack(it, SpotifySurface) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${MIN_CROSSFADE_SECONDS}s", style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                    Text("${MAX_CROSSFADE_SECONDS}s", style = MaterialTheme.typography.bodySmall, color = SpotifyLightGray)
                }
            }
        }
    }
}
