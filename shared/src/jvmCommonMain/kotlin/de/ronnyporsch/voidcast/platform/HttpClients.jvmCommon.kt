package de.ronnyporsch.voidcast.platform

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

actual fun createHttpClient(block: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp) {
    engine { preconfigured = sharedOkHttpClient }
    block()
}

// Clients derived from sharedOkHttpClient share its dispatcher
internal actual fun cancelRequests() = sharedOkHttpClient.dispatcher.cancelAll()

/** For everything that loads from the music server outside of Ktor (e.g. audio playback). */
val sharedOkHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        // Everything goes to the one music server; OkHttp's default of 5 per host lets slow requests (e.g. YouTube
        // stream info, which runs yt-dlp on the server) block unrelated ones like loading the next screen
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 32 })
        // Fails like a request without network does
        .addInterceptor { chain ->
            if (offlineMode) throw IOException("Offline mode is on")
            chain.proceed(chain.request())
        }
        .addInterceptor { chain -> chain.proceed(chain.request().withTokenInHeader()) }
        .build()
}

/** Moves the access token of a request to the music server from its address into a header, see [headerAuthorization]. */
private fun Request.withTokenInHeader(): Request {
    val authorization = headerAuthorization ?: return this
    val server = authorization.serverUrl.toHttpUrlOrNull() ?: return this
    val toServer = url.scheme == server.scheme && url.host == server.host && url.port == server.port
    // The websocket keeps the token in its address, like the Jellyfin clients that can't set headers have it
    if (!toServer || url.queryParameter(authorization.queryParameter) != authorization.token || header("Upgrade") != null) return this
    return newBuilder()
        .url(url.newBuilder().removeAllQueryParameters(authorization.queryParameter).build())
        .header("Authorization", authorization.header)
        .build()
}
