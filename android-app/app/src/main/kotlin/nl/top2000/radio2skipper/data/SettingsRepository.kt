package nl.top2000.radio2skipper.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nl.top2000.radio2skipper.model.AppSettings

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("radio2_skipper_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val loaded = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
        var result = loaded.copy(
            phoneSpotifyPlaylistUrl = loaded.phoneSpotifyPlaylistUrl.ifBlank { AppSettings.DEFAULT_PLAYLIST_URL },
            phoneSpotifyPlaylistName = loaded.phoneSpotifyPlaylistName.ifBlank { AppSettings.DEFAULT_PLAYLIST_NAME },
            spotifyConnectPlaylistUri = loaded.spotifyConnectPlaylistUri.ifBlank { AppSettings.DEFAULT_PLAYLIST_URI },
            spotifyConnectPlaylistName = loaded.spotifyConnectPlaylistName.ifBlank { AppSettings.DEFAULT_PLAYLIST_NAME },
        )
        // One-time migration to optimal thresholds (45% intro, 48% outro for live Android decoding)
        if (!prefs.getBoolean(KEY_CALIBRATED_V3, false)) {
            result = result.copy(
                introThreshold = 0.45f,
                outroThreshold = 0.48f,
            )
            prefs.edit().putBoolean(KEY_CALIBRATED_V3, true).apply()
            save(result)
        }
        return result
    }

    fun save(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
    }

    companion object {
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_CALIBRATED_V3 = "thresholds_calibrated_v3"
    }
}
