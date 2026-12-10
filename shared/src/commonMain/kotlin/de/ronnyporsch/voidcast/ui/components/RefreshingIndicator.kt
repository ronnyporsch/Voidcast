package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.ui.theme.AccentColor

/**
 * A thin bar that runs while what the screen shows (stored on the device) is still being loaded from the server. Takes
 * its space also while hidden, so the content doesn't move when it disappears.
 */
@Composable
fun RefreshingIndicator(visible: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.dp)) {
        if (visible) LinearProgressIndicator(color = AccentColor, modifier = Modifier.fillMaxSize())
    }
}
