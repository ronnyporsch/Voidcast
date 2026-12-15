package de.ronnyporsch.voidcast.data.offline

import de.ronnyporsch.voidcast.domain.model.Artist
import de.ronnyporsch.voidcast.domain.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineLibraryTest {

    @Test
    fun artistsCountTheAlbumsCreditingThem() {
        val a = Artist("a", "Alpha")
        val b = Artist("b", "Beta")
        val library = OfflineLibrary(
            listOf(
                Song("1", "One", artist = "Alpha", artistId = "a", albumId = "x"),
                Song("2", "Two", artist = "Alpha", artistId = "a", albumId = "x"),
                Song("3", "Three", artist = "Alpha", artistId = "a", albumId = "y", artists = listOf(a, b)),
                // Credited only by name
                Song("4", "Four", artist = "gamma", albumId = "y"),
                Song("5", "Five", artist = "Gamma", albumId = "z"),
            ),
        )
        val counts = library.artists.associate { it.name.lowercase() to it.albumCount }
        assertEquals(mapOf("alpha" to 2, "beta" to 1, "gamma" to 2), counts)
    }
}
