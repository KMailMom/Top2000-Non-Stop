package nl.top2000.radio2skipper.spotify

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.model.SpotifyDeviceInfo
import nl.top2000.radio2skipper.model.SpotifyPlaylistInfo
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.random.Random

/**
 * Native Android Spotify OAuth 2.0 PKCE + Spotify Connect Web API controller.
 * Uses custom redirect URI `top2000nonstop://callback` (no client secret needed).
 */
class SpotifyConnectController(context: Context) {

    private val prefs = context.getSharedPreferences("spotify_connect_tokens", Context.MODE_PRIVATE)
    private var savedTrackUri: String = ""
    private var savedPositionMs: Long = 0L
    private var savedTrackTitle: String = ""
    private var lastPlaylistUri: String = ""

    fun isLoggedIn(): Boolean =
        !prefs.getString(KEY_ACCESS_TOKEN, null).isNullOrBlank() ||
            !prefs.getString(KEY_REFRESH_TOKEN, null).isNullOrBlank()

    /** Returns a valid OAuth access token for best-effort Spotify Cast wake handshakes. */
    fun getAccessTokenForCast(): String = runCatching { getValidAccessToken() }.getOrDefault("")

    fun getUserName(): String = prefs.getString(KEY_USER_NAME, "") ?: ""

    fun logout() {
        prefs.edit().clear().apply()
        savedTrackUri = ""
        savedPositionMs = 0L
        savedTrackTitle = ""
        lastPlaylistUri = ""
    }

    fun buildAuthorizeIntent(clientId: String): Intent {
        val cleanId = clientId.trim()
        val verifier = generateCodeVerifier()
        val challenge = sha256Base64Url(verifier)
        prefs.edit()
            .putString(KEY_CLIENT_ID, cleanId)
            .putString(KEY_CODE_VERIFIER, verifier)
            .apply()

        val authUri = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", cleanId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .build()

        return Intent(Intent.ACTION_VIEW, authUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Exchange ?code=... from top2000nonstop://callback for access & refresh tokens. */
    fun handleCallbackUri(uri: Uri): Result<String> = runCatching {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            throw IllegalStateException("Spotify inloggen geannuleerd: $error")
        }
        val code = uri.getQueryParameter("code")
            ?: throw IllegalStateException("Geen autorisatiecode ontvangen van Spotify.")
        val clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        val verifier = prefs.getString(KEY_CODE_VERIFIER, "").orEmpty()
        if (clientId.isBlank() || verifier.isBlank()) {
            throw IllegalStateException("Inlogsessie verlopen, probeer opnieuw in te loggen.")
        }

        val form = mapOf(
            "client_id" to clientId,
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "code_verifier" to verifier,
        )
        val json = postForm("https://accounts.spotify.com/api/token", form)
        saveTokenJson(json)
        prefs.edit().remove(KEY_CODE_VERIFIER).apply()

        val me = runCatching { apiRequest("GET", "/me") }.getOrNull()
        val name = me?.optString("display_name", "")?.ifBlank { me.optString("id", "") } ?: "Spotify-gebruiker"
        prefs.edit().putString(KEY_USER_NAME, name).apply()
        name
    }

    fun listDevices(): List<SpotifyDeviceInfo> {
        val resp = apiRequest("GET", "/me/player/devices") ?: return emptyList()
        val arr = resp.optJSONArray("devices") ?: return emptyList()
        val out = mutableListOf<SpotifyDeviceInfo>()
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            val id = d.optString("id", "")
            if (id.isBlank()) continue
            out.add(
                SpotifyDeviceInfo(
                    id = id,
                    name = d.optString("name", "Spotify apparaat"),
                    type = d.optString("type", "Speaker"),
                    isActive = d.optBoolean("is_active", false),
                    volumePercent = d.optInt("volume_percent", 50),
                )
            )
        }
        return out
    }

    fun listPlaylists(): List<SpotifyPlaylistInfo> {
        val resp = apiRequest("GET", "/me/playlists?limit=50") ?: return emptyList()
        val arr = resp.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<SpotifyPlaylistInfo>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val uri = p.optString("uri", "")
            val name = p.optString("name", "")
            if (uri.isBlank() || name.isBlank()) continue
            val total = p.optJSONObject("tracks")?.optInt("total", 0) ?: 0
            out.add(SpotifyPlaylistInfo(uri = uri, name = name, trackCount = total))
        }
        return out
    }

    fun getCurrentlyPlaying(): NowPlayingInfo? {
        return runCatching {
            val resp = apiRequest("GET", "/me/player/currently-playing") ?: return null
            val item = resp.optJSONObject("item") ?: return null
            val title = item.optString("name", "").trim()
            val artistsArr = item.optJSONArray("artists")
            val artists = buildList {
                if (artistsArr != null) {
                    for (i in 0 until artistsArr.length()) {
                        add(artistsArr.getJSONObject(i).optString("name", ""))
                    }
                }
            }.filter { it.isNotBlank() }.joinToString(", ")
            val imgs = item.optJSONObject("album")?.optJSONArray("images")
            val art = if (imgs != null && imgs.length() > 0) imgs.getJSONObject(0).optString("url", "") else ""
            if (title.isBlank()) return null
            NowPlayingInfo(source = "Spotify Connect", title = title, artist = artists, artworkUrl = art)
        }.getOrNull()
    }

    fun getPlaylistTrackCount(playlistUri: String): Int {
        val id = playlistUri.substringAfterLast(':')
        if (id.isBlank()) return 0
        return runCatching {
            val resp = apiRequest("GET", "/playlists/$id/tracks?limit=1&fields=total")
            resp?.optInt("total", 0) ?: 0
        }.getOrDefault(0)
    }

    fun playOnDevice(
        deviceId: String?,
        playlistUri: String,
        trackCount: Int,
        resumeTrack: Boolean,
    ): String {
        val devQuery = if (!deviceId.isNullOrBlank()) "?device_id=${URLEncoder.encode(deviceId, "UTF-8")}" else ""
        val devAmp = if (!deviceId.isNullOrBlank()) "&device_id=${URLEncoder.encode(deviceId, "UTF-8")}" else ""

        val samePlaylist = playlistUri.isNotBlank() && playlistUri == lastPlaylistUri
        val canResume = resumeTrack && samePlaylist && savedTrackUri.isNotBlank()

        // Enable shuffle before starting if device is already awake
        runCatching { apiRequest("PUT", "/me/player/shuffle?state=true$devAmp") }

        val body = JSONObject()
        val detail: String
        if (canResume) {
            body.put("context_uri", playlistUri)
            body.put("offset", JSONObject().put("uri", savedTrackUri))
            body.put("position_ms", savedPositionMs)
            detail = if (savedTrackTitle.isNotBlank()) "hervat '$savedTrackTitle' (shuffle)" else "hervat waar gebleven (shuffle)"
        } else {
            if (playlistUri.isNotBlank()) {
                body.put("context_uri", playlistUri)
                val effectiveCount = if (trackCount > 1) trackCount else getPlaylistTrackCount(playlistUri)
                val upper = if (effectiveCount > 1) minOf(effectiveCount, 200) else 50
                body.put("offset", JSONObject().put("position", Random.nextInt(upper)))
            }
            lastPlaylistUri = playlistUri
            detail = "willekeurig nummer (shuffle)"
        }

        fun sendPlay(payload: JSONObject) {
            try {
                apiRequest("PUT", "/me/player/play$devQuery", payload.toString())
            } catch (err: Exception) {
                val msg = err.message.orEmpty()
                if (msg.contains("(404)") && !deviceId.isNullOrBlank()) {
                    // Device just woke up / isn't active yet: explicitly transfer playback first, then retry!
                    val transferBody = JSONObject()
                        .put("device_ids", org.json.JSONArray().put(deviceId))
                        .put("play", false)
                    runCatching { apiRequest("PUT", "/me/player", transferBody.toString()) }
                    Thread.sleep(650L)
                    apiRequest("PUT", "/me/player/play$devQuery", payload.toString())
                } else if (msg.contains("(400)") && payload.has("offset") && playlistUri.isNotBlank()) {
                    // Offset position out of range: retry cleanly without offset
                    val simple = JSONObject().put("context_uri", playlistUri)
                    apiRequest("PUT", "/me/player/play$devQuery", simple.toString())
                } else {
                    throw err
                }
            }
        }

        sendPlay(body)
        // Re-assert shuffle=true once playback is guaranteed active on the speaker
        Thread.sleep(450L)
        runCatching {
            apiRequest("PUT", "/me/player/shuffle?state=true$devAmp")
        }
        return detail
    }

    fun pauseOnDevice(deviceId: String?) {
        // Capture current track + ms before pausing so exact resume works next commercial break
        runCatching {
            val cur = apiRequest("GET", "/me/player")
            val item = cur?.optJSONObject("item")
            val uri = item?.optString("uri", "").orEmpty()
            val pos = cur?.optLong("progress_ms", 0L) ?: 0L
            val title = item?.optString("name", "").orEmpty()
            if (uri.isNotBlank()) {
                savedTrackUri = uri
                savedPositionMs = pos
                savedTrackTitle = title
            }
        }
        runCatching {
            val devQuery = if (!deviceId.isNullOrBlank()) "?device_id=${URLEncoder.encode(deviceId, "UTF-8")}" else ""
            apiRequest("PUT", "/me/player/pause$devQuery")
        }
    }

    fun setDeviceVolume(deviceId: String, volumePercent: Int) {
        val v = volumePercent.coerceIn(0, 100)
        val encodedDev = URLEncoder.encode(deviceId, "UTF-8")
        runCatching {
            apiRequest("PUT", "/me/player/volume?volume_percent=$v&device_id=$encodedDev")
        }
    }

    fun nextTrack(deviceId: String? = null) {
        runCatching {
            val devQuery = if (!deviceId.isNullOrBlank()) "?device_id=${URLEncoder.encode(deviceId, "UTF-8")}" else ""
            apiRequest("POST", "/me/player/next$devQuery")
        }
    }

    fun previousTrack(deviceId: String? = null) {
        runCatching {
            val devQuery = if (!deviceId.isNullOrBlank()) "?device_id=${URLEncoder.encode(deviceId, "UTF-8")}" else ""
            apiRequest("POST", "/me/player/previous$devQuery")
        }
    }

    private fun getValidAccessToken(): String {
        val token = prefs.getString(KEY_ACCESS_TOKEN, null)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (!token.isNullOrBlank() && System.currentTimeMillis() < expiresAt - 90_000L) {
            return token
        }

        val refresh = prefs.getString(KEY_REFRESH_TOKEN, null)
        val clientId = prefs.getString(KEY_CLIENT_ID, null)
        if (refresh.isNullOrBlank() || clientId.isNullOrBlank()) {
            throw IllegalStateException("Niet ingelogd bij Spotify. Log eerst in.")
        }

        val json = postForm(
            "https://accounts.spotify.com/api/token",
            mapOf(
                "client_id" to clientId,
                "grant_type" to "refresh_token",
                "refresh_token" to refresh,
            ),
        )
        saveTokenJson(json)
        return prefs.getString(KEY_ACCESS_TOKEN, null)
            ?: throw IllegalStateException("Kon Spotify-token niet vernieuwen.")
    }

    private fun saveTokenJson(json: JSONObject) {
        val editor = prefs.edit()
        val access = json.optString("access_token", "")
        if (access.isNotBlank()) editor.putString(KEY_ACCESS_TOKEN, access)
        val refresh = json.optString("refresh_token", "")
        if (refresh.isNotBlank()) editor.putString(KEY_REFRESH_TOKEN, refresh)
        val expiresIn = json.optLong("expires_in", 3600L)
        editor.putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + expiresIn * 1000L)
        editor.apply()
    }

    private fun apiRequest(method: String, path: String, jsonBody: String? = null): JSONObject? {
        val token = getValidAccessToken()
        val conn = (URL("https://api.spotify.com/v1$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (method == "PUT" || method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (method == "PUT" || method == "POST") {
                conn.outputStream.use { out ->
                    if (jsonBody != null) out.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            if (code == 204) return null
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("Spotify API ($code): ${text.take(180)}")
            }
            if (text.isBlank()) return null
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val body = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("Spotify auth ($code): ${text.take(180)}")
            }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun generateCodeVerifier(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val rng = SecureRandom()
        return CharArray(64) { chars[rng.nextInt(chars.length)] }.concatToString()
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT_URI = "top2000nonstop://callback"
        private const val SCOPES =
            "user-read-playback-state user-modify-playback-state user-read-currently-playing playlist-read-private playlist-read-collaborative"
        private const val KEY_CLIENT_ID = "sp_client_id"
        private const val KEY_CODE_VERIFIER = "sp_code_verifier"
        private const val KEY_ACCESS_TOKEN = "sp_access_token"
        private const val KEY_REFRESH_TOKEN = "sp_refresh_token"
        private const val KEY_EXPIRES_AT = "sp_expires_at"
        private const val KEY_USER_NAME = "sp_user_name"
    }
}
