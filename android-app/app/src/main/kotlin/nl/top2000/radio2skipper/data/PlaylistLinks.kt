package nl.top2000.radio2skipper.data

import nl.top2000.radio2skipper.model.MusicService
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Parses and verifies playlist links that the user pastes or shares into the app. */
object PlaylistLinks {

    data class Parsed(val service: MusicService, val id: String)

    sealed interface Lookup {
        data class Found(val title: String, val firstVideoId: String) : Lookup

        /** The service answered, but does not expose this playlist publicly (private or non-existent). */
        data object NotPublic : Lookup

        data object Offline : Lookup
    }

    private val SPOTIFY_REGEX = Regex("(?:spotify:playlist:|open\\.spotify\\.com/(?:intl-[a-z]+/)?playlist/)([A-Za-z0-9]{16,})")
    private val YOUTUBE_URL_REGEX = Regex("https?://(?:[a-z]+\\.)?(?:youtube\\.com|youtu\\.be)/\\S*")
    private val YOUTUBE_LIST_REGEX = Regex("[?&]list=([A-Za-z0-9_-]+)")
    private val YOUTUBE_BROWSE_REGEX = Regex("/browse/VL([A-Za-z0-9_-]+)")
    private val YOUTUBE_BARE_ID_REGEX = Regex("(?:PL|OLAK5uy_|RDCLAK)[A-Za-z0-9_-]{10,}")
    private val THUMBNAIL_VIDEO_REGEX = Regex("/vi(?:_webp)?/([A-Za-z0-9_-]{11})/")

    /** Finds a playlist in free text, so a complete share message works just as well as a bare link. */
    fun parse(input: String): Parsed? {
        val raw = input.trim()
        SPOTIFY_REGEX.find(raw)?.let { return Parsed(MusicService.SPOTIFY, it.groupValues[1]) }
        YOUTUBE_URL_REGEX.find(raw)?.value?.let { url ->
            val id = (YOUTUBE_LIST_REGEX.find(url) ?: YOUTUBE_BROWSE_REGEX.find(url))?.groupValues?.get(1)
            return id?.let { Parsed(MusicService.YOUTUBE_MUSIC, it.removePrefix("VL")) }
        }
        if (YOUTUBE_BARE_ID_REGEX.matches(raw)) return Parsed(MusicService.YOUTUBE_MUSIC, raw)
        return null
    }

    fun youtubeMusicPlaylistUrl(playlistId: String): String =
        "https://music.youtube.com/playlist?list=$playlistId"

    /**
     * A watch URL starts playback right away, whereas a playlist URL only opens the overview page.
     * YouTube Music starts most reliably when the first track is part of the link.
     */
    fun youtubeMusicPlayUrl(playlistId: String, firstVideoId: String): String =
        if (firstVideoId.isBlank()) {
            "https://music.youtube.com/watch?list=$playlistId"
        } else {
            "https://music.youtube.com/watch?v=$firstVideoId&list=$playlistId"
        }

    fun firstVideoIdFromThumbnail(thumbnailUrl: String): String =
        THUMBNAIL_VIDEO_REGEX.find(thumbnailUrl)?.groupValues?.get(1).orEmpty()

    /** Looks up the playlist title through the public, key-less oEmbed endpoints. */
    fun lookup(parsed: Parsed): Lookup {
        val endpoint = when (parsed.service) {
            MusicService.SPOTIFY -> {
                val target = "https://open.spotify.com/playlist/${parsed.id}"
                "https://open.spotify.com/oembed?url=${URLEncoder.encode(target, "UTF-8")}"
            }
            MusicService.YOUTUBE_MUSIC -> {
                val target = "https://www.youtube.com/playlist?list=${parsed.id}"
                "https://www.youtube.com/oembed?format=json&url=${URLEncoder.encode(target, "UTF-8")}"
            }
        }
        return runCatching {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Radio2SkipperAndroid/1.0")
                setRequestProperty("Accept", "application/json")
            }
            try {
                when (conn.responseCode) {
                    in 200..299 -> {
                        val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                        Lookup.Found(
                            title = json.optString("title", "").trim(),
                            firstVideoId = firstVideoIdFromThumbnail(json.optString("thumbnail_url", "")),
                        )
                    }
                    in 400..499 -> Lookup.NotPublic
                    else -> Lookup.Offline
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(Lookup.Offline)
    }
}
