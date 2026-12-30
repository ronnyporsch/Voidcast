package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import de.ronnyporsch.voidcast.domain.model.Playlist

/**
 * Asks before songs get removed from [playlist]: the returned function takes their positions in it and shows the dialog, which calls
 * [onRemove] with them once confirmed. The dialog closes without removing anything if the playlist changes meanwhile, as the positions
 * might then name other songs.
 */
@Composable
fun rememberRemoveFromPlaylistConfirmation(playlist: Playlist?, onRemove: (indices: List<Int>) -> Unit): (indices: List<Int>) -> Unit {
    var pending by remember(playlist?.id, playlist?.songs) { mutableStateOf<List<Int>?>(null) }
    val currentOnRemove by rememberUpdatedState(onRemove)

    val indices = pending
    if (playlist != null && indices != null) {
        val dismiss = { pending = null }
        val songs = indices.mapNotNull { playlist.songs.getOrNull(it) }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(if (songs.size == 1) "Remove song?" else "Remove ${songs.size} songs?") },
            text = {
                Text(
                    if (songs.size == 1) "\"${songs.single().title}\" will be removed from \"${playlist.name}\"."
                    else "${songs.size} songs will be removed from \"${playlist.name}\"."
                )
            },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        pending = null
                        currentOnRemove(indices)
                    },
                    shape = RoundedCornerShape(0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) { Text("Cancel") }
            },
        )
    }

    // Keyed like the state, so it sets the one the dialog reads
    return remember(playlist?.id, playlist?.songs) { { if (it.isNotEmpty()) pending = it } }
}
