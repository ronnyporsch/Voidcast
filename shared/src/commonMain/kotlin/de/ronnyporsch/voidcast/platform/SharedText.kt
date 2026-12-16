package de.ronnyporsch.voidcast.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Text other apps share with Voidcast (Android's share sheet), e.g. a song from Shazam; the app searches for it. */
object SharedText {
    private val _pending = MutableStateFlow<String?>(null)
    /** Kept until the app takes it, as it may arrive before the app is shown, e.g. when sharing starts it. */
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun share(text: String) {
        if (text.isNotBlank()) _pending.value = text
    }

    /** The text shared last, which is then no longer pending. */
    fun take(): String? = _pending.value.also { _pending.value = null }
}
