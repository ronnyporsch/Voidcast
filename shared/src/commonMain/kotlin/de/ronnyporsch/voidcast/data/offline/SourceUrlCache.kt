package de.ronnyporsch.voidcast.data.offline

import de.ronnyporsch.voidcast.platform.readAppFile
import de.ronnyporsch.voidcast.platform.writeAppFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
private data class SourceUrlCacheFile(
    val server: String,
    /** Where the songs' files came from, by song id; null if they have no known source. Most recently put last. */
    val urls: Map<String, String?> = emptyMap(),
)

/**
 * Where library songs of the server identified by [serverKey] got downloaded from (e.g. their YouTube Music URL), as
 * last looked up, so they can be shared while the server isn't reachable. Keeps the most recent [LIMIT].
 */
class SourceUrlCache(private val serverKey: () -> String) {
    private val mutex = Mutex()
    private var cache: SourceUrlCacheFile? = null

    /** Whether the source of [songId] was looked up already. */
    suspend fun contains(songId: String): Boolean = mutex.withLock { songId in load().urls }

    /** The source of [songId] as last looked up; null if it has none or wasn't looked up, see [contains]. */
    suspend fun get(songId: String): String? = mutex.withLock { load().urls[songId] }

    suspend fun put(songId: String, url: String?) = putAll(mapOf(songId to url))

    suspend fun putAll(urls: Map<String, String?>) {
        if (urls.isEmpty()) return
        mutex.withLock {
            val old = load()
            if (urls.all { (id, url) -> id in old.urls && old.urls[id] == url }) return@withLock
            val updated = LinkedHashMap(old.urls)
            // Moved to the end, as the most recent ones
            urls.forEach { (id, url) ->
                updated.remove(id)
                updated[id] = url
            }
            while (updated.size > LIMIT) updated.remove(updated.keys.first())
            val new = old.copy(urls = updated)
            cache = new
            writeAppFile(FILE_NAME, offlineJson.encodeToString(new))
        }
    }

    private suspend fun load(): SourceUrlCacheFile {
        val server = serverKey()
        cache?.takeIf { it.server == server }?.let { return it }
        val stored = readAppFile(FILE_NAME)?.let {
            runCatching { offlineJson.decodeFromString<SourceUrlCacheFile>(it) }.getOrNull()
        }
        // Only one server is cached, logging in to another one replaces it
        return (stored?.takeIf { it.server == server } ?: SourceUrlCacheFile(server)).also { cache = it }
    }

    private companion object {
        const val FILE_NAME = "source-url-cache.json"
        // Enough for a downloaded library; an entry is about 100 bytes
        const val LIMIT = 20_000
    }
}
