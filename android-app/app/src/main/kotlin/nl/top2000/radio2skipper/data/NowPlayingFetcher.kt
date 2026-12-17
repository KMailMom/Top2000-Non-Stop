package nl.top2000.radio2skipper.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import nl.top2000.radio2skipper.model.NowPlayingInfo
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object NowPlayingFetcher {

    private const val RADIO2_TRACKS_URL = "https://www.nporadio2.nl/api/tracks"
    private val artworkCache = ConcurrentHashMap<String, String>()

    /** Upgrade known low-res CDN URLs (Spotify 64/300px, NPO 200/400px, iTunes 100px) to crisp HD. */
    fun upgradeArtworkUrl(rawUrl: String): String {
        val u = rawUrl.trim()
        if (u.isBlank()) return ""
        return when {
            u.contains("ab67616d00001e02") -> u.replace("ab67616d00001e02", "ab67616d0000b273")
            u.contains("ab67616d00004851") -> u.replace("ab67616d00004851", "ab67616d0000b273")
            u.contains("npo-artistdb.b-cdn.net") -> {
                val base = u.substringBefore("?")
                "$base?aspect_ratio=1%3A1&width=800&height=800"
            }
            u.contains("100x100bb.") -> u.replace("100x100bb.", "600x600bb.")
            else -> u
        }
    }

    /** Fetch crisp 640x640 official Spotify album cover via public oEmbed (cached per track URL). */
    private fun fetchSpotifyOembedHdCover(spotifyUrl: String): String {
        val clean = spotifyUrl.trim()
        if (!clean.startsWith("https://open.spotify.com/")) return ""
        artworkCache[clean]?.let { return it }
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val conn = (URL("https://open.spotify.com/oembed?url=$encoded").openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            setRequestProperty("User-Agent", "Radio2SkipperAndroid/1.0")
            setRequestProperty("Accept", "application/json")
        }
        val resolved = try {
            if (conn.responseCode !in 200..299) ""
            else {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val thumb = JSONObject(body).optString("thumbnail_url", "").trim()
                upgradeArtworkUrl(thumb)
            }
        } catch (_: Exception) {
            ""
        } finally {
            conn.disconnect()
        }
        if (resolved.isNotBlank()) {
            artworkCache[clean] = resolved
        }
        return resolved
    }

    /** Fallback 600x600 album art lookup by artist + title (e.g. for Phone/Bluetooth Spotify broadcasts). */
    fun fetchHdArtworkByQuery(artist: String, title: String): String {
        val q = "$artist $title".trim()
        if (q.isBlank()) return ""
        val key = "itunes:${q.lowercase()}"
        artworkCache[key]?.let { return it }
        val encoded = URLEncoder.encode(q, "UTF-8")
        val conn = (URL("https://itunes.apple.com/search?term=$encoded&entity=song&limit=1").openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            setRequestProperty("User-Agent", "Radio2SkipperAndroid/1.0")
        }
        val resolved = try {
            if (conn.responseCode !in 200..299) ""
            else {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val results = JSONObject(body).optJSONArray("results")
                if (results != null && results.length() > 0) {
                    val raw = results.getJSONObject(0).optString("artworkUrl100", "").trim()
                    upgradeArtworkUrl(raw)
                } else ""
            }
        } catch (_: Exception) {
            ""
        } finally {
            conn.disconnect()
        }
        if (resolved.isNotBlank()) {
            artworkCache[key] = resolved
        }
        return resolved
    }

    fun fetchRadio2NowPlaying(): NowPlayingInfo? {
        val conn = (URL(RADIO2_TRACKS_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("User-Agent", "Radio2SkipperAndroid/1.0")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(body)
            val data = root.optJSONArray("data") ?: return null
            if (data.length() == 0) return null
            val first = data.getJSONObject(0)
            val artist = first.optString("artist", "").trim()
            val title = first.optString("title", "").trim()
            val spotifyUrl = first.optString("spotify_url", "").trim()
            val npoArt = first.optString("image_url_400x400", "").ifBlank {
                first.optString("image_url_200x200", "")
            }
            val art = fetchSpotifyOembedHdCover(spotifyUrl).ifBlank { upgradeArtworkUrl(npoArt) }
            if (title.isBlank() && artist.isBlank()) return null
            NowPlayingInfo(
                source = "NPO Radio 2",
                title = title,
                artist = artist,
                artworkUrl = art,
            )
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Convert a pasted Spotify playlist URL into a spotify:playlist:<id> URI when possible. */
    fun toSpotifyPlaylistUri(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("spotify:playlist:")) return raw
        val match = Regex("playlist/([a-zA-Z0-9]+)").find(raw) ?: return null
        return "spotify:playlist:${match.groupValues[1]}"
    }

    /**
     * Reliably open Spotify (or a specific playlist inside Spotify) on Android 11+.
     * When [autoPlay] is true, uses `spotify:playlist:<id>:play` so Spotify starts playback immediately
     * without requiring the user to tap Play manually.
     */
    fun openSpotifyApp(context: Context, playlistUrlOrUri: String = "", autoPlay: Boolean = false) {
        val playlistUri = toSpotifyPlaylistUri(playlistUrlOrUri)

        // 1. Try opening (and optionally auto-playing) the chosen playlist directly inside Spotify
        if (playlistUri != null) {
            val targetUri = if (autoPlay) "$playlistUri:play" else playlistUri
            val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(targetUri)).apply {
                setPackage("com.spotify.music")
                putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://${context.packageName}"))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(targeted)
                if (autoPlay) {
                    Toast.makeText(
                        context,
                        "Lijst start! Zet zo nodig 🔀 Shuffle aan en tik op Terug — wij pauzeren vanzelf.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                return
            } catch (_: ActivityNotFoundException) {
            }

            // Fallback without explicit package (e.g. Spotify Lite or alternate handler)
            val generic = Intent(Intent.ACTION_VIEW, Uri.parse(targetUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(generic)
                if (autoPlay) {
                    Toast.makeText(
                        context,
                        "Lijst start! Zet zo nodig 🔀 Shuffle aan en tik op Terug — wij pauzeren vanzelf.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                return
            } catch (_: ActivityNotFoundException) {
            }
        }

        // 2. Try launching Spotify package directly (works with <queries> in AndroidManifest.xml)
        for (pkg in listOf("com.spotify.music", "com.spotify.lite")) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return
            }
        }

        // 3. Fallback: spotify: deep link
        try {
            val deep = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(deep)
            return
        } catch (_: ActivityNotFoundException) {
        }

        // 4. Final fallback: open playlist or open.spotify.com in browser
        val webUrl = if (playlistUrlOrUri.startsWith("http")) playlistUrlOrUri else "https://open.spotify.com"
        runCatching {
            val web = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(web)
        }.onFailure {
            Toast.makeText(context, "Kon Spotify niet openen op dit toestel.", Toast.LENGTH_SHORT).show()
        }
    }
}
