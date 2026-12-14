package de.ronnyporsch.voidcast.platform

import io.ktor.client.*
import kotlin.concurrent.Volatile

/**
 * Makes every request fail as if the device had no network, see [de.ronnyporsch.voidcast.domain.model.AppSettings.offlineMode].
 * Turning it on also cancels the running requests, e.g. downloads and the stream being played. No effect on the web.
 */
@Volatile
var offlineMode: Boolean = false
    set(value) {
        if (field == value) return
        field = value
        if (value) cancelRequests()
    }

/**
 * How requests to the music server at [serverUrl] sign in: with the [header] (an `Authorization` header) instead of
 * the [token] that stream URLs carry as [queryParameter].
 */
class HeaderAuthorization(val serverUrl: String, val queryParameter: String, val token: String, val header: String)

/**
 * Stream URLs carry the access token, as players can't set headers, and URLs end up in the logs of servers and
 * proxies. Where the app loads them itself (playback on Android, downloads, not VLC on the desktop or browsers), it
 * takes the token out of the address and sends this header instead. Null while not connected to a Jellyfin server.
 */
@Volatile
var headerAuthorization: HeaderAuthorization? = null

/** Cancels the requests in flight, see [offlineMode]. */
internal expect fun cancelRequests()

/** Creates an HTTP client that honors [offlineMode] and [headerAuthorization]. */
expect fun createHttpClient(block: HttpClientConfig<*>.() -> Unit = {}): HttpClient
