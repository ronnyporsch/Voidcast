package de.ronnyporsch.voidcast.platform

import io.ktor.client.*

internal actual fun cancelRequests() {}

actual fun createHttpClient(block: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(block)
