package de.ronnyporsch.voidcast.data.youtube

/**
 * A song shared from the Shazam app or the Pixel's Now Playing, e.g. "Young & Foolish (feat. charlieonnafriday) by
 * Loud Luxury https://www.shazam.com/track/684105439/young-foolish-feat-charlieonnafriday?referrer=share". Shazam's
 * links don't lead to YouTube, so the song is searched by its title and artist.
 */
data class ShazamShare(val title: String, val artist: String?) {
    /** What YouTube Music is searched for. */
    val query: String get() = listOfNotNull(artist, title).joinToString(" ")

    /** What the library is searched for: the title without featured artists, which libraries often tag as artists instead. */
    val libraryQuery: String get() = title.replace(featuringRegex, "").trim().ifEmpty { title }

    companion object {
        private val linkRegex = Regex("""(?:https?://)?(?:www\.)?(?:shazam\.com|shz\.am)(/\S*)?""", RegexOption.IGNORE_CASE)
        /** The song's name in the path of a shazam.com link, e.g. /track/510823587/blinding-lights or /de-de/song/1488408568/blinding-lights. */
        private val slugRegex = Regex("""/(?:track|song)/\d+/([^/?#]+)""")
        /** The texts Shazam shares along with the link, by language. */
        private val textRegexes = listOf(
            // "<title> by <artist>", also after "I used Shazam to discover"; the last " by " separates them, as titles
            // contain one more often than artists ("Stand by Me")
            Regex("""^(?:.*?\bdiscover(?:ed)?\s+)?(.+)\s+by\s+(.+?)\.?\s*$""", RegexOption.IGNORE_CASE),
            Regex("""(?:habe|hab)\s+(?:mit\s+Shazam\s+)?(.+?)\s+von\s+(.+?)\s+(?:mit\s+Shazam\s+)?entdeckt\.?\s*$""", RegexOption.IGNORE_CASE),
            Regex("""(?:habe|hab)\s+(.+?)\s+von\s+(.+?)\s+(?:mit|über|via)\s+Shazam.*$""", RegexOption.IGNORE_CASE),
        )

        /** The song a text shared from Shazam names; null for text without a Shazam link. */
        fun parse(text: String): ShazamShare? {
            val link = linkRegex.find(text) ?: return null
            val message = text.removeRange(link.range).trim().trimEnd(':', '-', '–').trim()
            textRegexes.firstNotNullOfOrNull { it.find(message) }?.let { match ->
                return ShazamShare(match.groupValues[1].unquoted(), match.groupValues[2].unquoted())
            }
            // Only a link: its path names the song, though without its artist
            val slug = slugRegex.find(link.groupValues[1])?.groupValues?.get(1)
                ?.split('-')?.filter { it.isNotEmpty() }?.joinToString(" ")
            if (!slug.isNullOrBlank()) return ShazamShare(slug, null)
            // An unknown language: the text around the name is searched along with it
            return message.takeIf { it.isNotBlank() }?.let { ShazamShare(it, null) }
        }

        private val featuringRegex = Regex("""\s*[(\[](?:feat\.?|ft\.?|featuring|with)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

        private fun String.unquoted() = trim().trim('"', '\'', '“', '”', '„', '«', '»').trim()
    }
}
