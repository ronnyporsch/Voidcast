package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlin.time.TimeSource

/**
 * Like combinedClickable with an onDoubleClick, but [onClick] runs right away instead of after the double-click
 * timeout (about 300 ms): a double click runs [onClick] for its first click and [onDoubleClick] for its second. For
 * where what a click does is also part of what a double click does, e.g. a click opens a playlist and a double click
 * opens and plays it.
 *
 * The element must stay where it is after a click, as the second click of a double click goes to whatever is there
 * then. It may get composed anew though, e.g. by the navigation the click causes: clicks are told apart by [key].
 */
fun Modifier.immediateClickable(key: Any, onClick: () -> Unit, onDoubleClick: (() -> Unit)?): Modifier = composed {
    val timeoutMillis = LocalViewConfiguration.current.doubleTapTimeoutMillis
    clickable {
        val last = LastClick.at?.takeIf { LastClick.key == key }
        if (onDoubleClick != null && last != null && last.elapsedNow().inWholeMilliseconds < timeoutMillis) {
            // A third click starts over
            LastClick.at = null
            onDoubleClick()
        } else {
            LastClick.key = key
            LastClick.at = TimeSource.Monotonic.markNow()
            onClick()
        }
    }
}

/** The last click of [immediateClickable], outside of any composition so that it outlasts one. */
private object LastClick {
    var key: Any? = null
    var at: TimeSource.Monotonic.ValueTimeMark? = null
}
