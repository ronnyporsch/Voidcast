package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.ui.theme.AccentColor
import kotlinx.coroutines.delay

/**
 * A thin bar that runs while what the screen shows (stored on the device) is still being loaded from the server. Takes
 * its space also while hidden, so the content doesn't move when it disappears. Shows only once loading takes a
 * noticeable moment: a quick refresh would only flicker.
 */
@Composable
fun RefreshingIndicator(visible: Boolean, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) delay(SHOW_DELAY_MS)
        shown = visible
    }
    Box(modifier.fillMaxWidth().height(2.dp)) {
        if (shown) LinearProgressIndicator(color = AccentColor, modifier = Modifier.fillMaxSize())
    }
}

private const val SHOW_DELAY_MS = 400L
