package nl.top2000.radio2skipper.data

/**
 * YouTube Music often plays music videos instead of album tracks, with titles such as
 * "Queen – Bohemian Rhapsody (Official Video Remastered)" by "Queen Official". This reduces them to a
 * plain artist + title, so they read well and can be matched with the Top 2000 history.
 */
object YouTubeTitleCleaner {
    private const val NOISE =
        "official|video|audio|lyrics?|remaster(?:ed)?|visuali[sz]er|hd|hq|4k|videoclip|clip|m/?v|live at|live in|live from"
    private val NOISE_BRACKETS = Regex("\\s*[(\\[][^)\\]]*\\b(?:$NOISE)\\b[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val ARTIST_SUFFIX = Regex("(?:\\s*-\\s*topic|\\s*vevo|\\s+official(?:\\s+channel)?)$", RegexOption.IGNORE_CASE)
    private val SEPARATOR = Regex("\\s+[-–—|]\\s+")

    fun clean(rawArtist: String, rawTitle: String): Pair<String, String> {
        val artist = ARTIST_SUFFIX.replace(rawArtist.trim(), "").trim()
        val title = NOISE_BRACKETS.replace(rawTitle.trim(), "").trim().ifBlank { rawTitle.trim() }
        val parts = title.split(SEPARATOR, limit = 2)
        if (parts.size == 2 && parts[1].isNotBlank()) {
            val left = Top2000HistoryRepository.normalize(parts[0]).replace(" ", "")
            val channel = Top2000HistoryRepository.normalize(artist).replace(" ", "")
            // Only treat the left part as the artist when the channel name confirms it: "Artist - Title"
            // and "Title - Remastered 2011" would otherwise be indistinguishable.
            if (left.isNotBlank() && channel.isNotBlank() && (left.contains(channel) || channel.contains(left))) {
                return parts[0].trim() to parts[1].trim()
            }
        }
        return artist to title
    }
}
